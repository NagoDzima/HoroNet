package io.github.horonet.net.cli;

import io.github.horonet.net.Ip;
import io.github.horonet.net.Kind;
import io.github.horonet.net.NetDeviceBlockEntity;
import io.github.horonet.net.NetHost;
import io.github.horonet.net.Proto;
import io.github.horonet.net.engine.HostStatus;
import io.github.horonet.net.engine.Hop;
import io.github.horonet.net.engine.NetEngine;
import io.github.horonet.net.engine.Resolution;
import io.github.horonet.net.engine.TraceResult;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import javax.annotation.Nullable;

/** ping / traceroute / nslookup in Windows and IOS flavours, computed instantly from engine traces. */
final class Diag {
    private Diag() {}

    /** Router hops of a path, each router once (its first, i.e. ingress, address). Source excluded. */
    static List<Hop> routerPath(List<Hop> hops) {
        List<Hop> out = new ArrayList<>();
        String lastName = null;
        for (int i = 1; i < hops.size(); i++) {
            Hop h = hops.get(i);
            if (h.hostname().equals(lastName) || h.ip() == 0) {
                continue;
            }
            lastName = h.hostname();
            out.add(h);
        }
        return out;
    }

    private static int routers(List<Hop> hops) {
        int n = 0;
        for (Hop h : routerPath(hops)) {
            if (h.kind().isRouter()) {
                n++;
            }
        }
        return n;
    }

    /** A believable round trip in ms: routers and Wi-Fi add a little. */
    private static int rtt(Ctx c, List<Hop> hops, int attempt) {
        int ms = routers(hops);
        HostStatus st = c.engine().status(c.host);
        if (st.wireless()) {
            ms += 2 + attempt % 3;
        }
        return ms;
    }

    /** Resolves a target; prints the failure in Windows (win) or IOS style and returns 0. */
    static int resolve(Ctx c, String target, boolean win) {
        OptionalInt lit = Ip.parse(target);
        if (lit.isPresent()) {
            return lit.getAsInt();
        }
        Resolution r = c.engine().resolve(c.host, target);
        if (r.ok()) {
            return r.ip();
        }
        if (win) {
            c.p("Ping request could not find host " + target + ". Please check the name and try again.");
        } else {
            int dns = c.engine().status(c.host).dns();
            c.p("Translating \"" + target + "\"...domain server (" + (dns == 0 ? "255.255.255.255" : Ip.format(dns)) + ")");
            c.p("% Unrecognized host or address, or protocol not running.");
        }
        return 0;
    }

    // ================================================================== Windows

    static void pingWin(Ctx c, String target, int count) {
        int ip = resolve(c, target, true);
        if (ip == 0) {
            return;
        }
        NetEngine e = c.engine();
        boolean named = Ip.parse(target).isEmpty();
        c.blank();
        c.p("Pinging " + (named ? target + " [" + Ip.format(ip) + "]" : Ip.format(ip)) + " with 32 bytes of data:");
        int received = 0;
        int ok = 0;
        int min = Integer.MAX_VALUE;
        int max = 0;
        int sum = 0;
        TraceResult lastFail = null;
        int srcIp = e.status(c.host).ip();
        for (int i = 0; i < count; i++) {
            TraceResult r = e.reach(c.host, ip, Proto.ICMP);
            if (r.ok()) {
                int ms = rtt(c, r.hops(), i);
                NetHost t = r.target();
                int ttl = (t != null && (t.kind().isRouter() || t.kind().isSwitch()) ? 255 : 128) - routers(r.hops());
                c.p("Reply from " + Ip.format(ip) + ": bytes=32 " + (ms == 0 ? "time<1ms" : "time=" + ms + "ms") + " TTL=" + ttl);
                received++;
                ok++;
                min = Math.min(min, ms);
                max = Math.max(max, ms);
                sum += ms;
                continue;
            }
            lastFail = r;
            String line = winFailure(r, srcIp);
            if (line.startsWith("Reply")) {
                received++;
            }
            c.p(line);
            if (line.startsWith("PING:")) {
                count = i + 1;
                break;
            }
        }
        c.blank();
        c.p("Ping statistics for " + Ip.format(ip) + ":");
        int lost = count - received;
        c.p("    Packets: Sent = " + count + ", Received = " + received + ", Lost = " + lost + " ("
                + (count == 0 ? 0 : lost * 100 / count) + "% loss),");
        if (ok > 0) {
            c.p("Approximate round trip times in milli-seconds:");
            c.p("    Minimum = " + min + "ms, Maximum = " + max + "ms, Average = " + sum / ok + "ms");
        }
        if (lastFail != null && ok == 0) {
            c.blank();
            c.p("Diagnosis: " + Fmt.reason(lastFail.reason(), lastFail.detail()));
        }
    }

    private static String winFailure(TraceResult r, int srcIp) {
        String reason = r.reason();
        List<Hop> path = routerPath(r.hops());
        String last = path.isEmpty() ? Fmt.ipOr(srcIp, "0.0.0.0") : Ip.format(path.get(path.size() - 1).ip());
        boolean local = path.isEmpty();
        return switch (reason) {
            case TraceResult.NO_LINK, TraceResult.NO_IP, TraceResult.DUPLICATE, TraceResult.NOT_IN_LEVEL ->
                    "PING: transmit failed. General failure.";
            case TraceResult.NO_GATEWAY -> "PING: transmit failed. General failure.";
            case TraceResult.ARP_FAILED, TraceResult.NO_ROUTE, TraceResult.ACL_DENIED ->
                    "Reply from " + last + ": Destination host unreachable.";
            case TraceResult.HOST_DOWN -> local && !"reply".equals(r.detail())
                    ? "Reply from " + Fmt.ipOr(srcIp, "0.0.0.0") + ": Destination host unreachable." : "Request timed out.";
            case TraceResult.TTL -> "Reply from " + last + ": TTL expired in transit.";
            default -> "Request timed out.";
        };
    }

    static void tracertWin(Ctx c, String target) {
        int ip = resolve(c, target, true);
        if (ip == 0) {
            return;
        }
        boolean named = Ip.parse(target).isEmpty();
        c.blank();
        c.p("Tracing route to " + (named ? target + " [" + Ip.format(ip) + "]" : Ip.format(ip)));
        c.p("over a maximum of 30 hops:");
        c.blank();
        NetEngine e = c.engine();
        TraceResult r = e.reach(c.host, ip, Proto.ICMP);
        List<Hop> path;
        TraceResult fail = null;
        if (r.ok()) {
            path = routerPath(r.hops());
        } else {
            fail = r;
            TraceResult one = e.trace(c.host, ip, Proto.ICMP);
            path = routerPath(one.hops());
            if (one.ok() && !path.isEmpty()) {
                path = path.subList(0, path.size() - 1); // the destination never answers
            } else if (!one.ok()) {
                fail = one;
            }
        }
        int n = 0;
        for (Hop h : path) {
            n++;
            int ms = Math.max(0, n - 1);
            String t = ms == 0 ? "  <1 ms" : Fmt.right(ms + " ms", 7);
            c.p(Fmt.right(String.valueOf(n), 3) + "  " + t + "  " + t + "  " + t + "  " + Ip.format(h.ip()));
        }
        if (fail != null) {
            for (int i = 0; i < 3; i++) {
                n++;
                c.p(Fmt.right(String.valueOf(n), 3) + "     *        *        *     Request timed out.");
            }
            c.blank();
            c.p("Diagnosis: " + Fmt.reason(fail.reason(), fail.detail()));
            return;
        }
        c.blank();
        c.p("Trace complete.");
    }

    static void nslookup(Ctx c, String name) {
        NetEngine e = c.engine();
        int dns = e.status(c.host).dns();
        NetHost server = dns == 0 ? null : e.findByIp(c.host, dns);
        String serverName = server == null ? "UnKnown" : server.hostname();
        if (dns == 0) {
            c.p("*** Default servers are not available");
            c.p("Server:  UnKnown");
            c.p("Address:  127.0.0.1");
            c.blank();
            c.p("*** UnKnown can't find " + name + ": No response from server");
            return;
        }
        c.p("Server:  " + serverName);
        c.p("Address:  " + Ip.format(dns));
        c.blank();
        OptionalInt lit = Ip.parse(name);
        if (lit.isPresent()) {
            String found = reverse(c, dns, lit.getAsInt());
            if (found == null) {
                c.p("*** " + serverName + " can't find " + name + ": Non-existent domain");
            } else {
                c.p("Name:    " + found);
                c.p("Address:  " + name);
            }
            return;
        }
        Resolution r = e.resolve(c.host, name);
        if (r.ok()) {
            c.p("Name:    " + name.toLowerCase(java.util.Locale.ROOT));
            c.p("Address:  " + Ip.format(r.ip()));
        } else if (TraceResult.NAME_NOT_FOUND.equals(r.reason())) {
            c.p("*** " + serverName + " can't find " + name + ": Non-existent domain");
        } else {
            c.p("DNS request timed out.");
            c.p("    timeout was 2 seconds.");
            c.p("*** Request to " + serverName + " timed-out");
            c.p("Diagnosis: " + Fmt.reason(r.reason(), ""));
        }
    }

    /** PTR-like lookup: the first record of the DNS server that points at ip (needs DNS reach). */
    @Nullable
    private static String reverse(Ctx c, int dns, int ip) {
        TraceResult r = c.engine().reach(c.host, dns, Proto.DNS);
        if (!r.ok() || r.target() == null) {
            return null;
        }
        NetDeviceBlockEntity be = r.target().device();
        if (be == null || be.dns == null) {
            return null;
        }
        for (Map.Entry<String, Integer> rec : be.dns.records.entrySet()) {
            if (rec.getValue() == ip) {
                return rec.getKey();
            }
        }
        return null;
    }

    // ================================================================== IOS

    static void pingIos(Ctx c, String target, int count) {
        int ip = resolve(c, target, false);
        if (ip == 0) {
            return;
        }
        c.p("Type escape sequence to abort.");
        c.p("Sending " + count + ", 100-byte ICMP Echos to " + Ip.format(ip) + ", timeout is 2 seconds:");
        StringBuilder marks = new StringBuilder();
        int ok = 0;
        int min = Integer.MAX_VALUE;
        int max = 0;
        int sum = 0;
        TraceResult fail = null;
        NetEngine e = c.engine();
        for (int i = 0; i < count; i++) {
            TraceResult r = e.reach(c.host, ip, Proto.ICMP);
            if (r.ok()) {
                int ms = rtt(c, r.hops(), i);
                marks.append('!');
                ok++;
                min = Math.min(min, ms);
                max = Math.max(max, ms);
                sum += ms;
            } else {
                fail = r;
                boolean unreachable = switch (r.reason()) {
                    case TraceResult.NO_ROUTE, TraceResult.ACL_DENIED -> true;
                    default -> false;
                };
                marks.append(unreachable ? 'U' : '.');
            }
        }
        c.p(marks.toString());
        c.p("Success rate is " + (ok * 100 / Math.max(1, count)) + " percent (" + ok + "/" + count + ")"
                + (ok > 0 ? ", round-trip min/avg/max = " + min + "/" + sum / ok + "/" + max + " ms" : ""));
        if (fail != null && ok < count) {
            c.p("% " + Fmt.reason(fail.reason(), fail.detail()));
        }
    }

    static void traceIos(Ctx c, String target) {
        int ip = resolve(c, target, false);
        if (ip == 0) {
            return;
        }
        c.p("Type escape sequence to abort.");
        c.p("Tracing the route to " + Ip.format(ip));
        c.blank();
        NetEngine e = c.engine();
        TraceResult r = e.reach(c.host, ip, Proto.ICMP);
        List<Hop> path;
        TraceResult fail = null;
        if (r.ok()) {
            path = routerPath(r.hops());
        } else {
            fail = r;
            TraceResult one = e.trace(c.host, ip, Proto.ICMP);
            path = routerPath(one.hops());
            if (one.ok() && !path.isEmpty()) {
                path = path.subList(0, path.size() - 1);
            } else if (!one.ok()) {
                fail = one;
            }
        }
        int n = 0;
        for (Hop h : path) {
            n++;
            int ms = n - 1;
            c.p(Fmt.right(String.valueOf(n), 3) + " " + Ip.format(h.ip()) + " " + ms + " msec " + ms + " msec "
                    + ms + " msec");
        }
        if (fail != null) {
            for (int i = 0; i < 3; i++) {
                n++;
                c.p(Fmt.right(String.valueOf(n), 3) + "  *    *    * ");
            }
            c.p("% " + Fmt.reason(fail.reason(), fail.detail()));
        }
    }

    /** Short "show ip" style summary of a host's NIC (small devices). */
    static void showIp(Ctx c) {
        HostStatus st = c.engine().status(c.host);
        Kind k = c.host.kind();
        String nic = k.isHost() ? k.portName(0, st.wireless()) : k.isRadio() ? "Eth0" : "-";
        c.p("Interface " + IfName.longName(nic) + (st.wireless() ? " (wireless, SSID \"" + st.ssid() + "\")" : "")
                + ", link " + (st.link() ? "up" : "down"));
        c.p("  Internet address ....... " + (st.ip() == 0 ? "unassigned" : Ip.cidr(st.ip(), st.prefix()))
                + " (" + st.source() + (st.usable() ? "" : ", not usable") + ")");
        c.p("  Subnet mask ............ " + (st.ip() == 0 ? "-" : Fmt.mask(st.prefix())));
        c.p("  Default gateway ........ " + Fmt.ipOr(st.gateway(), "-"));
        c.p("  DNS server ............. " + Fmt.ipOr(st.dns(), "-"));
        c.p("  MAC address ............ " + io.github.horonet.net.Mac.cisco(c.host.mac()));
        if (st.wireless()) {
            c.p("  Access point ........... " + (st.apName() == null ? "-" : st.apName() + " (signal "
                    + Math.round(st.signal() * 100) + "%)"));
        }
        if (!st.reason().isEmpty()) {
            c.p("  Problem ................ " + Fmt.reason(st.reason(), ""));
        }
    }
}
