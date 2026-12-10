package io.github.horonet.net;

import java.util.Locale;
import javax.annotation.Nullable;

/** What a packet carries. ACL rules match on it; devices answer only the protocols of their kind. */
public enum Proto {
    ANY("ip"),
    ICMP("icmp"),
    DHCP("dhcp"),
    DNS("dns"),
    STORAGE("storage"),
    CONTROL("control"),
    TELEMETRY("telemetry"),
    MGMT("mgmt"),
    /** ME storage traffic: drives, terminals, buses and crafting blocks talking to their controller. */
    ME("me");

    private final String keyword;

    Proto(String keyword) {
        this.keyword = keyword;
    }

    /** The CLI keyword ("ip" for ANY). */
    public String keyword() {
        return keyword;
    }

    @Nullable
    public static Proto parse(String s) {
        String l = s.toLowerCase(Locale.ROOT);
        for (Proto p : values()) {
            if (p.keyword.equals(l) || p.name().toLowerCase(Locale.ROOT).equals(l)) {
                return p;
            }
        }
        return null;
    }

    public static Proto byOrdinal(int i) {
        Proto[] v = values();
        return i >= 0 && i < v.length ? v[i] : ANY;
    }
}
