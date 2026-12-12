package io.github.horonet.net;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import javax.annotation.Nullable;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

/**
 * Settings of gear that is currently an item (broken or taken out of a cabinet), overworld data "horonet_devices".
 * Item components are synced to clients, so the full device data (with its passwords and Wi-Fi keys) stays here and
 * the item carries only the record id and a public summary. Placing or installing takes the record out: a second copy
 * of the item finds nothing and becomes a fresh device. Server thread only.
 */
public final class DeviceStore extends SavedData {
    private static final String NAME = "horonet_devices";

    private final Map<UUID, CompoundTag> records = new HashMap<>();

    public static DeviceStore get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(DeviceStore::new, DeviceStore::load, null), NAME);
    }

    public void put(UUID id, Kind kind, CompoundTag data) {
        CompoundTag record = new CompoundTag();
        record.putUUID("id", id);
        record.putString("kind", kind.id());
        record.put("hn", data);
        records.put(id, record);
        setDirty();
    }

    /** Removes and returns the data of this record; null if there is none for a device of this kind. */
    @Nullable
    public CompoundTag take(UUID id, Kind kind) {
        CompoundTag record = records.get(id);
        if (record == null || !record.getString("kind").equals(kind.id())) {
            return null;
        }
        records.remove(id);
        setDirty();
        return record.getCompound("hn");
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        ListTag list = new ListTag();
        records.values().forEach(r -> list.add(r.copy()));
        tag.put("devices", list);
        return tag;
    }

    private static DeviceStore load(CompoundTag tag, HolderLookup.Provider registries) {
        DeviceStore store = new DeviceStore();
        ListTag list = tag.getList("devices", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag record = list.getCompound(i);
            if (record.hasUUID("id")) {
                store.records.put(record.getUUID("id"), record);
            }
        }
        return store;
    }
}
