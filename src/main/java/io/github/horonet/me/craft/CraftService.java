package io.github.horonet.me.craft;

import io.github.horonet.Config;
import io.github.horonet.HoroNet;
import io.github.horonet.me.MeControllerBlockEntity;
import io.github.horonet.me.MeDeviceBlockEntity;
import io.github.horonet.me.MeGrid;
import io.github.horonet.me.MeHooks;
import io.github.horonet.me.MeKey;
import io.github.horonet.me.MeTerminalMenu;
import io.github.horonet.net.Kind;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.Consumer;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * Autocrafting service installed into {@link MeHooks}: per-grid pattern index and craftable set (rebuilt at most
 * every {@link #REBUILD} ticks or when a provider's patterns change), the planning queue (terminal previews are
 * planned over several ticks with a per-tick budget), starting / cancelling jobs and the terminal requests.
 * Server thread only.
 */
@EventBusSubscriber(modid = HoroNet.MODID)
public final class CraftService implements MeHooks.Crafting {
    public static final CraftService INSTANCE = new CraftService();
    public static final int REBUILD = 20;
    public static final String ERR_STOCK = "horonet.me.craft.err.stock";
    public static final String ERR_NO_CPU = "horonet.me.craft.err.no_cpu";
    public static final String ERR_CPU_BUSY = "horonet.me.craft.err.cpu_busy";
    public static final String ERR_BYTES = "horonet.me.craft.err.bytes";
    public static final String ERR_MISSING = "horonet.me.craft.err.missing";
    public static final String ERR_RUNNING = "horonet.me.craft.err.running";
    /** Plans waiting at once (all players). */
    private static final int MAX_QUEUE = 32;
    /** An export bus whose plan failed does not ask again for this long (per grid + item). */
    private static final int BUS_COOLDOWN = 200;

    private static final class GridCache {
        long built = Long.MIN_VALUE / 2;
        boolean dirty = true;
        long version;
        Set<MeKey> craftables = Set.of();
        Map<MeKey, List<Pattern>> index = Map.of();
        final Map<MeKey, Long> busCooldown = new HashMap<>();
    }

    private record Pending(UUID player, MeGrid grid, CraftPlanner planner, Consumer<CraftPlanner.Plan> done) {
    }

    private static final Map<MeGrid, GridCache> CACHES = new WeakHashMap<>();
    private static final Map<PatternData, Pattern> PATTERNS = new HashMap<>();
    private static final List<Pending> QUEUE = new ArrayList<>();
    private static final Map<UUID, Long> LAST_REQUEST = new HashMap<>();

    private CraftService() {}

    // ------------------------------------------------------------------ patterns

    /** The prepared form of a pattern (cached; recipes are looked up once). */
    @Nullable
    public static Pattern pattern(PatternData d, ServerLevel level) {
        if (PATTERNS.size() > 4096) {
            PATTERNS.clear();
        }
        Pattern p = PATTERNS.get(d);
        if (p == null && !PATTERNS.containsKey(d)) {
            p = Pattern.of(d, level);
            PATTERNS.put(d, p);
        }
        return p;
    }

    public static void markDirty(MeGrid g) {
        GridCache c = CACHES.get(g);
        if (c != null) {
            c.dirty = true;
        }
    }

    private static GridCache cache(MeGrid g) {
        GridCache c = CACHES.computeIfAbsent(g, k -> new GridCache());
        ServerLevel level = g.level();
        if (level == null) {
            return c;
        }
        long now = level.getGameTime();
        if (c.dirty || now - c.built >= REBUILD || now < c.built) {
            rebuild(g, c, level);
            c.built = now;
            c.dirty = false;
        }
        return c;
    }

    private static void rebuild(MeGrid g, GridCache c, ServerLevel level) {
        Map<MeKey, List<Pattern>> index = new LinkedHashMap<>();
        for (MeDeviceBlockEntity d : g.members(Kind.ME_PATTERN_PROVIDER)) {
            if (!(d instanceof PatternProviderBlockEntity pp) || pp.isRemoved()) {
                continue;
            }
            for (PatternData data : pp.patterns()) {
                Pattern p = pattern(data, level);
                if (p == null) {
                    continue;
                }
                for (MeKey out : p.outputs.keySet()) {
                    List<Pattern> l = index.computeIfAbsent(out, k -> new ArrayList<>());
                    if (!l.contains(p)) {
                        l.add(p);
                    }
                }
            }
        }
        // a pattern is listed under each output; the one that has the key as its main output comes first
        for (Map.Entry<MeKey, List<Pattern>> e : index.entrySet()) {
            e.getValue().sort(Comparator.comparingInt(p -> p.primary.equals(e.getKey()) ? 0 : 1));
        }
        Set<MeKey> craftables = new HashSet<>();
        for (Map.Entry<MeKey, List<Pattern>> e : index.entrySet()) {
            for (Pattern p : e.getValue()) {
                if (p.primary.equals(e.getKey())) {
                    craftables.add(e.getKey());
                    break;
                }
            }
        }
        if (!craftables.equals(c.craftables)) {
            c.version++;
        }
        c.craftables = Set.copyOf(craftables);
        c.index = index;
    }

    /** Patterns by output key of a grid (read-only). */
    public static Map<MeKey, List<Pattern>> index(MeGrid g) {
        return cache(g).index;
    }

    // ------------------------------------------------------------------ MeHooks.Crafting

    @Override
    public Set<MeKey> craftables(MeGrid grid) {
        return cache(grid).craftables;
    }

    @Override
    public long craftablesVersion(MeGrid grid) {
        return cache(grid).version;
    }

    @Override
    public boolean openCraftDialog(ServerPlayer player, MeTerminalMenu menu, MeKey key) {
        PacketDistributor.sendToPlayer(player, new CraftPayloads.OpenAmount(menu.containerId, key.stack(1)));
        return true;
    }

    @Override
    public boolean requestCraft(MeGrid grid, MeKey key, long amount, BlockPos requester) {
        if (running(grid, key) != null) {
            return true;
        }
        GridCache c = cache(grid);
        ServerLevel level = grid.level();
        if (level == null || !c.craftables.contains(key)) {
            return false;
        }
        long now = level.getGameTime();
        Long until = c.busCooldown.get(key);
        if (until != null && now < until) {
            return false;
        }
        CraftPlanner.Plan plan = planNow(grid, key, Math.max(1, Math.min(amount, CraftPayloads.MAX_AMOUNT)));
        String err = start(grid, plan, null, null, "export bus " + requester.toShortString());
        if (!err.isEmpty()) {
            c.busCooldown.put(key, now + BUS_COOLDOWN);
            if (c.busCooldown.size() > 256) {
                c.busCooldown.clear();
            }
            return false;
        }
        return true;
    }

    // ------------------------------------------------------------------ planning

    /** Plans at once (bounded by {@code me.planMaxWork}): CLI, scenario rules, export buses. */
    public static CraftPlanner.Plan planNow(MeGrid grid, MeKey key, long amount) {
        Map<MeKey, Long> stock = grid.entries();
        CraftPlanner.Plan p = new CraftPlanner(key, amount, stock, index(grid), Config.SERVER.mePlanMaxWork.get()).run();
        CraftPlanner.stockFrom(p, stock);
        return p;
    }

    /** Queues a plan for a player (one per player: a newer request replaces the older one). */
    static boolean queue(ServerPlayer player, MeGrid grid, MeKey key, long amount, Consumer<CraftPlanner.Plan> done) {
        QUEUE.removeIf(p -> p.player().equals(player.getUUID()));
        if (QUEUE.size() >= MAX_QUEUE) {
            return false;
        }
        Map<MeKey, Long> stock = grid.entries();
        CraftPlanner planner = new CraftPlanner(key, amount, stock, index(grid), Config.SERVER.mePlanMaxWork.get());
        QUEUE.add(new Pending(player.getUUID(), grid, planner, plan -> {
            CraftPlanner.stockFrom(plan, stock);
            done.accept(plan);
        }));
        return true;
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        if (QUEUE.isEmpty()) {
            return;
        }
        int budget = Config.SERVER.mePlanTickBudget.get();
        for (Iterator<Pending> it = QUEUE.iterator(); it.hasNext() && budget > 0; ) {
            Pending p = it.next();
            int slice = Math.min(budget, 512);
            budget -= slice;
            if (p.planner().step(slice)) {
                it.remove();
                p.done().accept(p.planner().plan());
            }
        }
    }

    // ------------------------------------------------------------------ jobs

    public static List<CraftingCpuBlockEntity> cpus(MeGrid g) {
        List<CraftingCpuBlockEntity> out = new ArrayList<>();
        for (MeDeviceBlockEntity d : g.members(Kind.ME_CRAFTING_CPU)) {
            if (d instanceof CraftingCpuBlockEntity c && !c.isRemoved()) {
                out.add(c);
            }
        }
        out.sort(Comparator.comparingLong(CraftingCpuBlockEntity::bytes).thenComparing(CraftingCpuBlockEntity::hostname));
        return out;
    }

    @Nullable
    public static CraftingCpuBlockEntity running(MeGrid g, MeKey key) {
        for (CraftingCpuBlockEntity c : cpus(g)) {
            if (c.job() != null && c.job().target.equals(key)) {
                return c;
            }
        }
        return null;
    }

    @Nullable
    public static CraftingCpuBlockEntity byJob(MeGrid g, int id) {
        for (CraftingCpuBlockEntity c : cpus(g)) {
            if (c.job() != null && c.job().id == id) {
                return c;
            }
        }
        return null;
    }

    private static int newId(MeGrid g, ServerLevel level) {
        for (int i = 0; i < 64; i++) {
            int id = 1000 + level.random.nextInt(9000);
            if (byJob(g, id) == null) {
                return id;
            }
        }
        return 10000 + level.random.nextInt(80000);
    }

    /**
     * Starts a planned job: picks the CPU (the given one, or the smallest free one that fits), takes every input the
     * plan uses from storage into the job (all simulated first; on a short commit everything goes back) and hands
     * the job to the CPU. Returns "" or an error lang key.
     */
    public static String start(MeGrid grid, CraftPlanner.Plan plan, @Nullable CraftingCpuBlockEntity cpu,
                               @Nullable UUID player, String who) {
        ServerLevel level = grid.level();
        if (level == null) {
            return ERR_NO_CPU;
        }
        if (!plan.error.isEmpty()) {
            return plan.error;
        }
        if (!plan.missing.isEmpty()) {
            return ERR_MISSING;
        }
        if (plan.steps.isEmpty()) {
            return CraftPlanner.ERR_NOT_CRAFTABLE;
        }
        CraftingCpuBlockEntity use = cpu;
        if (use != null) {
            if (use.isRemoved() || use.grid() != grid) {
                return ERR_NO_CPU;
            }
            if (use.busy()) {
                return ERR_CPU_BUSY;
            }
            if (use.bytes() < plan.bytes) {
                return ERR_BYTES;
            }
        } else {
            boolean anyFree = false;
            for (CraftingCpuBlockEntity c : cpus(grid)) {
                if (!c.busy() && c.online()) {
                    anyFree = true;
                    if (c.bytes() >= plan.bytes) {
                        use = c;
                        break;
                    }
                }
            }
            if (use == null) {
                return anyFree ? ERR_BYTES : ERR_NO_CPU;
            }
        }
        for (Map.Entry<MeKey, Long> e : plan.use.entrySet()) {
            if (grid.extract(e.getKey(), e.getValue(), true) < e.getValue()) {
                return ERR_STOCK;
            }
        }
        CraftJob job = CraftJob.of(newId(grid, level), plan, player, who.length() > 48 ? who.substring(0, 48) : who);
        for (Map.Entry<MeKey, Long> e : plan.use.entrySet()) {
            long got = grid.extract(e.getKey(), e.getValue(), false);
            job.add(e.getKey(), got);
            if (got < e.getValue()) {
                job.dump(grid, level, use.getBlockPos()); // storage changed under us: give everything back
                return ERR_STOCK;
            }
        }
        use.begin(job);
        return "";
    }

    /** Cancels a job by id; false if there is none. */
    public static boolean cancel(MeGrid g, int id) {
        CraftingCpuBlockEntity c = byJob(g, id);
        return c != null && c.cancel();
    }

    // ------------------------------------------------------------------ terminal requests

    private static boolean flooded(ServerPlayer p, int op) {
        long now = p.level().getGameTime();
        UUID key = new UUID(p.getUUID().getMostSignificantBits(), p.getUUID().getLeastSignificantBits() ^ op);
        Long last = LAST_REQUEST.get(key);
        int gap = op == CraftPayloads.Request.JOBS ? 10 : 4;
        if (last != null && now >= last && now - last < gap) {
            return true;
        }
        if (LAST_REQUEST.size() > 4096) {
            LAST_REQUEST.clear();
        }
        LAST_REQUEST.put(key, now);
        return false;
    }

    static void handle(ServerPlayer player, MeTerminalMenu menu, CraftPayloads.Request r) {
        if (flooded(player, r.op()) || !menu.stillValid(player)) {
            return;
        }
        MeGrid g = menu.grid();
        if (g == null) {
            return;
        }
        MeKey key = MeKey.of(r.key());
        long amount = Math.max(1, Math.min(CraftPayloads.MAX_AMOUNT, r.amount()));
        switch (r.op()) {
            case CraftPayloads.Request.PLAN -> {
                if (key == null) {
                    return;
                }
                if (!queue(player, g, key, amount, plan -> sendPlan(player, menu, g, plan))) {
                    player.displayClientMessage(Component.translatable("horonet.me.craft.err.queue"), true);
                }
            }
            case CraftPayloads.Request.START -> {
                if (key == null) {
                    return;
                }
                CraftingCpuBlockEntity cpu = null;
                if (!r.cpu().isEmpty()) {
                    for (CraftingCpuBlockEntity c : cpus(g)) {
                        if (c.hostname().equals(r.cpu())) {
                            cpu = c;
                        }
                    }
                    if (cpu == null) {
                        player.displayClientMessage(Component.translatable(ERR_NO_CPU), true);
                        return;
                    }
                }
                CraftingCpuBlockEntity chosen = cpu;
                queue(player, g, key, amount, plan -> {
                    if (player.containerMenu != menu || menu.grid() != g) {
                        return;
                    }
                    String err = start(g, plan, chosen, player.getUUID(), player.getGameProfile().getName());
                    player.displayClientMessage(err.isEmpty()
                            ? Component.translatable("horonet.me.craft.started", amount, key.view().getHoverName())
                            : Component.translatable("horonet.me.craft.failed", Component.translatable(err)), true);
                    if (!err.isEmpty()) {
                        sendPlan(player, menu, g, plan); // show what changed
                    }
                });
            }
            case CraftPayloads.Request.JOBS -> sendJobs(player, menu, g);
            case CraftPayloads.Request.CANCEL -> {
                CraftingCpuBlockEntity c = byJob(g, r.job());
                if (c != null && c.job() != null) {
                    boolean mine = player.getUUID().equals(c.job().player);
                    MeControllerBlockEntity ctl = g.controller();
                    if (!mine && !ctl.canConfigure(player) && !c.canConfigure(player)) {
                        player.displayClientMessage(Component.translatable("horonet.me.craft.err.not_yours"), true);
                    } else {
                        c.cancel();
                        player.displayClientMessage(Component.translatable("horonet.me.craft.cancelled", r.job()), true);
                    }
                }
                sendJobs(player, menu, g);
            }
            default -> { }
        }
    }

    private static String cut(String s, int n) {
        return s.length() > n ? s.substring(0, n) : s;
    }

    private static void sendPlan(ServerPlayer player, MeTerminalMenu menu, MeGrid g, CraftPlanner.Plan plan) {
        if (player.containerMenu != menu) {
            return;
        }
        List<CraftPayloads.Row> rows = new ArrayList<>();
        Set<MeKey> keys = new java.util.LinkedHashSet<>();
        keys.addAll(plan.missing.keySet());
        keys.addAll(plan.craft.keySet());
        keys.addAll(plan.use.keySet());
        for (MeKey k : keys) {
            if (rows.size() >= CraftPayloads.MAX_ROWS) {
                break;
            }
            rows.add(new CraftPayloads.Row(k.stack(1), plan.use.getOrDefault(k, 0L), plan.craft.getOrDefault(k, 0L),
                    plan.missing.getOrDefault(k, 0L)));
        }
        List<CraftPayloads.CpuInfo> cpus = new ArrayList<>();
        for (CraftingCpuBlockEntity c : cpus(g)) {
            if (cpus.size() < CraftPayloads.MAX_CPUS) {
                cpus.add(new CraftPayloads.CpuInfo(cut(c.hostname(), 64), c.bytes(), c.threads(), c.busy()));
            }
        }
        PacketDistributor.sendToPlayer(player, new CraftPayloads.PlanResult(menu.containerId, plan.target.stack(1),
                plan.amount, rows, plan.bytes, cpus, cut(plan.error, 96)));
    }

    private static void sendJobs(ServerPlayer player, MeTerminalMenu menu, MeGrid g) {
        List<CraftPayloads.JobInfo> jobs = new ArrayList<>();
        for (CraftingCpuBlockEntity c : cpus(g)) {
            CraftJob j = c.job();
            if (j == null || jobs.size() >= CraftPayloads.MAX_JOBS) {
                continue;
            }
            List<CraftPayloads.Row> rows = new ArrayList<>();
            for (Map.Entry<MeKey, long[]> e : j.progress().entrySet()) {
                if (rows.size() >= CraftPayloads.MAX_JOB_ROWS) {
                    break;
                }
                long[] v = e.getValue();
                rows.add(new CraftPayloads.Row(e.getKey().stack(1), v[0], v[1], v[2]));
            }
            jobs.add(new CraftPayloads.JobInfo(j.id, cut(c.hostname(), 64), j.target.stack(1), j.amount, j.percent(),
                    cut(j.reason(), 96), cut(j.detail(), 96), rows));
        }
        PacketDistributor.sendToPlayer(player, new CraftPayloads.Jobs(menu.containerId, jobs));
    }

    // ------------------------------------------------------------------ CLI / device window helpers

    /** "show me jobs" lines of one job. */
    static List<String> jobLines(CraftingCpuBlockEntity cpu, CraftJob j) {
        List<String> out = new ArrayList<>();
        out.add("Job " + j.id + " on " + cpu.hostname() + ": " + j.amount + " x " + j.target.itemId() + ", " + j.percent()
                + "% (" + j.who + ")" + (j.cancelled ? " cancelling" : ""));
        if (!j.reason().isEmpty()) {
            out.add("  state: " + j.reason().substring(j.reason().lastIndexOf('.') + 1)
                    + (j.detail().isEmpty() ? "" : " (" + j.detail() + ")"));
        }
        int n = 0;
        for (Map.Entry<MeKey, long[]> e : j.progress().entrySet()) {
            if (n++ >= 10) {
                out.add("  ...");
                break;
            }
            long[] v = e.getValue();
            out.add(String.format(java.util.Locale.ROOT, "  %-28s held %d, to make %d, in progress %d",
                    e.getKey().itemId(), v[0], v[1], v[2]));
        }
        return out;
    }

    public static List<String> jobsLines(MeGrid g) {
        List<String> out = new ArrayList<>();
        List<CraftingCpuBlockEntity> cpus = cpus(g);
        out.add("Crafting CPUs: " + cpus.size());
        for (CraftingCpuBlockEntity c : cpus) {
            out.add("  " + c.hostname() + "  " + c.bytes() + " bytes, " + c.threads() + " thread(s), "
                    + (c.job() == null ? "idle" : "job " + c.job().id));
        }
        boolean any = false;
        for (CraftingCpuBlockEntity c : cpus) {
            if (c.job() != null) {
                any = true;
                out.addAll(jobLines(c, c.job()));
            }
        }
        if (!any) {
            out.add("No crafting jobs.");
        }
        return out;
    }

    public static List<String> patternLines(MeGrid g) {
        List<String> out = new ArrayList<>();
        Map<MeKey, List<Pattern>> idx = index(g);
        Set<Pattern> seen = new java.util.LinkedHashSet<>();
        for (List<Pattern> l : idx.values()) {
            seen.addAll(l);
        }
        out.add(String.format(java.util.Locale.ROOT, "%-11s %-32s %s", "Type", "Makes", "From"));
        int n = 0;
        for (Pattern p : seen) {
            if (n++ >= 40) {
                out.add("... " + (seen.size() - 40) + " more");
                break;
            }
            StringBuilder from = new StringBuilder();
            for (Map.Entry<MeKey, Long> e : p.data.inputTotals().entrySet()) {
                from.append(from.isEmpty() ? "" : ", ").append(e.getValue()).append(" ").append(e.getKey().itemId());
            }
            out.add(String.format(java.util.Locale.ROOT, "%-11s %-32s %s", p.crafting() ? "crafting" : "processing",
                    p.makes(p.primary) + " " + p.primary.itemId(), from));
        }
        if (seen.isEmpty()) {
            out.add("(no patterns: put encoded patterns into a pattern provider of this grid)");
        }
        return out;
    }

    /** Extra data of the controller's device window: CPUs and jobs. */
    public static void writeController(MeControllerBlockEntity ctl, CompoundTag me) {
        ListTag l = new ListTag();
        for (CraftingCpuBlockEntity c : cpus(ctl.grid())) {
            CompoundTag t = new CompoundTag();
            t.putString("name", c.hostname());
            t.putLong("bytes", c.bytes());
            t.putInt("threads", c.threads());
            if (c.job() != null) {
                t.put("job", CraftingCpuBlockEntity.jobTag(c.job()));
            }
            l.add(t);
            if (l.size() >= 32) {
                break;
            }
        }
        me.put("cpus", l);
        me.putInt("patterns", index(ctl.grid()).size());
    }

    /** "CPUs / jobs" for the controller status. */
    public static String cpuSummary(MeGrid g) {
        List<CraftingCpuBlockEntity> cpus = cpus(g);
        int jobs = 0;
        for (CraftingCpuBlockEntity c : cpus) {
            if (c.busy()) {
                jobs++;
            }
        }
        return cpus.size() + " / " + jobs + ", craftable items " + cache(g).craftables.size();
    }

    // ------------------------------------------------------------------ housekeeping

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        QUEUE.removeIf(p -> p.player().equals(event.getEntity().getUUID()));
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        QUEUE.clear();
        CACHES.clear();
        PATTERNS.clear();
        LAST_REQUEST.clear();
    }

    /** The item a CLI word names ("stick", "minecraft:stick"), as a craftable key of the grid if there is one. */
    @Nullable
    public static MeKey craftableKey(MeGrid g, String word) {
        String w = word.toLowerCase(java.util.Locale.ROOT);
        String id = w.contains(":") ? w : "minecraft:" + w;
        for (MeKey k : cache(g).craftables) {
            if (k.itemId().equals(id)) {
                return k;
            }
        }
        net.minecraft.resources.ResourceLocation rl = net.minecraft.resources.ResourceLocation.tryParse(id);
        if (rl == null) {
            return null;
        }
        return net.minecraft.core.registries.BuiltInRegistries.ITEM.getOptional(rl)
                .filter(i -> i != net.minecraft.world.item.Items.AIR).map(i -> MeKey.of(new ItemStack(i))).orElse(null);
    }
}
