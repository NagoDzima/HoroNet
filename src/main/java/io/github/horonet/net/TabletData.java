package io.github.horonet.net;

import io.github.horonet.net.config.HostConfig;
import io.github.horonet.net.config.Text;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

/**
 * Every player's Network Tablet: one virtual wireless host per player (not per item), saved with the world
 * (overworld data "horonet_tablets").
 */
public final class TabletData extends SavedData {
    private static final String NAME = "horonet_tablets";
    private static final int MAX = 4096;

    public static final class Entry {
        public long mac = Mac.generate();
        public String hostname = "";
        public HostConfig config = new HostConfig();
        public final EventLog log = new EventLog();

        Entry() {
            config.wireless = true;
            config.dhcp = true;
        }
    }

    private final Map<UUID, Entry> entries = new HashMap<>();

    public static TabletData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(TabletData::new, TabletData::load, null), NAME);
    }

    public Entry entry(UUID player) {
        Entry e = entries.get(player);
        if (e == null) {
            e = new Entry();
            if (entries.size() < MAX) {
                entries.put(player, e);
                setDirty();
            }
        }
        return e;
    }

    private static TabletData load(CompoundTag tag, HolderLookup.Provider registries) {
        TabletData d = new TabletData();
        CompoundTag all = tag.getCompound("tablets");
        for (String k : all.getAllKeys()) {
            if (d.entries.size() >= MAX) {
                break;
            }
            UUID id;
            try {
                id = UUID.fromString(k);
            } catch (IllegalArgumentException ex) {
                continue;
            }
            CompoundTag t = all.getCompound(k);
            Entry e = new Entry();
            if (t.getLong("mac") != 0) {
                e.mac = t.getLong("mac") & 0xFFFF_FFFF_FFFFL;
            }
            String h = t.getString("hostname");
            e.hostname = Text.HOSTNAME.matcher(h).matches() ? h : "";
            e.config = HostConfig.load(t.getCompound("cfg"));
            e.config.wireless = true;
            e.log.load(t.getList("log", Tag.TAG_COMPOUND));
            d.entries.put(id, e);
        }
        return d;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        CompoundTag all = new CompoundTag();
        for (Map.Entry<UUID, Entry> me : entries.entrySet()) {
            Entry e = me.getValue();
            CompoundTag t = new CompoundTag();
            t.putLong("mac", e.mac);
            t.putString("hostname", e.hostname);
            t.put("cfg", e.config.save(true));
            t.put("log", e.log.save());
            all.put(me.getKey().toString(), t);
        }
        tag.put("tablets", all);
        return tag;
    }
}
