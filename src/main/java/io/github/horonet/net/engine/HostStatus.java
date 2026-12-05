package io.github.horonet.net.engine;

import javax.annotation.Nullable;

/**
 * Live state of a device's NIC (hosts) or management address (switch SVI). Routers: link = any interface up.
 * source: "static", "dhcp", "apipa" or "none". usable = the address can carry traffic (not APIPA / duplicate).
 * reason: lang key why it cannot talk ("" when fine). signal 0..1 for wireless (0 when not associated).
 */
public record HostStatus(boolean link, boolean wireless, int ip, int prefix, int gateway, int dns, String source,
                         boolean usable, double signal, String ssid, @Nullable String apName, String reason) {
    public static HostStatus none(String reason) {
        return new HostStatus(false, false, 0, 0, 0, 0, "none", false, 0, "", null, reason);
    }

    /** Signal as 0..4 bars. */
    public int bars() {
        return signal <= 0 ? 0 : Math.min(4, 1 + (int) (signal * 4));
    }
}
