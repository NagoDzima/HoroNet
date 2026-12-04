package io.github.horonet.network;

/**
 * IPv4 helpers for HoroNet's /24 networks. Inside a network every address shares the router's first three parts
 * (the subnet, "192.168.1"), so devices store only the last part (1..254, 0 = none); the screens show and accept
 * full addresses.
 */
public final class Ip {
    public static final String MASK = "255.255.255.0";

    private Ip() {}

    /** Parses "a.b.c.d" (each 0-255); null if it is not an address. */
    public static int[] parse(String s) {
        if (s == null || !s.strip().matches("\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}")) {
            return null;
        }
        String[] p = s.strip().split("\\.");
        int[] out = new int[4];
        for (int i = 0; i < 4; i++) {
            out[i] = Integer.parseInt(p[i]);
            if (out[i] > 255) {
                return null;
            }
        }
        return out;
    }

    /** The subnet ("a.b.c") of a full address. */
    public static String subnetOf(int[] a) {
        return a[0] + "." + a[1] + "." + a[2];
    }

    /**
     * The last part of a full address typed for a network with this subnet: 1..254, 0 for an empty field,
     * -1 if it is not an address, -2 if it is in another subnet, -3 if the last part is 0 or 255.
     */
    public static int octet(String full, String subnet) {
        if (full == null || full.isBlank()) {
            return 0;
        }
        int[] a = parse(full);
        if (a == null) {
            return -1;
        }
        if (!subnetOf(a).equals(subnet)) {
            return -2;
        }
        return a[3] >= 1 && a[3] <= 254 ? a[3] : -3;
    }

    /** "a.b.c.d", or "" when there is no subnet or no address. */
    public static String full(String subnet, int last) {
        return subnet == null || subnet.isEmpty() || last <= 0 ? "" : subnet + "." + last;
    }

    /** Packs up to four 0..255 values into one int (for the action packets). */
    public static int pack(int a, int b, int c, int d) {
        return (a & 0xFF) | (b & 0xFF) << 8 | (c & 0xFF) << 16 | (d & 0xFF) << 24;
    }

    public static int unpack(int v, int i) {
        return v >>> (8 * i) & 0xFF;
    }
}
