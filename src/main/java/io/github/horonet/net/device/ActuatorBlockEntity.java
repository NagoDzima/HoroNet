package io.github.horonet.net.device;

import io.github.horonet.net.Kind;
import io.github.horonet.net.NetDeviceBlockEntity;
import io.github.horonet.terminal.HoroRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Network relay and block activator. Foundation stub: the relay outputs {@code actuator.level}; package S adds
 * CONTROL commands (on / off / toggle / pulse / set / use) and pulses in {@link #serverTick()}.
 */
public class ActuatorBlockEntity extends NetDeviceBlockEntity {
    public ActuatorBlockEntity(BlockPos pos, BlockState state) {
        super(HoroRegistry.ACTUATOR_BE.get(), pos, state);
    }

    @Override
    public int power() {
        return kind == Kind.RELAY && actuator != null ? Math.max(redstone, actuator.level) : redstone;
    }

    @Override
    protected void writeSync(CompoundTag tag, ServerPlayer viewer) {
        CompoundTag a = new CompoundTag();
        a.putInt("output", power());
        tag.put("actuator", a);
    }
}
