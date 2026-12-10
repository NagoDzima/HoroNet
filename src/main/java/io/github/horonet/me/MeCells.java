package io.github.horonet.me;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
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
 * Contents of every storage cell, level-independent (overworld data "horonet_me_cells"), keyed by the cell id
 * stored on the cell item ({@code horonet:cell_id}). The item itself only carries the id and a small summary, so
 * cells never bloat packets or chunk NBT. Server thread only; every change marks the data dirty, so it is
 * written with the world (server restarts keep everything).
 */
public final class MeCells extends SavedData {
    public static final String NAME = "horonet_me_cells";
    /** Bytes per distinct item type stored in a cell. */
    public static final int BYTES_PER_TYPE = 8;
    /** Items per byte (rounded up per type). */
    public static final int ITEMS_PER_BYTE = 8;
    public static final int MAX_TYPES = 63;

    private final Map<UUID, Cell> cells = new HashMap<>();

    /** The stored items of one cell. Capacity comes from the cell item (tier), not from here. */
    public final class Cell {
        public final UUID id;
        private final LinkedHashMap<MeKey, Long> items = new LinkedHashMap<>();
        /** Entries whose item no longer exists (mod removed): kept verbatim so they come back with the mod. */
        private final List<Tag> unknown = new ArrayList<>();
        private long bytes;
        /** Bumped on every change (transient): grids diff a cell only when it moved. */
        private long version;

        Cell(UUID id) {
            this.id = id;
        }

        public long version() {
            return version;
        }

        public long usedBytes() {
            return bytes;
        }

        public int types() {
            return items.size();
        }

        public long count(MeKey key) {
            return items.getOrDefault(key, 0L);
        }

        public Map<MeKey, Long> view() {
            return Collections.unmodifiableMap(items);
        }

        public long totalItems() {
            long n = 0;
            for (long v : items.values()) {
                n += v;
            }
            return n;
        }

        /** How many more of this key fit in a cell of this capacity (bytes). */
        public long room(MeKey key, long capacity) {
            long free = capacity - bytes;
            Long have = items.get(key);
            if (have != null) {
                long usedNow = ceilDiv(have);
                long maxItems = (usedNow + free) * ITEMS_PER_BYTE;
                return Math.max(0, maxItems - have);
            }
            if (items.size() >= MAX_TYPES || free < BYTES_PER_TYPE + 1) {
                return 0;
            }
            return (free - BYTES_PER_TYPE) * ITEMS_PER_BYTE;
        }

        /** Inserts up to n; returns how many were (or would be) accepted. */
        public long insert(MeKey key, long n, long capacity, boolean simulate) {
            if (n <= 0) {
                return 0;
            }
            long ok = Math.min(n, room(key, capacity));
            if (ok <= 0 || simulate) {
                return Math.max(0, ok);
            }
            long have = items.getOrDefault(key, 0L);
            bytes -= have == 0 ? 0 : BYTES_PER_TYPE + ceilDiv(have);
            items.put(key, have + ok);
            bytes += BYTES_PER_TYPE + ceilDiv(have + ok);
            touch();
            return ok;
        }

        /** Extracts up to n; returns how many were (or would be) taken. */
        public long extract(MeKey key, long n, boolean simulate) {
            Long have = items.get(key);
            if (have == null || n <= 0) {
                return 0;
            }
            long ok = Math.min(n, have);
            if (simulate) {
                return ok;
            }
            bytes -= BYTES_PER_TYPE + ceilDiv(have);
            if (have - ok <= 0) {
                items.remove(key);
            } else {
                items.put(key, have - ok);
                bytes += BYTES_PER_TYPE + ceilDiv(have - ok);
            }
            touch();
            return ok;
        }

        private void touch() {
            version++;
            setDirty();
        }

        private void recount() {
            bytes = 0;
            for (long v : items.values()) {
                bytes += BYTES_PER_TYPE + ceilDiv(v);
            }
        }
    }

    static long ceilDiv(long items) {
        return (items + ITEMS_PER_BYTE - 1) / ITEMS_PER_BYTE;
    }

    // ------------------------------------------------------------------ access

    public static MeCells get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(MeCells::new, MeCells::load, null), NAME);
    }

    /** The cell with this id (created empty when new). */
    public Cell cell(UUID id) {
        return cells.computeIfAbsent(id, Cell::new);
    }

    @Nullable
    public Cell peek(UUID id) {
        return cells.get(id);
    }

    // ------------------------------------------------------------------ saving

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        ListTag list = new ListTag();
        for (Cell c : cells.values()) {
            if (c.items.isEmpty() && c.unknown.isEmpty()) {
                continue; // empty cells need no data
            }
            CompoundTag ct = new CompoundTag();
            ct.putUUID("id", c.id);
            ListTag entries = new ListTag();
            for (Map.Entry<MeKey, Long> e : c.items.entrySet()) {
                CompoundTag et = new CompoundTag();
                et.put("item", e.getKey().save(registries));
                et.putLong("n", e.getValue());
                entries.add(et);
            }
            for (Tag u : c.unknown) {
                entries.add(u.copy());
            }
            ct.put("items", entries);
            list.add(ct);
        }
        tag.put("cells", list);
        return tag;
    }

    private static MeCells load(CompoundTag tag, HolderLookup.Provider registries) {
        MeCells data = new MeCells();
        ListTag list = tag.getList("cells", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag ct = list.getCompound(i);
            if (!ct.hasUUID("id")) {
                continue;
            }
            Cell c = data.new Cell(ct.getUUID("id"));
            ListTag entries = ct.getList("items", Tag.TAG_COMPOUND);
            for (int j = 0; j < entries.size(); j++) {
                CompoundTag et = entries.getCompound(j);
                long n = et.getLong("n");
                if (n <= 0) {
                    continue;
                }
                MeKey key = MeKey.load(registries, et.get("item"));
                if (key == null) {
                    c.unknown.add(et.copy());
                } else {
                    c.items.merge(key, n, Long::sum);
                }
            }
            c.recount();
            data.cells.put(c.id, c);
        }
        return data;
    }
}
