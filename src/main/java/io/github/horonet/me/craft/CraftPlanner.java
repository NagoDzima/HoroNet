package io.github.horonet.me.craft;

import io.github.horonet.me.MeKey;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Plans a crafting job: what comes from stock, what has to be crafted (which pattern how many times), what is
 * missing. Depth-first over the pattern graph with an explicit stack, so the work can be spread over several ticks
 * ({@link #step(int)}) and is capped as a whole ({@code maxWork} expansions; past that the plan fails "too complex").
 * Stock is used first; outputs a step makes beyond what was asked for (and byproducts) become virtual stock that
 * later steps may use. A pattern whose output is already being expanded higher up is a cycle and is not used.
 *
 * <p>Pure data: works on a snapshot of the grid's counts and the pattern index; nothing is touched in the world.
 */
public final class CraftPlanner {
    public static final String ERR_COMPLEX = "horonet.me.craft.err.complex";
    public static final String ERR_CYCLE = "horonet.me.craft.err.cycle";
    public static final String ERR_NOT_CRAFTABLE = "horonet.me.craft.err.not_craftable";
    public static final int MAX_DEPTH = 48;
    /** Caps runs of one step so that counts (runs x slot count x outputs) can never overflow a long. */
    private static final long MAX_RUNS = 1L << 40;
    private static final long MAX_SLOT_COUNT = 9L * 99;

    /** A finished plan. Steps are in dependency order (inputs before the things made from them). */
    public static final class Plan {
        public final MeKey target;
        public final long amount;
        public final Map<MeKey, Long> use = new LinkedHashMap<>();
        public final Map<MeKey, Long> craft = new LinkedHashMap<>();
        public final Map<MeKey, Long> missing = new LinkedHashMap<>();
        public final Map<Pattern, Long> steps = new LinkedHashMap<>();
        /** Per pattern: the substitutes chosen for each slot the first time (dispatch prefers them). */
        public final Map<Pattern, List<MeKey>> preferred = new HashMap<>();
        public final Map<MeKey, Long> stock = new HashMap<>();
        public String error = "";
        public long bytes;

        Plan(MeKey target, long amount) {
            this.target = target;
            this.amount = amount;
        }

        public boolean ok() {
            return error.isEmpty() && missing.isEmpty() && !steps.isEmpty();
        }
    }

    private static final class Frame {
        final MeKey key;
        long need;
        final boolean root;
        boolean expanded;
        Pattern pattern;
        long times;
        List<Map.Entry<MeKey, Long>> inputs;
        int idx;

        Frame(MeKey key, long need, boolean root) {
            this.key = key;
            this.need = need;
            this.root = root;
        }
    }

    private final Map<MeKey, Long> real;
    private final Map<MeKey, Long> virtual = new HashMap<>();
    private final Map<MeKey, List<Pattern>> patterns;
    private final Deque<Frame> stack = new ArrayDeque<>();
    private final Set<MeKey> active = new HashSet<>();
    private final int maxWork;
    private int work;
    private final Plan plan;
    private boolean done;

    /**
     * @param stock    snapshot of the grid's counts (copied)
     * @param patterns output key -> patterns that make it (first = preferred)
     */
    public CraftPlanner(MeKey target, long amount, Map<MeKey, Long> stock, Map<MeKey, List<Pattern>> patterns, int maxWork) {
        this.real = new HashMap<>(stock);
        this.patterns = patterns;
        this.maxWork = maxWork;
        this.plan = new Plan(target, amount);
        stack.push(new Frame(target, amount, true));
    }

    public Plan plan() {
        return plan;
    }

    public boolean done() {
        return done;
    }

    /** Runs everything at once (still capped by maxWork). */
    public Plan run() {
        while (!step(Integer.MAX_VALUE)) {
            // keep going
        }
        return plan;
    }

    /** Does up to {@code budget} expansions; true when the plan is finished. */
    public boolean step(int budget) {
        if (done) {
            return true;
        }
        while (budget-- > 0 && !stack.isEmpty()) {
            Frame f = stack.peek();
            if (!f.expanded) {
                if (++work > maxWork) {
                    plan.error = ERR_COMPLEX;
                    stack.clear();
                    break;
                }
                if (!f.root) {
                    f.need -= take(virtual, f.key, f.need);
                    long fromStock = take(real, f.key, f.need);
                    if (fromStock > 0) {
                        plan.use.merge(f.key, fromStock, Long::sum);
                        f.need -= fromStock;
                    }
                    if (f.need <= 0) {
                        stack.pop();
                        continue;
                    }
                }
                Pattern p = choose(f.key);
                if (p == null || stack.size() > MAX_DEPTH) {
                    if (f.root) {
                        plan.error = p == null ? ERR_NOT_CRAFTABLE : ERR_COMPLEX;
                    } else if (p == null && active.contains(f.key)) {
                        plan.error = ERR_CYCLE;
                    }
                    plan.missing.merge(f.key, f.need, Long::sum);
                    stack.pop();
                    continue;
                }
                long per = Math.max(1, p.makes(f.key));
                f.pattern = p;
                f.times = (f.need + per - 1) / per;
                if (f.times > MAX_RUNS / MAX_SLOT_COUNT) {
                    // deep chains multiply counts (99 per level): stop before the numbers overflow
                    plan.error = ERR_COMPLEX;
                    stack.clear();
                    break;
                }
                f.inputs = inputs(p, f.times);
                f.expanded = true;
                active.add(f.key);
            }
            if (f.idx < f.inputs.size()) {
                Map.Entry<MeKey, Long> in = f.inputs.get(f.idx++);
                stack.push(new Frame(in.getKey(), in.getValue(), false));
                continue;
            }
            // every input planned: this step runs f.times times
            plan.steps.merge(f.pattern, f.times, Long::sum);
            for (Map.Entry<MeKey, Long> o : f.pattern.outputs.entrySet()) {
                long made = o.getValue() * f.times;
                plan.craft.merge(o.getKey(), made, Long::sum);
                virtual.merge(o.getKey(), made, Long::sum);
            }
            if (!f.root) {
                take(virtual, f.key, f.need); // what the parent asked for
            }
            active.remove(f.key);
            stack.pop();
        }
        if (stack.isEmpty()) {
            finish();
            return true;
        }
        return false;
    }

    private static long take(Map<MeKey, Long> from, MeKey key, long n) {
        long have = from.getOrDefault(key, 0L);
        long t = Math.min(have, n);
        if (t > 0) {
            if (have - t == 0) {
                from.remove(key);
            } else {
                from.put(key, have - t);
            }
        }
        return Math.max(0, t);
    }

    private long available(MeKey k) {
        return real.getOrDefault(k, 0L) + virtual.getOrDefault(k, 0L);
    }

    /** The first pattern for key whose inputs are not being expanded right now (no cycles), else null. */
    private Pattern choose(MeKey key) {
        List<Pattern> list = patterns.get(key);
        if (list == null) {
            return null;
        }
        for (Pattern p : list) {
            if (active.contains(key)) {
                return null;
            }
            boolean cyclic = false;
            for (Pattern.Slot s : p.slots) {
                if (s.alts().size() == 1 && (active.contains(s.alts().get(0)) || s.alts().get(0).equals(key))
                        && available(s.alts().get(0)) < s.count()) {
                    cyclic = true;
                    break;
                }
            }
            if (!cyclic) {
                return p;
            }
        }
        return null;
    }

    /** Inputs of times runs, by key; for each slot the first accepted item that stock covers (else the encoded one). */
    private List<Map.Entry<MeKey, Long>> inputs(Pattern p, long times) {
        Map<MeKey, Long> need = new LinkedHashMap<>();
        List<MeKey> chosen = new ArrayList<>();
        for (Pattern.Slot s : p.slots) {
            long n = s.count() * times;
            MeKey pick = s.alts().get(0);
            if (s.alts().size() > 1 && available(pick) - need.getOrDefault(pick, 0L) < n) {
                for (MeKey a : s.alts()) {
                    if (available(a) - need.getOrDefault(a, 0L) >= n) {
                        pick = a;
                        break;
                    }
                }
            }
            chosen.add(pick);
            need.merge(pick, n, Long::sum);
        }
        plan.preferred.putIfAbsent(p, List.copyOf(chosen));
        return new ArrayList<>(need.entrySet());
    }

    private void finish() {
        done = true;
        // bytes: like a cell, 8 per type plus one per 8 items of everything the job holds at some point
        Set<MeKey> keys = new HashSet<>(plan.use.keySet());
        keys.addAll(plan.craft.keySet());
        long b = 0;
        for (MeKey k : keys) {
            long n = plan.use.getOrDefault(k, 0L) + plan.craft.getOrDefault(k, 0L);
            b += 8 + (n + 7) / 8;
        }
        plan.bytes = b + plan.steps.size() * 8L;
        for (MeKey k : keys) {
            plan.stock.put(k, 0L);
        }
        for (MeKey k : plan.missing.keySet()) {
            plan.stock.put(k, 0L);
        }
    }

    /** Fills {@link Plan#stock} (counts at planning time) for display. */
    public static void stockFrom(Plan p, Map<MeKey, Long> stock) {
        for (MeKey k : new ArrayList<>(p.stock.keySet())) {
            p.stock.put(k, stock.getOrDefault(k, 0L));
        }
    }
}
