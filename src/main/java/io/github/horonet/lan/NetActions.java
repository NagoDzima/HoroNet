package io.github.horonet.lan;

import io.github.horonet.Config;
import io.github.horonet.network.Ip;
import io.github.horonet.network.RouterActionPayload;
import io.github.horonet.network.RouterSyncPayload;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;

/** The router settings screen: what it is sent, and every change it asks for (all checked here). */
public final class NetActions {
    private NetActions() {}

    /** Opens the settings for a player who may use the network. */
    public static void openSettings(ServerPlayer player, RouterBlockEntity router) {
        router.claimIfUnowned(player);
        if (!router.allows(player)) {
            player.displayClientMessage(Component.translatable("horonet.net.no_access", router.ssid()), true);
            return;
        }
        router.scan();
        PacketDistributor.sendToPlayer(player, sync(player, router));
    }

    static RouterSyncPayload sync(ServerPlayer player, RouterBlockEntity r) {
        List<String> allowed = new ArrayList<>(r.allowed().values());
        List<RouterSyncPayload.Entry> devices = new ArrayList<>();
        for (RouterBlockEntity.Device d : r.devices()) {
            if (devices.size() >= 512) {
                break;
            }
            String name = r.dnsName(d.ip);
            devices.add(new RouterSyncPayload.Entry(d.pos, d.block, d.ip, name != null ? name : "", d.include,
                    d.terminal, d.storage, d.dhcp, d.gateway, d.dns, d.online, d.client));
        }
        int side = 2 * Config.SERVER.routerRadius.get() + 1;
        return new RouterSyncPayload(r.getBlockPos(), r.isOwner(player), r.ssid(), r.subnet(), r.routerIp(),
                r.ownerName(), r.isOpen(), r.dhcpServerCount(), r.dnsServerCount(), r.repeaters().size(), side,
                allowed, devices);
    }

    private static int octet(int v) {
        return v >= 1 && v <= 254 ? v : 0;
    }

    private static final java.util.Map<java.util.UUID, Long> LAST = new java.util.HashMap<>();

    /** A change from the settings screen. Devices, access and the name: owner only; anyone allowed may look. */
    public static void handle(ServerPlayer player, RouterActionPayload a) {
        long now = player.level().getGameTime();
        Long last = LAST.get(player.getUUID());
        if (last != null && now - last < 3 && now >= last) {
            return; // flood guard
        }
        LAST.put(player.getUUID(), now);
        if (!player.level().isLoaded(a.router())
                || !(player.level().getBlockEntity(a.router()) instanceof RouterBlockEntity r)) {
            return;
        }
        double range = Config.SERVER.openRange.get();
        boolean near = player.distanceToSqr(Vec3.atCenterOf(a.router())) <= range * range || r.covers(player.blockPosition());
        if (!near || !r.allows(player)) {
            return;
        }
        boolean owner = r.isOwner(player);
        if (a.action() == RouterActionPayload.REFRESH || !owner) {
            PacketDistributor.sendToPlayer(player, sync(player, r));
            return;
        }
        RouterBlockEntity.Device d = r.device(a.target());
        String text = a.text() == null ? "" : a.text().strip();
        switch (a.action()) {
            case RouterActionPayload.SET_SSID -> {
                if (!text.isEmpty() && text.length() <= 24) {
                    r.setSsid(text);
                }
            }
            case RouterActionPayload.SET_IP -> {
                int v = a.value();
                boolean dhcp = io.github.horonet.network.Ip.unpack(v, 3) != 0;
                int ip = octet(io.github.horonet.network.Ip.unpack(v, 0));
                int gw = octet(io.github.horonet.network.Ip.unpack(v, 1));
                int dns = octet(io.github.horonet.network.Ip.unpack(v, 2));
                if (d != null && !r.configured()) {
                    player.displayClientMessage(Component.translatable("horonet.net.router_unconfigured"), true);
                } else if (d != null && !r.setConfig(d, dhcp, ip, gw, dns)) {
                    player.displayClientMessage(Component.translatable("horonet.net.ip_taken", r.address(ip)), true);
                }
            }
            case RouterActionPayload.SET_INTERFACE -> {
                int[] want = Ip.parse(text);
                if (want != null && want[3] != r.routerIp() && Ip.subnetOf(want).equals(r.subnet()) && r.ipTaken(want[3], r)) {
                    player.displayClientMessage(Component.translatable("horonet.net.ip_taken", text), true);
                } else if (!r.setInterface(text)) {
                    player.displayClientMessage(Component.translatable("horonet.net.interface_bad"), true);
                }
            }
            case RouterActionPayload.ALL_DHCP -> r.allToDhcp();
            case RouterActionPayload.TOGGLE_TERMINAL -> {
                if (d != null) {
                    r.toggleTerminal(d);
                }
            }
            case RouterActionPayload.TOGGLE_INCLUDE -> {
                if (d != null) {
                    if (!r.toggleInclude(d)) {
                        player.displayClientMessage(Component.translatable("horonet.net.ip_taken", r.address(d.ip)), true);
                    }
                }
            }
            case RouterActionPayload.ADD_PLAYER -> {
                if (r.allowed().size() < 64 && player.getServer() != null) {
                    ServerPlayer target = player.getServer().getPlayerList().getPlayerByName(text);
                    if (target == null) {
                        player.displayClientMessage(Component.translatable("horonet.net.player_offline", text), true);
                    } else {
                        r.allow(target.getUUID(), target.getGameProfile().getName());
                    }
                }
            }
            case RouterActionPayload.REMOVE_PLAYER -> {
                {
                    r.disallow(text);
                }
            }
            case RouterActionPayload.SET_OPEN -> {
                {
                    r.setOpen(a.value() != 0);
                }
            }
            default -> { }
        }
        r.scan(); // e.g. a device included again gets its DHCP address at once
        PacketDistributor.sendToPlayer(player, sync(player, r));
    }
}
