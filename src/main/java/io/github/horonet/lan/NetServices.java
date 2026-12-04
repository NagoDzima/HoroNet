package io.github.horonet.lan;

import io.github.horonet.Config;
import io.github.horonet.network.Ip;
import io.github.horonet.network.ServiceActionPayload;
import io.github.horonet.network.ServiceSyncPayload;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * The DHCP server, DNS server and repeater screens: what they show and every change they ask for. Servers are
 * set up like in Packet Tracer (own static address, service switch, DHCP pool, DNS records); a repeater is
 * connected to a network by its owner.
 */
public final class NetServices {
    private static final Map<UUID, Long> LAST = new HashMap<>();

    private NetServices() {}

    public static void open(ServerPlayer player, NetNodeBlockEntity node, @Nullable RouterBlockEntity router) {
        if (node.kind() == NetIndex.Kind.REPEATER) {
            PacketDistributor.sendToPlayer(player, repeaterSync(player, node));
            return;
        }
        if (router == null) {
            player.displayClientMessage(Component.translatable("horonet.net.no_network"), true);
            return;
        }
        router.claimIfUnowned(player);
        if (!router.allows(player)) {
            player.displayClientMessage(Component.translatable("horonet.net.no_access", router.ssid()), true);
            return;
        }
        router.scan();
        PacketDistributor.sendToPlayer(player, sync(player, node, router));
    }

    static ServiceSyncPayload sync(ServerPlayer player, NetNodeBlockEntity n, RouterBlockEntity r) {
        boolean dhcp = n.kind() == NetIndex.Kind.DHCP;
        List<ServiceSyncPayload.Row> entries = new ArrayList<>();
        List<ServiceSyncPayload.Row> suggestions = new ArrayList<>();
        if (dhcp) {
            for (RouterBlockEntity.Device d : r.devices()) {
                if (d.dhcp && d.ip > 0 && entries.size() < 256) {
                    entries.add(new ServiceSyncPayload.Row(d.pos.asLong(), d.ip,
                            BuiltInRegistries.BLOCK.get(d.block).getName().getString()));
                }
            }
        } else {
            n.records.forEach((ip, name) -> entries.add(new ServiceSyncPayload.Row(0, ip, name)));
            for (RouterBlockEntity.Device d : r.devices()) {
                if (d.ip > 0 && !n.records.containsKey(d.ip) && suggestions.size() < 256) {
                    suggestions.add(new ServiceSyncPayload.Row(d.pos.asLong(), d.ip, r.suggestedName(d)));
                }
            }
        }
        return new ServiceSyncPayload(n.getBlockPos(), dhcp ? ServiceSyncPayload.DHCP : ServiceSyncPayload.DNS,
                r.isOwner(player), r.ssid(), r.subnet(), r.routerIp(), n.ip, n.enabled, n.online, n.poolStart,
                n.poolMax, n.poolGateway, n.poolDns, entries, suggestions);
    }

    /** A repeater: the networks whose coverage reaches it, and which one it is connected to. */
    static ServiceSyncPayload repeaterSync(ServerPlayer player, NetNodeBlockEntity n) {
        List<ServiceSyncPayload.Row> nets = new ArrayList<>();
        String current = "";
        boolean active = false;
        ServerLevel sl = (ServerLevel) n.getLevel();
        for (BlockPos rp : java.util.Set.copyOf(NetIndex.get(sl, NetIndex.Kind.ROUTER))) {
            if (!sl.isLoaded(rp) || !(sl.getBlockEntity(rp) instanceof RouterBlockEntity r)) {
                continue;
            }
            boolean linked = rp.equals(n.link);
            if (linked) {
                current = r.ssid();
                active = r.repeaters().contains(n.getBlockPos());
            }
            if ((linked || r.covers(n.getBlockPos())) && nets.size() < 32) {
                nets.add(new ServiceSyncPayload.Row(rp.asLong(), (linked ? 1 : 0) | (r.isOwner(player) ? 2 : 0),
                        r.ssid() + " (" + r.ownerName() + ")"));
            }
        }
        if (n.link != null && current.isEmpty()) {
            current = "?"; // its router is gone or far away
        }
        return new ServiceSyncPayload(n.getBlockPos(), ServiceSyncPayload.REPEATER, true, current, "", 0, 0,
                active, active, 0, 0, 0, 0, nets, List.of());
    }

    private static int octet(int v) {
        return v >= 1 && v <= 254 ? v : 0;
    }

    public static void handle(ServerPlayer player, ServiceActionPayload a) {
        long now = player.level().getGameTime();
        Long last = LAST.get(player.getUUID());
        if (last != null && now - last < 3 && now >= last) {
            return; // flood guard
        }
        LAST.put(player.getUUID(), now);
        if (!player.level().isLoaded(a.pos()) || !(player.level().getBlockEntity(a.pos()) instanceof NetNodeBlockEntity n)) {
            return;
        }
        double range = Config.SERVER.openRange.get();
        if (player.distanceToSqr(Vec3.atCenterOf(a.pos())) > range * range) {
            return;
        }
        if (n.kind() == NetIndex.Kind.REPEATER) {
            handleRepeater(player, n, a);
            PacketDistributor.sendToPlayer(player, repeaterSync(player, n));
            return;
        }
        RouterBlockEntity r = NetIndex.covering(player.level(), a.pos());
        if (r == null || !r.allows(player)) {
            return;
        }
        if (!r.isOwner(player) || !n.ownedBy(player.getUUID())) {
            player.displayClientMessage(Component.translatable("horonet.router.owner_only"), true);
        } else {
            String text = a.text() == null ? "" : a.text().strip();
            switch (a.action()) {
                case ServiceActionPayload.SET_DHCP, ServiceActionPayload.SET_DNS -> {
                    int ip = octet(Ip.unpack(a.a(), 0));
                    if (ip != 0 && ip != n.ip && r.ipTaken(ip, n)) {
                        player.displayClientMessage(Component.translatable("horonet.net.ip_taken", r.address(ip)), true);
                        break;
                    }
                    n.ip = ip;
                    n.enabled = Ip.unpack(a.a(), 1) != 0;
                    if (a.action() == ServiceActionPayload.SET_DHCP) {
                        int start = octet(Ip.unpack(a.b(), 0));
                        int max = Math.max(1, Ip.unpack(a.b(), 1));
                        n.poolStart = start;
                        n.poolMax = Math.min(max, start <= 0 ? 254 : 255 - start);
                        n.poolGateway = octet(Ip.unpack(a.b(), 2));
                        n.poolDns = octet(Ip.unpack(a.b(), 3));
                    }
                    n.setChanged();
                }
                case ServiceActionPayload.DNS_ADD -> {
                    String name = text.toLowerCase();
                    if (a.a() < 1 || a.a() > 254 || !name.matches("[a-z0-9][a-z0-9-]{0,23}")) {
                        player.displayClientMessage(Component.translatable("horonet.net.record_bad"), true);
                    } else if (n.records.entrySet().stream().anyMatch(e -> e.getValue().equals(name) && e.getKey() != a.a())) {
                        player.displayClientMessage(Component.translatable("horonet.net.host_taken", name), true);
                    } else if (n.records.size() < 256 || n.records.containsKey(a.a())) {
                        n.records.put(a.a(), name);
                        n.setChanged();
                    }
                }
                case ServiceActionPayload.DNS_REMOVE -> {
                    if (n.records.remove(a.a()) != null) {
                        n.setChanged();
                    }
                }
                default -> { }
            }
            r.scan();
        }
        PacketDistributor.sendToPlayer(player, sync(player, n, r));
    }

    /** Connect / disconnect a repeater: only the owner of the network it joins (or leaves). */
    private static void handleRepeater(ServerPlayer player, NetNodeBlockEntity n, ServiceActionPayload a) {
        ServerLevel sl = (ServerLevel) player.level();
        RouterBlockEntity old = n.link != null && sl.isLoaded(n.link) && sl.getBlockEntity(n.link) instanceof RouterBlockEntity o
                ? o : null;
        if (n.link != null && old == null && !sl.isLoaded(n.link)) {
            player.displayClientMessage(Component.translatable("horonet.net.repeater_router_far"), true);
            return; // its router can't be checked: nobody may take it over
        }
        if (a.action() == ServiceActionPayload.UNLINK) {
            if (old != null && !old.isOwner(player)) {
                player.displayClientMessage(Component.translatable("horonet.router.owner_only"), true);
                return;
            }
            n.link = null;
            n.setChanged();
            if (old != null) {
                old.scan();
            }
            return;
        }
        if (a.action() != ServiceActionPayload.LINK) {
            return;
        }
        BlockPos target = BlockPos.of(a.target());
        if (!sl.isLoaded(target) || !(sl.getBlockEntity(target) instanceof RouterBlockEntity r)) {
            return;
        }
        if (!r.isOwner(player)) {
            player.displayClientMessage(Component.translatable("horonet.router.owner_only"), true);
            return;
        }
        if (!r.covers(n.getBlockPos())) {
            player.displayClientMessage(Component.translatable("horonet.net.repeater_far"), true);
            return;
        }
        if (old != null && old != r && !old.isOwner(player)) {
            player.displayClientMessage(Component.translatable("horonet.router.owner_only"), true);
            return;
        }
        n.link = target.immutable();
        n.setChanged();
        if (old != null && old != r) {
            old.scan();
        }
        r.scan();
    }
}
