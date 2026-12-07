package io.github.horonet.net;

import io.github.horonet.Config;
import io.github.horonet.HoroNet;
import io.github.horonet.net.cli.Cli;
import io.github.horonet.net.cli.CliResult;
import io.github.horonet.net.engine.HostStatus;
import io.github.horonet.net.engine.NetEngine;
import io.github.horonet.network.CliOutputPayload;
import io.github.horonet.network.DeviceCommandPayload;
import io.github.horonet.network.DeviceSyncPayload;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * Server side of device screens: opening (permission check + {@link DeviceSyncPayload}), command lines from
 * clients ({@link DeviceCommandPayload} -> permission / password -> {@link Cli#exec} -> output + fresh sync),
 * and the sneak-click status line.
 */
@EventBusSubscriber(modid = HoroNet.MODID)
public final class DeviceUi {
    /** Sent by the scenario controller's device window to open its rules screen. */
    public static final String OPEN_RULES = "::open-rules";
    /** At most this many command lines per player per second. */
    public static final int MAX_LINES_PER_SECOND = 20;
    private static final Map<UUID, long[]> FLOOD = new HashMap<>();

    private DeviceUi() {}

    // ------------------------------------------------------------------ opening

    /** Right-click on a device: opens its screen if allowed (or the password prompt when it has one). */
    public static void open(ServerPlayer player, NetDeviceBlockEntity be) {
        if (be.owner() == null) {
            be.setOwner(player); // placed by an older version: the first player to open it claims it
        }
        if (!be.canConfigure(player) && !be.hasConsolePassword()) {
            player.displayClientMessage(Component.translatable("horonet.device.owner_only", be.ownerName()), true);
            return;
        }
        sync(player, be, true);
    }

    /** Sends the device's data; open = open the screen, otherwise only refresh. */
    public static void sync(ServerPlayer player, NetDeviceBlockEntity be, boolean open) {
        PacketDistributor.sendToPlayer(player,
                new DeviceSyncPayload(be.getBlockPos(), be.kind().ordinal(), open, be.toSync(player)));
    }

    /** Opens (or refreshes) the player's tablet Desktop. */
    public static void syncTablet(ServerPlayer player, boolean open) {
        TabletHost tablet = TabletHost.of(player);
        PacketDistributor.sendToPlayer(player, new DeviceSyncPayload(DeviceSyncPayload.TABLET_POS,
                Kind.TABLET.ordinal(), open, tablet.toSync()));
    }

    /** Sneak + right-click with an empty hand: hostname, address or the reason it has none. */
    public static void showStatus(ServerPlayer player, NetDeviceBlockEntity be) {
        if (!(be.getLevel() instanceof ServerLevel sl)) {
            return;
        }
        HostStatus st = NetEngine.of(sl).status(be);
        Component line;
        if (st.ip() != 0 && st.usable()) {
            line = Component.translatable("horonet.device.status.ip", be.hostname(),
                    io.github.horonet.net.Ip.cidr(st.ip(), st.prefix()));
        } else if (!st.reason().isEmpty()) {
            line = Component.translatable("horonet.device.status.reason", be.hostname(),
                    Component.translatable(st.reason()));
        } else {
            line = Component.translatable("horonet.device.status.up", be.hostname());
        }
        player.displayClientMessage(line, true);
    }

    // ------------------------------------------------------------------ commands

    private static boolean flooded(ServerPlayer player) {
        long now = player.level().getGameTime();
        long[] w = FLOOD.computeIfAbsent(player.getUUID(), k -> new long[] {now, 0});
        if (now - w[0] >= 20 || now < w[0]) {
            w[0] = now;
            w[1] = 0;
        }
        return ++w[1] > MAX_LINES_PER_SECOND;
    }

    /** A command line arrived (server thread). */
    public static void handle(ServerPlayer player, DeviceCommandPayload p) {
        if (flooded(player)) {
            return;
        }
        String line = io.github.horonet.net.config.Text.clean(p.line(), DeviceCommandPayload.MAX_LINE);
        if (p.tablet()) {
            TabletHost tablet = TabletHost.find(player);
            if (tablet == null) {
                reply(player, p, ">", List.of("% No tablet"));
                return;
            }
            CliResult r = Cli.exec(player, tablet, line);
            reply(player, p, r.prompt(), r.lines());
            syncTablet(player, false);
            return;
        }
        if (!player.level().isLoaded(p.pos())
                || !(player.level().getBlockEntity(p.pos()) instanceof NetDeviceBlockEntity be)) {
            return;
        }
        double range = Config.SERVER.openRange.get();
        if (player.distanceToSqr(Vec3.atCenterOf(p.pos())) > range * range) {
            return;
        }
        if (!be.canConfigure(player)) {
            // the only thing a locked device takes is its console password
            if (be.unlock(player, line)) {
                reply(player, p, "", List.of("Password OK"));
                sync(player, be, false);
            } else {
                reply(player, p, "Password:", List.of("% Bad passwords"));
            }
            return;
        }
        if (OPEN_RULES.equals(line) && be instanceof io.github.horonet.scenario.ScenarioBlockEntity) {
            io.github.horonet.scenario.ScenarioActions.open(player, be.getBlockPos());
            return;
        }
        CliResult r = Cli.exec(player, be, line);
        reply(player, p, r.prompt(), r.lines());
        if (!be.isRemoved()) {
            sync(player, be, false);
        }
    }

    private static void reply(ServerPlayer player, DeviceCommandPayload p, String prompt, List<String> lines) {
        PacketDistributor.sendToPlayer(player, new CliOutputPayload(p.pos(), p.tablet(), prompt, lines));
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        FLOOD.remove(event.getEntity().getUUID());
    }
}
