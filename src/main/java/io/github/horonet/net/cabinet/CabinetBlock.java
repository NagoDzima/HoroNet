package io.github.horonet.net.cabinet;

import com.mojang.serialization.MapCodec;
import io.github.horonet.net.DeviceUi;
import io.github.horonet.net.Lids;
import io.github.horonet.net.NetDeviceBlockEntity;
import io.github.horonet.net.engine.NetEngine;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Server cabinet: a full block with a mesh door at the front and a patch panel at the back.
 *
 * <p>Front: right-click with a router / switch / DHCP / DNS server installs it, right-click a shelf opens that
 * device, sneak + empty hand takes it out. Back: click a port, then another, to patch them ({@link Patching});
 * sneak-click unplugs. It is not a {@code NetDeviceBlock}: only the back face takes cables (the uplinks).
 */
public class CabinetBlock extends Block implements EntityBlock {
    public static final MapCodec<CabinetBlock> CODEC = simpleCodec(CabinetBlock::new);

    public CabinetBlock(Properties properties) {
        super(properties.noOcclusion());
        registerDefaultState(stateDefinition.any()
                .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH)
                .setValue(BlockStateProperties.OPEN, false));
    }

    /** The side the door is on; the patch panel is opposite. */
    public static Direction facing(BlockState state) {
        return state.getValue(BlockStateProperties.HORIZONTAL_FACING);
    }

    @Override
    protected MapCodec<? extends Block> codec() {
        return CODEC;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(BlockStateProperties.HORIZONTAL_FACING, BlockStateProperties.OPEN);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext ctx) {
        return defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING,
                ctx.getHorizontalDirection().getOpposite());
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(BlockStateProperties.HORIZONTAL_FACING, rotation.rotate(facing(state)));
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        return state.rotate(mirror.getRotation(facing(state)));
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
    protected float getShadeBrightness(BlockState state, BlockGetter level, BlockPos pos) {
        return 1.0f;
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new CabinetBlockEntity(pos, state);
    }

    @Nullable
    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        if (level.isClientSide) {
            return null;
        }
        return (l, p, s, be) -> {
            if (be instanceof CabinetBlockEntity c) {
                c.serverTick();
            }
        };
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (!level.isClientSide && placer instanceof Player p && level.getBlockEntity(pos) instanceof CabinetBlockEntity c) {
            c.setOwner(p);
        }
    }

    @Override
    protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean movedByPiston) {
        super.onPlace(state, level, pos, oldState, movedByPiston);
        if (!level.isClientSide && !oldState.is(this)) {
            NetEngine.markDirty(level);
        }
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean movedByPiston) {
        if (!level.isClientSide && !state.is(newState.getBlock())) {
            if (level.getBlockEntity(pos) instanceof CabinetBlockEntity c) {
                c.breakApart();
            }
            Lids.forget(level, pos);
            NetEngine.markDirty(level);
        }
        super.onRemove(state, level, pos, newState, movedByPiston);
    }

    // ------------------------------------------------------------------ interaction

    /** The clicked point in model pixels (north frame). */
    private static Vec3 local(BlockState state, BlockPos pos, BlockHitResult hit) {
        return CabinetLayout.toLocal(facing(state), hit.getLocation().subtract(Vec3.atLowerCornerOf(pos)));
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                              Player player, InteractionHand hand, BlockHitResult hit) {
        if (stack.getItem() instanceof io.github.horonet.net.wire.WireItem wire) {
            // a wire at the back: one end (or the other) on the shelf port aimed at
            if (hit.getDirection() == facing(state).getOpposite()) {
                if (player instanceof ServerPlayer sp && level instanceof net.minecraft.server.level.ServerLevel server
                        && level.getBlockEntity(pos) instanceof CabinetBlockEntity c) {
                    Vec3 p = local(state, pos, hit);
                    boolean found = false;
                    for (var port : c.ports().entrySet()) {
                        if (CabinetLayout.onPort(port.getValue(), p)) {
                            io.github.horonet.net.wire.Wires.clickCabinet(sp, server, c, port.getKey(), wire.color());
                            found = true;
                            break;
                        }
                    }
                    if (!found) {
                        say(sp, Component.translatable("horonet.wire.hint"));
                    }
                }
                return ItemInteractionResult.sidedSuccess(level.isClientSide);
            }
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        if (stack.getItem() instanceof io.github.horonet.net.CableItem && hit.getDirection() == facing(state).getOpposite()) {
            // a cable in hand at the back: an end of an automatic route (to the strands behind the cabinet)
            if (player instanceof ServerPlayer sp && level instanceof net.minecraft.server.level.ServerLevel server) {
                io.github.horonet.net.CableRouting.clickPort(sp, server, pos, hit.getDirection());
            }
            return ItemInteractionResult.sidedSuccess(level.isClientSide);
        }
        if (hit.getDirection() != facing(state) || !player.mayBuild() || !CabinetBlockEntity.accepts(stack)) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        if (!level.isClientSide && level.getBlockEntity(pos) instanceof CabinetBlockEntity c) {
            if (!c.claim(player)) {
                say(player, Component.translatable("horonet.device.owner_only", c.ownerName()));
                return ItemInteractionResult.CONSUME;
            }
            // the shelf aimed at, else the first free one
            Integer slot = CabinetLayout.shelfAt(local(state, pos, hit).y);
            if (slot == null || c.device(slot) != null) {
                slot = null;
                for (int i = CabinetLayout.SLOTS - 1; i >= 0; i--) {
                    if (c.device(i) == null) {
                        slot = i;
                    }
                }
            }
            if (slot == null) {
                say(player, Component.translatable("horonet.cabinet.full"));
                return ItemInteractionResult.CONSUME;
            }
            c.install(slot, stack, player);
            stack.consume(1, player);
            say(player, Component.translatable("horonet.cabinet.installed", c.device(slot).hostname(), slot + 1));
            level.playSound(null, pos, SoundEvents.IRON_TRAPDOOR_CLOSE, SoundSource.BLOCKS, 0.4f, 1.6f);
        }
        return ItemInteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player,
                                               BlockHitResult hit) {
        boolean front = hit.getDirection() == facing(state);
        boolean back = hit.getDirection() == facing(state).getOpposite();
        if (!front && !back) {
            return InteractionResult.PASS;
        }
        if (level.isClientSide) {
            return InteractionResult.SUCCESS;
        }
        if (!(player instanceof ServerPlayer sp) || !(level.getBlockEntity(pos) instanceof CabinetBlockEntity c)) {
            return InteractionResult.CONSUME;
        }
        Vec3 p = local(state, pos, hit);
        if (back) {
            for (var port : c.ports().entrySet()) {
                if (CabinetLayout.onPort(port.getValue(), p)) {
                    Patching.click(sp, c, port.getKey(), sp.isShiftKeyDown());
                    return InteractionResult.CONSUME;
                }
            }
            say(sp, Component.translatable("horonet.cabinet.patch.hint"));
            return InteractionResult.CONSUME;
        }
        Integer slot = CabinetLayout.shelfAt(p.y);
        NetDeviceBlockEntity d = slot == null ? null : c.device(slot);
        if (d == null) {
            say(sp, Component.translatable("horonet.cabinet.empty"));
        } else if (!sp.isShiftKeyDown()) {
            DeviceUi.open(sp, d);
        } else if (sp.getMainHandItem().isEmpty()) {
            if (!c.claim(sp) || !sp.mayBuild()) {
                say(sp, Component.translatable("horonet.device.owner_only", c.ownerName()));
                return InteractionResult.CONSUME;
            }
            if (!d.canConfigure(sp)) {
                say(sp, Component.translatable("horonet.device.owner_only", d.ownerName()));
                return InteractionResult.CONSUME;
            }
            say(sp, Component.translatable("horonet.cabinet.removed", d.hostname()));
            ItemStack stack = c.remove(slot);
            if (!sp.getInventory().add(stack)) {
                sp.drop(stack, false);
            }
            level.playSound(null, pos, SoundEvents.IRON_TRAPDOOR_OPEN, SoundSource.BLOCKS, 0.4f, 1.6f);
        }
        return InteractionResult.CONSUME;
    }

    private static void say(Player player, Component text) {
        player.displayClientMessage(text, true);
    }
}
