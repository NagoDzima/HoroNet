package io.github.horonet.me;

import io.github.horonet.net.Kind;
import io.github.horonet.net.device.StorageInterfaceBlockEntity;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Containers;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.items.IItemHandler;

/**
 * The storage of one controller: cells in the drives of its grid plus the external storages (storage interfaces)
 * registered on the controller. Every insert / extract goes through {@link #insert} / {@link #extract}: simulate
 * first, then commit, sources re-validated on each call (a cell pulled out of a drive, an unloaded chunk or a
 * broken storage interface simply stops being a source) - nothing is ever created from cached numbers.
 *
 * <p>Aggregated counts ({@link #count}, {@link #entries}) are a cache for terminals and telemetry: kept up to
 * date incrementally (cells by their change counter, external inventories by a staggered rescan every
 * {@link #EXTERNAL_SCAN} ticks and right after our own operations on them). Server thread only.
 */
public final class MeGrid {
    public static final int EXTERNAL_SCAN = 20;
    public static final int MAX_EXTERNAL_SLOTS = 1024;

    /** Gets told about changed totals (terminal menus). */
    public interface Listener {
        void changed(MeKey key);

        /** The whole content may be different (sources rebuilt from scratch, controller gone). */
        default void reset() {
        }
    }

    private final MeControllerBlockEntity controller;
    private final List<MeDeviceBlockEntity> members = new ArrayList<>();
    private List<Source> sources = new ArrayList<>();
    private final Map<MeKey, Long> totals = new LinkedHashMap<>();
    private final Set<Listener> listeners = Collections.newSetFromMap(new java.util.IdentityHashMap<>());
    private boolean sourcesDirty = true;
    private long lastSources = Long.MIN_VALUE / 2;
    private long totalBytes;
    private long usedBytes;
    private int cellCount;

    MeGrid(MeControllerBlockEntity controller) {
        this.controller = controller;
    }

    // ------------------------------------------------------------------ public view

    public MeControllerBlockEntity controller() {
        return controller;
    }

    @Nullable
    public ServerLevel level() {
        return controller.getLevel() instanceof ServerLevel sl ? sl : null;
    }

    /** Members of the grid (not the controller), optionally of one kind. */
    public List<MeDeviceBlockEntity> members(@Nullable Kind kind) {
        List<MeDeviceBlockEntity> out = new ArrayList<>();
        for (MeDeviceBlockEntity m : members) {
            if (!m.isRemoved() && (kind == null || m.kind() == kind)) {
                out.add(m);
            }
        }
        return out;
    }

    public long count(MeKey key) {
        return totals.getOrDefault(key, 0L);
    }

    /** Sum over all keys of this item (any components). */
    public long countItem(@Nullable Item item) {
        long n = 0;
        for (Map.Entry<MeKey, Long> e : totals.entrySet()) {
            if (item == null || e.getKey().item() == item) {
                n += e.getValue();
            }
        }
        return n;
    }

    /** Snapshot of the aggregated contents (key -> count). */
    public Map<MeKey, Long> entries() {
        return new LinkedHashMap<>(totals);
    }

    public int types() {
        return totals.size();
    }

    public long totalBytes() {
        return totalBytes;
    }

    public long usedBytes() {
        return usedBytes;
    }

    public int cells() {
        return cellCount;
    }

    public int externalCount() {
        int n = 0;
        for (Source s : sources) {
            if (s instanceof ExternalSource) {
                n++;
            }
        }
        return n;
    }

    public void addListener(Listener l) {
        listeners.add(l);
    }

    public void removeListener(Listener l) {
        listeners.remove(l);
    }

    /** Items an import bus stored (key -> [total imported, claimed up to]); lets crafting jobs claim only those. */
    private final Map<MeKey, long[]> imports = new HashMap<>();

    /** An import bus stored n of key. */
    public void noteImported(@Nullable MeKey key, long n) {
        if (key == null || n <= 0) {
            return;
        }
        if (imports.size() > 4096 && !imports.containsKey(key)) {
            imports.clear(); // counters restart; jobs see no new arrivals for one pass
        }
        imports.computeIfAbsent(key, k -> new long[2])[0] += n;
    }

    /** Monotonic count of key stored by import buses (since the grid exists). */
    public long importedCount(MeKey key) {
        long[] v = imports.get(key);
        return v == null ? 0 : v[0];
    }

    /**
     * Claims up to max imported items of key that arrived after {@code since} (an {@link #importedCount} value) and
     * that no other claimer took yet; returns how many may be taken from storage.
     */
    public long claimImports(MeKey key, long since, long max) {
        long[] v = imports.get(key);
        if (v == null || max <= 0) {
            return 0;
        }
        long from = Math.max(since, v[1]);
        long n = Math.min(max, v[0] - from);
        if (n <= 0) {
            return 0;
        }
        v[1] = from + n;
        return n;
    }

    /** Sources must be rebuilt (a drive's cells changed, the controller's storage list changed). */
    public void markSourcesDirty() {
        sourcesDirty = true;
    }

    // ------------------------------------------------------------------ transactional API

    /**
     * Inserts a stack; returns the remainder (what did not fit). simulate = only ask. The given stack is not
     * modified. For external inventories the simulated amount is an upper bound: always use the commit's result.
     */
    public ItemStack insert(ItemStack stack, boolean simulate) {
        MeKey key = MeKey.of(stack);
        if (key == null) {
            return ItemStack.EMPTY;
        }
        long done = insert(key, stack.getCount(), simulate);
        int left = (int) (stack.getCount() - done);
        return left <= 0 ? ItemStack.EMPTY : stack.copyWithCount(left);
    }

    /** Inserts up to {@code amount}; returns how many were (or would be) stored. */
    public long insert(MeKey key, long amount, boolean simulate) {
        if (amount <= 0 || level() == null) {
            return 0;
        }
        long left = amount;
        List<Source> order = sorted(true);
        // within one priority: sources already holding the item first
        int i = 0;
        while (i < order.size() && left > 0) {
            int j = i;
            int prio = order.get(i).priority();
            while (j < order.size() && order.get(j).priority() == prio) {
                j++;
            }
            for (int pass = 0; pass < 2 && left > 0; pass++) {
                for (int k = i; k < j && left > 0; k++) {
                    Source s = order.get(k);
                    if (s.has(key) != (pass == 0) || !s.valid()) {
                        continue;
                    }
                    long can = s.insert(key, left, true);
                    if (can <= 0) {
                        continue;
                    }
                    long did = simulate ? can : s.insert(key, can, false);
                    if (!simulate && did > 0) {
                        s.refresh(this);
                    }
                    left -= Math.max(0, did);
                }
            }
            i = j;
        }
        return amount - left;
    }

    /** Extracts up to {@code amount}; returns how many were (or would be) taken. Lowest priority first. */
    public long extract(MeKey key, long amount, boolean simulate) {
        if (amount <= 0 || level() == null) {
            return 0;
        }
        long left = amount;
        for (Source s : sorted(false)) {
            if (left <= 0) {
                break;
            }
            if (!s.mayHave(key) || !s.valid()) {
                continue;
            }
            long can = s.extract(key, left, true);
            if (can <= 0) {
                continue;
            }
            long did = simulate ? can : s.extract(key, can, false);
            if (!simulate && did > 0) {
                s.refresh(this);
            }
            left -= Math.max(0, did);
        }
        return amount - left;
    }

    /** Extracts at most one stack's worth (capped to {@code max}) as an ItemStack (empty if none). */
    public ItemStack extractStack(MeKey key, int max, boolean simulate) {
        int want = Math.min(max, key.maxStackSize());
        long got = extract(key, want, simulate);
        return got <= 0 ? ItemStack.EMPTY : key.stack((int) got);
    }

    /**
     * Last resort for items that came out of somewhere and could not go back: into the grid, else dropped at the
     * controller (never deleted).
     */
    public void spill(ItemStack stack) {
        if (stack.isEmpty()) {
            return;
        }
        ItemStack rest = insert(stack, false);
        ServerLevel level = level();
        if (!rest.isEmpty() && level != null) {
            BlockPos p = controller.getBlockPos();
            Containers.dropItemStack(level, p.getX() + 0.5, p.getY() + 1.1, p.getZ() + 0.5, rest);
        }
    }

    // ------------------------------------------------------------------ ticking (called by the controller)

    void setMembers(@Nullable List<MeDeviceBlockEntity> now) {
        List<MeDeviceBlockEntity> list = now == null ? List.of() : now;
        if (!new HashSet<>(list).equals(new HashSet<>(members))) {
            members.clear();
            members.addAll(list);
            sourcesDirty = true;
        }
    }

    void tick(long now) {
        if (sourcesDirty || now - lastSources >= MeWorld.INTERVAL) {
            rebuildSources(now);
        }
        int stagger = Math.floorMod(controller.getBlockPos().hashCode(), EXTERNAL_SCAN);
        for (int i = 0; i < sources.size(); i++) {
            Source s = sources.get(i);
            if (s instanceof CellSource) {
                s.refresh(this); // a counter compare unless the cell changed
            } else if ((now + stagger + i) % EXTERNAL_SCAN == 0) {
                s.refresh(this);
            }
        }
    }

    /** The controller was removed / unloaded: forget everything (listeners see an empty grid). */
    void close() {
        for (Source s : sources) {
            s.forget(this);
        }
        sources = new ArrayList<>();
        members.clear();
        for (Listener l : new ArrayList<>(listeners)) {
            l.reset();
        }
        listeners.clear();
    }

    private void rebuildSources(long now) {
        sourcesDirty = false;
        lastSources = now;
        ServerLevel level = level();
        if (level == null) {
            return;
        }
        List<Source> fresh = new ArrayList<>();
        Set<UUID> cells = new HashSet<>();
        long total = 0;
        MeCells data = MeCells.get(level.getServer());
        for (MeDeviceBlockEntity m : members) {
            if (!(m instanceof MeDriveBlockEntity drive) || m.isRemoved()) {
                continue;
            }
            for (int slot = 0; slot < MeDriveBlockEntity.SLOTS; slot++) {
                UUID id = drive.cellId(slot);
                long cap = drive.cellCapacity(slot);
                if (id == null || cap <= 0 || !cells.add(id)) {
                    continue; // empty slot, or a creative copy of a cell already in this grid
                }
                fresh.add(new CellSource(drive.getBlockPos(), slot, id, cap, drive.priority(), data.cell(id)));
                total += cap;
            }
        }
        Set<BlockPos> inventories = new HashSet<>();
        for (MeControllerBlockEntity.External ext : controller.externals()) {
            StorageInterfaceBlockEntity si = ext.resolved();
            if (si != null && !si.isRemoved() && inventories.add(si.inventoryPos())) {
                fresh.add(new ExternalSource(si.getBlockPos(), ext.priority));
            }
        }
        // keep the snapshots of sources that stay, so totals only move by real differences
        Map<String, Source> old = new HashMap<>();
        for (Source s : sources) {
            old.put(s.id(), s);
        }
        List<Source> next = new ArrayList<>();
        for (Source s : fresh) {
            Source prev = old.remove(s.id());
            if (prev != null) {
                prev.update(s);
                next.add(prev);
            } else {
                next.add(s);
            }
        }
        for (Source gone : old.values()) {
            gone.forget(this);
        }
        sources = next;
        for (Source s : sources) {
            s.refresh(this);
        }
        totalBytes = total;
        cellCount = 0;
        usedBytes = 0;
        for (Source s : sources) {
            if (s instanceof CellSource c) {
                cellCount++;
                usedBytes += c.cell.usedBytes();
            }
        }
    }

    private List<Source> sorted(boolean insert) {
        List<Source> l = new ArrayList<>(sources);
        Comparator<Source> byPrio = Comparator.comparingInt(Source::priority);
        l.sort(insert ? byPrio.reversed() : byPrio);
        return l;
    }

    // ------------------------------------------------------------------ totals bookkeeping

    private void apply(Map<MeKey, Long> before, Map<MeKey, Long> after) {
        for (Map.Entry<MeKey, Long> e : before.entrySet()) {
            long now = after.getOrDefault(e.getKey(), 0L);
            if (now != e.getValue()) {
                add(e.getKey(), now - e.getValue());
            }
        }
        for (Map.Entry<MeKey, Long> e : after.entrySet()) {
            if (!before.containsKey(e.getKey())) {
                add(e.getKey(), e.getValue());
            }
        }
    }

    private void add(MeKey key, long delta) {
        if (delta == 0) {
            return;
        }
        long v = totals.getOrDefault(key, 0L) + delta;
        if (v <= 0) {
            totals.remove(key);
        } else {
            totals.put(key, v);
        }
        for (Listener l : listeners) {
            l.changed(key);
        }
    }

    private void recountBytes() {
        long used = 0;
        for (Source s : sources) {
            if (s instanceof CellSource c) {
                used += c.cell.usedBytes();
            }
        }
        usedBytes = used;
    }

    // ------------------------------------------------------------------ sources

    private abstract class Source {
        /** What this source contributed to the totals last time. */
        Map<MeKey, Long> last = new HashMap<>();
        int priority;

        abstract String id();

        int priority() {
            return priority;
        }

        abstract boolean valid();

        boolean has(MeKey key) {
            return last.containsKey(key);
        }

        /** Worth trying to extract this key here? */
        boolean mayHave(MeKey key) {
            return has(key);
        }

        abstract long insert(MeKey key, long n, boolean simulate);

        abstract long extract(MeKey key, long n, boolean simulate);

        /** Re-reads the contents and moves the totals by the difference. */
        abstract void refresh(MeGrid grid);

        void update(Source fresh) {
            priority = fresh.priority;
        }

        /** Leaves the grid: its contribution goes away. */
        void forget(MeGrid grid) {
            grid.apply(last, Map.of());
            last = new HashMap<>();
        }
    }

    private final class CellSource extends Source {
        final BlockPos drive;
        final int slot;
        final UUID cellId;
        long capacity;
        MeCells.Cell cell;
        long seen = -1;

        CellSource(BlockPos drive, int slot, UUID cellId, long capacity, int priority, MeCells.Cell cell) {
            this.drive = drive;
            this.slot = slot;
            this.cellId = cellId;
            this.capacity = capacity;
            this.priority = priority;
            this.cell = cell;
        }

        @Override
        String id() {
            return "c" + cellId + "@" + drive.asLong() + ":" + slot;
        }

        @Override
        void update(Source fresh) {
            super.update(fresh);
            capacity = ((CellSource) fresh).capacity;
        }

        @Override
        boolean valid() {
            ServerLevel level = level();
            if (level == null || !level.isLoaded(drive)) {
                return false;
            }
            return level.getBlockEntity(drive) instanceof MeDriveBlockEntity d && !d.isRemoved()
                    && cellId.equals(d.cellId(slot));
        }

        @Override
        boolean has(MeKey key) {
            return cell.count(key) > 0;
        }

        @Override
        long insert(MeKey key, long n, boolean simulate) {
            return cell.insert(key, n, capacity, simulate);
        }

        @Override
        long extract(MeKey key, long n, boolean simulate) {
            return cell.extract(key, n, simulate);
        }

        @Override
        void refresh(MeGrid grid) {
            if (cell.version() == seen) {
                return;
            }
            seen = cell.version();
            Map<MeKey, Long> now = new HashMap<>(cell.view());
            grid.apply(last, now);
            last = now;
            grid.recountBytes();
        }
    }

    private final class ExternalSource extends Source {
        final BlockPos iface;

        ExternalSource(BlockPos iface, int priority) {
            this.iface = iface;
            this.priority = priority;
        }

        @Override
        String id() {
            return "x" + iface.asLong();
        }

        @Nullable
        private IItemHandler handler() {
            ServerLevel level = level();
            if (level == null || !level.isLoaded(iface)
                    || !(level.getBlockEntity(iface) instanceof StorageInterfaceBlockEntity si) || si.isRemoved()) {
                return null;
            }
            return si.inventory();
        }

        @Override
        boolean valid() {
            return handler() != null;
        }

        /** The contents may have changed since the last scan: always look. */
        @Override
        boolean mayHave(MeKey key) {
            return true;
        }

        @Override
        long insert(MeKey key, long n, boolean simulate) {
            IItemHandler h = handler();
            if (h == null) {
                return 0;
            }
            long left = n;
            int slots = Math.min(h.getSlots(), MAX_EXTERNAL_SLOTS);
            // first slots with the same item, then empty ones
            for (int pass = 0; pass < 2 && left > 0; pass++) {
                for (int i = 0; i < slots && left > 0; i++) {
                    ItemStack in = h.getStackInSlot(i);
                    if (pass == 0 ? !key.matches(in) : !in.isEmpty()) {
                        continue;
                    }
                    int chunk = (int) Math.min(left, key.maxStackSize());
                    ItemStack rest = h.insertItem(i, key.stack(chunk), simulate);
                    left -= chunk - rest.getCount();
                }
            }
            return n - left;
        }

        @Override
        long extract(MeKey key, long n, boolean simulate) {
            IItemHandler h = handler();
            if (h == null) {
                return 0;
            }
            long left = n;
            int slots = Math.min(h.getSlots(), MAX_EXTERNAL_SLOTS);
            for (int i = 0; i < slots && left > 0; i++) {
                ItemStack in = h.getStackInSlot(i);
                if (!key.matches(in)) {
                    continue;
                }
                int want = (int) Math.min(left, Math.min(in.getCount(), key.maxStackSize()));
                ItemStack got = h.extractItem(i, want, simulate);
                if (got.isEmpty()) {
                    continue;
                }
                if (!key.matches(got)) {
                    // a handler that returned something else: never keep or lose it
                    if (!simulate) {
                        ItemStack back = h.insertItem(i, got, false);
                        spill(back);
                    }
                    continue;
                }
                left -= got.getCount();
            }
            return n - left;
        }

        @Override
        void refresh(MeGrid grid) {
            IItemHandler h = handler();
            Map<MeKey, Long> now = new HashMap<>();
            if (h != null) {
                int slots = Math.min(h.getSlots(), MAX_EXTERNAL_SLOTS);
                for (int i = 0; i < slots; i++) {
                    ItemStack s = h.getStackInSlot(i);
                    if (!s.isEmpty()) {
                        now.merge(MeKey.of(s), (long) s.getCount(), Long::sum);
                    }
                }
            }
            grid.apply(last, now);
            last = now;
        }
    }
}
