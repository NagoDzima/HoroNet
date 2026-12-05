package io.github.horonet.net.device;

import io.github.horonet.net.NetDeviceBlockEntity;
import io.github.horonet.terminal.HoroRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.state.BlockState;

/**
 * All nine sensors (the kind comes from the block). Foundation stub: holds the published value / active flag and
 * turns them into redstone / comparator output; package S adds the measuring in {@link #serverTick()}.
 */
public class SensorBlockEntity extends NetDeviceBlockEntity {
    /** Normalised value 0..15. */
    protected int value;
    /** Raw reading (count, light level, frequency...). */
    protected int raw;
    protected boolean active;

    public SensorBlockEntity(BlockPos pos, BlockState state) {
        super(HoroRegistry.SENSOR_BE.get(), pos, state);
    }

    public int value() {
        return value;
    }

    public int raw() {
        return raw;
    }

    public boolean active() {
        return active;
    }

    @Override
    public int power() {
        return active && sensor != null && sensor.redstoneOut ? 15 : 0;
    }

    @Override
    public int comparator() {
        return value;
    }

    @Override
    protected void writeSync(CompoundTag tag, ServerPlayer viewer) {
        CompoundTag s = new CompoundTag();
        s.putInt("value", value);
        s.putInt("raw", raw);
        s.putBoolean("active", active);
        tag.put("sensor", s);
    }
}
