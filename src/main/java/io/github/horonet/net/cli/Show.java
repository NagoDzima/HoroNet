package io.github.horonet.net.cli;

import io.github.horonet.net.EventLog;
import io.github.horonet.net.Ip;
import io.github.horonet.net.Mac;
import io.github.horonet.net.NetDeviceBlockEntity;
import io.github.horonet.net.config.Acl;
import io.github.horonet.net.config.Iface;
import io.github.horonet.net.config.RouterConfig;
import io.github.horonet.net.config.SwitchConfig;
import io.github.horonet.net.engine.ArpEntry;
import io.github.horonet.net.engine.RouteEntry;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.annotation.Nullable;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

/** IOS {@code show ...} outputs of routers and switches. */
final class Show {
    private Show() {}

    private static CompoundTag st(Ctx c) {
        return c.engine().statusTag(c.host);
    }

    private static List<CompoundTag> list(CompoundTag t, String key) {
        ListTag l = t.getList(key, Tag.TAG_COMPOUND);
        List<CompoundTag> out = new ArrayList<>();
        for (int i = 0; i < l.size(); i++) {
            out.add(l.getCompound(i));
        }
        return out;
    }

    /** Port state id -> {status, protocol, reason in brackets}. */
    private static String[] portStatus(String state) {
        return switch (state) {
            case "up" -> new String[] {"up", "up", "connected"};
            case "admin_down" -> new String[] {"administratively down", "down", "disabled"};
            case "err_disabled" -> new String[] {"down", "down", "err-disabled"};
            default -> new String[] {"down", "down", "notconnect"};
        };
    }

    // ================================================================== ip interface brief

    static void ipIntBrief(Ctx c) {
        NetDeviceBlockEntity be = c.be();
        CompoundTag st = st(c);
        c.p(Fmt.pad("Interface", 23) + Fmt.pad("IP-Address", 16) + "OK? Method " + Fmt.pad("Status", 22) + "Protocol");
        if (be != null && be.router != null) {
            for (CompoundTag f : list(st, "ifaces")) {
                String ip = f.getString("ip");
                c.p(Fmt.col(IfName.longName(f.getString("name")), 23) + Fmt.col(ip.isEmpty() ? "unassigned" : ip, 16)
                        + "YES " + Fmt.pad(ip.isEmpty() ? "unset" : "manual", 7) + Fmt.col(f.getString("status"), 22)
                        + f.getString("protocol"));
            }
            return;
        }
        if (be != null && be.sw != null) {
            for (CompoundTag p : list(st, "ports")) {
                String[] s = portStatus(p.getString("state"));
                c.p(Fmt.col(IfName.longName(p.getString("name")), 23) + Fmt.col("unassigned", 16) + "YES unset  "
                        + Fmt.col(s[0], 22) + s[1]);
            }
            SwitchConfig sc = be.sw;
            String status = sc.sviShutdown ? "administratively down" : "up";
            String proto = !sc.sviShutdown && !st.getString("ip").isEmpty() ? "up" : "down";
            c.p(Fmt.col("Vlan" + sc.sviVlan, 23) + Fmt.col(Fmt.ip(sc.sviIp), 16) + "YES "
                    + Fmt.pad(sc.sviIp == 0 ? "unset" : "manual", 7) + Fmt.col(status, 22) + proto);
        }
    }

    // ================================================================== interfaces

    static void interfaces(Ctx c, @Nullable IfName only) {
        NetDeviceBlockEntity be = c.be();
        if (be == null) {
            return;
        }
        CompoundTag st = st(c);
        List<CompoundTag> ports = list(st, "ports");
        String mac = Mac.cisco(be.mac());
        boolean any = false;
        if (be.router != null) {
            for (CompoundTag f : list(st, "ifaces")) {
                IfName n = IfName.parse(f.getString("name"));
                if (only != null && !only.equals(n)) {
                    continue;
                }
                any = true;
                String status = f.getString("status");
                String proto = f.getString("protocol");
                c.p(IfName.longName(f.getString("name")) + " is " + status + ", line protocol is " + proto
                        + (status.equals("up") && proto.equals("up") ? " (connected)" : ""));
                c.p("  Hardware is CN Gigabit Ethernet, address is " + mac + " (bia " + mac + ")");
                Iface cfg = n == null ? null : be.router.iface(n.port(), n.sub());
                if (cfg != null && !cfg.description.isEmpty()) {
                    c.p("  Description: " + cfg.description);
                }
                String ip = f.getString("ip");
                c.p(ip.isEmpty() ? "  Internet address is not set"
                        : "  Internet address is " + ip + "/" + f.getInt("prefix")
                        + (f.getBoolean("duplicate") ? " (DUPLICATE - disabled)" : ""));
                if (f.getInt("vlan") > 0) {
                    c.p("  Encapsulation 802.1Q Virtual LAN, Vlan ID " + f.getInt("vlan"));
                } else if (n != null && n.sub() > 0) {
                    c.p("  Encapsulation not set (encapsulation dot1Q N needed)");
                } else {
                    c.p("  MTU 1500 bytes, BW 1000000 Kbit, DLY 10 usec, Encapsulation ARPA");
                }
                if (!f.getString("aclIn").isEmpty() || !f.getString("aclOut").isEmpty()) {
                    c.p("  Inbound access list is " + orNot(f.getString("aclIn")) + ", outgoing access list is "
                            + orNot(f.getString("aclOut")));
                }
                if (n != null && n.sub() == 0 && n.port() < ports.size()) {
                    cable(c, ports.get(n.port()));
                }
            }
        } else if (be.sw != null) {
            for (CompoundTag p : ports) {
                IfName n = IfName.parse(p.getString("name"));
                if (only != null && !only.equals(n)) {
                    continue;
                }
                any = true;
                String[] s = portStatus(p.getString("state"));
                c.p(IfName.longName(p.getString("name")) + " is " + s[0] + ", line protocol is " + s[1] + " (" + s[2] + ")");
                c.p("  Hardware is Lance, address is " + mac + " (bia " + mac + ")");
                SwitchConfig.Port cfg = be.sw.ports[p.getInt("i")];
                if (!cfg.description.isEmpty()) {
                    c.p("  Description: " + cfg.description);
                }
                c.p(cfg.trunk ? "  Switchport mode trunk, native VLAN " + cfg.nativeVlan + ", allowed "
                        + vlanList(cfg.allowed) : "  Switchport mode access, access VLAN " + cfg.accessVlan
                        + (be.sw.vlans.containsKey(cfg.accessVlan) ? "" : " (VLAN does not exist - inactive)"));
                c.p("  BW 100000 Kbit, Full-duplex, 100Mb/s");
                cable(c, p);
            }
            if (only == null || only.type() == IfName.VLAN && only.port() == be.sw.sviVlan) {
                any = true;
                SwitchConfig sc = be.sw;
                c.p("Vlan" + sc.sviVlan + " is " + (sc.sviShutdown ? "administratively down" : "up")
                        + ", line protocol is " + (!sc.sviShutdown && !st.getString("ip").isEmpty() ? "up" : "down"));
                c.p("  Hardware is CPU Interface, address is " + mac + " (bia " + mac + ")");
                c.p(sc.sviIp == 0 ? "  Internet address is not set" : "  Internet address is " + Ip.cidr(sc.sviIp, sc.sviPrefix));
            }
        }
        if (!any) {
            c.p("% Invalid interface");
        }
    }

    private static String orNot(String s) {
        return s.isEmpty() ? "not set" : s;
    }

    private static void cable(Ctx c, CompoundTag p) {
        String state = p.getString("state");
        String peer = p.getString("peer");
        if (!peer.isEmpty()) {
            c.p("  Cable: " + p.getInt("len") + " blocks to " + peer + " " + p.getString("peerPort")
                    + (p.getString("face").isEmpty() ? "" : " (" + p.getString("face") + " face)"));
        } else {
            c.p("  Cable: none" + (p.getString("face").isEmpty() ? "" : " (" + p.getString("face") + " face)"));
        }
        c.p("  Port state: " + state.replace('_', ' '));
    }

    static String vlanList(@Nullable List<Integer> vlans) {
        if (vlans == null) {
            return "1-4094";
        }
        if (vlans.isEmpty()) {
            return "none";
        }
        List<Integer> s = new ArrayList<>(vlans);
        s.sort(Integer::compare);
        StringBuilder b = new StringBuilder();
        int i = 0;
        while (i < s.size()) {
            int j = i;
            while (j + 1 < s.size() && s.get(j + 1) == s.get(j) + 1) {
                j++;
            }
            if (b.length() > 0) {
                b.append(',');
            }
            b.append(s.get(i));
            if (j > i) {
                b.append('-').append(s.get(j));
            }
            i = j + 1;
        }
        return b.toString();
    }

    // ================================================================== ip route

    static void ipRoute(Ctx c) {
        NetDeviceBlockEntity be = c.be();
        if (be != null && be.sw != null) {
            c.p("Default gateway is " + Fmt.ipOr(be.sw.defaultGateway, "not set"));
            c.blank();
            c.p("Host               Gateway           Last Use    Total Uses  Interface");
            c.p("ICMP redirect cache is empty");
            return;
        }
        if (be == null || be.router == null) {
            return;
        }
        c.p("Codes: L - local, C - connected, S - static, R - RIP, M - mobile, B - BGP");
        c.p("       D - EIGRP, EX - EIGRP external, O - OSPF, IA - OSPF inter area");
        c.p("       * - candidate default, U - per-user static route, o - ODR");
        c.p("       P - periodic downloaded static route");
        c.blank();
        List<RouteEntry> routes = c.engine().routerTable(c.host);
        RouteEntry def = null;
        for (RouteEntry r : routes) {
            if (r.code().equals("S*")) {
                def = r;
                break;
            }
        }
        c.p(def == null ? "Gateway of last resort is not set"
                : "Gateway of last resort is " + Ip.format(def.via()) + " to network 0.0.0.0");
        c.blank();
        for (RouteEntry r : routes) {
            String net = Ip.cidr(r.net(), r.prefix());
            if (r.code().equals("C")) {
                c.p(Fmt.pad("C", 5) + net + " is directly connected, " + IfName.longName(r.iface()));
                IfName n = IfName.parse(r.iface());
                Iface f = n == null ? null : be.router.iface(n.port(), n.sub());
                if (f != null && f.ip != 0) {
                    c.p(Fmt.pad("L", 5) + Ip.format(f.ip) + "/32 is directly connected, " + IfName.longName(r.iface()));
                }
            } else {
                c.p(Fmt.pad(r.code(), 5) + net + " [1/0] via " + Ip.format(r.via()));
            }
        }
    }

    // ================================================================== ACLs

    static void accessLists(Ctx c, String only) {
        RouterConfig rc = c.be() == null ? null : c.be().router;
        if (rc == null) {
            return;
        }
        boolean any = false;
        for (Acl a : rc.acls.values()) {
            if (!only.isEmpty() && !a.name.equals(only)) {
                continue;
            }
            any = true;
            boolean numbered = a.name.matches("[0-9]+");
            c.p((a.extended ? "Extended" : "Standard") + " IP access list " + a.name);
            int seq = 10;
            for (Acl.Rule r : a.rules) {
                c.p("    " + seq + " " + r.describe(a.extended) + (r.hits > 0 ? " (" + r.hits + " match"
                        + (r.hits == 1 ? "" : "es") + ")" : ""));
                seq += 10;
            }
            if (numbered && a.rules.isEmpty()) {
                c.p("    (empty: denies everything once applied)");
            }
        }
        if (!any && !only.isEmpty()) {
            c.p("% Access list " + only + " does not exist");
        }
    }

    // ================================================================== arp / mac / vlans

    static void arp(Ctx c) {
        NetDeviceBlockEntity be = c.be();
        c.p("Protocol  Address          Age (min)  Hardware Addr   Type   Interface");
        String own = Mac.cisco(c.host.mac());
        if (be != null && be.router != null) {
            for (CompoundTag f : list(st(c), "ifaces")) {
                if (!f.getString("ip").isEmpty() && f.getString("protocol").equals("up")) {
                    c.p("Internet  " + Fmt.col(f.getString("ip"), 17) + Fmt.right("-", 9) + "   " + Fmt.col(own, 16)
                            + "ARPA   " + IfName.longName(f.getString("name")));
                }
            }
        } else if (be != null && be.sw != null && be.sw.sviIp != 0) {
            c.p("Internet  " + Fmt.col(Ip.format(be.sw.sviIp), 17) + Fmt.right("-", 9) + "   " + Fmt.col(own, 16)
                    + "ARPA   Vlan" + be.sw.sviVlan);
        }
        long now = c.now();
        for (ArpEntry a : c.engine().arp(c.host)) {
            c.p("Internet  " + Fmt.col(Ip.format(a.ip()), 17) + Fmt.right(String.valueOf((now - a.time()) / 1200), 9)
                    + "   " + Fmt.col(Mac.cisco(a.mac()), 16) + "ARPA   " + IfName.longName(a.iface()));
        }
    }

    static void vlanBrief(Ctx c) {
        SwitchConfig sc = c.be() == null ? null : c.be().sw;
        if (sc == null) {
            return;
        }
        c.p("VLAN Name                             Status    Ports");
        c.p("---- -------------------------------- --------- -------------------------------");
        for (Map.Entry<Integer, String> v : sc.vlans.entrySet()) {
            List<String> ports = new ArrayList<>();
            for (int i = 0; i < SwitchConfig.PORTS; i++) {
                SwitchConfig.Port p = sc.ports[i];
                if (!p.trunk && p.accessVlan == v.getKey()) {
                    ports.add("Fa0/" + (i + 1));
                }
            }
            c.p(Fmt.col(String.valueOf(v.getKey()), 5) + Fmt.col(v.getValue(), 33) + Fmt.col("active", 10)
                    + String.join(", ", ports));
        }
        for (int i = 0; i < SwitchConfig.PORTS; i++) {
            SwitchConfig.Port p = sc.ports[i];
            if (!p.trunk && !sc.vlans.containsKey(p.accessVlan)) {
                c.p("% Fa0/" + (i + 1) + " is inactive: its access VLAN " + p.accessVlan + " does not exist");
            }
        }
    }

    static void trunks(Ctx c) {
        SwitchConfig sc = c.be() == null ? null : c.be().sw;
        if (sc == null) {
            return;
        }
        CompoundTag st = st(c);
        List<CompoundTag> ports = list(st, "ports");
        List<Integer> trunks = new ArrayList<>();
        for (int i = 0; i < SwitchConfig.PORTS; i++) {
            if (sc.ports[i].trunk) {
                trunks.add(i);
            }
        }
        if (trunks.isEmpty()) {
            return;
        }
        c.p("Port        Mode         Encapsulation  Status        Native vlan");
        for (int i : trunks) {
            boolean up = i < ports.size() && ports.get(i).getString("state").equals("up");
            c.p(Fmt.col("Fa0/" + (i + 1), 12) + Fmt.col("on", 13) + Fmt.col("802.1q", 15)
                    + Fmt.col(up ? "trunking" : "not-trunking", 14) + sc.ports[i].nativeVlan);
        }
        c.blank();
        c.p("Port        Vlans allowed on trunk");
        for (int i : trunks) {
            c.p(Fmt.col("Fa0/" + (i + 1), 12) + vlanList(sc.ports[i].allowed));
        }
        c.blank();
        c.p("Port        Vlans allowed and active in management domain");
        for (int i : trunks) {
            List<Integer> active = new ArrayList<>();
            for (int v : sc.vlans.keySet()) {
                if (sc.ports[i].allows(v)) {
                    active.add(v);
                }
            }
            c.p(Fmt.col("Fa0/" + (i + 1), 12) + (active.isEmpty() ? "none" : vlanList(active)));
        }
    }

    static void macTable(Ctx c) {
        c.p("          Mac Address Table");
        c.p("-------------------------------------------");
        c.blank();
        c.p("Vlan    Mac Address       Type        Ports");
        c.p("----    -----------       --------    -----");
        int n = 0;
        for (String[] m : c.engine().macTable(c.host)) {
            c.p(Fmt.right(m[0], 4) + "    " + Fmt.col(m[1], 18) + Fmt.col("DYNAMIC", 12) + m[2]);
            n++;
        }
        if (n == 0) {
            c.p("(empty: no traffic seen through the ports yet)");
        }
    }

    // ================================================================== log / version

    static void log(Ctx c) {
        List<EventLog.Entry> entries = c.host.log().entries();
        c.p("Syslog logging: enabled (0 messages dropped, 0 flushes, 0 overruns, xml disabled, filtering disabled)");
        c.p("    Console logging: level debugging, " + entries.size() + " messages logged");
        c.p("Log Buffer (4096 bytes):");
        c.blank();
        int from = Math.max(0, entries.size() - 150);
        for (int i = from; i < entries.size(); i++) {
            EventLog.Entry e = entries.get(i);
            c.p("*" + EventLog.clock(e.time()) + ": " + e.text());
        }
    }

    static void version(Ctx c) {
        NetDeviceBlockEntity be = c.be();
        boolean router = be != null && be.router != null;
        long mins = c.now() / 1200;
        c.p("HoroNet IOS Software, " + (router ? "HN-2911 Software (HN2900-UNIVERSALK9-M)" : "HN-2960 Software (HN2960-LANBASEK9-M)")
                + ", Version 15.1(4)M4, RELEASE SOFTWARE (fc2)");
        c.p("Technical Support: see the HoroNet guide book");
        c.blank();
        c.p(c.host.hostname() + " uptime is " + (mins / 60) + " hours, " + (mins % 60) + " minutes");
        c.p("System image file is \"flash:" + (router ? "hn2900-universalk9-mz.SPA.151-4.M4.bin" : "hn2960-lanbasek9-mz.150-2.SE4.bin") + "\"");
        c.blank();
        c.p("HoroNet " + (router ? "HN-2911 (router)" : "HN-2960-6TT (switch)") + " processor with 491520K bytes of memory.");
        c.p(router ? "6 Gigabit Ethernet interfaces" : "6 FastEthernet interfaces");
        c.p("Base ethernet MAC Address       : " + Mac.colon(c.host.mac()));
        c.p("Configuration register is 0x2102");
    }

    // ================================================================== running-config

    static List<String> runningConfig(NetDeviceBlockEntity be) {
        List<String> o = new ArrayList<>();
        o.add("!");
        o.add("version 15.1");
        o.add("no service timestamps log datetime msec");
        o.add("no service timestamps debug datetime msec");
        o.add("no service password-encryption");
        o.add("!");
        o.add("hostname " + be.hostname());
        o.add("!");
        RouterConfig rc = be.router;
        SwitchConfig sc = be.sw;
        String secret = rc != null ? rc.enableSecret : sc != null ? sc.enableSecret : "";
        if (!secret.isEmpty()) {
            o.add("enable secret 5 $1$" + Fmt.hidden(secret));
            o.add("!");
        }
        if (rc != null) {
            o.add("ip cef");
            o.add("no ipv6 cef");
            o.add("!");
            for (int p = 0; p < RouterConfig.PORTS; p++) {
                routerIface(o, rc.ports[p], p, 0);
                for (Map.Entry<Integer, Iface> e : rc.subs.entrySet()) {
                    if (RouterConfig.portOf(e.getKey()) == p) {
                        routerIface(o, e.getValue(), p, RouterConfig.subOf(e.getKey()));
                    }
                }
            }
            o.add("ip classless");
            for (RouterConfig.StaticRoute r : rc.routes) {
                o.add("ip route " + Ip.format(r.net()) + " " + Fmt.mask(r.prefix()) + " " + Ip.format(r.nextHop()));
            }
            o.add("!");
            o.add("ip flow-export version 9");
            o.add("!");
            for (Acl a : rc.acls.values()) {
                if (a.name.matches("[0-9]+")) {
                    for (Acl.Rule r : a.rules) {
                        o.add("access-list " + a.name + " " + r.describe(a.extended));
                    }
                } else {
                    o.add("ip access-list " + (a.extended ? "extended " : "standard ") + a.name);
                    for (Acl.Rule r : a.rules) {
                        o.add(" " + r.describe(a.extended));
                    }
                }
            }
            if (!rc.acls.isEmpty()) {
                o.add("!");
            }
        }
        if (sc != null) {
            for (Map.Entry<Integer, String> v : sc.vlans.entrySet()) {
                if (v.getKey() != 1) {
                    o.add("vlan " + v.getKey());
                    o.add(" name " + v.getValue());
                    o.add("!");
                }
            }
            for (int i = 0; i < SwitchConfig.PORTS; i++) {
                SwitchConfig.Port p = sc.ports[i];
                o.add("interface FastEthernet0/" + (i + 1));
                if (!p.description.isEmpty()) {
                    o.add(" description " + p.description);
                }
                if (p.trunk) {
                    if (p.nativeVlan != 1) {
                        o.add(" switchport trunk native vlan " + p.nativeVlan);
                    }
                    if (p.allowed != null) {
                        o.add(" switchport trunk allowed vlan " + vlanList(p.allowed));
                    }
                    o.add(" switchport mode trunk");
                } else if (p.accessVlan != 1) {
                    o.add(" switchport access vlan " + p.accessVlan);
                    o.add(" switchport mode access");
                }
                if (p.shutdown) {
                    o.add(" shutdown");
                }
                o.add("!");
            }
            o.add("interface Vlan" + sc.sviVlan);
            o.add(sc.sviIp == 0 ? " no ip address" : " ip address " + Ip.format(sc.sviIp) + " " + Fmt.mask(sc.sviPrefix));
            if (sc.sviShutdown) {
                o.add(" shutdown");
            }
            o.add("!");
            if (sc.defaultGateway != 0) {
                o.add("ip default-gateway " + Ip.format(sc.defaultGateway));
                o.add("!");
            }
        }
        o.add("line con 0");
        if (be.hasConsolePassword()) {
            o.add(" password 7 " + Fmt.hidden(be.netKey()));
            o.add(" login");
        }
        o.add("!");
        String vty = rc != null ? rc.vtyPassword : sc != null ? sc.vtyPassword : "";
        o.add("line vty 0 4");
        if (!vty.isEmpty()) {
            o.add(" password 7 " + Fmt.hidden(vty));
        }
        o.add(" login");
        o.add("!");
        o.add("end");
        return o;
    }

    private static void routerIface(List<String> o, Iface f, int port, int sub) {
        o.add("interface " + IfName.longName(RouterConfig.ifaceName(port, sub)));
        if (!f.description.isEmpty()) {
            o.add(" description " + f.description);
        }
        if (sub > 0 && f.dot1q > 0) {
            o.add(" encapsulation dot1Q " + f.dot1q);
        }
        o.add(f.ip == 0 ? " no ip address" : " ip address " + Ip.format(f.ip) + " " + Fmt.mask(f.prefix));
        for (int h : f.helpers) {
            o.add(" ip helper-address " + Ip.format(h));
        }
        if (!f.aclIn.isEmpty()) {
            o.add(" ip access-group " + f.aclIn + " in");
        }
        if (!f.aclOut.isEmpty()) {
            o.add(" ip access-group " + f.aclOut + " out");
        }
        if (sub == 0) {
            o.add(" duplex auto");
            o.add(" speed auto");
        }
        if (f.shutdown) {
            o.add(" shutdown");
        }
        o.add("!");
    }
}
