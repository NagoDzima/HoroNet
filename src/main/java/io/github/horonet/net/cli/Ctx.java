package io.github.horonet.net.cli;

import io.github.horonet.net.NetDeviceBlockEntity;
import io.github.horonet.net.NetHost;
import io.github.horonet.net.engine.NetEngine;
import java.util.List;
import javax.annotation.Nullable;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/** Everything one command line works with: who, on which device, in which shell, and the output. */
final class Ctx {
    static final int MAX_LINES = 200;
    static final int MAX_WIDTH = 120;

    final ServerPlayer player;
    final Session session;
    final Shell shell;
    final NetHost host;
    final List<String> out;
    private boolean truncated;

    Ctx(ServerPlayer player, Session session, Shell shell, List<String> out) {
        this.player = player;
        this.session = session;
        this.shell = shell;
        this.host = shell.host;
        this.out = out;
    }

    ServerLevel level() {
        NetDeviceBlockEntity be = host.device();
        if (be != null && be.getLevel() instanceof ServerLevel sl) {
            return sl;
        }
        return player.serverLevel();
    }

    NetEngine engine() {
        return NetEngine.of(level());
    }

    long now() {
        return level().getGameTime();
    }

    @Nullable
    NetDeviceBlockEntity be() {
        return host.device();
    }

    /** Prints a line (long lines are wrapped, the reply is capped at {@link #MAX_LINES}). */
    void p(String line) {
        if (out.size() >= MAX_LINES) {
            if (!truncated) {
                truncated = true;
                out.set(MAX_LINES - 1, " --More-- (output truncated)");
            }
            return;
        }
        String l = line;
        while (l.length() > MAX_WIDTH) {
            out.add(l.substring(0, MAX_WIDTH));
            l = l.substring(MAX_WIDTH);
            if (out.size() >= MAX_LINES) {
                return;
            }
        }
        out.add(l);
    }

    void p(List<String> lines) {
        for (String l : lines) {
            p(l);
        }
    }

    void blank() {
        p("");
    }

    /** Adds an event log line (saved, not a topology change). */
    void log(String text) {
        host.log().add(now(), text);
        host.dataChanged();
    }

    /** Config changed: save and rebuild the network. */
    void changed() {
        host.configChanged();
    }

    /** "console" or "vty0 (10.0.0.5)". */
    String origin() {
        return shell.vtyFrom == null ? "console by " + player.getGameProfile().getName() : "vty0 (" + shell.vtyFrom + ")";
    }
}
