package io.github.horonet.net.wire;

import io.github.horonet.Config;
import io.github.horonet.HoroNet;
import io.github.horonet.net.CableBlock;
import io.github.horonet.net.NetDeviceBlock;
import io.github.horonet.net.NetDeviceBlockEntity;
import io.github.horonet.net.cabinet.CabinetBlock;
import io.github.horonet.net.cabinet.CabinetBlockEntity;
import io.github.horonet.net.cabinet.CabinetLayout;
import io.github.horonet.net.engine.NetEngine;
import io.github.horonet.network.WireDraftPayload;
import io.github.horonet.terminal.HoroRegistry;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * Free wires, server side: the player's wire in progress (start, waypoints), all-or-nothing creation, removal by uuid
 * and the break / refund rules. Every geometric decision is made here; the client only previews.
 *
 * <p>The in-progress wire lives 30 s after the last action. It is cleared (client told with an empty draft) on
 * cancel, timeout, logout and dimension change.
 */
@EventBusSubscriber(modid = HoroNet.MODID)
public final class Wires {
    private static final int TIMEOUT = 600;
    private static final Map<UUID, Draft> DRAFTS = new HashMap<>();
    private static final Map<UUID, Integer> LAST = new HashMap<>();

    private static final class Draft {
        final ResourceKey<Level> dim;
        final WireEnd start;
        final DyeColor color;
        final List<int[]> points = new ArrayList<>(); // start point first, then the waypoints
        int tick;

        Draft(ResourceKey<Level> dim, WireEnd start, int[] startPoint, DyeColor color, int tick) {
            this.dim = dim;
            this.start = start;
            this.color = color;
            this.tick = tick;
            points.add(startPoint);
        }
    }

    private Wires() {}

    // ------------------------------------------------------------------ clicks

    /** A wire was used on a face of a standalone device. */
    public static void clickDevice(ServerPlayer player, ServerLevel level, BlockPos pos, Direction face, Vec3 hit,
                                   DyeColor color) {
        WireEnd end = Ports.deviceEnd(level, pos, face);
        if (end == null) {
            say(player, Component.translatable("horonet.wire.not_port"));
            return;
        }
        portClick(player, level, end, WireGeo.snap(hit, face), color);
    }

    /** A wire was used on the back of a cabinet at port id {@code port} (a shelf port). */
    public static void clickCabinet(ServerPlayer player, ServerLevel level, CabinetBlockEntity cabinet, int port,
                                    DyeColor color) {
        if (CabinetLayout.isUplink(port)) {
            say(player, Component.translatable("horonet.wire.uplink"));
            return;
        }
        Direction back = CabinetBlock.facing(cabinet.getBlockState()).getOpposite();
        WireEnd end = new WireEnd(cabinet.getBlockPos().immutable(), true, port, back.ordinal());
        portClick(player, level, end, cabinetPoint(cabinet, port), color);
    }

    /** The plug point of a shelf port: the port centre 1/16 out of the back face, on the 1/16 grid. */
    public static int[] cabinetPoint(CabinetBlockEntity cabinet, int port) {
        Direction facing = CabinetBlock.facing(cabinet.getBlockState());
        double[] c = cabinet.ports().containsKey(port) ? cabinet.ports().get(port)
                : CabinetLayout.shelfPortCentre(CabinetLayout.slotOf(port), CabinetLayout.devicePort(port));
        Vec3 v = CabinetLayout.toWorld(facing, c[0], c[1], 17);
        BlockPos p = cabinet.getBlockPos();
        return new int[] {(int) Math.round(v.x * 16) + p.getX() * 16, (int) Math.round(v.y * 16) + p.getY() * 16,
                (int) Math.round(v.z * 16) + p.getZ() * 16};
    }

    private static void portClick(ServerPlayer player, ServerLevel level, WireEnd end, int[] point, DyeColor color) {
        int now = level.getServer().getTickCount();
        if (!allow(player, now, 6)) {
            return;
        }
        Draft d = DRAFTS.get(player.getUUID());
        if (d != null && (d.dim != level.dimension() || now - d.tick > TIMEOUT)) {
            clearDraft(player);
            d = null;
        }
        if (d == null) {
            Component bad = endError(level, end);
            if (bad == null) {
                bad = rights(player, level, end);
            }
            if (bad == null && Ports.occupied(level, end)) {
                bad = Component.translatable("horonet.wire.busy");
            }
            if (bad != null) {
                say(player, bad);
                return;
            }
            d = new Draft(level.dimension(), end, point, color, now);
            DRAFTS.put(player.getUUID(), d);
            sendDraft(player, d);
            say(player, Component.translatable("horonet.wire.selected"));
            sound(level, end.pos(), 1.4f);
            return;
        }
        if (d.start.samePort(end)) {
            clearDraft(player);
            say(player, Component.translatable("horonet.wire.cancelled"));
            return;
        }
        List<int[]> pts = new ArrayList<>(d.points);
        pts.add(point);
        Component bad = create(level, player, d.color, d.start, end, pts);
        if (bad != null) {
            d.tick = now;
            say(player, bad);
            return;
        }
        clearDraft(player);
        sound(level, end.pos(), 1.8f);
    }

    /** Sneak + use on a surface: a corner of the wire in progress. */
    public static void waypoint(ServerPlayer player, ServerLevel level, Vec3 hit, Direction face, DyeColor color) {
        int now = level.getServer().getTickCount();
        if (!allow(player, now, 6)) {
            return;
        }
        Draft d = DRAFTS.get(player.getUUID());
        if (d == null || d.dim != level.dimension() || now - d.tick > TIMEOUT) {
            if (d != null) {
                clearDraft(player);
            }
            say(player, Component.translatable("horonet.wire.no_start"));
            return;
        }
        if (d.points.size() - 1 >= Wire.MAX_WAYPOINTS) {
            say(player, Component.translatable("horonet.wire.too_many", Wire.MAX_WAYPOINTS));
            return;
        }
        int[] p = WireGeo.snap(hit, face);
        int[] last = d.points.get(d.points.size() - 1);
        if (java.util.Arrays.equals(p, last)) {
            return; // a held button repeating
        }
        List<int[]> next = new ArrayList<>(d.points);
        next.add(p);
        Component bad = geometryError(level, flat(next), false);
        if (bad != null) {
            say(player, bad);
            return;
        }
        d.points.add(p);
        d.tick = now;
        sendDraft(player, d);
        say(player, Component.translatable("horonet.wire.waypoint", d.points.size() - 1, Wire.MAX_WAYPOINTS));
        sound(level, BlockPos.containing(WireGeo.vec(p)), 1.1f);
    }

    /** Sneak + use in the air: forget the wire in progress. */
    public static boolean cancel(ServerPlayer player) {
        if (DRAFTS.get(player.getUUID()) == null) {
            return false;
        }
        clearDraft(player);
        say(player, Component.translatable("horonet.wire.cancelled"));
        return true;
    }

    // ------------------------------------------------------------------ creation

    /**
     * Validates everything and, only if all of it holds, creates the wire in both end block entities and takes the
     * items. Returns the reason it was refused, or null when it exists now.
     */
    @Nullable
    public static Component create(ServerLevel level, ServerPlayer player, DyeColor color, WireEnd a, WireEnd b,
                                   List<int[]> points) {
        if (points.size() < 2 || points.size() > Wire.MAX_POINTS) {
            return Component.translatable("horonet.wire.too_many", Wire.MAX_WAYPOINTS);
        }
        if (a.samePort(b)) {
            return Component.translatable("horonet.wire.same_port");
        }
        for (WireEnd e : new WireEnd[] {a, b}) {
            Component bad = endError(level, e);
            if (bad == null) {
                bad = rights(player, level, e);
            }
            if (bad == null && Ports.occupied(level, e)) {
                bad = Component.translatable("horonet.wire.busy");
            }
            if (bad != null) {
                return bad;
            }
        }
        int[] flat = flat(points);
        Component bad = geometryError(level, flat, true);
        if (bad != null) {
            return bad;
        }
        int cost = WireGeo.cost(WireGeo.length(flat));
        boolean free = player.hasInfiniteMaterials();
        if (!free) {
            int have = count(player, color);
            if (have < cost) {
                return Component.translatable("horonet.wire.need", cost, have);
            }
        }
        WireHolder ha = WireIndex.holderAt(level, a);
        WireHolder hb = WireIndex.holderAt(level, b);
        if (ha == null || hb == null) {
            return Component.translatable("horonet.wire.unloaded");
        }
        Wire wire = new Wire(UUID.randomUUID(), player.getUUID(), color, free ? 0 : cost, a, b, flat);
        ha.wireStore().put(wire);
        hb.wireStore().put(wire);
        ha.wiresChanged();
        if (hb != ha) {
            hb.wiresChanged();
        }
        if (!free) {
            consume(player, color, cost);
        }
        say(player, Component.translatable("horonet.wire.done", cost, CableBlock.colorName(color)));
        return null;
    }

    private static int[] flat(List<int[]> pts) {
        int[] out = new int[pts.size() * 3];
        for (int i = 0; i < pts.size(); i++) {
            System.arraycopy(pts.get(i), 0, out, i * 3, 3);
        }
        return out;
    }

    /** Segment problems (blocked, unloaded, empty) and the length limit; null when fine. */
    @Nullable
    private static Component geometryError(ServerLevel level, int[] flat, boolean last) {
        for (int i = 0; i + 5 < flat.length; i += 3) {
            if (flat[i] == flat[i + 3] && flat[i + 1] == flat[i + 4] && flat[i + 2] == flat[i + 5]) {
                return Component.translatable("horonet.wire.too_short");
            }
        }
        WireRules.Check c = WireRules.polyline(level, flat);
        if (c == WireRules.Check.BLOCKED) {
            return Component.translatable("horonet.wire.blocked");
        }
        if (c == WireRules.Check.UNLOADED) {
            return Component.translatable("horonet.wire.unloaded");
        }
        int max = Config.SERVER.maxCableLength.get();
        int cost = WireGeo.cost(WireGeo.length(flat));
        if (cost > max) {
            return Component.translatable("horonet.wire.too_long", cost, max);
        }
        return null;
    }

    /** Why this cannot be an end of a wire (not a port, not loaded), or null. */
    @Nullable
    public static Component endError(ServerLevel level, WireEnd end) {
        if (!level.isLoaded(end.pos())) {
            return Component.translatable("horonet.wire.unloaded");
        }
        WireHolder h = WireIndex.holderAt(level, end);
        if (h == null) {
            return Component.translatable("horonet.wire.not_port");
        }
        if (end.cabinet()) {
            if (CabinetLayout.isUplink(end.port())) {
                return Component.translatable("horonet.wire.uplink");
            }
        }
        return h.portExists(end) ? null : Component.translatable("horonet.wire.not_port");
    }

    /** Both ends need the same right as patching: the owner (or the console password). */
    @Nullable
    public static Component rights(ServerPlayer player, ServerLevel level, WireEnd end) {
        if (!player.mayBuild()) {
            return Component.translatable("horonet.wire.no_build");
        }
        WireHolder h = WireIndex.holderAt(level, end);
        if (h instanceof CabinetBlockEntity c) {
            if (!c.claim(player)) {
                return Component.translatable("horonet.device.owner_only", c.ownerName());
            }
            if (!c.mayManage(player, end.port())) {
                return Component.translatable("horonet.device.owner_only", c.managerName(end.port()));
            }
        } else if (h != null) {
            NetDeviceBlockEntity d = h.deviceAt(end);
            if (d != null && !d.canConfigure(player)) {
                return Component.translatable("horonet.device.owner_only", d.ownerName());
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ removal

    /** C2S: the client names the wire it aims at. */
    public static void onRemove(ServerPlayer player, UUID id, int segment) {
        MinecraftServer server = player.getServer();
        if (server == null || !allow(player, server.getTickCount(), 6)) {
            return;
        }
        ServerLevel level = player.serverLevel();
        Wire wire = null;
        List<WireHolder> holders = new ArrayList<>();
        for (WireHolder h : WireIndex.holders(server, id)) {
            if (h.wireEntity().getLevel() == level) {
                holders.add(h);
                wire = h.wireStore().get(id);
            }
        }
        if (wire == null) {
            say(player, Component.translatable("horonet.wire.gone"));
            return;
        }
        if (segment < 0 || segment >= wire.segments()) {
            return;
        }
        Vec3 a = wire.point(segment);
        Vec3 b = wire.point(segment + 1);
        if (distance(player.getEyePosition(), a, b) > player.blockInteractionRange() + 2.0) {
            say(player, Component.translatable("horonet.wire.far"));
            return;
        }
        Component bad = removeRights(player, wire, holders);
        if (bad != null) {
            say(player, bad);
            return;
        }
        int refund = removeWire(level, wire, player);
        say(player, Component.translatable("horonet.wire.removed", refund));
        sound(level, BlockPos.containing(a), 0.8f);
    }

    @Nullable
    private static Component removeRights(ServerPlayer player, Wire wire, List<WireHolder> holders) {
        if (!player.mayBuild()) {
            return Component.translatable("horonet.wire.no_build");
        }
        if (wire.owner != null && wire.owner.equals(player.getUUID())) {
            return null;
        }
        String who = "";
        for (WireHolder h : holders) {
            for (WireEnd e : new WireEnd[] {wire.a, wire.b}) {
                if (h.ownsEnd(e)) {
                    NetDeviceBlockEntity d = h.deviceAt(e);
                    if (d != null && d.canConfigure(player)) {
                        return null;
                    }
                    if (d != null) {
                        who = d.ownerName();
                    }
                }
            }
        }
        return Component.translatable("horonet.device.owner_only", who);
    }

    /**
     * Removes the wire from every loaded holder that has it and gives back exactly what was paid (to the player, or
     * dropped at the block when {@code refundTo} is null). Returns the number of items refunded.
     */
    public static int removeWire(ServerLevel level, Wire wire, @Nullable ServerPlayer refundTo) {
        List<WireHolder> done = new ArrayList<>();
        for (WireEnd e : new WireEnd[] {wire.a, wire.b}) {
            WireHolder h = WireIndex.holderAt(level, e);
            if (h != null && !done.contains(h) && h.wireStore().remove(wire.id) != null) {
                done.add(h);
                h.wiresChanged();
                if (!e.cabinet()) {
                    CableBlock.refreshAround(level, e.pos()); // a cable next to the freed port may plug in now
                }
            }
        }
        if (wire.paid > 0) {
            if (refundTo != null) {
                give(refundTo, wire);
            } else {
                drop(level, wire.a.pos(), wire);
            }
        }
        return wire.paid;
    }

    /**
     * A holder is going away (block broken, shelf emptied): drops the wires that end on its ports (selected by
     * {@code mine}) from it and from loaded partners, and drops the paid items at {@code at}. Nothing happens in
     * {@code setRemoved}: that also runs when a chunk unloads.
     */
    public static void breakWires(WireHolder holder, Predicate<WireEnd> mine) {
        if (!(holder.wireEntity().getLevel() instanceof ServerLevel level)) {
            return;
        }
        BlockPos at = holder.wireEntity().getBlockPos();
        boolean any = false;
        for (Wire w : holder.wireStore().all()) {
            if (!(holder.ownsEnd(w.a) && mine.test(w.a) || holder.ownsEnd(w.b) && mine.test(w.b))) {
                continue;
            }
            any = true;
            holder.wireStore().remove(w.id);
            for (WireEnd e : new WireEnd[] {w.a, w.b}) {
                WireHolder other = WireIndex.holderAt(level, e);
                if (other != null && other != holder && other.wireStore().remove(w.id) != null) {
                    other.wiresChanged();
                    if (!e.cabinet()) {
                        CableBlock.refreshAround(level, e.pos());
                    }
                }
            }
            if (w.paid > 0) {
                drop(level, at, w);
            }
        }
        if (any) {
            holder.wiresChanged();
        }
    }

    private static double distance(Vec3 p, Vec3 a, Vec3 b) {
        Vec3 ab = b.subtract(a);
        double t = ab.lengthSqr() < 1e-9 ? 0 : Math.max(0, Math.min(1, p.subtract(a).dot(ab) / ab.lengthSqr()));
        return p.distanceTo(a.add(ab.scale(t)));
    }

    // ------------------------------------------------------------------ items

    public static int count(ServerPlayer player, DyeColor color) {
        int n = 0;
        Inventory inv = player.getInventory();
        for (List<ItemStack> list : List.of(inv.items, inv.offhand)) {
            for (ItemStack s : list) {
                if (s.getItem() instanceof WireItem w && w.color() == color) {
                    n += s.getCount();
                }
            }
        }
        return n;
    }

    private static void consume(ServerPlayer player, DyeColor color, int amount) {
        Inventory inv = player.getInventory();
        int left = amount;
        for (List<ItemStack> list : List.of(inv.items, inv.offhand)) {
            for (ItemStack s : list) {
                if (left > 0 && s.getItem() instanceof WireItem w && w.color() == color) {
                    int take = Math.min(left, s.getCount());
                    s.shrink(take);
                    left -= take;
                }
            }
        }
        player.containerMenu.broadcastChanges();
    }

    private static void give(ServerPlayer player, Wire wire) {
        int left = wire.paid;
        while (left > 0) {
            ItemStack stack = new ItemStack(HoroRegistry.WIRES.get(wire.color).get(), Math.min(left, 64));
            left -= stack.getCount();
            if (!player.getInventory().add(stack) && !stack.isEmpty()) {
                player.drop(stack, false);
            }
        }
    }

    private static void drop(ServerLevel level, BlockPos pos, Wire wire) {
        int left = wire.paid;
        while (left > 0) {
            ItemStack stack = new ItemStack(HoroRegistry.WIRES.get(wire.color).get(), Math.min(left, 64));
            left -= stack.getCount();
            Block.popResource(level, pos, stack);
        }
    }

    // ------------------------------------------------------------------ drafts and housekeeping

    private static boolean allow(ServerPlayer player, int now, int gap) {
        Integer last = LAST.put(player.getUUID(), now);
        return last == null || now - last >= gap || now < last;
    }

    private static void sendDraft(ServerPlayer player, @Nullable Draft d) {
        try {
            PacketDistributor.sendToPlayer(player, WireDraftPayload.of(d == null ? List.of() : d.points));
        } catch (RuntimeException ignored) {
            // a player without a connection (tests) has nobody to tell
        }
    }

    private static void clearDraft(ServerPlayer player) {
        if (DRAFTS.remove(player.getUUID()) != null) {
            sendDraft(player, null);
        }
    }

    /** The server's wire in progress for a player (tests). */
    public static boolean hasDraft(ServerPlayer player) {
        return DRAFTS.containsKey(player.getUUID());
    }

    private static void say(ServerPlayer player, Component text) {
        player.displayClientMessage(text, true);
    }

    private static void sound(ServerLevel level, BlockPos pos, float pitch) {
        level.playSound(null, pos, SoundEvents.TRIPWIRE_CLICK_ON, SoundSource.BLOCKS, 0.6f, pitch);
    }

    @SubscribeEvent
    public static void onTick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        int now = server.getTickCount();
        if (now % 20 != 0 || DRAFTS.isEmpty()) {
            return;
        }
        for (Map.Entry<UUID, Draft> e : List.copyOf(DRAFTS.entrySet())) {
            ServerPlayer p = server.getPlayerList().getPlayer(e.getKey());
            Draft d = e.getValue();
            if (p == null || p.level().dimension() != d.dim || now - d.tick > TIMEOUT) {
                DRAFTS.remove(e.getKey());
                if (p != null) {
                    sendDraft(p, null);
                }
            }
        }
    }

    @SubscribeEvent
    public static void onDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) {
            clearDraft(p);
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        DRAFTS.remove(event.getEntity().getUUID());
        LAST.remove(event.getEntity().getUUID());
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        DRAFTS.clear();
        LAST.clear();
    }

    /** Marks the engine dirty after a wire change (shared by both holder kinds). */
    public static void engineDirty(Level level) {
        if (level != null && !level.isClientSide) {
            NetEngine.markDirty(level);
        }
    }
}
