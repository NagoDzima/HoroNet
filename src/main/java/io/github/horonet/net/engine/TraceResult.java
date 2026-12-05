package io.github.horonet.net.engine;

import io.github.horonet.net.NetHost;
import java.util.List;
import javax.annotation.Nullable;

/**
 * Result of {@link NetEngine#trace}: hops from the source (first) on; on success the device reached.
 * reason is a lang key ("" on success), e.g. {@code horonet.net.unreachable.no_route}; detail is extra text for
 * it (ACL name, router hostname) or "".
 */
public record TraceResult(boolean ok, String reason, String detail, List<Hop> hops, @Nullable NetHost target) {
    public static final String PREFIX = "horonet.net.unreachable.";
    public static final String NO_LINK = PREFIX + "no_link";
    public static final String NO_IP = PREFIX + "no_ip";
    public static final String NO_GATEWAY = PREFIX + "no_gateway";
    public static final String ARP_FAILED = PREFIX + "arp_failed";
    public static final String NO_ROUTE = PREFIX + "no_route";
    public static final String ACL_DENIED = PREFIX + "acl_denied";
    public static final String TTL = PREFIX + "ttl";
    public static final String HOST_DOWN = PREFIX + "host_down";
    public static final String SERVICE_OFF = PREFIX + "service_off";
    public static final String DUPLICATE = PREFIX + "duplicate";
    public static final String NO_DNS = PREFIX + "no_dns";
    public static final String NAME_NOT_FOUND = PREFIX + "name_not_found";
    public static final String NOT_IN_LEVEL = PREFIX + "not_in_level";

    static TraceResult fail(String reason, String detail, List<Hop> hops) {
        return new TraceResult(false, reason, detail, List.copyOf(hops), null);
    }
}
