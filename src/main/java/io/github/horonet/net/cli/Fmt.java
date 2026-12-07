package io.github.horonet.net.cli;

import io.github.horonet.net.Ip;
import io.github.horonet.net.engine.TraceResult;

/** Text helpers of the CLI: columns, English reason texts (CLI output is English like a real OS). */
final class Fmt {
    private Fmt() {}

    static String pad(String s, int w) {
        return s.length() >= w ? s : s + " ".repeat(w - s.length());
    }

    /** Pad, but always keep one space after the text. */
    static String col(String s, int w) {
        return s.length() >= w ? s + " " : s + " ".repeat(w - s.length());
    }

    static String right(String s, int w) {
        return s.length() >= w ? s : " ".repeat(w - s.length()) + s;
    }

    static String ip(int ip) {
        return ip == 0 ? "unassigned" : Ip.format(ip);
    }

    static String ipOr(int ip, String none) {
        return ip == 0 ? none : Ip.format(ip);
    }

    static String mask(int prefix) {
        return Ip.format(Ip.mask(prefix));
    }

    /** Game ticks as minutes text ("12 min"). */
    static String minutes(long ticks) {
        long m = Math.max(0, (ticks + 1199) / 1200);
        return m + " min";
    }

    /** English text of a reason lang key (engine / Wi-Fi), with its detail. */
    static String reason(String key, String detail) {
        String t = switch (key) {
            case TraceResult.NO_LINK -> "no link (cable unplugged or Wi-Fi not connected)";
            case TraceResult.NO_IP -> "no IP address";
            case TraceResult.NO_GATEWAY -> "no default gateway for a remote network";
            case TraceResult.ARP_FAILED -> "next hop " + detail + " does not answer ARP";
            case TraceResult.NO_ROUTE -> "no route to the destination" + (detail.isEmpty() ? "" : " on " + detail);
            case TraceResult.ACL_DENIED -> "blocked by access list" + (detail.isEmpty() ? "" : " (" + detail + ")");
            case TraceResult.TTL -> "TTL expired in transit (routing loop?)";
            case TraceResult.HOST_DOWN -> "destination host does not answer"
                    + (detail.equals("reply") ? " (the reply cannot come back)" : "");
            case TraceResult.SERVICE_OFF -> "the service is off on " + (detail.isEmpty() ? "the destination" : detail);
            case TraceResult.DUPLICATE -> "duplicate IP address - this interface is disabled";
            case TraceResult.NO_DNS -> "no DNS server configured or reachable";
            case TraceResult.NAME_NOT_FOUND -> "name not found";
            case TraceResult.NOT_IN_LEVEL -> "device is not part of the network right now";
            case "horonet.wifi.no_ssid" -> "no Wi-Fi network chosen";
            case "horonet.wifi.not_found" -> "Wi-Fi network not found in range";
            case "horonet.wifi.auth_failed" -> "Wi-Fi authentication failed (wrong key)";
            case "horonet.wifi.chain_too_long" -> "too many repeaters in a row (4 at most)";
            default -> key.isEmpty() ? "ok" : key;
        };
        return t;
    }

    /** "0200.ab12.cd34" -> "02-00-ab-12-cd-34" (Windows arp -a style). */
    static String dashMac(String cisco) {
        String h = cisco.replace(".", "");
        StringBuilder b = new StringBuilder();
        for (int i = 0; i + 1 < h.length(); i += 2) {
            if (i > 0) {
                b.append('-');
            }
            b.append(h, i, i + 2);
        }
        return b.toString();
    }

    /** Type-7-looking obfuscation for show running-config (never the real secret). */
    static String hidden(String secret) {
        int h = secret.hashCode() * 31 + secret.length();
        return String.format("08%08X%04X", h, secret.length() * 2741 & 0xFFFF);
    }
}
