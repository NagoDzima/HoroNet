package io.github.horonet.net;

import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;

/** 48-bit MAC addresses (kept in the low bits of a long). */
public final class Mac {
    private Mac() {}

    /** A new locally-administered address: 02:00:xx:xx:xx:xx. */
    public static long generate() {
        long rnd = ThreadLocalRandom.current().nextLong() & 0xFFFFFFFFL;
        if (rnd == 0) {
            rnd = 1;
        }
        return 0x0200_0000_0000L | rnd;
    }

    /** Cisco format: "0200.ab12.cd34". */
    public static String cisco(long mac) {
        String h = hex12(mac);
        return h.substring(0, 4) + "." + h.substring(4, 8) + "." + h.substring(8, 12);
    }

    /** Windows / Linux format: "02:00:AB:12:CD:34". */
    public static String colon(long mac) {
        String h = hex12(mac).toUpperCase(Locale.ROOT);
        StringBuilder b = new StringBuilder(17);
        for (int i = 0; i < 12; i += 2) {
            if (i > 0) {
                b.append(':');
            }
            b.append(h, i, i + 2);
        }
        return b.toString();
    }

    /** Last 4 hex digits, used in default hostnames. */
    public static String shortId(long mac) {
        return hex12(mac).substring(8);
    }

    private static String hex12(long mac) {
        String s = Long.toHexString(mac & 0xFFFF_FFFF_FFFFL);
        return "0".repeat(12 - s.length()) + s;
    }
}
