package io.github.horonet.net.cli;

import io.github.horonet.net.EventLog;
import io.github.horonet.net.Ip;
import io.github.horonet.net.Kind;
import io.github.horonet.net.Mac;
import io.github.horonet.net.NetDeviceBlockEntity;
import io.github.horonet.net.NetHost;
import io.github.horonet.net.Proto;
import io.github.horonet.net.config.HostConfig;
import io.github.horonet.net.engine.ArpEntry;
import io.github.horonet.net.engine.HostStatus;
import io.github.horonet.net.engine.LinkInfo;
import io.github.horonet.net.engine.NetEngine;
import io.github.horonet.net.engine.TraceResult;
import io.github.horonet.net.engine.DeviceIndex;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;

/** Windows-like Command Prompt of PCs and tablets ({@code C:\>}), plus the shared host IP configuration lines. */
final class PcShell extends Shell {
    private static final Cmd HOST = Cmd.root();

    static {
        HostCommands.addIpConfig(HOST);
        HostCommands.addIdentity(HOST);
    }

    PcShell(NetHost host, @Nullable String vtyFrom) {
        super(host, vtyFrom);
    }

    @Override
    String prompt() {
        return "C:\\>";
    }

    @Override
    void exec(Ctx c, String line) {
        List<Cmd.Tok> toks = Cmd.tokenize(line);
        if (toks.isEmpty()) {
            return;
        }
        List<String> w = new ArrayList<>();
        for (Cmd.Tok t : toks) {
            w.add(t.text());
        }
        String cmd = w.get(0).toLowerCase(Locale.ROOT);
        switch (cmd) {
            case "ipconfig" -> ipconfig(c, w.size() > 1 ? w.get(1).toLowerCase(Locale.ROOT) : "");
            case "ping" -> ping(c, w);
            case "tracert", "traceroute" -> {
                if (w.size() < 2) {
                    c.p("Usage: tracert target_name");
                } else {
                    Diag.tracertWin(c, w.get(w.size() - 1));
                }
            }
            case "nslookup" -> {
                if (w.size() < 2) {
                    c.p("Usage: nslookup NAME");
                } else {
                    Diag.nslookup(c, w.get(1));
                }
            }
            case "arp" -> arp(c, w);
            case "netsh" -> netsh(c, w);
            case "ssh", "telnet" -> remote(c, w, cmd.equals("ssh"));
            case "control" -> control(c, w, toks, line);
            case "net" -> {
                if (w.size() >= 2 && w.get(1).equalsIgnoreCase("view")) {
                    netView(c, w.contains("/raw"));
                } else {
                    c.p("The syntax of this command is:");
                    c.p("NET VIEW");
                }
            }
            case "netmap" -> netmap(c, w.contains("/raw"));
            case "cls" -> { }
            case "exit" -> {
                if (remote()) {
                    closed = true;
                }
            }
            case "ver" -> {
                c.blank();
                c.p("HoroNet OS [Version 0.14.0]");
            }
            case "echo" -> c.p(toks.size() > 1 ? line.substring(toks.get(1).pos()) : "ECHO is on.");
            case "help", "?" -> help(c);
            default -> {
                if (!CliExtensions.runPc(c, line, prompt().length())) {
                    hostLine(c, line, w.get(0));
                }
            }
        }
    }

    /** ip / wifi / wired / hostname / password lines (IOS-style parsing and errors). */
    private void hostLine(Ctx c, String line, String first) {
        if (line.endsWith("?")) {
            c.p(Cmd.help(HOST, line.substring(0, line.length() - 1), prompt().length()));
            return;
        }
        Cmd.Result r = Cmd.parse(HOST, line, prompt().length(), true);
        if (!r.ok()) {
            if (r.firstWord) {
                c.p("'" + first + "' is not recognized as an internal or external command,");
                c.p("operable program or batch file. Type 'help' for the command list.");
            } else {
                c.p(r.error);
            }
            return;
        }
        r.node.run.run(c, new Cmd.Args(r.words, r.restPos));
    }

    private void help(Ctx c) {
        c.p("Commands:");
        c.p("  ipconfig [/all | /release | /renew]   show or renew the IP configuration");
        c.p("  ping TARGET [-n N]                    test reachability (N = 1..10)");
        c.p("  tracert TARGET                        show the routers on the way");
        c.p("  nslookup NAME                         ask the DNS server");
        c.p("  arp -a                                show the ARP cache");
        c.p("  netsh wlan show [networks]            Wi-Fi state / networks in range");
        c.p("  netsh wlan connect SSID [KEY]         join a Wi-Fi network");
        c.p("  netsh wlan disconnect                 leave the Wi-Fi network");
        c.p("  ssh [-l USER] TARGET | telnet TARGET  remote console of a router / switch / server");
        c.p("  control TARGET COMMAND                send a CONTROL command (relay, activator, service...)");
        c.p("  me server TARGET | me terminal        ME storage: choose the controller / open its terminal");
        c.p("  net view                              devices in this network segment");
        c.p("  netmap                                cable links around this computer");
        c.p("  hostname [NAME]                       show or change the computer name");
        c.p("  cls                                   clear the screen");
        c.p("IP configuration:");
        c.p("  ip dhcp | ip address IP MASK | no ip address");
        c.p("  ip default-gateway IP | ip dns-server IP | no ip default-gateway | no ip dns-server");
        c.p("  wifi connect SSID [KEY]" + (host.kind() == Kind.TABLET ? "" : " | wired"));
        c.p("  password PASSWORD | no password   (console password of this computer)");
    }

    // ================================================================== ipconfig

    private String adapter(HostStatus st) {
        return st.wireless() ? "Wireless LAN adapter Wi-Fi:" : "Ethernet adapter FastEthernet0:";
    }

    private void ipconfig(Ctx c, String opt) {
        NetEngine e = c.engine();
        HostConfig hc = host.hostConfig();
        switch (opt) {
            case "" , "/all" -> { }
            case "/release" -> {
                if (hc == null || !hc.dhcp) {
                    c.blank();
                    c.p("The operation failed as no adapter is in the state permissible for");
                    c.p("this operation.");
                    return;
                }
                e.dhcpRelease(host);
            }
            case "/renew" -> {
                if (hc == null || !hc.dhcp) {
                    c.blank();
                    c.p("The operation failed as no adapter is in the state permissible for");
                    c.p("this operation.");
                    return;
                }
                if (e.dhcpRenew(host) == 0) {
                    HostStatus st = e.status(host);
                    c.blank();
                    c.p("An error occurred while renewing interface " + (st.wireless() ? "Wi-Fi" : "FastEthernet0")
                            + " : unable to contact your DHCP server. Request has timed out.");
                    if (!st.link()) {
                        c.p("Diagnosis: " + Fmt.reason(st.reason(), ""));
                    }
                    return;
                }
            }
            default -> {
                c.blank();
                c.p("Error: unrecognized or incomplete command line.");
                c.blank();
                c.p("USAGE:");
                c.p("    ipconfig [/all | /release | /renew]");
                return;
            }
        }
        boolean all = opt.equals("/all");
        HostStatus st = e.status(host);
        c.blank();
        c.p("IP Configuration");
        c.blank();
        if (all) {
            c.p("   Host Name . . . . . . . . . . . . : " + host.hostname());
            c.p("   Node Type . . . . . . . . . . . . : Hybrid");
            c.blank();
        }
        c.p(adapter(st));
        c.blank();
        if (!st.link()) {
            c.p("   Media State . . . . . . . . . . . : Media disconnected");
            if (st.wireless()) {
                c.p("   SSID  . . . . . . . . . . . . . . : " + (st.ssid().isEmpty() ? "(none)" : st.ssid()));
            }
            c.p("   Reason  . . . . . . . . . . . . . : " + Fmt.reason(st.reason(), ""));
            if (all) {
                c.p("   Physical Address. . . . . . . . . : " + Mac.colon(host.mac()).replace(':', '-'));
            }
            return;
        }
        c.p("   Connection-specific DNS Suffix  . : ");
        if (all) {
            c.p("   Description . . . . . . . . . . . : HoroNet " + (st.wireless() ? "Wireless" : "Fast Ethernet") + " Adapter");
            c.p("   Physical Address. . . . . . . . . : " + Mac.colon(host.mac()).replace(':', '-'));
            c.p("   DHCP Enabled. . . . . . . . . . . : " + (hc != null && hc.dhcp ? "Yes" : "No"));
            c.p("   Autoconfiguration Enabled . . . . : Yes");
            if (st.wireless()) {
                c.p("   SSID  . . . . . . . . . . . . . . : " + st.ssid());
                c.p("   Access Point  . . . . . . . . . . : " + (st.apName() == null ? "-" : st.apName())
                        + " (signal " + Math.round(st.signal() * 100) + "%, " + st.bars() + "/4 bars)");
            }
        }
        if (st.ip() == 0) {
            c.p("   IPv4 Address. . . . . . . . . . . : (none)");
        } else if (st.source().equals("apipa")) {
            c.p("   Autoconfiguration IPv4 Address. . : " + Ip.format(st.ip()) + "(Preferred)");
        } else {
            c.p("   IPv4 Address. . . . . . . . . . . : " + Ip.format(st.ip())
                    + (st.usable() ? (all ? "(Preferred)" : "") : "(Duplicate)"));
        }
        c.p("   Subnet Mask . . . . . . . . . . . : " + (st.ip() == 0 ? "" : Fmt.mask(st.prefix())));
        if (all && hc != null && hc.dhcp && hc.leaseIp != 0) {
            c.p("   Lease Obtained. . . . . . . . . . : " + EventLog.clock(hc.leaseObtained));
            c.p("   Lease Expires . . . . . . . . . . : " + EventLog.clock(hc.leaseExpires) + " (in "
                    + Fmt.minutes(hc.leaseExpires - c.now()) + ")");
        }
        c.p("   Default Gateway . . . . . . . . . : " + Fmt.ipOr(st.gateway(), ""));
        if (all) {
            if (hc != null && hc.dhcp) {
                c.p("   DHCP Server . . . . . . . . . . . : " + Fmt.ipOr(hc.leaseServer, ""));
            }
            c.p("   DNS Servers . . . . . . . . . . . : " + Fmt.ipOr(st.dns(), ""));
        }
        if (!st.reason().isEmpty()) {
            c.blank();
            c.p("   Problem: " + Fmt.reason(st.reason(), ""));
        }
    }

    // ================================================================== ping / arp

    private void ping(Ctx c, List<String> w) {
        int n = 4;
        String target = null;
        for (int i = 1; i < w.size(); i++) {
            String a = w.get(i);
            if (a.equalsIgnoreCase("-n") && i + 1 < w.size()) {
                try {
                    n = Integer.parseInt(w.get(++i));
                } catch (NumberFormatException ex) {
                    c.p("Bad value for option -n, valid range is from 1 to 10.");
                    return;
                }
                if (n < 1 || n > 10) {
                    c.p("Bad value for option -n, valid range is from 1 to 10.");
                    return;
                }
            } else if (a.startsWith("-")) {
                c.p("Bad option " + a + ".");
                return;
            } else {
                target = a;
            }
        }
        if (target == null) {
            c.blank();
            c.p("Usage: ping [-n count] target_name");
            return;
        }
        Diag.pingWin(c, target, n);
    }

    private void arp(Ctx c, List<String> w) {
        if (w.size() < 2 || !(w.get(1).equalsIgnoreCase("-a") || w.get(1).equalsIgnoreCase("/a"))) {
            c.blank();
            c.p("Displays and modifies the IP-to-Physical address translation tables.");
            c.blank();
            c.p("ARP -a");
            return;
        }
        List<ArpEntry> arp = c.engine().arp(host);
        if (arp.isEmpty()) {
            c.p("No ARP Entries Found.");
            return;
        }
        HostStatus st = c.engine().status(host);
        c.blank();
        c.p("Interface: " + Fmt.ipOr(st.ip(), "0.0.0.0") + " --- 0x" + (st.wireless() ? "2" : "1"));
        c.p("  Internet Address      Physical Address      Type");
        for (ArpEntry a : arp) {
            c.p("  " + Fmt.col(Ip.format(a.ip()), 22) + Fmt.col(Fmt.dashMac(Mac.cisco(a.mac())), 22) + "dynamic");
        }
    }

    // ================================================================== Wi-Fi

    record Visible(String ssid, boolean wpa2, double signal, int channel, String ap) {
    }

    /** Radios broadcasting in range of this host, strongest per SSID. */
    static List<Visible> visible(Ctx c) {
        ServerLevel level = c.level();
        NetEngine e = c.engine();
        Map<String, Visible> best = new LinkedHashMap<>();
        for (Map.Entry<BlockPos, Kind> en : DeviceIndex.snapshot(level).entrySet()) {
            if (!en.getValue().isRadio() || !level.isLoaded(en.getKey())
                    || !(level.getBlockEntity(en.getKey()) instanceof NetDeviceBlockEntity be) || be.wifi == null
                    || !be.wifi.radio || be.wifi.ssid.isEmpty() || be == c.host.device()) {
                continue;
            }
            CompoundTag radio = e.statusTag(be).getCompound("radio");
            double range = radio.getFloat("range");
            if (!radio.getBoolean("on") || range <= 0) {
                continue;
            }
            double d = be.netPosition().distanceTo(c.host.netPosition());
            if (d > range) {
                continue;
            }
            double sig = 1 - d / range;
            Visible old = best.get(be.wifi.ssid);
            if (old == null || old.signal() < sig) {
                best.put(be.wifi.ssid, new Visible(be.wifi.ssid, be.wifi.wpa2, sig, be.wifi.channel, be.hostname()));
            }
            if (best.size() >= 16) {
                break;
            }
        }
        List<Visible> out = new ArrayList<>(best.values());
        out.sort((a, b) -> Double.compare(b.signal(), a.signal()));
        return out;
    }

    private void netsh(Ctx c, List<String> w) {
        List<String> l = new ArrayList<>();
        for (String s : w) {
            l.add(s.toLowerCase(Locale.ROOT));
        }
        if (l.size() < 3 || !l.get(1).equals("wlan")) {
            c.p("The following commands are available:");
            c.p("netsh wlan show [interfaces | networks]");
            c.p("netsh wlan connect SSID [KEY]");
            c.p("netsh wlan disconnect");
            return;
        }
        HostConfig hc = host.hostConfig();
        switch (l.get(2)) {
            case "show" -> {
                boolean raw = l.contains("/raw");
                String what = l.size() > 3 && !l.get(3).equals("/raw") ? l.get(3) : "all";
                if (raw) {
                    for (Visible v : visible(c)) {
                        c.p("NET|" + v.ssid() + "|" + (v.wpa2() ? 1 : 0) + "|" + Math.round(v.signal() * 100) + "|"
                                + v.channel() + "|" + v.ap());
                    }
                    return;
                }
                if (what.startsWith("i") || what.equals("all")) {
                    showInterface(c);
                }
                if (what.startsWith("n") || what.equals("all")) {
                    showNetworks(c);
                }
            }
            case "connect" -> {
                String ssid = "";
                String key = "";
                for (int i = 3; i < w.size(); i++) {
                    String a = w.get(i);
                    String la = a.toLowerCase(Locale.ROOT);
                    if (la.startsWith("name=") || la.startsWith("ssid=")) {
                        ssid = a.substring(5);
                    } else if (la.startsWith("key=")) {
                        key = a.substring(4);
                    } else if (ssid.isEmpty()) {
                        ssid = a;
                    } else {
                        key = a;
                    }
                }
                if (ssid.isEmpty()) {
                    c.p("Usage: netsh wlan connect SSID [KEY]");
                    return;
                }
                if (!HostCommands.connect(c, ssid, key)) {
                    return;
                }
                HostStatus st = c.engine().status(host);
                if (st.apName() != null) {
                    c.p("Connection request was completed successfully.");
                } else if ("horonet.wifi.not_found".equals(st.reason())) {
                    c.p("The network specified by profile \"" + ssid + "\" is not available to connect.");
                } else {
                    c.p("Connection request failed: " + Fmt.reason(st.reason(), ""));
                }
            }
            case "disconnect" -> {
                if (hc == null) {
                    return;
                }
                hc.ssid = "";
                hc.psk = "";
                c.changed();
                c.p("Disconnection request was completed successfully for interface \"Wi-Fi\".");
            }
            default -> c.p("The following command was not found: " + String.join(" ", w.subList(1, w.size())) + ".");
        }
    }

    private void showInterface(Ctx c) {
        HostStatus st = c.engine().status(host);
        HostConfig hc = host.hostConfig();
        boolean wireless = hc != null && hc.wireless;
        c.blank();
        c.p("There is 1 interface on the system:");
        c.blank();
        c.p("    Name                   : Wi-Fi");
        c.p("    Description            : HoroNet Wireless Adapter");
        c.p("    Physical address       : " + Mac.colon(host.mac()).toLowerCase(Locale.ROOT));
        if (!wireless) {
            c.p("    State                  : not used (the wired NIC is active; 'wifi connect' or 'netsh wlan connect')");
            return;
        }
        boolean on = st.apName() != null;
        c.p("    State                  : " + (on ? "connected" : "disconnected"));
        c.p("    SSID                   : " + (hc.ssid.isEmpty() ? "" : hc.ssid));
        if (on) {
            c.p("    Access point           : " + st.apName());
            c.p("    Radio type             : 802.11n");
            c.p("    Authentication         : " + (hc.psk.isEmpty() ? "Open" : "WPA2-Personal"));
            c.p("    Signal                 : " + Math.round(st.signal() * 100) + "% (" + st.bars() + "/4 bars)");
        } else if (!st.reason().isEmpty()) {
            c.p("    Reason                 : " + Fmt.reason(st.reason(), ""));
        }
    }

    private void showNetworks(Ctx c) {
        List<Visible> list = visible(c);
        c.blank();
        c.p("Interface name : Wi-Fi");
        c.p("There " + (list.size() == 1 ? "is 1 network" : "are " + list.size() + " networks") + " currently visible.");
        int i = 0;
        for (Visible v : list) {
            c.blank();
            c.p("SSID " + (++i) + " : " + v.ssid());
            c.p("    Network type            : Infrastructure");
            c.p("    Authentication          : " + (v.wpa2() ? "WPA2-Personal" : "Open"));
            c.p("    Signal                  : " + Math.round(v.signal() * 100) + "%");
            c.p("    Channel                 : " + v.channel());
            c.p("    Strongest radio         : " + v.ap());
        }
    }

    // ================================================================== remote

    private void remote(Ctx c, List<String> w, boolean ssh) {
        String target = null;
        for (int i = 1; i < w.size(); i++) {
            if (w.get(i).equals("-l") && i + 1 < w.size()) {
                i++;
            } else if (!w.get(i).startsWith("-")) {
                target = w.get(i);
            }
        }
        if (target == null) {
            c.p(ssh ? "Usage: ssh [-l username] TARGET" : "Usage: telnet TARGET");
            return;
        }
        int ip = Diag.resolve(c, target, false);
        if (ip == 0) {
            return;
        }
        if (!ssh) {
            c.p("Trying " + Ip.format(ip) + " ...");
        }
        TraceResult r = c.engine().reach(host, ip, Proto.MGMT);
        if (!r.ok() || r.target() == null) {
            if (TraceResult.SERVICE_OFF.equals(r.reason())) {
                c.p("% Connection refused by remote host");
            } else {
                c.p("% Connection timed out; remote host not responding");
                c.p("% " + Fmt.reason(r.reason(), r.detail()));
            }
            return;
        }
        NetHost t = r.target();
        NetDeviceBlockEntity be = t.device();
        if (be == null || t == host || t.netKey().equals(host.netKey())) {
            c.p("% Connection refused by remote host");
            return;
        }
        if (!Shell.hasLoginPassword(be)) {
            if (!ssh) {
                c.p("Open");
            }
            c.blank();
            c.p("Password required, but none set");
            c.blank();
            c.p("[Connection to " + target + " closed by foreign host]");
            return;
        }
        Shell remote = Shell.create(t, Fmt.ipOr(c.engine().status(host).ip(), "0.0.0.0"));
        remote.pending = Pending.LOGIN;
        if (!c.session.push(remote)) {
            c.p("% Too many nested sessions");
            return;
        }
        if (!ssh) {
            c.p("Open");
        }
        c.blank();
        c.p("User Access Verification");
        c.blank();
    }

    private void control(Ctx c, List<String> w, List<Cmd.Tok> toks, String line) {
        if (w.size() < 3) {
            c.p("Usage: control TARGET COMMAND   (e.g. control 10.0.0.20 pulse 20)");
            return;
        }
        String cmd = line.substring(toks.get(2).pos());
        c.p(Hooks.control(c.level(), host, w.get(1), cmd));
    }

    // ================================================================== discovery / map

    private void netView(Ctx c, boolean raw) {
        NetEngine e = c.engine();
        List<NetHost> found = e.discover(host, Proto.ICMP, EnumSet.allOf(Kind.class));
        if (!raw) {
            c.p("Server Name            Address          Type");
            c.p("-------------------------------------------------------------------------------");
        }
        for (NetHost h : found) {
            HostStatus st = e.status(h);
            if (raw) {
                c.p("HOST|" + h.hostname() + "|" + h.kind().id() + "|" + Fmt.ipOr(st.ip(), ""));
            } else {
                c.p(Fmt.col("\\\\" + h.hostname(), 23) + Fmt.col(Fmt.ipOr(st.ip(), "-"), 17) + h.kind().id());
            }
        }
        if (!raw) {
            c.p(found.isEmpty() ? "There are no entries in the list." : "The command completed successfully.");
        }
    }

    /** Cable links of the network this computer is part of (breadth-first from its own name and its radio). */
    private void netmap(Ctx c, boolean raw) {
        NetEngine e = c.engine();
        List<LinkInfo> links = e.links();
        HostStatus st = e.status(host);
        Set<String> seen = new HashSet<>();
        Deque<String> queue = new ArrayDeque<>();
        queue.add(host.hostname());
        seen.add(host.hostname());
        if (st.apName() != null && seen.add(st.apName())) {
            queue.add(st.apName());
        }
        List<LinkInfo> mine = new ArrayList<>();
        while (!queue.isEmpty() && mine.size() < 150) {
            String n = queue.poll();
            for (LinkInfo l : links) {
                String other = l.aHost().equals(n) ? l.bHost() : l.bHost().equals(n) ? l.aHost() : null;
                if (other == null || mine.contains(l)) {
                    continue;
                }
                mine.add(l);
                if (seen.add(other)) {
                    queue.add(other);
                }
            }
        }
        if (raw) {
            c.p("SELF|" + host.hostname() + "|" + host.kind().id() + "|" + (st.wireless() ? "Wlan0" : "Fa0") + "|"
                    + (st.apName() == null ? "" : st.apName()) + "|" + Math.round(st.signal() * 100));
            for (LinkInfo l : mine) {
                c.p("LINK|" + l.aHost() + "|" + l.aPort() + "|" + l.bHost() + "|" + l.bPort() + "|" + l.aState().id() + "|"
                        + l.bState().id() + "|" + l.length());
            }
            return;
        }
        if (st.wireless()) {
            c.p(host.hostname() + " Wlan0 ~~~ " + (st.apName() == null ? "(not associated)" : st.apName()
                    + " (" + Math.round(st.signal() * 100) + "%)"));
        }
        if (mine.isEmpty()) {
            c.p("No cable links found.");
            return;
        }
        c.p(Fmt.pad("Device A", 18) + Fmt.pad("Port", 8) + "    " + Fmt.pad("Device B", 18) + Fmt.pad("Port", 8) + "State");
        for (LinkInfo l : mine) {
            boolean up = l.aState().id().equals("up") && l.bState().id().equals("up");
            c.p(Fmt.col(l.aHost(), 18) + Fmt.col(l.aPort(), 8) + (up ? "<-> " : "-x- ") + Fmt.col(l.bHost(), 18)
                    + Fmt.col(l.bPort(), 8) + (up ? "up" : l.aState().id() + "/" + l.bState().id()) + " (" + l.length() + " blocks)");
        }
    }
}
