package io.github.horonet.me.craft;

import io.github.horonet.me.MeBlocks;
import io.github.horonet.net.Kind;
import io.github.horonet.net.NetDeviceBlockEntity;
import java.util.function.BiFunction;
import net.minecraft.core.BlockPos;
import net.minecraft.world.Containers;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

/** Blocks of autocrafting: they give back what they hold when broken (patterns, runs, a job's items). */
public final class CraftBlocks {
    private CraftBlocks() {}

    private static void drop(Level level, BlockPos pos, ItemStack s) {
        Containers.dropItemStack(level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, s);
    }

    /** Pattern provider: FACING points at the machine it feeds (placed against it = faces it). */
    public static class Provider extends MeBlocks.Bus {
        public Provider(Properties properties) {
            super(properties, Kind.ME_PATTERN_PROVIDER, PatternProviderBlockEntity::new);
        }

        @Override
        protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean movedByPiston) {
            if (!level.isClientSide && !state.is(newState.getBlock()) && level.getBlockEntity(pos) instanceof PatternProviderBlockEntity be) {
                for (ItemStack s : be.drops()) {
                    drop(level, pos, s);
                }
                be.clearContent();
            }
            super.onRemove(state, level, pos, newState, movedByPiston);
        }
    }

    /** Assembler: drops the run it was crafting (inputs or results). */
    public static class Assembler extends MeBlocks.Plain {
        public Assembler(Properties properties) {
            super(properties, Kind.ME_ASSEMBLER, AssemblerBlockEntity::new);
        }

        @Override
        protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean movedByPiston) {
            if (!level.isClientSide && !state.is(newState.getBlock()) && level.getBlockEntity(pos) instanceof AssemblerBlockEntity be) {
                for (ItemStack s : be.drops()) {
                    drop(level, pos, s);
                }
                be.clear();
            }
            super.onRemove(state, level, pos, newState, movedByPiston);
        }
    }

    /** Crafting CPU of one tier: bytes for a job and co-processor threads. */
    public static class Cpu extends MeBlocks.Plain {
        public final long bytes;
        public final int threads;

        public Cpu(Properties properties, long bytes, int threads) {
            super(properties, Kind.ME_CRAFTING_CPU, (BiFunction<BlockPos, BlockState, ? extends NetDeviceBlockEntity>) CraftingCpuBlockEntity::new);
            this.bytes = bytes;
            this.threads = threads;
        }

        @Override
        protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean movedByPiston) {
            if (!level.isClientSide && !state.is(newState.getBlock()) && level.getBlockEntity(pos) instanceof CraftingCpuBlockEntity be) {
                be.broken();
            }
            super.onRemove(state, level, pos, newState, movedByPiston);
        }
    }
}
