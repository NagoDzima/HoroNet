package io.github.horonet.net.cli;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.annotation.Nullable;

/**
 * Interface names as typed: {@code GigabitEthernet0/1}, {@code Gi0/1}, {@code g0/1.10}, {@code FastEthernet0/3},
 * {@code Fa0/3}, {@code f0/3}, {@code Vlan1}, {@code vlan 1} (joined by the parser). Any prefix of the type word.
 */
record IfName(char type, int port, int sub) {
    static final char GI = 'g';
    static final char FA = 'f';
    static final char VLAN = 'v';

    private static final Pattern P = Pattern.compile("([a-z]+)([0-9].*)");
    private static final Pattern SLOT = Pattern.compile("0/([0-9]{1,2})(?:\\.([0-9]{1,4}))?");

    @Nullable
    static IfName parse(String text) {
        Matcher m = P.matcher(text.toLowerCase(Locale.ROOT).replace(" ", ""));
        if (!m.matches()) {
            return null;
        }
        String word = m.group(1);
        String rest = m.group(2);
        if ("gigabitethernet".startsWith(word)) {
            Matcher s = SLOT.matcher(rest);
            if (!s.matches()) {
                return null;
            }
            return new IfName(GI, Integer.parseInt(s.group(1)), s.group(2) == null ? 0 : Integer.parseInt(s.group(2)));
        }
        if ("fastethernet".startsWith(word)) {
            Matcher s = SLOT.matcher(rest);
            if (!s.matches() || s.group(2) != null) {
                return null;
            }
            return new IfName(FA, Integer.parseInt(s.group(1)), 0);
        }
        if ("vlan".startsWith(word) && rest.matches("[0-9]{1,4}")) {
            return new IfName(VLAN, Integer.parseInt(rest), 0);
        }
        return null;
    }

    /** Full IOS name of a short one ("Gi0/1.10" -> "GigabitEthernet0/1.10"). */
    static String longName(String shortName) {
        if (shortName.startsWith("Gi")) {
            return "GigabitEthernet" + shortName.substring(2);
        }
        if (shortName.startsWith("Fa")) {
            return "FastEthernet" + shortName.substring(2);
        }
        if (shortName.startsWith("Eth")) {
            return "Ethernet" + shortName.substring(3);
        }
        if (shortName.startsWith("Wlan")) {
            return "Wireless" + shortName.substring(4);
        }
        return shortName;
    }

    String display() {
        return switch (type) {
            case GI -> sub == 0 ? "GigabitEthernet0/" + port : "GigabitEthernet0/" + port + "." + sub;
            case FA -> "FastEthernet0/" + port;
            default -> "Vlan" + port;
        };
    }
}
