package io.github.horonet.net.cli;

import io.github.horonet.HoroNet;
import io.github.horonet.net.NetDeviceBlockEntity;
import io.github.horonet.net.NetHost;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;

/**
 * Entry point of the device command line (server side): IOS-like for routers / switches, Windows-like for PCs /
 * tablets, small command sets for the rest (see docs/commands-0.14.md).
 *
 * <p>One session per player per device keeps the mode (and ssh / telnet sessions opened from a PC). A line that
 * starts with {@code ::} is a <b>batch</b>: the rest is split at {@code ;} (not inside {@code "double quotes"}) and
 * run in a fresh scratch session of the device's own interpreter (routers / switches start in privileged mode for
 * the owner; with an enable secret, other players start in user mode and must {@code enable} first), so GUIs can
 * send canonical
 * commands without disturbing the console session, e.g.
 * {@code ":: conf t; int g0/0; ip address 10.0.0.1 255.255.255.0; no shut"}.
 */
@EventBusSubscriber(modid = HoroNet.MODID)
public final class Cli {
    /** A session unused this long (10 minutes) starts over, like exec-timeout. */
    private static final org.slf4j.Logger LOGGER = com.mojang.logging.LogUtils.getLogger();
    private static final long IDLE_TICKS = 12000;
    private static final int MAX_SESSIONS = 4096;
    private static final Map<String, Session> SESSIONS = new HashMap<>();

    private Cli() {}

    private static String key(ServerPlayer player, NetHost device) {
        return player.getUUID() + "|" + player.level().dimension().location() + "|" + device.netKey();
    }

    public static CliResult exec(ServerPlayer player, NetHost device, String line) {
        if (line.startsWith("::")) {
            return batch(player, device, line.substring(2));
        }
        String k = key(player, device);
        long now = player.level().getGameTime();
        Session s = SESSIONS.get(k);
        if (s == null || now - s.lastUsed > IDLE_TICKS || now < s.lastUsed || s.base().host != device
                && !(device instanceof io.github.horonet.net.TabletHost)) {
            if (SESSIONS.size() >= MAX_SESSIONS) {
                SESSIONS.clear();
            }
            s = new Session(Shell.create(device, null));
            SESSIONS.put(k, s);
        }
        s.lastUsed = now;
        List<String> out = new ArrayList<>();
        // a remote device that vanished closes its connection
        while (s.depth() > 1 && gone(s.top().host)) {
            Shell dead = s.pop();
            out.add("[Connection to " + dead.host.hostname() + " closed by foreign host]");
        }
        Shell sh = s.top();
        Ctx c = new Ctx(player, s, sh, out);
        try {
            if (sh.pending != Shell.Pending.NONE) {
                sh.password(c, line);
            } else if (!line.isBlank()) {
                sh.exec(c, line.stripTrailing());
            }
        } catch (RuntimeException e) {
            LOGGER.error("HoroNet CLI failed on '{}'", line, e);
            c.p("% Internal error");
        }
        // shells close themselves (exit from a remote session, too many bad passwords)
        while (s.top().closed && s.depth() > 1) {
            Shell dead = s.pop();
            if (dead.remote()) {
                out.add("");
                out.add("[Connection to " + dead.host.hostname() + " closed by foreign host]");
            }
        }
        if (s.top().closed) {
            s.top().closed = false;
        }
        return new CliResult(s.top().shownPrompt(), List.copyOf(out));
    }

    private static boolean gone(NetHost host) {
        NetDeviceBlockEntity be = host.device();
        return be != null && be.isRemoved();
    }

    /** "::a; b; c" -> run each part in a scratch session; the prompt of the real session is kept. */
    private static CliResult batch(ServerPlayer player, NetHost device, String body) {
        if (body.strip().endsWith("/raw")) {
            // screen refreshes (Desktop network list / map): background checks, no ACL hit counting
            return io.github.horonet.net.engine.NetEngine.quietly(player.serverLevel(),
                    () -> runBatch(player, device, body));
        }
        return runBatch(player, device, body);
    }

    /** Does the batch start in privileged mode? Not for a non-owner when an enable secret is set. */
    private static boolean batchPrivileged(ServerPlayer player, NetHost device) {
        NetDeviceBlockEntity be = device.device();
        if (be == null) {
            return true;
        }
        String secret = be.router != null ? be.router.enableSecret : be.sw != null ? be.sw.enableSecret : "";
        return secret.isEmpty() || be.isOwner(player);
    }

    /** Splits a batch at ';' outside "double quotes" (a backslash escapes the next character inside quotes). */
    static List<String> splitBatch(String body) {
        List<String> parts = new ArrayList<>();
        StringBuilder b = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < body.length(); i++) {
            char ch = body.charAt(i);
            if (quoted && ch == '\\' && i + 1 < body.length()) {
                b.append(ch).append(body.charAt(++i));
                continue;
            }
            if (ch == '"') {
                quoted = !quoted;
            } else if (ch == ';' && !quoted) {
                parts.add(b.toString());
                b.setLength(0);
                continue;
            }
            b.append(ch);
        }
        parts.add(b.toString());
        return parts;
    }

    private static CliResult runBatch(ServerPlayer player, NetHost device, String body) {
        Shell sh = Shell.create(device, null);
        if (sh instanceof IosShell ios && batchPrivileged(player, device)) {
            ios.privileged();
        }
        Session scratch = new Session(sh);
        List<String> out = new ArrayList<>();
        for (String part : splitBatch(body)) {
            String l = part.strip();
            if (l.isEmpty()) {
                continue;
            }
            Shell top = scratch.top();
            Ctx c = new Ctx(player, scratch, top, out);
            try {
                if (top.pending != Shell.Pending.NONE) {
                    top.password(c, l);
                } else {
                    top.exec(c, l);
                }
            } catch (RuntimeException e) {
                LOGGER.error("HoroNet CLI batch failed on '{}'", l, e);
                c.p("% Internal error");
            }
            if (out.size() >= Ctx.MAX_LINES) {
                break;
            }
        }
        if (sh instanceof IosShell ios) {
            ios.leaveConfig(new Ctx(player, scratch, sh, new ArrayList<>()));
        }
        Session real = SESSIONS.get(key(player, device));
        String prompt = real != null ? real.top().shownPrompt() : Shell.create(device, null).shownPrompt();
        return new CliResult(prompt, List.copyOf(out));
    }

    /** The player left / closed the console: drop their session for this device. */
    public static void close(ServerPlayer player, NetHost device) {
        SESSIONS.remove(key(player, device));
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        String prefix = event.getEntity().getUUID() + "|";
        for (Iterator<String> it = SESSIONS.keySet().iterator(); it.hasNext(); ) {
            if (it.next().startsWith(prefix)) {
                it.remove();
            }
        }
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        SESSIONS.clear();
    }
}
