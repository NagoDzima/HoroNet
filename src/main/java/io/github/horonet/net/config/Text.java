package io.github.horonet.net.config;

import java.util.regex.Pattern;

/** String validation shared by all config sections (and by the CLI). */
public final class Text {
    /** Hostnames: letters, digits, '-', 1..24 characters (Cisco allows more, but they must fit the GUIs). */
    public static final Pattern HOSTNAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9-]{0,23}");
    /** DNS names: labels of [a-z0-9-]{1,24}, optionally dotted, 64 characters at most. */
    public static final Pattern DNS_NAME = Pattern.compile("[a-z0-9-]{1,24}(\\.[a-z0-9-]{1,24}){0,3}");
    /** ACL names (named lists) and pool names. */
    public static final Pattern NAME = Pattern.compile("[A-Za-z0-9_-]{1,24}");
    public static final int MAX_SSID = 32;
    public static final int MIN_PSK = 8;
    public static final int MAX_PSK = 63;
    public static final int MAX_PASSWORD = 32;
    public static final int MAX_DESCRIPTION = 48;

    private Text() {}

    /** Drops control characters and cuts to max length. */
    public static String clean(String s, int max) {
        if (s == null) {
            return "";
        }
        StringBuilder b = new StringBuilder(Math.min(s.length(), max));
        for (int i = 0; i < s.length() && b.length() < max; i++) {
            char c = s.charAt(i);
            if (c >= 32 && c != 127 && c != '§') {
                b.append(c);
            }
        }
        return b.toString();
    }

    public static boolean validSsid(String s) {
        return s != null && !s.isEmpty() && s.length() <= MAX_SSID && clean(s, MAX_SSID).equals(s);
    }

    public static boolean validPsk(String s) {
        return s != null && s.length() >= MIN_PSK && s.length() <= MAX_PSK && clean(s, MAX_PSK).equals(s);
    }

    public static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }
}
