package io.github.horonet.net;

import java.util.OptionalInt;

/**
 * IPv4 helpers. Addresses are packed into an int (big-endian: 10.0.0.1 = 0x0A000001); 0 means "none".
 * Masks are handled as prefix lengths; {@link #mask(int)} / {@link #prefixOf(int)} convert.
 */
public final class Ip {
    public static final int NONE = 0;
    /** 169.254.0.0/16, shown when a DHCP client got no lease. */
    public static final int APIPA_NET = 0xA9FE0000;

    private Ip() {}

    public static int pack(int a, int b, int c, int d) {
        return (a & 255) << 24 | (b & 255) << 16 | (c & 255) << 8 | (d & 255);
    }

    /** Dotted quad, e.g. "192.168.1.10". */
    public static String format(int ip) {
        return (ip >>> 24) + "." + (ip >>> 16 & 255) + "." + (ip >>> 8 & 255) + "." + (ip & 255);
    }

    /** Parses a dotted quad strictly (four parts 0..255, digits only). */
    public static OptionalInt parse(String s) {
        if (s == null) {
            return OptionalInt.empty();
        }
        String[] parts = s.trim().split("\\.", -1);
        if (parts.length != 4) {
            return OptionalInt.empty();
        }
        int out = 0;
        for (String p : parts) {
            if (p.isEmpty() || p.length() > 3) {
                return OptionalInt.empty();
            }
            int v = 0;
            for (int i = 0; i < p.length(); i++) {
                char c = p.charAt(i);
                if (c < '0' || c > '9') {
                    return OptionalInt.empty();
                }
                v = v * 10 + (c - '0');
            }
            if (v > 255) {
                return OptionalInt.empty();
            }
            out = out << 8 | v;
        }
        return OptionalInt.of(out);
    }

    /** Netmask of a prefix length (0..32). */
    public static int mask(int prefix) {
        if (prefix <= 0) {
            return 0;
        }
        if (prefix >= 32) {
            return -1;
        }
        return -1 << (32 - prefix);
    }

    /** Prefix length of a contiguous netmask, or -1 if the mask is not contiguous. */
    public static int prefixOf(int mask) {
        int prefix = Integer.bitCount(mask);
        return mask(prefix) == mask ? prefix : -1;
    }

    /** Wildcard (inverse mask) of a prefix length, as used in ACLs. */
    public static int wildcard(int prefix) {
        return ~mask(prefix);
    }

    public static int network(int ip, int prefix) {
        return ip & mask(prefix);
    }

    public static int broadcast(int ip, int prefix) {
        return ip | ~mask(prefix);
    }

    public static boolean inSubnet(int ip, int net, int prefix) {
        return (ip & mask(prefix)) == (net & mask(prefix));
    }

    /** Matches ip against base/wildcard (ACL style: wildcard bits set = "don't care"). */
    public static boolean matchesWildcard(int ip, int base, int wildcard) {
        return (ip & ~wildcard) == (base & ~wildcard);
    }

    /** Is this a usable host address in its subnet (not the network or broadcast address)? */
    public static boolean isHostAddress(int ip, int prefix) {
        if (ip == 0 || prefix < 1 || prefix > 30) {
            return false;
        }
        return ip != network(ip, prefix) && ip != broadcast(ip, prefix);
    }

    public static boolean isApipa(int ip) {
        return (ip & 0xFFFF0000) == APIPA_NET;
    }

    /** The automatic 169.254.x.y address of a MAC (stable, never .0 or .255 in the last octet). */
    public static int apipa(long mac) {
        int x = (int) (mac >>> 8 & 0xFE) + 1;
        int y = (int) (mac & 0xFF) % 253 + 1;
        return APIPA_NET | x << 8 | y;
    }

    /** "192.168.1.0/24" style text. */
    public static String cidr(int ip, int prefix) {
        return format(ip) + "/" + prefix;
    }
}
