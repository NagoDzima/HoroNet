package io.github.horonet.net.cli;

import io.github.horonet.net.Ip;
import io.github.horonet.net.Kind;
import io.github.horonet.net.NetDeviceBlockEntity;
import io.github.horonet.net.NetHost;
import io.github.horonet.net.config.DhcpConfig;
import io.github.horonet.net.config.SensorConfig;
import io.github.horonet.net.config.Text;
import io.github.horonet.net.config.WifiConfig;
import io.github.horonet.net.device.SensorBlockEntity;
import io.github.horonet.net.engine.HostStatus;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javax.annotation.Nullable;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

/**
 * Small command sets of servers, radios, sensors, actuators, storage interface, terminal and scenario controller
 * (prompt {@code H#}, plus {@code (dhcp-config)#} on the DHCP server).
 */
final class SmallShell extends Shell {
    private static final Map<Kind, Cmd> TREES = new EnumMap<>(Kind.class);
    private static final Cmd POOL = Cmd.root();

    static {
        POOL.add("network A.B.C.D#Network_number A.B.C.D#Network_mask", (c, a) -> pool(c).network(c, a.ip(1), a.ip(2)));
        POOL.add("default-router A.B.C.D", (c, a) -> pool(c).poolSet(c, "router", a.ip(1)));
        POOL.add("dns-server A.B.C.D", (c, a) -> pool(c).poolSet(c, "dns", a.ip(1)));
        POOL.add("start A.B.C.D#First_address_to_lease", (c, a) -> pool(c).poolSet(c, "start", a.ip(1)));
        POOL.add("max-users <1-1024>", (c, a) -> pool(c).poolSet(c, "max", a.num(1)));
        POOL.add("lease <1-1440>#Minutes_(20_=_one_Minecraft_day)", (c, a) -> pool(c).poolSet(c, "lease", a.num(1)));
        POOL.add("exit", (c, a) -> pool(c).poolName = null);
        POOL.add("end", (c, a) -> pool(c).poolName = null);
    }

    private static SmallShell pool(Ctx c) {
        return (SmallShell) c.shell;
    }

    private static Cmd tree(Kind k) {
        return TREES.computeIfAbsent(k, SmallShell::build);
    }

    private static Cmd build(Kind k) {
        Cmd t = Cmd.root();
        HostCommands.addIdentity(t);
        t.add("exit", (c, a) -> {
            if (c.shell.remote()) {
                c.shell.closed = true;
            }
        });
        t.add("help", (c, a) -> c.p(Cmd.help(tree(c.host.kind()), "", 0)));
        t.add("ping TARGET", (c, a) -> Diag.pingIos(c, a.get(1), 5));
        t.add("ping TARGET repeat <1-10>", (c, a) -> Diag.pingIos(c, a.get(1), a.num(3)));
        t.add("traceroute TARGET", (c, a) -> Diag.traceIos(c, a.get(1)));
        t.add("show ip", (c, a) -> Diag.showIp(c));
        t.add("show log", (c, a) -> Show.log(c));
        t.add("show logging", (c, a) -> Show.log(c));
        if (k.isHost()) {
            HostCommands.addIpConfig(t);
        }
        if (k.isRadio()) {
            t.add("wifi ssid SSID", (c, a) -> radio(c, "ssid", a.get(2)));
            t.add("wifi security open", (c, a) -> radio(c, "open", ""));
            t.add("wifi security wpa2 KEY", (c, a) -> radio(c, "wpa2", a.get(3)));
            t.add("wifi channel <1-11>", (c, a) -> radio(c, "channel", a.get(2)));
            t.add("service radio on", (c, a) -> Services.service(c, c.be(), "radio", true));
            t.add("service radio off", (c, a) -> Services.service(c, c.be(), "radio", false));
            t.add("show wifi", (c, a) -> showWifi(c));
        }
        if (k == Kind.DHCP_SERVER) {
            t.add("service dhcp on", (c, a) -> Services.service(c, c.be(), "dhcp", true));
            t.add("service dhcp off", (c, a) -> Services.service(c, c.be(), "dhcp", false));
            t.add("ip dhcp pool NAME", (c, a) -> pool(c).enterPool(c, a.get(3)));
            t.add("no ip dhcp pool NAME", (c, a) -> dropPool(c, a.get(4)));
            t.add("show ip dhcp binding", (c, a) -> bindings(c));
            t.add("show ip dhcp pool", (c, a) -> pools(c));
            t.add("clear ip dhcp binding *", (c, a) -> clearBinding(c, 0));
            t.add("clear ip dhcp binding A.B.C.D", (c, a) -> clearBinding(c, a.ip(4)));
        }
        if (k == Kind.DNS_SERVER) {
            t.add("service dns on", (c, a) -> Services.service(c, c.be(), "dns", true));
            t.add("service dns off", (c, a) -> Services.service(c, c.be(), "dns", false));
            t.add("dns add DNSNAME A.B.C.D", (c, a) -> dnsAdd(c, a.get(2), a.ip(3)));
            t.add("dns remove DNSNAME", (c, a) -> dnsRemove(c, a.get(2)));
            t.add("show dns", (c, a) -> showDns(c));
        }
        if (k.isSensor()) {
            if (k == Kind.MOTION_SENSOR || k == Kind.PLAYER_SENSOR) {
                t.add("set radius <2-12>", (c, a) -> sensor(c, "radius", a.get(2)));
            }
            if (k == Kind.MOTION_SENSOR) {
                t.add("set players-only on", (c, a) -> sensor(c, "players", "on"));
                t.add("set players-only off", (c, a) -> sensor(c, "players", "off"));
            }
            if (k == Kind.LIGHT_SENSOR) {
                t.add("set sky on", (c, a) -> sensor(c, "sky", "on"));
                t.add("set sky off", (c, a) -> sensor(c, "sky", "off"));
            }
            if (k == Kind.PLAYER_SENSOR) {
                t.add("player add PLAYER", (c, a) -> sensor(c, "add", a.get(2)));
                t.add("player remove PLAYER", (c, a) -> sensor(c, "remove", a.get(2)));
            }
            t.add("set redstone on", (c, a) -> sensor(c, "redstone", "on"));
            t.add("set redstone off", (c, a) -> sensor(c, "redstone", "off"));
            t.add("show sensor", (c, a) -> showSensor(c));
        }
        if (k == Kind.RELAY) {
            for (String s : new String[] {"on", "off", "toggle", "pulse", "pulse <1-1200>#Ticks", "set <0-15>#Output_level",
                    "set pulse <1-1200>#Default_pulse_length_in_ticks"}) {
                t.add(s, SmallShell::actuator);
            }
        }
        if (k == Kind.ACTIVATOR) {
            for (String s : new String[] {"use", "on", "off", "pulse", "pulse <1-1200>#Ticks",
                    "set pulse <1-1200>#Default_pulse_length_in_ticks"}) {
                t.add(s, SmallShell::actuator);
            }
        }
        if (k == Kind.STORAGE_INTERFACE) {
            t.add("show storage", (c, a) -> c.p(Hooks.showStorage(c.be())));
            t.add("shared on", (c, a) -> shared(c, true));
            t.add("shared off", (c, a) -> shared(c, false));
        }
        if (k == Kind.TERMINAL) {
            t.add("storage add TARGET", (c, a) -> mapped(c, a.get(2), true));
            t.add("storage remove TARGET", (c, a) -> mapped(c, a.get(2), false));
            t.add("show storage", (c, a) -> c.p(Hooks.showTerminal(c.be())));
        }
        if (k == Kind.SCENARIO) {
            t.add("service scenario on", (c, a) -> Services.service(c, c.be(), "scenario", true));
            t.add("service scenario off", (c, a) -> Services.service(c, c.be(), "scenario", false));
            t.add("show scenario", (c, a) -> c.p(Hooks.showScenario(c.be())));
        }
        CliExtensions.addTo(k, t);
        return t;
    }

    @Nullable private String poolName;

    SmallShell(NetHost host, @Nullable String vtyFrom) {
        super(host, vtyFrom);
    }

    @Override
    String prompt() {
        return host.hostname() + (poolName != null ? "(dhcp-config)#" : "#");
    }

    @Override
    void exec(Ctx c, String line) {
        if (c.be() == null) {
            c.p("% Device unavailable");
            return;
        }
        Cmd t = tree(host.kind());
        int plen = prompt().length();
        if (poolName != null) {
            List<Cmd.Tok> toks = Cmd.tokenize(line);
            if (!toks.isEmpty() && toks.get(0).text().equalsIgnoreCase("do")) {
                line = toks.size() > 1 ? line.substring(toks.get(1).pos()) : "";
            } else if (line.endsWith("?")) {
                c.p(Cmd.help(POOL, line.substring(0, line.length() - 1), plen));
                return;
            } else {
                Cmd.Result r = Cmd.parse(POOL, line, plen, true);
                if (r.ok()) {
                    r.node.run.run(c, new Cmd.Args(r.words, r.restPos));
                    return;
                }
                if (!r.firstWord) {
                    c.p(r.error);
                    return;
                }
                poolName = null; // like IOS: a global command leaves the sub-mode
            }
        }
        if (line.endsWith("?")) {
            c.p(Cmd.help(t, line.substring(0, line.length() - 1), plen));
            return;
        }
        Cmd.Result r = Cmd.parse(t, line, plen, true);
        if (!r.ok()) {
            c.p(r.error);
            return;
        }
        r.node.run.run(c, new Cmd.Args(r.words, r.restPos));
    }

    // ================================================================== actuators / terminal

    private static void actuator(Ctx c, Cmd.Args a) {
        c.p(Hooks.apply(c.level(), c.host, String.join(" ", a.w)));
    }

    private static void shared(Ctx c, boolean on) {
        if (!(c.be() instanceof io.github.horonet.net.device.StorageInterfaceBlockEntity si)) {
            c.p("% not available");
            return;
        }
        si.setShared(on);
        c.log("%SYS-5-CONFIG_I: storage sharing " + (on ? "on" : "off") + " from " + c.origin());
    }

    private static void mapped(Ctx c, String target, boolean add) {
        NetDeviceBlockEntity be = c.be();
        if (be.terminal == null) {
            return;
        }
        String t = target.toLowerCase(Locale.ROOT);
        if (add) {
            if (!be.terminal.add(t)) {
                c.p("% Too many mapped storages (16)");
                return;
            }
        } else if (!be.terminal.mapped.remove(t)) {
            c.p("% " + target + " is not mapped");
            return;
        }
        be.configChanged();
    }

    // ================================================================== radio

    private static void radio(Ctx c, String what, String v) {
        WifiConfig w = c.be().wifi;
        switch (what) {
            case "ssid" -> {
                if (!Text.validSsid(v)) {
                    c.p("% Invalid SSID (1..32 characters)");
                    return;
                }
                w.ssid = v;
            }
            case "open" -> {
                w.wpa2 = false;
                w.psk = "";
            }
            case "wpa2" -> {
                if (!Text.validPsk(v)) {
                    c.p("% WPA2 keys have 8..63 characters");
                    return;
                }
                w.wpa2 = true;
                w.psk = v;
            }
            case "channel" -> {
                int ch = Integer.parseInt(v);
                if (!WifiConfig.validChannel(ch)) {
                    c.p("% Use channel 1, 6 or 11 (they do not overlap)");
                    return;
                }
                w.channel = ch;
            }
            default -> {
                return;
            }
        }
        c.changed();
        c.log("%SYS-5-CONFIG_I: Wi-Fi settings changed from " + c.origin());
    }

    private static void showWifi(Ctx c) {
        WifiConfig w = c.be().wifi;
        CompoundTag st = c.engine().statusTag(c.host);
        CompoundTag radio = st.getCompound("radio");
        c.p("Radio ............ " + (w.radio ? "on" : "off") + ", channel " + w.channel
                + (radio.getBoolean("on") ? "" : " (not broadcasting)"));
        c.p("SSID ............. " + (w.ssid.isEmpty() ? "(none)" : w.ssid));
        c.p("Security ......... " + (w.wpa2 ? "WPA2-Personal" : "open"));
        c.p("Range ............ " + String.format(Locale.ROOT, "%.1f", radio.getFloat("range")) + " blocks"
                + (radio.getBoolean("interference") ? " (reduced: interference on the same channel)" : ""));
        if (c.host.kind() == Kind.WIFI_REPEATER) {
            HostStatus hs = c.engine().status(c.host);
            c.p("Uplink ........... " + (hs.apName() == null ? "not associated"
                    + (hs.reason().isEmpty() ? "" : " (" + Fmt.reason(hs.reason(), "") + ")")
                    : hs.apName() + ", signal " + Math.round(hs.signal() * 100) + "%, depth " + radio.getInt("depth")));
        }
        ListTag clients = st.getList("clients", Tag.TAG_COMPOUND);
        c.p("Clients (" + clients.size() + "):");
        for (int i = 0; i < clients.size(); i++) {
            CompoundTag cl = clients.getCompound(i);
            c.p("  " + Fmt.col(cl.getString("name"), 18) + Fmt.col(cl.getString("mac"), 16) + Fmt.col(cl.getString("kind"), 18)
                    + "signal " + Math.round(cl.getFloat("signal") * 100) + "%");
        }
    }

    // ================================================================== DHCP

    @Nullable
    private DhcpConfig.Pool currentPool(Ctx c) {
        DhcpConfig d = c.be().dhcp;
        DhcpConfig.Pool p = poolName == null ? null : d.pool(poolName);
        if (p == null) {
            poolName = null;
        }
        return p;
    }

    private void enterPool(Ctx c, String name) {
        DhcpConfig d = c.be().dhcp;
        if (d.pool(name) == null) {
            if (d.pools.size() >= DhcpConfig.MAX_POOLS) {
                c.p("% Too many pools (" + DhcpConfig.MAX_POOLS + ")");
                return;
            }
            DhcpConfig.Pool p = new DhcpConfig.Pool();
            p.name = name;
            d.pools.add(p);
            c.changed();
        }
        poolName = name;
    }

    private static void dropPool(Ctx c, String name) {
        DhcpConfig d = c.be().dhcp;
        DhcpConfig.Pool p = d.pool(name);
        if (p == null) {
            c.p("% Pool " + name + " does not exist");
            return;
        }
        d.pools.remove(p);
        c.changed();
    }

    private void network(Ctx c, int ip, int mask) {
        DhcpConfig.Pool p = currentPool(c);
        if (p == null) {
            return;
        }
        int prefix = Ip.prefixOf(mask);
        if (prefix < 8 || prefix > 30) {
            c.p("% Bad mask " + Ip.format(mask) + " (255.0.0.0 .. 255.255.255.252)");
            return;
        }
        p.prefix = prefix;
        p.network = Ip.network(ip, prefix);
        if (p.network != ip) {
            c.p("% Note: using network " + Ip.cidr(p.network, prefix));
        }
        c.changed();
    }

    private void poolSet(Ctx c, String what, int v) {
        DhcpConfig.Pool p = currentPool(c);
        if (p == null) {
            return;
        }
        switch (what) {
            case "router" -> p.router = v;
            case "dns" -> p.dns = v;
            case "start" -> {
                if (p.network != 0 && !p.contains(v)) {
                    c.p("% " + Ip.format(v) + " is not in the pool's network " + Ip.cidr(p.network, p.prefix));
                    return;
                }
                p.start = v;
            }
            case "max" -> p.maxUsers = Text.clamp(v, 1, 1024);
            case "lease" -> p.leaseMinutes = Text.clamp(v, 1, 1440);
            default -> {
                return;
            }
        }
        if (p.network == 0) {
            // no "network" yet: derive it from the start address or the default router and the pool mask
            int from = p.start != 0 ? p.start : p.router;
            if (from != 0 && Ip.isHostAddress(from, p.prefix)) {
                p.network = Ip.network(from, p.prefix);
                c.p("% Note: pool network set to " + Ip.cidr(p.network, p.prefix)
                        + " (change with: network A.B.C.D MASK)");
            } else {
                c.p("% Pool has no network - set it with: network A.B.C.D MASK");
            }
        }
        c.changed();
    }

    private static void bindings(Ctx c) {
        DhcpConfig d = c.be().dhcp;
        long now = c.now();
        c.p("IP address       Client-ID/              Lease expiration        Type");
        c.p("                 Hardware address");
        for (Map.Entry<Long, DhcpConfig.Lease> e : d.leases.entrySet()) {
            DhcpConfig.Lease l = e.getValue();
            String host = l.hostname().isEmpty() ? "" : " (" + l.hostname() + ")";
            c.p(Fmt.col(Ip.format(l.ip()), 17) + Fmt.col(io.github.horonet.net.Mac.cisco(e.getKey()), 24)
                    + Fmt.col("in " + Fmt.minutes(l.expires() - now) + host, 24) + "Automatic");
        }
    }

    private static void pools(Ctx c) {
        DhcpConfig d = c.be().dhcp;
        c.p("DHCP service is " + (d.enabled ? "on" : "off (service dhcp on)"));
        for (DhcpConfig.Pool p : d.pools) {
            int leased = 0;
            for (DhcpConfig.Lease l : d.leases.values()) {
                if (p.contains(l.ip())) {
                    leased++;
                }
            }
            c.blank();
            c.p("Pool " + p.name + " :");
            if (p.network == 0) {
                c.p(" % Pool has no network - it hands out nothing (network A.B.C.D MASK)");
            }
            c.p(" Network                    : " + (p.network == 0 ? "not set" : Ip.format(p.network) + " " + Fmt.mask(p.prefix)));
            c.p(" Default router             : " + Fmt.ipOr(p.router, "not set"));
            c.p(" DNS server                 : " + Fmt.ipOr(p.dns, "not set"));
            c.p(" Start address              : " + Fmt.ipOr(p.start, "first free address"));
            c.p(" Maximum users              : " + p.maxUsers);
            c.p(" Lease time                 : " + p.leaseMinutes + " min");
            c.p(" Leased addresses           : " + leased);
        }
    }

    private static void clearBinding(Ctx c, int ip) {
        DhcpConfig d = c.be().dhcp;
        if (ip == 0) {
            d.leases.clear();
        } else if (!d.leases.values().removeIf(l -> l.ip() == ip)) {
            c.p("% No binding for " + Ip.format(ip));
            return;
        }
        c.host.dataChanged();
    }

    // ================================================================== DNS

    private static void dnsAdd(Ctx c, String name, int ip) {
        if (!c.be().dns.put(name, ip)) {
            c.p("% Invalid name or the table is full (64 records)");
            return;
        }
        c.changed();
    }

    private static void dnsRemove(Ctx c, String name) {
        if (c.be().dns.records.remove(name.toLowerCase(Locale.ROOT)) == null) {
            c.p("% No record " + name);
            return;
        }
        c.changed();
    }

    private static void showDns(Ctx c) {
        var d = c.be().dns;
        c.p("DNS service is " + (d.enabled ? "on" : "off (service dns on)"));
        c.p(Fmt.pad("Name", 32) + "Address");
        for (Map.Entry<String, Integer> e : d.records.entrySet()) {
            c.p(Fmt.col(e.getKey(), 32) + Ip.format(e.getValue()));
        }
    }

    // ================================================================== sensors

    private static void sensor(Ctx c, String what, String v) {
        SensorConfig s = c.be().sensor;
        boolean on = v.equals("on");
        switch (what) {
            case "radius" -> s.radius = Text.clamp(Integer.parseInt(v), 2, 12);
            case "players" -> s.playersOnly = on;
            case "sky" -> s.skyMode = on;
            case "redstone" -> s.redstoneOut = on;
            case "add" -> {
                if (!s.names.contains(v)) {
                    if (s.names.size() >= SensorConfig.MAX_NAMES) {
                        c.p("% The list is full (" + SensorConfig.MAX_NAMES + " names)");
                        return;
                    }
                    s.names.add(v);
                }
            }
            case "remove" -> {
                if (!s.names.remove(v)) {
                    c.p("% " + v + " is not in the list");
                    return;
                }
            }
            default -> {
                return;
            }
        }
        c.changed();
    }

    private static void showSensor(Ctx c) {
        NetDeviceBlockEntity be = c.be();
        SensorConfig s = be.sensor;
        if (be instanceof SensorBlockEntity sb) {
            c.p("Value ............ " + sb.value() + " / 15 (raw " + sb.raw() + ")");
            c.p("Active ........... " + (sb.active() ? "yes" : "no"));
        }
        c.p("Redstone output .. " + (s.redstoneOut ? "on while active" : "off"));
        Kind k = be.kind();
        if (k == Kind.MOTION_SENSOR || k == Kind.PLAYER_SENSOR) {
            c.p("Radius ........... " + s.radius + " blocks");
        }
        if (k == Kind.MOTION_SENSOR) {
            c.p("Players only ..... " + (s.playersOnly ? "yes" : "no"));
        }
        if (k == Kind.LIGHT_SENSOR) {
            c.p("Mode ............. " + (s.skyMode ? "daylight (sky)" : "block light"));
        }
        if (k == Kind.PLAYER_SENSOR) {
            c.p("Players .......... " + (s.names.isEmpty() ? "everyone" : String.join(", ", s.names)));
        }
    }
}
