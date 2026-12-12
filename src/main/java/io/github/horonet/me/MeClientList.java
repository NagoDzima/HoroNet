package io.github.horonet.me;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The client's copy of a terminal's storage list (filled from {@link MePayloads.ListSync}). Plain data so it can
 * live in the menu; sorting / searching is done by the screen. Read-only for everything but the packet handler.
 */
public final class MeClientList {
    /** One entry as the client knows it. */
    public record Item(MeKey key, long count, boolean craftable) {
    }

    private final Map<MeKey, Item> items = new LinkedHashMap<>();
    private int version;

    public void apply(MePayloads.ListSync p) {
        if (p.reset()) {
            items.clear();
        }
        for (MePayloads.Entry e : p.entries()) {
            MeKey k = MeKey.of(e.key());
            if (k == null) {
                continue;
            }
            if (e.count() <= 0 && !e.craftable()) {
                items.remove(k);
            } else {
                items.put(k, new Item(k, Math.max(0, e.count()), e.craftable()));
            }
        }
        version++;
    }

    /** Optimistic count change for the player's own click; the next server packet overrides it. */
    public void predict(MeKey key, long delta) {
        Item i = items.get(key);
        long count = Math.max(0, (i == null ? 0 : i.count()) + delta);
        boolean craftable = i != null && i.craftable();
        if (count == 0 && !craftable) {
            items.remove(key);
        } else {
            items.put(key, new Item(key, count, craftable));
        }
        version++;
    }

    public Collection<Item> items() {
        return items.values();
    }

    public long count(MeKey key) {
        Item i = items.get(key);
        return i == null ? 0 : i.count();
    }

    /** Bumped on every change (the screen re-sorts when it moved). */
    public int version() {
        return version;
    }
}
