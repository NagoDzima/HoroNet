package io.github.horonet.client;

import io.github.horonet.net.wire.Wire;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Every free wire the client knows, deduplicated by uuid. Each end block entity pushes the wires it stores (from its
 * update tag) here and removes them when it is unloaded, so a wire stays visible while at least one of its two ends is
 * loaded. Plain data, no rendering classes: block entities call it on the client only, and the renderer reads it
 * ({@link WireClient}). Not thread safe: render thread / client thread only.
 */
public final class WireCache {
    /** A wire with the holders (block positions) that currently report it, and its mesh once drawn. */
    static final class Entry {
        Wire wire;
        final Set<Long> holders = new HashSet<>();
        WireMesh mesh;

        Entry(Wire wire) {
            this.wire = wire;
        }
    }

    private static final Map<UUID, Entry> WIRES = new HashMap<>();
    private static final Map<Long, Set<UUID>> HELD = new HashMap<>();

    private WireCache() {}

    /** A holder at {@code pos} now reports exactly these wires. */
    public static void update(net.minecraft.core.BlockPos pos, Collection<Wire> wires) {
        long key = pos.asLong();
        Set<UUID> keep = new HashSet<>();
        for (Wire w : wires) {
            keep.add(w.id);
            Entry e = WIRES.computeIfAbsent(w.id, i -> new Entry(w));
            if (!e.wire.sameAs(w) || e.wire.color != w.color) {
                e.wire = w;
                e.mesh = null;
            }
            e.holders.add(key);
        }
        Set<UUID> old = HELD.put(key, keep);
        if (old != null) {
            for (UUID id : old) {
                if (!keep.contains(id)) {
                    release(id, key);
                }
            }
        }
        if (keep.isEmpty()) {
            HELD.remove(key);
        }
    }

    /** The holder at {@code pos} is gone (unloaded or removed). */
    public static void drop(net.minecraft.core.BlockPos pos) {
        long key = pos.asLong();
        Set<UUID> old = HELD.remove(key);
        if (old != null) {
            for (UUID id : old) {
                release(id, key);
            }
        }
    }

    private static void release(UUID id, long key) {
        Entry e = WIRES.get(id);
        if (e != null) {
            e.holders.remove(key);
            if (e.holders.isEmpty()) {
                WIRES.remove(id);
            }
        }
    }

    public static void clear() {
        WIRES.clear();
        HELD.clear();
    }

    static List<Entry> entries() {
        return new ArrayList<>(WIRES.values());
    }

    public static int size() {
        return WIRES.size();
    }

    public static boolean has(UUID id) {
        return WIRES.containsKey(id);
    }
}
