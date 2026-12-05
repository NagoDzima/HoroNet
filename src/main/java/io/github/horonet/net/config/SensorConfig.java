package io.github.horonet.net.config;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;

/** Settings shared by all sensors (each kind uses the fields that make sense for it). */
public final class SensorConfig {
    public static final int MAX_NAMES = 16;

    /** Detection radius (motion / player sensor), 2..12. */
    public int radius = 6;
    /** Motion sensor: count only players. */
    public boolean playersOnly;
    /** Give a redstone signal while active. */
    public boolean redstoneOut = true;
    /** Player detector: only these players (empty = everyone). */
    public final List<String> names = new ArrayList<>();
    /** Light sensor: measure daylight (sky) instead of block light. */
    public boolean skyMode;

    public SensorConfig validate() {
        radius = Text.clamp(radius, 2, 12);
        names.replaceAll(n -> Text.clean(n, 16));
        names.removeIf(String::isEmpty);
        while (names.size() > MAX_NAMES) {
            names.remove(names.size() - 1);
        }
        return this;
    }

    public CompoundTag save() {
        CompoundTag t = new CompoundTag();
        t.putInt("radius", radius);
        t.putBoolean("playersOnly", playersOnly);
        t.putBoolean("redstoneOut", redstoneOut);
        ListTag list = new ListTag();
        for (String n : names) {
            list.add(StringTag.valueOf(n));
        }
        t.put("names", list);
        t.putBoolean("sky", skyMode);
        return t;
    }

    public static SensorConfig load(CompoundTag t) {
        SensorConfig c = new SensorConfig();
        c.radius = t.contains("radius") ? t.getInt("radius") : 6;
        c.playersOnly = t.getBoolean("playersOnly");
        c.redstoneOut = !t.contains("redstoneOut") || t.getBoolean("redstoneOut");
        ListTag list = t.getList("names", Tag.TAG_STRING);
        for (int i = 0; i < list.size() && i < MAX_NAMES; i++) {
            c.names.add(list.getString(i));
        }
        c.skyMode = t.getBoolean("sky");
        return c.validate();
    }
}
