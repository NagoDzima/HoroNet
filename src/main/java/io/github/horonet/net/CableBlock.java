package io.github.horonet.net;

import com.mojang.serialization.MapCodec;
import io.github.horonet.net.cabinet.CabinetBlock;
import io.github.horonet.net.engine.NetEngine;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.DyeItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Network cable: a block holding up to one thin strand per colour ({@link CableBlockEntity}). Strands of one colour
 * that touch form a segment; a segment with exactly two device ends is a link (see the engine). A dye recolours the
 * strand aimed at, breaking removes it; sneak + empty hand changes which strand plugs into an adjacent device.
 *
 * <p>{@link #COLOR} and {@link #SIDES} are only the pre-0.17 data (and the look of a just placed cable): they must
 * stay in the state definition so old worlds load, but the block entity is the truth.
 */
public class CableBlock extends Block implements EntityBlock {
    public static final MapCodec<CableBlock> CODEC = simpleCodec(CableBlock::new);
    public static final EnumProperty<DyeColor> COLOR = EnumProperty.create("color", DyeColor.class);
    public static final Map<Direction, BooleanProperty> SIDES = new EnumMap<>(Map.of(
            Direction.DOWN, BlockStateProperties.DOWN, Direction.UP, BlockStateProperties.UP,
            Direction.NORTH, BlockStateProperties.NORTH, Direction.SOUTH, BlockStateProperties.SOUTH,
            Direction.WEST, BlockStateProperties.WEST, Direction.EAST, BlockStateProperties.EAST));

    private static final Map<ShapeKey, VoxelShape> SHAPES = new ConcurrentHashMap<>();

    private record ShapeKey(Map<DyeColor, Integer> strands, List<BlockState> devices, int bundles) {
    }

    public CableBlock(Properties properties) {
        super(properties);
        BlockState def = stateDefinition.any().setValue(COLOR, DyeColor.GRAY);
        for (BooleanProperty p : SIDES.values()) {
            def = def.setValue(p, false);
        }
        registerDefaultState(def);
    }

    @Override
    protected MapCodec<? extends Block> codec() {
        return CODEC;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(COLOR);
        SIDES.values().forEach(builder::add);
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new CableBlockEntity(pos, state);
    }

    // ------------------------------------------------------------------ strands

    /** The single strand a block state describes (all a pre-0.17 cable had). */
    public static Map<DyeColor, Integer> legacyStrands(BlockState state) {
        int mask = 0;
        for (Map.Entry<Direction, BooleanProperty> e : SIDES.entrySet()) {
            if (state.getValue(e.getValue())) {
                mask |= 1 << e.getKey().ordinal();
            }
        }
        EnumMap<DyeColor, Integer> out = new EnumMap<>(DyeColor.class);
        out.put(state.getValue(COLOR), mask);
        return out;
    }

    /** Strands of the cable at pos: never empty for a cable, empty when there is none. */
    public static Map<DyeColor, Integer> strands(BlockGetter level, BlockPos pos) {
        if (level.getBlockEntity(pos) instanceof CableBlockEntity be) {
            return be.strands();
        }
        BlockState s = level.getBlockState(pos);
        return s.getBlock() instanceof CableBlock ? legacyStrands(s) : Map.of();
    }

    /** The colour a device on side dir of the cable at pos is plugged into (null: no cable there). */
    @Nullable
    public static DyeColor plug(BlockGetter level, BlockPos pos, Direction dir) {
        if (io.github.horonet.net.wire.Ports.wiredFace(level, pos.relative(dir), dir.getOpposite())) {
            return null; // a free wire holds that port (a host's single card): the cable does not plug in
        }
        if (level.getBlockEntity(pos) instanceof CableBlockEntity be) {
            return be.plug(dir);
        }
        BlockState s = level.getBlockState(pos);
        return s.getBlock() instanceof CableBlock ? s.getValue(COLOR) : null;
    }

    /** Recomputes this cable and the cables around it after a strand or plug change. */
    public static void refreshAround(ServerLevel level, BlockPos pos) {
        refreshAt(level, pos);
        for (Direction d : Direction.values()) {
            refreshAt(level, pos.relative(d));
        }
        NetEngine.markDirty(level);
    }

    private static void refreshAt(ServerLevel level, BlockPos pos) {
        if (level.isLoaded(pos) && level.getBlockEntity(pos) instanceof CableBlockEntity be) {
            be.refresh(level);
        }
    }

    // ------------------------------------------------------------------ placement

    /** The state of a cable of the state's colour with the side flags a placement at pos would give it. */
    public static BlockState withConnections(BlockState state, BlockGetter level, BlockPos pos) {
        DyeColor color = state.getValue(COLOR);
        for (Map.Entry<Direction, BooleanProperty> e : SIDES.entrySet()) {
            Direction dir = e.getKey();
            BlockPos n = pos.relative(dir);
            BlockState ns = level.getBlockState(n);
            boolean on = ns.getBlock() instanceof CableBlock ? strands(level, n).containsKey(color)
                    : ns.getBlock() instanceof CabinetBlock && CabinetBlock.facing(ns) == dir
                    || ns.getBlock() instanceof NetDeviceBlock d && d.isPort(ns, dir.getOpposite())
                    && !io.github.horonet.net.wire.Ports.wiredFace(level, n, dir.getOpposite());
            state = state.setValue(e.getValue(), on);
        }
        return state;
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext ctx) {
        BlockState state = defaultBlockState().setValue(COLOR, placementColor(ctx));
        return withConnections(state, ctx.getLevel(), ctx.getClickedPos());
    }

    /**
     * A cable placed against a cable continues that strand (the one aimed at); next to the loose ends of exactly
     * one colour it continues that colour; else gray. (Before 0.17.1 it was always gray, which does not touch a
     * dyed run.)
     */
    private DyeColor placementColor(BlockPlaceContext ctx) {
        Level level = ctx.getLevel();
        BlockPos pos = ctx.getClickedPos();
        BlockPos from = pos.relative(ctx.getClickedFace().getOpposite());
        if (!from.equals(pos) && level.getBlockState(from).getBlock() instanceof CableBlock) {
            DyeColor aimed = strandAt(level, from, ctx.getClickLocation(), ctx.getClickedFace(), ctx.getPlayer());
            // only a loose end is continued: against the middle of a run the new cable would make a T with 3 ends
            if (Integer.bitCount(strands(level, from).getOrDefault(aimed, 0)) <= 1) {
                return aimed;
            }
        }
        DyeColor found = null;
        for (Direction d : Direction.values()) {
            BlockPos n = pos.relative(d);
            if (!level.isLoaded(n) || !(level.getBlockState(n).getBlock() instanceof CableBlock)) {
                continue;
            }
            for (Map.Entry<DyeColor, Integer> e : strands(level, n).entrySet()) {
                // a loose end: at most one connection (towards us or elsewhere)
                if (Integer.bitCount(e.getValue()) <= 1) {
                    if (found != null && found != e.getKey()) {
                        return DyeColor.GRAY;
                    }
                    found = e.getKey();
                }
            }
        }
        return found != null ? found : DyeColor.GRAY;
    }

    @Override
    protected BlockState updateShape(BlockState state, Direction dir, BlockState neighbor, LevelAccessor level,
                                     BlockPos pos, BlockPos neighborPos) {
        if (level instanceof ServerLevel server) {
            refreshAt(server, pos);
        }
        return state;
    }

    @Override
    protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean movedByPiston) {
        super.onPlace(state, level, pos, oldState, movedByPiston);
        if (level instanceof ServerLevel server && !oldState.is(this)) {
            refreshAt(server, pos);
            NetEngine.markDirty(level);
        }
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean movedByPiston) {
        if (!level.isClientSide && !state.is(newState.getBlock())) {
            NetEngine.markDirty(level);
        }
        super.onRemove(state, level, pos, newState, movedByPiston);
    }

    // ------------------------------------------------------------------ interaction

    /** The strand a player aims at: the one the line of sight from the eye through the hit point meets first. */
    public static DyeColor strandAt(Level level, BlockPos pos, Vec3 hit, Direction face, @Nullable Player player) {
        Map<DyeColor, Integer> strands = strands(level, pos);
        List<CableGeometry.Part> parts = CableGeometry.build(strands, CableGeometry.devices(level, pos, strands),
                CableGeometry.bundleSides(level, pos, strands), false);
        Vec3 origin = Vec3.atLowerCornerOf(pos);
        Vec3 eye = player == null ? null : player.getEyePosition().subtract(origin).scale(16);
        return CableGeometry.strandAt(parts, hit.subtract(origin).scale(16), face, eye);
    }

    public static Component colorName(DyeColor color) {
        return Component.translatable("color.minecraft." + color.getName());
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                              Player player, InteractionHand hand, BlockHitResult hit) {
        if (!(stack.getItem() instanceof DyeItem dye) || !player.mayBuild()) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        if (level instanceof ServerLevel server && level.getBlockEntity(pos) instanceof CableBlockEntity be) {
            DyeColor aimed = strandAt(level, pos, hit.getLocation(), hit.getDirection(), player);
            DyeColor to = dye.getDyeColor();
            if (aimed == to) {
                return ItemInteractionResult.CONSUME;
            }
            if (be.strands().containsKey(to)) {
                player.displayClientMessage(Component.translatable("horonet.cable.has_color", colorName(to)), true);
                return ItemInteractionResult.CONSUME;
            }
            be.recolor(server, aimed, to);
            stack.consume(1, player);
        }
        return ItemInteractionResult.sidedSuccess(level.isClientSide);
    }

    /** Sneak + empty hand: the next strand plugs into the device on the aimed side. */
    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player,
                                               BlockHitResult hit) {
        if (!player.isShiftKeyDown() || !player.getMainHandItem().isEmpty() || !player.mayBuild()
                || strands(level, pos).size() < 2) {
            return InteractionResult.PASS;
        }
        // of the sides with a device, the one the aimed point leans towards
        Vec3 from = hit.getLocation().subtract(Vec3.atCenterOf(pos));
        Direction side = null;
        BlockState device = null;
        double best = -Double.MAX_VALUE;
        for (Direction d : Direction.values()) {
            BlockState ns = level.getBlockState(pos.relative(d));
            if (ns.getBlock() instanceof NetDeviceBlock nb && nb.isPort(ns, d.getOpposite())) {
                double score = from.dot(Vec3.atLowerCornerOf(d.getNormal()));
                if (score > best) {
                    best = score;
                    side = d;
                    device = ns;
                }
            }
        }
        if (side == null) {
            return InteractionResult.PASS;
        }
        if (level instanceof ServerLevel server && level.getBlockEntity(pos) instanceof CableBlockEntity be) {
            DyeColor now = be.cyclePlug(server, side);
            player.displayClientMessage(Component.translatable("horonet.cable.plug",
                    device.getBlock().getName(), colorName(now)), true);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    /** Breaking a bundle removes only the aimed strand; the block stays until the last one. */
    @Override
    public boolean onDestroyedByPlayer(BlockState state, Level level, BlockPos pos, Player player,
                                       boolean willHarvest, FluidState fluid) {
        if (strands(level, pos).size() < 2) {
            return super.onDestroyedByPlayer(state, level, pos, player, willHarvest, fluid);
        }
        if (level instanceof ServerLevel server && level.getBlockEntity(pos) instanceof CableBlockEntity be) {
            Vec3 eye = player.getEyePosition();
            Vec3 end = eye.add(Vec3.directionFromRotation(player.getXRot(), player.getYRot())
                    .scale(player.blockInteractionRange() + 1));
            BlockHitResult hit = state.getShape(level, pos).clip(eye, end, pos);
            if (hit != null) {
                be.removeStrand(server, strandAt(level, pos, hit.getLocation(), hit.getDirection(), player));
                if (!player.hasInfiniteMaterials()) {
                    popResource(level, pos, new ItemStack(this));
                }
            }
        }
        return false;
    }

    /** One cable item per strand, however the whole block is destroyed. */
    @Override
    protected List<ItemStack> getDrops(BlockState state, LootParams.Builder params) {
        List<ItemStack> drops = super.getDrops(state, params);
        if (params.getOptionalParameter(LootContextParams.BLOCK_ENTITY) instanceof CableBlockEntity be) {
            for (ItemStack drop : drops) {
                if (drop.is(asItem())) {
                    drop.setCount(be.strands().size());
                }
            }
        }
        return drops;
    }

    // ------------------------------------------------------------------ light

    // The defaults ask getShape, which reads the block entity and neighbours; the light engine runs on its own
    // thread, where that waits for the main thread (and deadlocks a world save).

    @Override
    protected boolean propagatesSkylightDown(BlockState state, BlockGetter level, BlockPos pos) {
        return true;
    }

    @Override
    protected int getLightBlock(BlockState state, BlockGetter level, BlockPos pos) {
        return 0;
    }

    @Override
    protected VoxelShape getOcclusionShape(BlockState state, BlockGetter level, BlockPos pos) {
        return Shapes.empty();
    }

    @Override
    protected float getShadeBrightness(BlockState state, BlockGetter level, BlockPos pos) {
        return 1.0f;
    }

    // ------------------------------------------------------------------ shape

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext ctx) {
        Map<DyeColor, Integer> strands = strands(level, pos);
        if (strands.isEmpty()) {
            strands = legacyStrands(state);
        }
        BlockState[] devices = CableGeometry.devices(level, pos, strands);
        int bundles = CableGeometry.bundleSides(level, pos, strands);
        ShapeKey key = new ShapeKey(new EnumMap<>(strands), Arrays.asList(devices), bundles);
        VoxelShape cached = SHAPES.get(key);
        if (cached == null) {
            cached = shape(CableGeometry.build(strands, devices, bundles, true));
            SHAPES.put(key, cached);
        }
        return cached;
    }

    /** Union of the parts inside the block, snapped outwards to half pixels (keeps the voxel grid small). */
    private static VoxelShape shape(List<CableGeometry.Part> parts) {
        VoxelShape s = Shapes.empty();
        for (CableGeometry.Part part : parts) {
            double x0 = lower(part.box().minX);
            double y0 = lower(part.box().minY);
            double z0 = lower(part.box().minZ);
            double x1 = upper(part.box().maxX);
            double y1 = upper(part.box().maxY);
            double z1 = upper(part.box().maxZ);
            if (x1 > x0 && y1 > y0 && z1 > z0) {
                s = Shapes.joinUnoptimized(s, box(x0, y0, z0, x1, y1, z1), BooleanOp.OR);
            }
        }
        return s.optimize();
    }

    private static double lower(double v) {
        return Math.max(0, Math.min(16, Math.floor(v * 2) / 2));
    }

    private static double upper(double v) {
        return Math.max(0, Math.min(16, Math.ceil(v * 2) / 2));
    }
}
