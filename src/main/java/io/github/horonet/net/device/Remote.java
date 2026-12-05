package io.github.horonet.net.device;

import io.github.horonet.net.NetHost;
import io.github.horonet.net.Proto;
import io.github.horonet.net.engine.NetEngine;
import io.github.horonet.net.engine.Resolution;
import io.github.horonet.net.engine.TraceResult;
import javax.annotation.Nullable;
import net.minecraft.server.level.ServerLevel;

/**
 * Finds a device by IP or DNS name as seen from another device, and checks that the protocol gets there and back.
 * Used by the scenario controller (TELEMETRY / CONTROL / STORAGE), the terminal's mapped storages and the
 * {@code control} command of PCs / tablets. Server thread only.
 */
public final class Remote {
    private Remote() {}

    /**
     * The device found, or why not: reason is a lang key ({@code horonet.net.unreachable.*}) and detail its extra
     * text (ACL name, router hostname) or "".
     */
    public record Found(@Nullable NetHost host, int ip, String reason, String detail) {
        public boolean ok() {
            return host != null;
        }

        static Found fail(String reason, String detail, int ip) {
            return new Found(null, ip, reason.isEmpty() ? TraceResult.HOST_DOWN : reason, detail);
        }

        /** Short English text of the failure for command lines ("acl_denied (R1)"). */
        public String shortReason() {
            return Remote.shortReason(reason, detail);
        }
    }

    /** Resolves target (IP literal or DNS name through from's DNS server) and checks proto reaches it both ways. */
    public static Found find(ServerLevel level, NetHost from, String target, Proto proto) {
        String t = target == null ? "" : target.trim();
        if (t.isEmpty()) {
            return Found.fail(TraceResult.NAME_NOT_FOUND, "", 0);
        }
        NetEngine engine = NetEngine.of(level);
        Resolution r = engine.resolve(from, t);
        if (!r.ok()) {
            return Found.fail(r.reason(), t, 0);
        }
        TraceResult tr = engine.reach(from, r.ip(), proto);
        if (!tr.ok() || tr.target() == null) {
            return Found.fail(tr.reason(), tr.detail(), r.ip());
        }
        return new Found(tr.target(), r.ip(), "", "");
    }

    /** "acl_denied (R1)" from a reason key and its detail. */
    public static String shortReason(String reason, String detail) {
        String k = reason == null ? "" : reason.substring(reason.lastIndexOf('.') + 1);
        return detail == null || detail.isEmpty() ? k : k + " (" + detail + ")";
    }
}
