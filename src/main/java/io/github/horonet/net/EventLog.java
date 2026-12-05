package io.github.horonet.net;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

/**
 * A device's event log: the last {@link #MAX} lines (game time + English, syslog-like text). Saved with the device
 * and sent to clients as a list of {@code {t: long, m: string}}.
 */
public final class EventLog {
    public static final int MAX = 64;
    public static final int MAX_TEXT = 160;

    public record Entry(long time, String text) {
    }

    private final Deque<Entry> lines = new ArrayDeque<>();

    /** Adds a line; returns this for chaining. */
    public EventLog add(long time, String text) {
        String t = text.length() > MAX_TEXT ? text.substring(0, MAX_TEXT) : text;
        lines.addLast(new Entry(time, t));
        while (lines.size() > MAX) {
            lines.removeFirst();
        }
        return this;
    }

    /** Adds the line unless the newest line already says exactly this (avoids repeats). */
    public boolean addOnce(long time, String text) {
        Entry last = lines.peekLast();
        if (last != null && last.text().equals(text)) {
            return false;
        }
        add(time, text);
        return true;
    }

    public List<Entry> entries() {
        return new ArrayList<>(lines);
    }

    public void clear() {
        lines.clear();
    }

    public ListTag save() {
        ListTag list = new ListTag();
        for (Entry e : lines) {
            CompoundTag t = new CompoundTag();
            t.putLong("t", e.time());
            t.putString("m", e.text());
            list.add(t);
        }
        return list;
    }

    public void load(ListTag list) {
        lines.clear();
        for (int i = Math.max(0, list.size() - MAX); i < list.size(); i++) {
            CompoundTag t = list.getCompound(i);
            String m = t.getString("m");
            add(t.getLong("t"), m);
        }
    }

    public static EventLog fromTag(CompoundTag parent, String key) {
        EventLog log = new EventLog();
        log.load(parent.getList(key, Tag.TAG_COMPOUND));
        return log;
    }

    /** Game time as an in-game clock "HH:MM" (day 0 starts at 06:00 like vanilla). */
    public static String clock(long gameTime) {
        long dayTicks = (gameTime + 6000) % 24000;
        long h = dayTicks / 1000;
        long m = dayTicks % 1000 * 60 / 1000;
        return String.format("%02d:%02d", h, m);
    }
}
