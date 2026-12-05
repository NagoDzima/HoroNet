package io.github.horonet.net.config;

import net.minecraft.nbt.CompoundTag;

/** Relay / block activator settings and their persistent output state. */
public final class ActuatorConfig {
    /** Steady output level 0..15 (relay) set by on / off / set N. */
    public int level;
    /** Default pulse length in ticks (pulse without an argument), 1..200. */
    public int pulseTicks = 10;

    public ActuatorConfig validate() {
        level = Text.clamp(level, 0, 15);
        pulseTicks = Text.clamp(pulseTicks, 1, 200);
        return this;
    }

    public CompoundTag save() {
        CompoundTag t = new CompoundTag();
        t.putInt("level", level);
        t.putInt("pulse", pulseTicks);
        return t;
    }

    public static ActuatorConfig load(CompoundTag t) {
        ActuatorConfig c = new ActuatorConfig();
        c.level = t.getInt("level");
        c.pulseTicks = t.contains("pulse") ? t.getInt("pulse") : 10;
        return c.validate();
    }
}
