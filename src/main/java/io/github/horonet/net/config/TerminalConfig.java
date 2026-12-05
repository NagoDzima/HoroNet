package io.github.horonet.net.config;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;

/** Network Terminal: storages added by IP or DNS name ("mapped storages"), beyond the auto-discovered local ones. */
public final class TerminalConfig {
    public static final int MAX_MAPPED = 16;
    public static final int MAX_LEN = 64;

    public final List<String> mapped = new ArrayList<>();

    public boolean add(String target) {
        String t = Text.clean(target.trim(), MAX_LEN);
        if (t.isEmpty() || mapped.contains(t)) {
            return !t.isEmpty();
        }
        if (mapped.size() >= MAX_MAPPED) {
            return false;
        }
        mapped.add(t);
        return true;
    }

    public CompoundTag save() {
        CompoundTag t = new CompoundTag();
        ListTag list = new ListTag();
        for (String m : mapped) {
            list.add(StringTag.valueOf(m));
        }
        t.put("mapped", list);
        return t;
    }

    public static TerminalConfig load(CompoundTag t) {
        TerminalConfig c = new TerminalConfig();
        ListTag list = t.getList("mapped", Tag.TAG_STRING);
        for (int i = 0; i < list.size(); i++) {
            c.add(list.getString(i));
        }
        return c;
    }
}
