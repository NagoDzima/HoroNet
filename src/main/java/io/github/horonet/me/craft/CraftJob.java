package io.github.horonet.me.craft;

import io.github.horonet.me.MeDeviceBlockEntity;
import io.github.horonet.me.MeGrid;
import io.github.horonet.me.MeKey;
import io.github.horonet.net.Kind;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.IItemHandler;

/**
 * A running crafting job on a {@link CraftingCpuBlockEntity}. All items of the job physically live here ({@link
 * #held}): the inputs taken from storage at the start, intermediate results, finished outputs. Items leave only into
 * an assembler / machine (as one dispatched run) or back to storage (finish / cancel), so a job can neither create
 * nor lose items:
 * <ul>
 *   <li>CRAFTING runs go to an idle assembler next to a pattern provider holding the pattern; the assembler hands the
 *   result (or, if the recipe no longer works, the inputs) back with {@link #deliver}. A run whose assembler
 *   disappeared is counted as lost and re-queued (its inputs were dropped by the broken block).</li>
 *   <li>PROCESSING runs are pushed into the inventory the provider faces; their outputs come back two ways: the job
 *   pulls the expected items out of that inventory (any side it exposes: the faced side, unsided, bottom) and it
 *   claims new arrivals of expected items in storage (an import bus on the machine's output).</li>
 * </ul>
 * Saved with the CPU (NBT), so it survives chunk unloads and restarts; it only runs while the CPU is loaded and
 * online.
 */
public final class CraftJob {
    public static final String WHY = "horonet.me.craft.why.";
    public static final int MAX_FLIGHTS = 256;
    private static final int MAX_SLOTS = 256;

    /** One pattern of the plan: runs left to dispatch, runs out in assemblers. */
    static final class Step {
        final PatternData data;
        List<MeKey> preferred;
        long remaining;
        long active;
        @Nullable Pattern pattern;

        Step(PatternData data, List<MeKey> preferred, long remaining) {
            this.data = data;
            this.preferred = preferred;
            this.remaining = remaining;
        }
    }

    /** A crafting run sitting in an assembler. */
    record Flight(BlockPos assembler, int step) {
    }

    public final int id;
    public final MeKey target;
    public final long amount;
    @Nullable public final UUID player;
    public final String who;
    public final long bytes;
    final Map<MeKey, Long> held = new LinkedHashMap<>();
    final List<Step> steps = new ArrayList<>();
    final Map<MeKey, Long> awaiting = new LinkedHashMap<>();
    final Set<BlockPos> pullFrom = new LinkedHashSet<>();
    final List<Flight> flights = new ArrayList<>();
    private final Map<MeKey, Long> baseline = new HashMap<>();
    long totalRuns;
    long doneRuns;
    String reason = "";
    String detail = "";
    boolean cancelled;
    boolean finished;

    CraftJob(int id, MeKey target, long amount, @Nullable UUID player, String who, long bytes) {
        this.id = id;
        this.target = target;
        this.amount = amount;
        this.player = player;
        this.who = who;
        this.bytes = bytes;
    }

    /** A job for a plan (nothing taken from storage yet: see {@link CraftService#start}). */
    static CraftJob of(int id, CraftPlanner.Plan plan, @Nullable UUID player, String who) {
        CraftJob j = new CraftJob(id, plan.target, plan.amount, player, who, plan.bytes);
        for (Map.Entry<Pattern, Long> e : plan.steps.entrySet()) {
            Step s = new Step(e.getKey().data, plan.preferred.getOrDefault(e.getKey(), List.of()), e.getValue());
            s.pattern = e.getKey();
            j.steps.add(s);
            j.totalRuns += e.getValue();
        }
        return j;
    }

    // ------------------------------------------------------------------ view

    public String reason() {
        return reason;
    }

    public String detail() {
        return detail;
    }

    public long held(MeKey k) {
        return held.getOrDefault(k, 0L);
    }

    /** 0..100 */
    public int percent() {
        return totalRuns <= 0 ? 0 : (int) Math.min(100, doneRuns * 100 / totalRuns);
    }

    /** Per item: held now, still to be made (remaining runs), being made (in assemblers / awaited from machines). */
    public Map<MeKey, long[]> progress() {
        Map<MeKey, long[]> out = new LinkedHashMap<>();
        for (Step s : steps) {
            for (Map.Entry<MeKey, Long> o : s.data.outputTotals().entrySet()) {
                long[] r = out.computeIfAbsent(o.getKey(), k -> new long[3]);
                r[1] += o.getValue() * s.remaining;
                r[2] += o.getValue() * s.active;
            }
        }
        for (Map.Entry<MeKey, Long> a : awaiting.entrySet()) {
            out.computeIfAbsent(a.getKey(), k -> new long[3])[2] += a.getValue();
        }
        for (Map.Entry<MeKey, Long> h : held.entrySet()) {
            out.computeIfAbsent(h.getKey(), k -> new long[3])[0] = h.getValue();
        }
        return out;
    }

    // ------------------------------------------------------------------ held items

    void add(MeKey k, long n) {
        if (k != null && n > 0) {
            held.merge(k, n, Long::sum);
        }
    }

    void add(ItemStack s) {
        add(MeKey.of(s), s.getCount());
    }

    private boolean has(MeKey k, long n) {
        return held.getOrDefault(k, 0L) >= n;
    }

    private void remove(MeKey k, long n) {
        long v = held.getOrDefault(k, 0L) - n;
        if (v <= 0) {
            held.remove(k);
        } else {
            held.put(k, v);
        }
    }

    /** Everything this job holds goes back to storage (or is dropped at the CPU when there is none). */
    void dump(@Nullable MeGrid grid, ServerLevel level, BlockPos at) {
        for (Map.Entry<MeKey, Long> e : held.entrySet()) {
            long n = e.getValue();
            MeKey k = e.getKey();
            while (n > 0) {
                int c = (int) Math.min(n, k.maxStackSize());
                ItemStack s = k.stack(c);
                if (grid != null) {
                    grid.spill(s);
                } else {
                    net.minecraft.world.Containers.dropItemStack(level, at.getX() + 0.5, at.getY() + 1.1, at.getZ() + 0.5, s);
                }
                n -= c;
            }
        }
        held.clear();
    }

    // ------------------------------------------------------------------ deliveries

    /** An assembler hands back a run. ok = crafted; otherwise the inputs came back and the run is re-queued. */
    void deliver(BlockPos assembler, int step, List<ItemStack> items, boolean ok) {
        for (ItemStack s : items) {
            add(s);
        }
        for (Iterator<Flight> it = flights.iterator(); it.hasNext(); ) {
            Flight f = it.next();
            if (f.assembler().equals(assembler) && f.step() == step) {
                it.remove();
                if (step >= 0 && step < steps.size()) {
                    Step s = steps.get(step);
                    s.active = Math.max(0, s.active - 1);
                    if (ok) {
                        doneRuns++;
                    } else {
                        s.remaining++;
                        reason = WHY + "failed";
                        detail = s.data.primaryOutput().getHoverName().getString();
                    }
                }
                break;
            }
        }
    }

    /** Is a run of this job in that assembler (used by the assembler to decide where results go)? */
    boolean expects(BlockPos assembler) {
        for (Flight f : flights) {
            if (f.assembler().equals(assembler)) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ work

    /** One operation (every few ticks). threads = how many runs may start. Returns true when finished. */
    boolean tick(CraftingCpuBlockEntity cpu, MeGrid grid, ServerLevel level, int threads) {
        checkFlights(level, cpu);
        collect(grid, level);
        boolean started = false;
        String why = "";
        String whyDetail = "";
        List<MeDeviceBlockEntity> providers = null;
        for (int si = 0; si < steps.size() && threads > 0; si++) {
            Step s = steps.get(si);
            if (s.remaining <= 0) {
                continue;
            }
            if (s.pattern == null) {
                s.pattern = CraftService.pattern(s.data, level);
                if (s.pattern == null) {
                    why = WHY + "bad_pattern";
                    continue;
                }
            }
            while (s.remaining > 0 && threads > 0) {
                List<ItemStack> run = takeInputs(s, true);
                if (run == null) {
                    if (why.isEmpty()) {
                        why = WHY + "inputs";
                        whyDetail = s.data.primaryOutput().getHoverName().getString();
                    }
                    break;
                }
                if (providers == null) {
                    providers = grid.members(Kind.ME_PATTERN_PROVIDER);
                }
                String r = dispatch(s, si, run, providers, grid, level);
                if (!r.isEmpty()) {
                    if (why.isEmpty() || why.equals(WHY + "inputs")) {
                        why = r;
                        whyDetail = s.data.primaryOutput().getHoverName().getString();
                    }
                    break;
                }
                started = true;
                threads--;
            }
        }
        boolean allDispatched = true;
        boolean inFlight = !flights.isEmpty();
        for (Step s : steps) {
            allDispatched &= s.remaining <= 0;
            inFlight |= s.active > 0;
        }
        if (allDispatched && !inFlight && has(target, amount)) {
            finish(cpu, grid, level);
            return true;
        }
        if (started) {
            reason = "";
            detail = "";
        } else if (allDispatched && !inFlight && awaiting.isEmpty()) {
            reason = WHY + "lost";
            detail = target.view().getHoverName().getString();
        } else if (!why.isEmpty() && !(why.equals(WHY + "inputs") && (inFlight || !awaiting.isEmpty()))) {
            reason = why;
            detail = whyDetail;
        } else if (!awaiting.isEmpty() || inFlight) {
            reason = WHY + "waiting";
            detail = "";
        }
        return false;
    }

    /**
     * The 9 (crafting) or n (processing) stacks of one run taken from held, slot by slot (the plan's choice first,
     * then any accepted substitute). take = false only checks. Null when held does not cover a run.
     */
    @Nullable
    private List<ItemStack> takeInputs(Step s, boolean take) {
        Pattern p = s.pattern;
        Map<MeKey, Long> use = new HashMap<>();
        List<ItemStack> out = new ArrayList<>();
        int pref = 0;
        if (p.crafting()) {
            for (int i = 0; i < 9; i++) {
                out.add(ItemStack.EMPTY);
            }
        }
        for (Pattern.Slot slot : p.slots) {
            MeKey pick = null;
            MeKey wanted = pref < s.preferred.size() ? s.preferred.get(pref) : null;
            pref++;
            if (wanted != null && slot.alts().contains(wanted)
                    && held.getOrDefault(wanted, 0L) - use.getOrDefault(wanted, 0L) >= slot.count()) {
                pick = wanted;
            } else {
                for (MeKey a : slot.alts()) {
                    if (held.getOrDefault(a, 0L) - use.getOrDefault(a, 0L) >= slot.count()) {
                        pick = a;
                        break;
                    }
                }
            }
            if (pick == null) {
                return null;
            }
            use.merge(pick, (long) slot.count(), Long::sum);
            if (p.crafting()) {
                out.set(slot.pos(), pick.stack(1));
            } else {
                out.add(pick.stack(slot.count()));
            }
        }
        if (take) {
            for (Map.Entry<MeKey, Long> e : use.entrySet()) {
                remove(e.getKey(), e.getValue());
            }
        }
        return out;
    }

    /** Hands a run to a provider's assembler / machine; "" = done, else the reason (inputs went back to held). */
    private String dispatch(Step s, int si, List<ItemStack> run, List<MeDeviceBlockEntity> providers, MeGrid grid,
                            ServerLevel level) {
        String why = WHY + "no_provider";
        for (MeDeviceBlockEntity d : providers) {
            if (!(d instanceof PatternProviderBlockEntity pp) || pp.isRemoved() || !pp.has(s.data)) {
                continue;
            }
            if (s.pattern.crafting()) {
                AssemblerBlockEntity a = pp.idleAssembler(grid);
                if (a == null) {
                    why = WHY + "no_assembler";
                    continue;
                }
                a.accept(cpuPos, id, si, s.data, run);
                s.remaining--;
                s.active++;
                flights.add(new Flight(a.getBlockPos(), si));
                return "";
            }
            String r = pp.push(run);
            if (!r.isEmpty()) {
                why = r;
                continue;
            }
            for (ItemStack back : run) {
                add(back); // refused by the machine after all: stays with the job
            }
            s.remaining--;
            doneRuns++;
            for (Map.Entry<MeKey, Long> o : s.pattern.outputs.entrySet()) {
                awaiting.merge(o.getKey(), o.getValue(), Long::sum);
                baseline.putIfAbsent(o.getKey(), grid.importedCount(o.getKey()));
            }
            pullFrom.add(pp.getBlockPos());
            return "";
        }
        // nobody took it: put the inputs back
        for (ItemStack in : run) {
            add(in);
        }
        return why;
    }

    private BlockPos cpuPos = BlockPos.ZERO;

    void bind(BlockPos cpu) {
        cpuPos = cpu;
    }

    /** Runs whose assembler vanished (broken: it dropped what it had) are lost; the step needs them again. */
    private void checkFlights(ServerLevel level, CraftingCpuBlockEntity cpu) {
        for (Iterator<Flight> it = flights.iterator(); it.hasNext(); ) {
            Flight f = it.next();
            if (!level.isLoaded(f.assembler())) {
                continue;
            }
            if (level.getBlockEntity(f.assembler()) instanceof AssemblerBlockEntity a && !a.isRemoved()
                    && a.holds(cpu.getBlockPos(), id)) {
                continue;
            }
            it.remove();
            if (f.step() >= 0 && f.step() < steps.size()) {
                Step s = steps.get(f.step());
                s.active = Math.max(0, s.active - 1);
                s.remaining++;
            }
            reason = WHY + "assembler_gone";
            detail = f.assembler().toShortString();
        }
    }

    /** Processing results: pulled from the machines we fed, and new arrivals of awaited items in storage. */
    private void collect(MeGrid grid, ServerLevel level) {
        if (awaiting.isEmpty()) {
            pullFrom.clear();
            baseline.clear();
            return;
        }
        for (BlockPos pos : List.copyOf(pullFrom)) {
            if (!level.isLoaded(pos) || !(level.getBlockEntity(pos) instanceof PatternProviderBlockEntity pp)
                    || pp.isRemoved()) {
                continue;
            }
            for (IItemHandler h : outputHandlers(level, pp)) {
                pull(h);
                if (awaiting.isEmpty()) {
                    break;
                }
            }
        }
        // only items stored by import buses count as arrivals (a player inserting the same item is not claimed),
        // and each imported item is claimed by one job at most
        for (MeKey k : List.copyOf(awaiting.keySet())) {
            long now = grid.importedCount(k);
            long base = baseline.getOrDefault(k, now);
            if (now > base) {
                long want = grid.claimImports(k, base, awaiting.getOrDefault(k, 0L));
                long got = want <= 0 ? 0 : grid.extract(k, want, false);
                if (got > 0) {
                    add(k, got);
                    arrived(k, got);
                }
            }
            if (awaiting.containsKey(k)) {
                baseline.put(k, grid.importedCount(k));
            }
        }
        if (awaiting.isEmpty()) {
            pullFrom.clear();
            baseline.clear();
        }
    }

    private void arrived(MeKey k, long n) {
        long v = awaiting.getOrDefault(k, 0L) - n;
        if (v <= 0) {
            awaiting.remove(k);
            baseline.remove(k);
        } else {
            awaiting.put(k, v);
        }
    }

    private static List<IItemHandler> outputHandlers(ServerLevel level, PatternProviderBlockEntity pp) {
        BlockPos t = pp.targetPos();
        List<IItemHandler> out = new ArrayList<>();
        if (!level.isLoaded(t)) {
            return out;
        }
        Direction[] sides = {pp.facing().getOpposite(), null, Direction.DOWN};
        for (Direction d : sides) {
            IItemHandler h = level.getCapability(Capabilities.ItemHandler.BLOCK, t, d);
            if (h != null && !out.contains(h)) {
                out.add(h);
            }
        }
        return out;
    }

    private void pull(IItemHandler h) {
        int slots = Math.min(h.getSlots(), MAX_SLOTS);
        for (int i = 0; i < slots && !awaiting.isEmpty(); i++) {
            ItemStack in = h.getStackInSlot(i);
            MeKey k = MeKey.of(in);
            if (k == null || !awaiting.containsKey(k)) {
                continue;
            }
            int want = (int) Math.min(awaiting.get(k), in.getCount());
            ItemStack got = h.extractItem(i, want, false);
            if (got.isEmpty()) {
                continue;
            }
            add(got); // whatever came out is ours now (even if a handler returned something else)
            MeKey gk = MeKey.of(got);
            if (gk != null && awaiting.containsKey(gk)) {
                arrived(gk, got.getCount());
            }
        }
    }

    private void finish(CraftingCpuBlockEntity cpu, MeGrid grid, ServerLevel level) {
        finished = true;
        dump(grid, level, cpu.getBlockPos());
        cpu.logEvent("%ME-5-CRAFT: job " + id + " done: " + amount + " x " + target.itemId());
        if (player != null && level.getServer().getPlayerList().getPlayer(player) instanceof ServerPlayer sp) {
            sp.displayClientMessage(Component.translatable("horonet.me.craft.done", amount, target.view().getHoverName()), false);
        }
    }

    // ------------------------------------------------------------------ saving

    CompoundTag save(HolderLookup.Provider reg) {
        CompoundTag t = new CompoundTag();
        t.putInt("id", id);
        t.put("target", target.save(reg));
        t.putLong("amount", amount);
        if (player != null) {
            t.putUUID("player", player);
        }
        t.putString("who", who);
        t.putLong("bytes", bytes);
        t.putLong("total", totalRuns);
        t.putLong("done", doneRuns);
        t.putBoolean("cancelled", cancelled);
        t.put("held", saveCounts(held, reg));
        t.put("awaiting", saveCounts(awaiting, reg));
        ListTag st = new ListTag();
        for (Step s : steps) {
            CompoundTag c = new CompoundTag();
            c.put("pattern", PatternData.CODEC.encodeStart(reg.createSerializationContext(NbtOps.INSTANCE), s.data)
                    .result().orElse(new CompoundTag()));
            ListTag pref = new ListTag();
            for (MeKey k : s.preferred) {
                pref.add(k.save(reg));
            }
            c.put("pref", pref);
            c.putLong("remaining", s.remaining);
            c.putLong("active", s.active);
            st.add(c);
        }
        t.put("steps", st);
        ListTag pf = new ListTag();
        for (BlockPos p : pullFrom) {
            pf.add(net.minecraft.nbt.LongTag.valueOf(p.asLong()));
        }
        t.put("pull", pf);
        ListTag fl = new ListTag();
        for (Flight f : flights) {
            CompoundTag c = new CompoundTag();
            c.putLong("pos", f.assembler().asLong());
            c.putInt("step", f.step());
            fl.add(c);
        }
        t.put("flights", fl);
        return t;
    }

    private static ListTag saveCounts(Map<MeKey, Long> m, HolderLookup.Provider reg) {
        ListTag l = new ListTag();
        for (Map.Entry<MeKey, Long> e : m.entrySet()) {
            CompoundTag c = new CompoundTag();
            c.put("k", e.getKey().save(reg));
            c.putLong("n", e.getValue());
            l.add(c);
        }
        return l;
    }

    private static void loadCounts(ListTag l, Map<MeKey, Long> into, HolderLookup.Provider reg) {
        for (int i = 0; i < l.size(); i++) {
            CompoundTag c = l.getCompound(i);
            MeKey k = MeKey.load(reg, c.get("k"));
            long n = c.getLong("n");
            if (k != null && n > 0) {
                into.merge(k, n, Long::sum);
            }
        }
    }

    /**
     * Loads a saved job. Items of entries that cannot be read any more (a removed mod) are dropped from the job;
     * everything else stays exactly as saved.
     */
    @Nullable
    static CraftJob load(CompoundTag t, HolderLookup.Provider reg) {
        MeKey target = MeKey.load(reg, t.get("target"));
        if (target == null) {
            return null;
        }
        CraftJob j = new CraftJob(t.getInt("id"), target, t.getLong("amount"), t.hasUUID("player") ? t.getUUID("player") : null,
                t.getString("who"), t.getLong("bytes"));
        j.totalRuns = t.getLong("total");
        j.doneRuns = t.getLong("done");
        j.cancelled = t.getBoolean("cancelled");
        loadCounts(t.getList("held", Tag.TAG_COMPOUND), j.held, reg);
        loadCounts(t.getList("awaiting", Tag.TAG_COMPOUND), j.awaiting, reg);
        ListTag st = t.getList("steps", Tag.TAG_COMPOUND);
        for (int i = 0; i < st.size(); i++) {
            CompoundTag c = st.getCompound(i);
            PatternData d = PatternData.CODEC.parse(reg.createSerializationContext(NbtOps.INSTANCE), c.get("pattern"))
                    .result().orElse(null);
            List<MeKey> pref = new ArrayList<>();
            ListTag pl = c.getList("pref", Tag.TAG_COMPOUND);
            for (int k = 0; k < pl.size(); k++) {
                MeKey key = MeKey.load(reg, pl.getCompound(k));
                if (key != null) {
                    pref.add(key);
                }
            }
            Step s = new Step(d == null ? new PatternData(true, false, List.of(), List.of()) : d, pref, c.getLong("remaining"));
            s.active = c.getLong("active");
            if (d == null) {
                s.remaining = 0; // unreadable pattern: nothing can be dispatched for it any more
            }
            j.steps.add(s);
        }
        ListTag pf = t.getList("pull", Tag.TAG_LONG);
        for (int i = 0; i < pf.size(); i++) {
            j.pullFrom.add(BlockPos.of(((net.minecraft.nbt.LongTag) pf.get(i)).getAsLong()));
        }
        ListTag fl = t.getList("flights", Tag.TAG_COMPOUND);
        for (int i = 0; i < fl.size() && j.flights.size() < MAX_FLIGHTS; i++) {
            CompoundTag c = fl.getCompound(i);
            j.flights.add(new Flight(BlockPos.of(c.getLong("pos")), c.getInt("step")));
        }
        return j;
    }
}
