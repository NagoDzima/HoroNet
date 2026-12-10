package io.github.horonet.me;

import io.github.horonet.net.DirectionalDeviceBlock;
import io.github.horonet.net.Kind;
import io.github.horonet.net.NetDeviceBlock;
import io.github.horonet.net.NetDeviceBlockEntity;
import java.util.function.BiFunction;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Containers;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

/** The ME block classes: right-click goes to {@link MeUsable#use} when the block entity has its own behaviour. */
public final class MeBlocks {
    private MeBlocks() {}

    /** Controller and terminals (all faces are ports). */
    public static class Plain extends NetDeviceBlock {
        public Plain(Properties properties, Kind kind,
                     BiFunction<BlockPos, BlockState, ? extends NetDeviceBlockEntity> factory) {
            super(properties, kind, factory);
        }

        @Override
        protected void use(ServerPlayer player, NetDeviceBlockEntity be) {
            if (be instanceof MeUsable u) {
                u.use(player);
            } else {
                super.use(player, be);
            }
        }
    }

    /** Import / export bus: FACING points at the inventory it works on (placed against a chest = faces it). */
    public static class Bus extends DirectionalDeviceBlock {
        public Bus(Properties properties, Kind kind,
                   BiFunction<BlockPos, BlockState, ? extends NetDeviceBlockEntity> factory) {
            super(properties, kind, factory);
        }

        @Override
        protected void use(ServerPlayer player, NetDeviceBlockEntity be) {
            if (be instanceof MeUsable u) {
                u.use(player);
            } else {
                super.use(player, be);
            }
        }
    }

    /** Drive: FACING is the front with the cell bays, turned towards the player; drops its cells when broken. */
    public static class Drive extends DirectionalDeviceBlock {
        public Drive(Properties properties, Kind kind,
                     BiFunction<BlockPos, BlockState, ? extends NetDeviceBlockEntity> factory) {
            super(properties, kind, factory);
        }

        @Override
        public BlockState getStateForPlacement(BlockPlaceContext ctx) {
            return defaultBlockState().setValue(FACING, ctx.getHorizontalDirection().getOpposite());
        }

        @Override
        protected void use(ServerPlayer player, NetDeviceBlockEntity be) {
            if (be instanceof MeUsable u) {
                u.use(player);
            } else {
                super.use(player, be);
            }
        }

        @Override
        protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean movedByPiston) {
            if (!level.isClientSide && !state.is(newState.getBlock()) && level.getBlockEntity(pos) instanceof MeDriveBlockEntity be) {
                for (net.minecraft.world.item.ItemStack s : be.drops()) {
                    Containers.dropItemStack(level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, s);
                }
                be.clearContent();
                level.updateNeighbourForOutputSignal(pos, this);
            }
            super.onRemove(state, level, pos, newState, movedByPiston);
        }
    }
}
