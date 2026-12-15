package io.github.horonet.net;

import com.mojang.serialization.MapCodec;
import io.github.horonet.net.engine.NetEngine;
import java.util.function.BiFunction;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Generic network device block. Every face is a port (directional subclasses exclude their front). Right-click
 * opens the device UI ({@link DeviceUi#open}); sneak + right-click with an empty hand shows a short status in the
 * action bar. Placing / removing marks the level's network engine dirty.
 *
 * <p>Shape, facing and lid come from {@link DeviceLook} (generated with the models): HORIZONTAL devices get
 * {@code HORIZONTAL_FACING}, ATTACH devices (sensors, repeater) get {@code FACING} = the clicked face, FACE devices
 * (router, switch, access point, relay) get {@code HORIZONTAL_FACING} + {@code ATTACH_FACE} like a lever, devices with a
 * front lid get {@code OPEN} (see {@link Lids}).
 */
public class NetDeviceBlock extends Block implements EntityBlock {
    /** The look of the block under construction: createBlockStateDefinition runs inside Block's constructor. */
    private static final ThreadLocal<DeviceLook> PENDING = new ThreadLocal<>();

    private final Kind kind;
    private final DeviceLook look;
    private final BiFunction<BlockPos, BlockState, ? extends NetDeviceBlockEntity> factory;
    private final MapCodec<NetDeviceBlock> codec;

    public NetDeviceBlock(Properties properties, Kind kind,
                          BiFunction<BlockPos, BlockState, ? extends NetDeviceBlockEntity> factory) {
        super(prepare(properties, kind));
        this.look = DeviceLook.of(kind);
        PENDING.remove();
        this.kind = kind;
        this.factory = factory;
        this.codec = simpleCodec(p -> new NetDeviceBlock(p, kind, factory));
        BlockState d = stateDefinition.any();
        if (d.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) {
            d = d.setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH);
        }
        if (d.hasProperty(BlockStateProperties.FACING)) {
            d = d.setValue(BlockStateProperties.FACING, look.mount() == DeviceLook.Mount.ATTACH ? Direction.UP : Direction.NORTH);
        }
        if (d.hasProperty(BlockStateProperties.ATTACH_FACE)) {
            // blockstates saved before 0.17 have no "face": they load with this default
            d = d.setValue(BlockStateProperties.ATTACH_FACE, AttachFace.FLOOR);
        }
        if (d.hasProperty(BlockStateProperties.OPEN)) {
            d = d.setValue(BlockStateProperties.OPEN, false);
        }
        registerDefaultState(d);
    }

    private static Properties prepare(Properties properties, Kind kind) {
        PENDING.set(DeviceLook.of(kind));
        // every device has a modelled (not full-cube) look: never hide the neighbours' faces
        return properties.noOcclusion();
    }

    public DeviceLook look() {
        return look;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        DeviceLook l = PENDING.get();
        if (l == null) {
            return;
        }
        if (l.mount() == DeviceLook.Mount.HORIZONTAL) {
            builder.add(BlockStateProperties.HORIZONTAL_FACING);
        } else if (l.mount() == DeviceLook.Mount.ATTACH) {
            builder.add(BlockStateProperties.FACING);
        } else if (l.mount() == DeviceLook.Mount.FACE) {
            builder.add(BlockStateProperties.HORIZONTAL_FACING, BlockStateProperties.ATTACH_FACE);
        }
        if (l.lid()) {
            builder.add(BlockStateProperties.OPEN);
        }
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext ctx) {
        BlockState s = defaultBlockState();
        if (look.mount() == DeviceLook.Mount.HORIZONTAL) {
            s = s.setValue(BlockStateProperties.HORIZONTAL_FACING, ctx.getHorizontalDirection().getOpposite());
        } else if (look.mount() == DeviceLook.Mount.ATTACH) {
            s = s.setValue(BlockStateProperties.FACING, ctx.getClickedFace());
        } else if (look.mount() == DeviceLook.Mount.FACE) {
            Direction clicked = ctx.getClickedFace();
            boolean wall = clicked.getAxis() != Direction.Axis.Y;
            s = s.setValue(BlockStateProperties.ATTACH_FACE,
                            wall ? AttachFace.WALL : clicked == Direction.UP ? AttachFace.FLOOR : AttachFace.CEILING)
                    .setValue(BlockStateProperties.HORIZONTAL_FACING,
                            wall ? clicked : ctx.getHorizontalDirection().getOpposite());
        }
        return s;
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        if (state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) {
            return state.setValue(BlockStateProperties.HORIZONTAL_FACING,
                    rotation.rotate(state.getValue(BlockStateProperties.HORIZONTAL_FACING)));
        }
        if (state.hasProperty(BlockStateProperties.FACING)) {
            return state.setValue(BlockStateProperties.FACING, rotation.rotate(state.getValue(BlockStateProperties.FACING)));
        }
        return state;
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        if (state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) {
            return state.rotate(mirror.getRotation(state.getValue(BlockStateProperties.HORIZONTAL_FACING)));
        }
        if (state.hasProperty(BlockStateProperties.FACING)) {
            return state.rotate(mirror.getRotation(state.getValue(BlockStateProperties.FACING)));
        }
        return state;
    }

    // ------------------------------------------------------------------ shape

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext ctx) {
        return look.shape(state);
    }

    @Override
    protected VoxelShape getOcclusionShape(BlockState state, BlockGetter level, BlockPos pos) {
        return Shapes.empty();
    }

    @Override
    protected boolean propagatesSkylightDown(BlockState state, BlockGetter level, BlockPos pos) {
        return true;
    }

    @Override
    protected int getLightBlock(BlockState state, BlockGetter level, BlockPos pos) {
        return 0;
    }

    @Override
    protected float getShadeBrightness(BlockState state, BlockGetter level, BlockPos pos) {
        return 1.0f;
    }

    public Kind kind() {
        return kind;
    }

    @Override
    protected MapCodec<? extends Block> codec() {
        return codec;
    }

    /** Is this face of the block a network port (a cable may connect here)? */
    public boolean isPort(BlockState state, Direction face) {
        return true;
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return factory.apply(pos, state);
    }

    @Nullable
    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        if (level.isClientSide) {
            return null;
        }
        return (l, p, s, be) -> {
            if (be instanceof NetDeviceBlockEntity d) {
                d.serverTick();
            }
        };
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (!level.isClientSide && placer instanceof Player p && level.getBlockEntity(pos) instanceof NetDeviceBlockEntity be) {
            if (be.owner() == null) { // gear restored from its item keeps its owner
                be.setOwner(p);
            }
            be.logEvent("%SYS-5-CONFIG_I: Device placed by " + p.getGameProfile().getName());
        }
    }

    @Override
    protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean movedByPiston) {
        super.onPlace(state, level, pos, oldState, movedByPiston);
        if (!level.isClientSide && !oldState.is(this)) { // not for own state changes (lid, facing)
            NetEngine.markDirty(level);
        }
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean movedByPiston) {
        if (!level.isClientSide && !state.is(newState.getBlock())) {
            if (level.getBlockEntity(pos) instanceof NetDeviceBlockEntity d) {
                d.breakWires();
            }
            Lids.forget(level, pos);
            Access.forget(level, "b" + pos.asLong());
            NetEngine.markDirty(level);
        }
        super.onRemove(state, level, pos, newState, movedByPiston);
    }

    /** A cable in hand used on a port: start or finish an automatic route (sneaking still places a cable). */
    @Override
    protected net.minecraft.world.ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level,
                                                                  BlockPos pos, Player player,
                                                                  net.minecraft.world.InteractionHand hand,
                                                                  BlockHitResult hit) {
        if (stack.getItem() instanceof io.github.horonet.net.wire.WireItem wire) {
            if (isPort(state, hit.getDirection())) {
                if (player instanceof ServerPlayer sp && level instanceof net.minecraft.server.level.ServerLevel server) {
                    io.github.horonet.net.wire.Wires.clickDevice(sp, server, pos, hit.getDirection(), hit.getLocation(),
                            wire.color());
                }
                return net.minecraft.world.ItemInteractionResult.sidedSuccess(level.isClientSide);
            }
            return net.minecraft.world.ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        if (stack.getItem() instanceof CableItem && isPort(state, hit.getDirection())) {
            if (player instanceof ServerPlayer sp && level instanceof net.minecraft.server.level.ServerLevel server) {
                CableRouting.clickPort(sp, server, pos, hit.getDirection());
            }
            return net.minecraft.world.ItemInteractionResult.sidedSuccess(level.isClientSide);
        }
        return super.useItemOn(stack, state, level, pos, player, hand, hit);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player,
                                               BlockHitResult hit) {
        if (level.isClientSide) {
            return InteractionResult.SUCCESS;
        }
        if (player instanceof ServerPlayer sp && level.getBlockEntity(pos) instanceof NetDeviceBlockEntity be) {
            if (sp.isShiftKeyDown()) {
                DeviceUi.showStatus(sp, be);
            } else {
                use(sp, be);
            }
        }
        return InteractionResult.CONSUME;
    }

    /** Plain right-click (server). Default: open the device UI. */
    protected void use(ServerPlayer player, NetDeviceBlockEntity be) {
        DeviceUi.open(player, be);
    }

    // ------------------------------------------------------------------ redstone

    @Override
    protected boolean isSignalSource(BlockState state) {
        return kind.emitsRedstone();
    }

    @Override
    protected int getSignal(BlockState state, BlockGetter level, BlockPos pos, Direction direction) {
        return kind.emitsRedstone() && level.getBlockEntity(pos) instanceof NetDeviceBlockEntity be ? be.power() : 0;
    }

    @Override
    protected boolean hasAnalogOutputSignal(BlockState state) {
        return kind.hasComparator();
    }

    @Override
    protected int getAnalogOutputSignal(BlockState state, Level level, BlockPos pos) {
        return level.getBlockEntity(pos) instanceof NetDeviceBlockEntity be ? be.comparator() : 0;
    }
}
