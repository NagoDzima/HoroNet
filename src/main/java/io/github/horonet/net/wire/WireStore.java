package io.github.horonet.net.wire;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.annotation.Nullable;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

/** The wires one block entity ends (a wire between two ports of the same entity is stored once). */
public final class WireStore {
    private static final int LIMIT = 64;
    private final Map<UUID, Wire> wires = new LinkedHashMap<>();

    public Collection<Wire> all() {
        return List.copyOf(wires.values());
    }

    public boolean isEmpty() {
        return wires.isEmpty();
    }

    @Nullable
    public Wire get(UUID id) {
        return wires.get(id);
    }

    public void put(Wire w) {
        if (wires.size() < LIMIT || wires.containsKey(w.id)) {
            wires.put(w.id, w);
        }
    }

    @Nullable
    public Wire remove(UUID id) {
        return wires.remove(id);
    }

    public void clear() {
        wires.clear();
    }

    /** The wire that ends on this port, if any. */
    @Nullable
    public Wire at(WireEnd end) {
        for (Wire w : wires.values()) {
            if (w.hasEnd(end)) {
                return w;
            }
        }
        return null;
    }

    public void save(CompoundTag tag) {
        if (!wires.isEmpty()) {
            tag.put("wires", Wire.saveAll(wires.values()));
        }
    }

    public void load(CompoundTag tag) {
        wires.clear();
        ListTag list = tag.getList("wires", Tag.TAG_COMPOUND);
        List<Wire> read = new ArrayList<>();
        for (int i = 0; i < list.size() && i < LIMIT; i++) {
            Wire w = Wire.load(list.getCompound(i));
            if (w != null) {
                read.add(w);
            }
        }
        read.forEach(this::put);
    }
}
