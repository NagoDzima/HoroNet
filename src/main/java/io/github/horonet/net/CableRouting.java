package io.github.horonet.net;

import io.github.horonet.Config;
import io.github.horonet.HoroNet;
import io.github.horonet.net.cabinet.CabinetBlock;
import io.github.horonet.net.engine.NetEngine;
import io.github.horonet.terminal.HoroRegistry;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.UUID;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;

/**
 * Lays a cable between two ports by itself (server side). Right-click a device port (or the back of a cabinet) with a
 * cable, then another port or the loose end of a cable within 30 seconds: the cheapest free path is found (A* over
 * free cells, straight runs preferred, bounded work) and laid all at once or not at all.
 *
 * <p>A new strand connects to everything it touches (same colour cables, every adjacent device port), so the search
 * keeps the path away from other ports and from cables of its own colour except the goal. A path costs one cable item
 * per cell; creative players pay nothing. There is no ownership of cables to check (only the build protection).
 */
@EventBusSubscriber(modid = HoroNet.MODID)
public final class CableRouting {
    private static final long TIMEOUT = 600;
    private static final int NODE_LIMIT = 30_000;
    private static final int MARGIN = 8;
    private static final long SCAN_LIMIT = 60_000;
    private static final Map<UUID, Start> SELECTED = new HashMap<>();
    private static final Map<UUID, long[]> STRANDS = new HashMap<>();

    /** A port: a face of a device (or the back of a cabinet); its cell is where the cable has to start. */
    public record Port(BlockPos device, Direction face) {
        public BlockPos cell() {
            return device.relative(face);
        }
    }

    private record Start(GlobalPos device, Direction face, long time) {
    }

    /** A route (cells from the start to the end, in order) or the reason there is none. */
    public record Plan(@Nullable DyeColor color, List<BlockPos> cells, @Nullable Component error) {
        static Plan fail(Component error) {
            return new Plan(null, List.of(), error);
        }

        public boolean ok() {
            return error == null;
        }
    }

    private CableRouting() {
    }

    // ------------------------------------------------------------------ selection

    public static boolean pending(ServerPlayer player, ServerLevel level) {
        Start s = SELECTED.get(player.getUUID());
        return s != null && valid(s, level);
    }

    private static boolean valid(Start s, ServerLevel level) {
        long now = level.getGameTime();
        return s.device().dimension() == level.dimension() && now >= s.time() && now - s.time() <= TIMEOUT;
    }

    /** Sneak + right-click in the air: forget the first port. */
    public static boolean cancel(ServerPlayer player) {
        if (SELECTED.remove(player.getUUID()) == null) {
            return false;
        }
        say(player, Component.translatable("horonet.route.cancelled"));
        return true;
    }

    /** Sneak-adding a strand on every repeat of a held right-click would eat the stack: one per click. */
    public static boolean allowStrand(ServerPlayer player, BlockPos pos, long gameTime) {
        long[] last = STRANDS.get(player.getUUID());
        STRANDS.put(player.getUUID(), new long[] {pos.asLong(), gameTime});
        return last == null || last[0] != pos.asLong() || gameTime - last[1] > 12 || gameTime < last[1];
    }

    // ------------------------------------------------------------------ clicks

    /** A cable in hand was used on a device face (or the back of a cabinet). */
    public static void clickPort(ServerPlayer player, ServerLevel level, BlockPos device, Direction face) {
        Port port = new Port(device.immutable(), face);
        Component bad = endpointError(level, port);
        if (bad != null) {
            say(player, bad);
            return;
        }
        Start first = SELECTED.get(player.getUUID());
        if (first == null || !valid(first, level)) {
            SELECTED.put(player.getUUID(), new Start(GlobalPos.of(level.dimension(), port.device()), face,
                    level.getGameTime()));
            say(player, Component.translatable("horonet.route.selected", name(level, port)));
            level.playSound(null, device, net.minecraft.sounds.SoundEvents.TRIPWIRE_CLICK_ON, SoundSource.BLOCKS, 0.6f,
                    1.4f);
            return;
        }
        SELECTED.remove(player.getUUID());
        Port from = new Port(first.device().pos(), first.face());
        if (from.equals(port)) {
            say(player, Component.translatable("horonet.route.cancelled"));
            return;
        }
        Component failed = lay(level, player, from, port, null);
        if (failed != null) {
            say(player, failed);
        }
    }

    /** A cable in hand was used on a cable: with a first port chosen, that cable's loose end is the goal. */
    public static boolean clickCable(ServerPlayer player, ServerLevel level, BlockPos cable, BlockHitResult hit) {
        Start first = SELECTED.get(player.getUUID());
        if (first == null || !valid(first, level)) {
            return false;
        }
        SELECTED.remove(player.getUUID());
        Port from = new Port(first.device().pos(), first.face());
        DyeColor color = CableBlock.strandAt(level, cable, hit.getLocation(), hit.getDirection(), player);
        Component failed = lay(level, player, from, null, new Goal(cable.immutable(), color));
        if (failed != null) {
            say(player, failed);
        }
        return true;
    }

    /** The loose end of a strand the route has to reach. */
    public record Goal(BlockPos cable, DyeColor color) {
    }

    // ------------------------------------------------------------------ laying

    /** Plans and places the route; the failure message, or null when it is laid (the success is told here). */
    @Nullable
    public static Component lay(ServerLevel level, ServerPlayer player, Port from, @Nullable Port to,
                                @Nullable Goal goal) {
        Plan plan = plan(level, player, from, to, goal);
        if (!plan.ok()) {
            return plan.error();
        }
        int needed = plan.cells().size();
        if (!player.hasInfiniteMaterials()) {
            int have = count(player);
            if (have < needed) {
                return Component.translatable("horonet.route.need_cables", needed, have);
            }
        }
        Component failed = place(level, plan);
        if (failed != null) {
            return failed;
        }
        if (!player.hasInfiniteMaterials()) {
            consume(player, needed);
        }
        SoundType sound = HoroRegistry.CABLE.get().defaultBlockState().getSoundType();
        level.playSound(null, from.cell(), sound.getPlaceSound(), SoundSource.BLOCKS, (sound.getVolume() + 1) / 2,
                sound.getPitch() * 0.8f);
        say(player, Component.translatable("horonet.route.done", needed, CableBlock.colorName(plan.color())));
        return null;
    }

    /** Finds a route (nothing is changed). */
    public static Plan plan(ServerLevel level, @Nullable ServerPlayer player, Port from, @Nullable Port to,
                            @Nullable Goal goal) {
        Component bad = endpointError(level, from);
        if (bad != null) {
            return Plan.fail(bad);
        }
        if (to != null && (bad = endpointError(level, to)) != null) {
            return Plan.fail(bad);
        }
        BlockPos start = from.cell();
        BlockPos end = to != null ? to.cell() : goal.cable();
        int maxLen = Config.SERVER.maxCableLength.get();
        int dist = Math.abs(start.getX() - end.getX()) + Math.abs(start.getY() - end.getY())
                + Math.abs(start.getZ() - end.getZ());
        if (dist > maxLen) {
            return Plan.fail(Component.translatable("horonet.route.too_long", dist, maxLen));
        }
        int minX = Math.min(start.getX(), end.getX()) - MARGIN;
        int minY = Math.max(level.getMinBuildHeight(), Math.min(start.getY(), end.getY()) - MARGIN);
        int minZ = Math.min(start.getZ(), end.getZ()) - MARGIN;
        int maxX = Math.max(start.getX(), end.getX()) + MARGIN;
        int maxY = Math.min(level.getMaxBuildHeight() - 1, Math.max(start.getY(), end.getY()) + MARGIN);
        int maxZ = Math.max(start.getZ(), end.getZ()) + MARGIN;
        DyeColor color;
        if (goal != null) {
            color = goal.color();
            Integer mask = CableBlock.strands(level, goal.cable()).get(color);
            if (mask == null || Integer.bitCount(mask) > 1) {
                return Plan.fail(Component.translatable("horonet.route.not_end"));
            }
        } else {
            color = freeColor(level, minX, minY, minZ, maxX, maxY, maxZ);
            if (color == null) {
                return Plan.fail(Component.translatable("horonet.route.no_color"));
            }
        }
        Set<Port> allowed = new HashSet<>();
        allowed.add(from);
        if (to != null) {
            allowed.add(to);
        }
        Search search = new Search(level, player, color, allowed, goal == null ? null : goal.cable(), start,
                to == null ? null : end, minX, minY, minZ, maxX, maxY, maxZ);
        List<BlockPos> cells = search.run();
        if (cells == null) {
            Component why = search.unloaded ? Component.translatable("horonet.route.unloaded")
                    : search.protectedArea ? Component.translatable("horonet.route.protected")
                    : search.limit ? Component.translatable("horonet.route.too_complex")
                    : Component.translatable("horonet.route.no_path");
            return Plan.fail(why);
        }
        int total = cells.size() + (goal == null ? 0 : segmentLength(level, goal.cable(), color, maxLen + 1));
        if (total > maxLen) {
            return Plan.fail(Component.translatable("horonet.route.too_long", total, maxLen));
        }
        return new Plan(color, cells, null);
    }

    /** Places every cell; on any failure the cells already placed are taken back. */
    @Nullable
    private static Component place(ServerLevel level, Plan plan) {
        DyeColor color = plan.color();
        List<BlockPos> placed = new ArrayList<>();
        List<BlockPos> added = new ArrayList<>();
        try {
            for (BlockPos cell : plan.cells()) {
                BlockState now = level.getBlockState(cell);
                if (now.getBlock() instanceof CableBlock) {
                    if (!(level.getBlockEntity(cell) instanceof CableBlockEntity be)) {
                        throw new IllegalStateException("no cable entity at " + cell);
                    }
                    be.addStrand(level, color);
                    added.add(cell);
                } else {
                    BlockState state = CableBlock.withConnections(
                            HoroRegistry.CABLE.get().defaultBlockState().setValue(CableBlock.COLOR, color), level,
                            cell);
                    if (!level.setBlock(cell, state, 3)) {
                        throw new IllegalStateException("cable refused at " + cell);
                    }
                    placed.add(cell);
                }
            }
        } catch (RuntimeException e) {
            com.mojang.logging.LogUtils.getLogger().warn("Cable route failed, taking it back", e);
            for (BlockPos cell : added) {
                if (level.getBlockEntity(cell) instanceof CableBlockEntity be) {
                    be.removeStrand(level, color);
                }
            }
            for (BlockPos cell : placed) {
                level.removeBlock(cell, false);
            }
            return Component.translatable("horonet.route.failed");
        }
        for (BlockPos cell : plan.cells()) {
            CableBlock.refreshAround(level, cell);
        }
        NetEngine.markDirty(level);
        return null;
    }

    // ------------------------------------------------------------------ checks

    /** Why this cannot be an end of a route, or null. */
    @Nullable
    private static Component endpointError(ServerLevel level, Port port) {
        if (!level.isLoaded(port.device()) || !level.isLoaded(port.cell())) {
            return Component.translatable("horonet.route.unloaded");
        }
        BlockState ds = level.getBlockState(port.device());
        boolean isPort = ds.getBlock() instanceof NetDeviceBlock nb ? nb.isPort(ds, port.face())
                : ds.getBlock() instanceof CabinetBlock && CabinetBlock.facing(ds).getOpposite() == port.face();
        if (!isPort) {
            return Component.translatable("horonet.route.not_port");
        }
        io.github.horonet.net.wire.WireEnd end = io.github.horonet.net.wire.Ports.deviceEnd(level, port.device(), port.face());
        if (end != null && io.github.horonet.net.wire.Ports.occupied(level, end)) {
            return Component.translatable("horonet.route.busy"); // a cable, patch cord or wire already uses that port
        }
        BlockState cs = level.getBlockState(port.cell());
        if (cs.getBlock() instanceof CableBlock) {
            return Component.translatable("horonet.route.busy");
        }
        if (!free(cs)) {
            return Component.translatable("horonet.route.blocked");
        }
        return null;
    }

    private static boolean free(BlockState state) {
        return state.isAir() || state.canBeReplaced() && state.getFluidState().isEmpty();
    }

    private static Component name(ServerLevel level, Port port) {
        return level.getBlockState(port.device()).getBlock().getName();
    }

    /** A colour with no strand in the box (gray first), so nothing the new cable touches can join it. */
    @Nullable
    private static DyeColor freeColor(ServerLevel level, int x0, int y0, int z0, int x1, int y1, int z1) {
        long volume = (long) (x1 - x0 + 1) * (y1 - y0 + 1) * (z1 - z0 + 1);
        if (volume > SCAN_LIMIT) {
            return DyeColor.GRAY; // too big to look through: the search itself keeps clear of the colour
        }
        EnumSet<DyeColor> used = EnumSet.noneOf(DyeColor.class);
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (int x = x0; x <= x1; x++) {
            for (int z = z0; z <= z1; z++) {
                if (!level.hasChunkAt(p.set(x, y0, z))) {
                    continue;
                }
                for (int y = y0; y <= y1; y++) {
                    p.set(x, y, z);
                    if (level.getBlockState(p).getBlock() instanceof CableBlock) {
                        used.addAll(CableBlock.strands(level, p).keySet());
                    }
                }
            }
        }
        if (!used.contains(DyeColor.GRAY)) {
            return DyeColor.GRAY;
        }
        for (DyeColor c : DyeColor.values()) {
            if (!used.contains(c)) {
                return c;
            }
        }
        return null;
    }

    /** Blocks of the strand's run that touches at (bounded). */
    private static int segmentLength(ServerLevel level, BlockPos at, DyeColor color, int cap) {
        Set<BlockPos> seen = new HashSet<>();
        ArrayDeque<BlockPos> queue = new ArrayDeque<>();
        seen.add(at);
        queue.add(at);
        while (!queue.isEmpty() && seen.size() <= cap) {
            BlockPos p = queue.poll();
            int mask = CableBlock.strands(level, p).getOrDefault(color, 0);
            for (Direction d : Direction.values()) {
                BlockPos n = p.relative(d);
                if ((mask & 1 << d.ordinal()) != 0 && level.isLoaded(n) && CableBlock.strands(level, n).containsKey(color)
                        && seen.add(n)) {
                    queue.add(n);
                }
            }
        }
        return seen.size();
    }

    // ------------------------------------------------------------------ search

    /** A* over (cell, incoming direction); corners and crossing other cables cost extra. */
    private static final class Search {
        private record Key(long pos, int dir) {
        }

        private static final class Node {
            final BlockPos cell;
            final int dir;
            final double g;
            final double f;
            final long order;
            final Node parent;

            Node(BlockPos cell, int dir, double g, double f, long order, Node parent) {
                this.cell = cell;
                this.dir = dir;
                this.g = g;
                this.f = f;
                this.order = order;
                this.parent = parent;
            }
        }

        final ServerLevel level;
        @Nullable
        final ServerPlayer player;
        final DyeColor color;
        final Set<Port> allowed;
        @Nullable
        final BlockPos goalCable;
        final BlockPos start;
        @Nullable
        final BlockPos endCell;
        final int minX, minY, minZ, maxX, maxY, maxZ;
        final Map<Long, Double> memo = new HashMap<>();
        boolean unloaded;
        boolean protectedArea;
        boolean limit;

        Search(ServerLevel level, @Nullable ServerPlayer player, DyeColor color, Set<Port> allowed,
               @Nullable BlockPos goalCable, BlockPos start, @Nullable BlockPos endCell, int minX, int minY, int minZ,
               int maxX, int maxY, int maxZ) {
            this.level = level;
            this.player = player;
            this.color = color;
            this.allowed = allowed;
            this.goalCable = goalCable;
            this.start = start;
            this.endCell = endCell;
            this.minX = minX;
            this.minY = minY;
            this.minZ = minZ;
            this.maxX = maxX;
            this.maxY = maxY;
            this.maxZ = maxZ;
        }

        private BlockPos target() {
            return endCell != null ? endCell : goalCable;
        }

        private boolean isGoal(BlockPos cell) {
            if (endCell != null) {
                return cell.equals(endCell);
            }
            for (Direction d : Direction.values()) {
                if (cell.relative(d).equals(goalCable)) {
                    return true;
                }
            }
            return false;
        }

        private double heuristic(BlockPos cell) {
            BlockPos t = target();
            int d = Math.abs(cell.getX() - t.getX()) + Math.abs(cell.getY() - t.getY())
                    + Math.abs(cell.getZ() - t.getZ());
            return endCell != null ? d : Math.max(0, d - 1);
        }

        @Nullable
        List<BlockPos> run() {
            PriorityQueue<Node> open = new PriorityQueue<>((a, b) -> a.f != b.f ? Double.compare(a.f, b.f)
                    : Long.compare(a.order, b.order));
            Map<Key, Double> best = new HashMap<>();
            long order = 0;
            double first = cost(start);
            if (first < 0) {
                return null;
            }
            Node root = new Node(start, 6, first, first + heuristic(start), order++, null);
            open.add(root);
            best.put(new Key(start.asLong(), 6), first);
            int pops = 0;
            while (!open.isEmpty()) {
                Node n = open.poll();
                if (n.g > best.getOrDefault(new Key(n.cell.asLong(), n.dir), Double.MAX_VALUE)) {
                    continue;
                }
                if (isGoal(n.cell)) {
                    List<BlockPos> out = new ArrayList<>();
                    for (Node p = n; p != null; p = p.parent) {
                        out.add(p.cell);
                    }
                    Collections.reverse(out);
                    return out;
                }
                if (++pops > NODE_LIMIT) {
                    limit = true;
                    return null;
                }
                for (Direction d : Direction.values()) {
                    BlockPos next = n.cell.relative(d);
                    if (next.getX() < minX || next.getX() > maxX || next.getY() < minY || next.getY() > maxY
                            || next.getZ() < minZ || next.getZ() > maxZ) {
                        continue;
                    }
                    double c = cost(next);
                    if (c < 0) {
                        continue;
                    }
                    if (n.dir != 6 && n.dir != d.ordinal()) {
                        c += 0.4; // a corner
                    }
                    double g = n.g + c;
                    Key key = new Key(next.asLong(), d.ordinal());
                    if (g < best.getOrDefault(key, Double.MAX_VALUE)) {
                        best.put(key, g);
                        open.add(new Node(next, d.ordinal(), g, g + heuristic(next), order++, n));
                    }
                }
            }
            return null;
        }

        /** What it costs to put a strand of the colour into this cell; negative = not possible. */
        private double cost(BlockPos cell) {
            Double known = memo.get(cell.asLong());
            if (known != null) {
                return known;
            }
            double c = evaluate(cell);
            memo.put(cell.asLong(), c);
            return c;
        }

        private double evaluate(BlockPos cell) {
            if (!level.isLoaded(cell)) {
                unloaded = true;
                return -1;
            }
            if (level.isOutsideBuildHeight(cell) || !level.getWorldBorder().isWithinBounds(cell)) {
                return -1;
            }
            BlockState state = level.getBlockState(cell);
            double base;
            if (free(state)) {
                base = 1.0;
            } else if (state.getBlock() instanceof CableBlock) {
                Map<DyeColor, Integer> strands = CableBlock.strands(level, cell);
                if (strands.containsKey(color) || strands.size() >= DyeColor.values().length) {
                    return -1;
                }
                base = 2.5; // a strand more in a cable that is already there
            } else {
                return -1;
            }
            if (player != null && (!level.mayInteract(player, cell) || !player.mayBuild())) {
                protectedArea = true;
                return -1;
            }
            for (Direction d : Direction.values()) {
                BlockPos n = cell.relative(d);
                if (!level.isLoaded(n)) {
                    continue;
                }
                BlockState ns = level.getBlockState(n);
                if (ns.getBlock() instanceof CableBlock) {
                    if (!n.equals(goalCable) && CableBlock.strands(level, n).containsKey(color)) {
                        return -1; // it would join that strand
                    }
                } else if (ns.getBlock() instanceof NetDeviceBlock nb) {
                    if (nb.isPort(ns, d.getOpposite()) && !allowed.contains(new Port(n, d.getOpposite()))) {
                        return -1; // it would plug into that device
                    }
                } else if (ns.getBlock() instanceof CabinetBlock && CabinetBlock.facing(ns) == d
                        && !allowed.contains(new Port(n, d.getOpposite()))) {
                    return -1;
                }
            }
            return base;
        }
    }

    // ------------------------------------------------------------------ inventory

    private static int count(ServerPlayer player) {
        int n = 0;
        Inventory inv = player.getInventory();
        for (ItemStack s : inv.items) {
            if (s.getItem() instanceof CableItem) {
                n += s.getCount();
            }
        }
        for (ItemStack s : inv.offhand) {
            if (s.getItem() instanceof CableItem) {
                n += s.getCount();
            }
        }
        return n;
    }

    private static void consume(ServerPlayer player, int amount) {
        Inventory inv = player.getInventory();
        int left = amount;
        for (List<ItemStack> list : List.of(inv.items, inv.offhand)) {
            for (ItemStack s : list) {
                if (left > 0 && s.getItem() instanceof CableItem) {
                    int take = Math.min(left, s.getCount());
                    s.shrink(take);
                    left -= take;
                }
            }
        }
        player.containerMenu.broadcastChanges();
    }

    private static void say(ServerPlayer player, Component text) {
        player.displayClientMessage(text, true);
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        SELECTED.remove(event.getEntity().getUUID());
        STRANDS.remove(event.getEntity().getUUID());
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        SELECTED.clear();
        STRANDS.clear();
    }
}
