package io.github.horonet.net.engine;

import io.github.horonet.net.Ip;
import io.github.horonet.net.Kind;
import io.github.horonet.net.Proto;
import io.github.horonet.net.config.Acl;
import io.github.horonet.net.config.HostConfig;
import io.github.horonet.net.config.Iface;
import io.github.horonet.net.config.RouterConfig;
import io.github.horonet.net.config.SwitchConfig;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import javax.annotation.Nullable;

/**
 * One computed view of a level's network: port states, Wi-Fi associations, L2 broadcast domains (union-find),
 * L3 endpoints, routing tables, and packet traces over them. Built from a device snapshot and the physical scan;
 * no world access, so it can be reasoned about (and tested) as plain Java. Side effects of traffic (ARP learning,
 * ACL counters, deny logs) go through {@link Sink}.
 */
final class Topology {
    static final int TTL = 16;
    static final double INTERFERENCE_DISTANCE = 8.0;
    static final int MAX_REPEATER_DEPTH = 4;

    /** Side effects of traces. */
    interface Sink {
        void arp(Dev on, String iface, int ip, long mac);

        void aclHit(Dev router);

        /** Does this trace count ACL hits (explicit traffic) or is it a background check? */
        default boolean counts() {
            return true;
        }

        void aclDeny(Dev router, String acl, String iface, boolean in, Proto proto, int src, int dst);
    }

    static final Sink NO_SINK = new Sink() {
        @Override
        public boolean counts() {
            return false;
        }

        @Override
        public void arp(Dev on, String iface, int ip, long mac) {
        }

        @Override
        public void aclHit(Dev router) {
        }

        @Override
        public void aclDeny(Dev router, String acl, String iface, boolean in, Proto proto, int src, int dst) {
        }
    };

    /** Wi-Fi association of a client (host or repeater). radio null = failed, reason = lang key. */
    record Assoc(@Nullable Dev radio, double signal, String reason) {
    }

    record Radio(Dev dev, double range, int depth, boolean interference) {
    }

    record L2Edge(String a, String b, @Nullable PortRef pa, @Nullable PortRef pb) {
    }

    record Route(String code, int net, int prefix, int via, Ep ep) {
    }

    record Addr(int ip, int prefix, int gw, int dns, String source) {
    }

    final Map<String, Dev> devs;
    final CableScan phys;
    final double wifiRange;
    final long now;

    final Map<PortRef, PortState> ports = new HashMap<>();
    final Map<String, Assoc> assoc = new HashMap<>();
    final Map<String, Radio> radios = new LinkedHashMap<>();
    final UnionFind uf = new UnionFind();
    final List<L2Edge> edges = new ArrayList<>();
    final List<Ep> eps = new ArrayList<>();
    final Map<String, List<Ep>> epsByDev = new HashMap<>();
    final Map<Integer, List<Ep>> epsByDomain = new HashMap<>();
    final Map<String, List<Route>> routes = new HashMap<>();
    /** (dev key, message) warnings found in this build; the engine logs new ones. */
    final List<String[]> warnings = new ArrayList<>();

    Topology(Map<String, Dev> devs, CableScan phys, double wifiRange, long now) {
        this.devs = devs;
        this.phys = phys;
        this.wifiRange = wifiRange;
        this.now = now;
    }

    void build() {
        portStates();
        loops();
        wifi();
        l2();
        l3();
    }

    // ================================================================== physical / admin state

    private boolean adminDown(Dev d, int port) {
        if (d.rc != null) {
            return d.rc.ports[port].shutdown;
        }
        if (d.sc != null) {
            return d.sc.ports[port].shutdown;
        }
        return false;
    }

    private void portStates() {
        for (Dev d : devs.values()) {
            if (!d.kind.isBlock()) {
                continue;
            }
            for (int p = 0; p < d.kind.ports(); p++) {
                PortRef r = new PortRef(d.key, p);
                PortState s = phys.state.getOrDefault(r, PortState.UNPLUGGED);
                if (d.wireless()) {
                    s = PortState.NOT_USED;
                } else if (adminDown(d, p)) {
                    s = PortState.ADMIN_DOWN;
                }
                ports.put(r, s);
            }
        }
        for (Map.Entry<PortRef, PortRef> e : phys.peer.entrySet()) {
            PortState a = ports.get(e.getKey());
            PortState b = ports.get(e.getValue());
            if (a == PortState.UP && b != null && b != PortState.UP) {
                ports.put(e.getKey(), PortState.DOWN);
            }
        }
    }

    PortState port(PortRef r) {
        return ports.getOrDefault(r, PortState.UNPLUGGED);
    }

    /** Links whose both ends are up, each once. */
    private List<PortRef[]> upLinks() {
        List<PortRef[]> out = new ArrayList<>();
        for (Map.Entry<PortRef, PortRef> e : phys.peer.entrySet()) {
            PortRef a = e.getKey();
            PortRef b = e.getValue();
            if (key(a).compareTo(key(b)) < 0 && port(a) == PortState.UP && port(b) == PortState.UP
                    && devs.containsKey(a.dev()) && devs.containsKey(b.dev())) {
                out.add(new PortRef[] {a, b});
            }
        }
        return out;
    }

    private static String key(PortRef r) {
        return r.dev() + "#" + r.port();
    }

    /** No STP: every switch-to-switch link that is part of a cycle puts both ports in err-disable. */
    private void loops() {
        List<PortRef[]> sw = new ArrayList<>();
        for (PortRef[] l : upLinks()) {
            if (devs.get(l[0].dev()).kind.isSwitch() && devs.get(l[1].dev()).kind.isSwitch()) {
                sw.add(l);
            }
        }
        List<PortRef[]> looped = new ArrayList<>();
        for (PortRef[] e : sw) {
            if (e[0].dev().equals(e[1].dev()) || connectedWithout(sw, e)) {
                looped.add(e);
            }
        }
        for (PortRef[] e : looped) {
            for (PortRef p : e) {
                ports.put(p, PortState.ERR_DISABLED);
                Dev d = devs.get(p.dev());
                String n = d.portName(p.port());
                warnings.add(new String[] {d.key, "%SPANTREE-2-LOOP: loop detected on " + n + ", putting " + n
                        + " in err-disable state"});
            }
        }
    }

    private static boolean connectedWithout(List<PortRef[]> edges, PortRef[] skip) {
        String from = skip[0].dev();
        String to = skip[1].dev();
        Set<String> seen = new HashSet<>();
        ArrayDeque<String> q = new ArrayDeque<>();
        q.add(from);
        seen.add(from);
        while (!q.isEmpty()) {
            String c = q.poll();
            if (c.equals(to)) {
                return true;
            }
            for (PortRef[] e : edges) {
                if (e == skip) {
                    continue;
                }
                String o = e[0].dev().equals(c) ? e[1].dev() : e[1].dev().equals(c) ? e[0].dev() : null;
                if (o != null && seen.add(o)) {
                    q.add(o);
                }
            }
        }
        return false;
    }

    // ================================================================== Wi-Fi

    private void wifi() {
        List<Dev> candidates = new ArrayList<>();
        for (Dev d : devs.values()) {
            if (d.kind.isRadio() && d.wc != null && d.wc.radio && !d.wc.ssid.isEmpty()) {
                candidates.add(d);
            }
        }
        Map<String, Double> range = new HashMap<>();
        Map<String, Boolean> noisy = new HashMap<>();
        for (Dev c : candidates) {
            boolean interference = false;
            for (Dev o : candidates) {
                if (o != c && o.wc.channel == c.wc.channel && o.pos.distanceTo(c.pos) < INTERFERENCE_DISTANCE) {
                    interference = true;
                    break;
                }
            }
            noisy.put(c.key, interference);
            range.put(c.key, interference ? wifiRange * 0.75 : wifiRange);
        }
        for (Dev c : candidates) {
            if (c.kind == Kind.ACCESS_POINT) {
                radios.put(c.key, new Radio(c, range.get(c.key), 0, noisy.get(c.key)));
            }
        }
        // repeaters join hop by hop (each round can only use radios found before it)
        for (int depth = 1; depth <= MAX_REPEATER_DEPTH; depth++) {
            Map<String, Radio> found = new LinkedHashMap<>();
            for (Dev c : candidates) {
                if (c.kind != Kind.WIFI_REPEATER || radios.containsKey(c.key)) {
                    continue;
                }
                Assoc a = associate(c, c.wc.ssid, c.wc.psk);
                assoc.put(c.key, a);
                if (a.radio() != null) {
                    int parentDepth = radios.get(a.radio().key).depth();
                    found.put(c.key, new Radio(c, range.get(c.key), parentDepth + 1, noisy.get(c.key)));
                }
            }
            if (found.isEmpty()) {
                break;
            }
            radios.putAll(found);
        }
        // repeaters that would join deeper than MAX_REPEATER_DEPTH: keep growing a shadow chain (never used for
        // traffic) so they report chain_too_long instead of not_found
        Map<String, Radio> shadow = new HashMap<>(radios);
        boolean grew = true;
        for (int guard = 0; grew && guard < candidates.size(); guard++) {
            grew = false;
            Map<String, Radio> found = new LinkedHashMap<>();
            for (Dev c : candidates) {
                if (c.kind != Kind.WIFI_REPEATER || shadow.containsKey(c.key)) {
                    continue;
                }
                Assoc a = associate(shadow, c, c.wc.ssid, c.wc.psk);
                if (a.radio() != null) {
                    found.put(c.key, new Radio(c, range.get(c.key), MAX_REPEATER_DEPTH + 1, noisy.get(c.key)));
                    assoc.put(c.key, new Assoc(null, 0, "horonet.wifi.chain_too_long"));
                    grew = true;
                }
            }
            shadow.putAll(found);
        }
        for (Dev d : devs.values()) {
            if (d.kind.isHost() && d.wireless()) {
                assoc.put(d.key, associate(d, d.hc.ssid, d.hc.psk));
            }
        }
    }

    private Assoc associate(Dev client, String ssid, String key) {
        return associate(radios, client, ssid, key);
    }

    private static Assoc associate(Map<String, Radio> pool, Dev client, String ssid, String key) {
        if (ssid == null || ssid.isEmpty()) {
            return new Assoc(null, 0, "horonet.wifi.no_ssid");
        }
        Radio best = null;
        double bestD = Double.MAX_VALUE;
        for (Radio r : pool.values()) {
            if (r.dev() == client || !r.dev().wc.ssid.equals(ssid)) {
                continue;
            }
            double d = r.dev().pos.distanceTo(client.pos);
            if (d <= r.range() && d < bestD) {
                best = r;
                bestD = d;
            }
        }
        if (best == null) {
            return new Assoc(null, 0, "horonet.wifi.not_found");
        }
        if (!best.dev().wc.keyMatches(key)) {
            return new Assoc(null, 0, "horonet.wifi.auth_failed");
        }
        return new Assoc(best.dev(), Math.max(0.01, 1 - bestD / best.range()), "");
    }

    // ================================================================== L2

    static String hostNode(Dev d) {
        return "H:" + d.key;
    }

    static String radioNode(Dev d) {
        return "A:" + d.key;
    }

    static String switchNode(Dev d, int vlan) {
        return "S:" + d.key + ":" + vlan;
    }

    static String routerNode(Dev d, int port, int tag) {
        return "R:" + d.key + ":" + port + ":" + tag;
    }

    /**
     * Which L2 node frames with this tag (0 = untagged) reach on this port. A trunk facing a router also takes
     * frames tagged with its native VLAN into that VLAN (real switches accept them), so a sub-interface with
     * {@code encapsulation dot1Q <native>} works.
     */
    private Map<Integer, String> tags(PortRef r, boolean peerRouter) {
        Dev d = devs.get(r.dev());
        Map<Integer, String> m = new TreeMap<>();
        if (d == null) {
            return m;
        }
        if (d.rc != null) {
            m.put(0, routerNode(d, r.port(), 0));
            for (Map.Entry<Integer, Iface> e : d.rc.subs.entrySet()) {
                Iface f = e.getValue();
                if (RouterConfig.portOf(e.getKey()) == r.port() && f.dot1q > 0 && !f.shutdown) {
                    m.put(f.dot1q, routerNode(d, r.port(), f.dot1q));
                }
            }
        } else if (d.sc != null) {
            SwitchConfig.Port sp = d.sc.ports[r.port()];
            if (!sp.trunk) {
                if (d.sc.vlans.containsKey(sp.accessVlan)) {
                    m.put(0, switchNode(d, sp.accessVlan));
                }
            } else {
                if (d.sc.vlans.containsKey(sp.nativeVlan)) {
                    m.put(0, switchNode(d, sp.nativeVlan));
                    if (peerRouter) {
                        m.put(sp.nativeVlan, switchNode(d, sp.nativeVlan));
                    }
                }
                for (int v : d.sc.vlans.keySet()) {
                    if (v != sp.nativeVlan && sp.allows(v)) {
                        m.put(v, switchNode(d, v));
                    }
                }
            }
        } else if (d.kind.isRadio()) {
            m.put(0, radioNode(d));
        } else {
            m.put(0, hostNode(d));
        }
        return m;
    }

    private void l2() {
        for (Dev d : devs.values()) {
            if (d.kind.isHost()) {
                uf.node(hostNode(d));
            } else if (d.kind.isRadio()) {
                uf.node(radioNode(d));
            } else if (d.sc != null) {
                for (int v : d.sc.vlans.keySet()) {
                    uf.node(switchNode(d, v));
                }
            } else if (d.rc != null) {
                for (int p = 0; p < RouterConfig.PORTS; p++) {
                    uf.node(routerNode(d, p, 0));
                }
                // every sub-interface is its own node: an unconnected one must not share the "unknown" domain
                for (Map.Entry<Integer, Iface> e : d.rc.subs.entrySet()) {
                    if (e.getValue().dot1q > 0) {
                        uf.node(routerNode(d, RouterConfig.portOf(e.getKey()), e.getValue().dot1q));
                    }
                }
            }
        }
        for (PortRef[] l : upLinks()) {
            Dev da = devs.get(l[0].dev());
            Dev db = devs.get(l[1].dev());
            Map<Integer, String> a = tags(l[0], db != null && db.rc != null);
            Map<Integer, String> b = tags(l[1], da != null && da.rc != null);
            for (Map.Entry<Integer, String> e : a.entrySet()) {
                String other = b.get(e.getKey());
                if (other != null) {
                    uf.union(e.getValue(), other);
                    edges.add(new L2Edge(e.getValue(), other, l[0], l[1]));
                }
            }
            nativeMismatch(l[0], l[1]);
            nativeMismatch(l[1], l[0]);
        }
        for (Map.Entry<String, Assoc> e : assoc.entrySet()) {
            Dev client = devs.get(e.getKey());
            Dev radio = e.getValue().radio();
            if (client == null || radio == null) {
                continue;
            }
            if (client.kind.isRadio() && !radios.containsKey(client.key)) {
                continue;
            }
            String cn = client.kind.isRadio() ? radioNode(client) : hostNode(client);
            uf.union(cn, radioNode(radio));
            edges.add(new L2Edge(cn, radioNode(radio), null, null));
        }
    }

    private void nativeMismatch(PortRef a, PortRef b) {
        Dev da = devs.get(a.dev());
        Dev db = devs.get(b.dev());
        if (da.sc == null || db.sc == null) {
            if (da.sc != null && db.rc != null && !da.sc.ports[a.port()].trunk) {
                for (Map.Entry<Integer, Iface> e : db.rc.subs.entrySet()) {
                    if (RouterConfig.portOf(e.getKey()) == b.port() && e.getValue().dot1q > 0) {
                        warnings.add(new String[] {db.key, "%LINK-4-DOT1Q: sub-interface on " + db.portName(b.port())
                                + " faces access port " + da.portName(a.port()) + " of " + da.name()
                                + " - tagged frames are dropped"});
                        break;
                    }
                }
            }
            return;
        }
        SwitchConfig.Port pa = da.sc.ports[a.port()];
        SwitchConfig.Port pb = db.sc.ports[b.port()];
        if (pa.trunk && pb.trunk && pa.nativeVlan != pb.nativeVlan) {
            warnings.add(new String[] {da.key, "%CDP-4-NATIVE_VLAN_MISMATCH: Native VLAN mismatch discovered on "
                    + da.portName(a.port()) + " (" + pa.nativeVlan + "), with " + db.name() + " "
                    + db.portName(b.port()) + " (" + pb.nativeVlan + ")"});
        }
    }

    int domainOf(String node) {
        return uf.has(node) ? uf.find(node) : -1;
    }

    // ================================================================== L3

    /** The address a host would use now (static, DHCP lease, or APIPA). */
    Addr hostAddr(Dev d) {
        HostConfig hc = d.hc;
        if (hc == null) {
            return new Addr(0, 0, 0, 0, "none");
        }
        if (!hc.dhcp) {
            return hc.ip == 0 ? new Addr(0, 0, 0, 0, "none") : new Addr(hc.ip, hc.prefix, hc.gateway, hc.dns, "static");
        }
        if (hc.hasLease(now)) {
            return new Addr(hc.leaseIp, hc.leasePrefix, hc.leaseGw, hc.leaseDns, "dhcp");
        }
        return new Addr(Ip.apipa(d.mac), 16, 0, 0, "apipa");
    }

    /** Is the host's NIC connected (wired port up, or associated)? */
    boolean hostLink(Dev d) {
        if (d.wireless()) {
            Assoc a = assoc.get(d.key);
            return a != null && a.radio() != null;
        }
        return port(new PortRef(d.key, 0)) == PortState.UP;
    }

    void l3() {
        eps.clear();
        epsByDev.clear();
        epsByDomain.clear();
        routes.clear();
        for (Dev d : devs.values()) {
            if (d.kind.isHost()) {
                if (!hostLink(d)) {
                    continue;
                }
                Addr a = hostAddr(d);
                if (a.ip() != 0 && !Ip.isApipa(a.ip())) {
                    add(new Ep(d, d.portName(0), 0, a.ip(), a.prefix(), a.gw(), hostNode(d), false, null));
                }
            } else if (d.rc != null) {
                for (int p = 0; p < RouterConfig.PORTS; p++) {
                    Iface f = d.rc.ports[p];
                    boolean up = port(new PortRef(d.key, p)) == PortState.UP;
                    if (up && !f.shutdown && f.ip != 0) {
                        add(new Ep(d, RouterConfig.ifaceName(p, 0), p, f.ip, f.prefix, 0, routerNode(d, p, 0), true, f));
                    }
                }
                for (Map.Entry<Integer, Iface> e : d.rc.subs.entrySet()) {
                    int p = RouterConfig.portOf(e.getKey());
                    Iface f = e.getValue();
                    boolean up = port(new PortRef(d.key, p)) == PortState.UP;
                    if (up && !f.shutdown && f.dot1q > 0 && f.ip != 0) {
                        add(new Ep(d, RouterConfig.ifaceName(p, RouterConfig.subOf(e.getKey())), p, f.ip, f.prefix, 0,
                                routerNode(d, p, f.dot1q), true, f));
                    }
                }
            } else if (d.sc != null) {
                SwitchConfig sc = d.sc;
                if (!sc.sviShutdown && sc.sviIp != 0 && sc.vlans.containsKey(sc.sviVlan)) {
                    add(new Ep(d, "Vlan" + sc.sviVlan, -1, sc.sviIp, sc.sviPrefix, sc.defaultGateway,
                            switchNode(d, sc.sviVlan), false, null));
                }
            }
        }
        duplicates();
        for (Dev d : devs.values()) {
            if (d.rc != null) {
                routes.put(d.key, buildRoutes(d));
            }
        }
    }

    private void add(Ep e) {
        e.domain = domainOf(e.node);
        eps.add(e);
        epsByDev.computeIfAbsent(e.dev.key, k -> new ArrayList<>()).add(e);
        epsByDomain.computeIfAbsent(e.domain, k -> new ArrayList<>()).add(e);
    }

    private void duplicates() {
        for (List<Ep> list : epsByDomain.values()) {
            Map<Integer, List<Ep>> byIp = new HashMap<>();
            for (Ep e : list) {
                byIp.computeIfAbsent(e.ip, k -> new ArrayList<>()).add(e);
            }
            for (List<Ep> same : byIp.values()) {
                if (same.size() < 2) {
                    continue;
                }
                same.sort(Comparator.<Ep>comparingLong(e -> e.dev.mac).thenComparing(e -> e.dev.key)
                        .thenComparing(e -> e.ifaceName));
                for (int i = 0; i < same.size(); i++) {
                    Ep e = same.get(i);
                    Ep other = same.get(i == 0 ? 1 : 0);
                    if (i > 0) {
                        e.disabled = true;
                    }
                    warnings.add(new String[] {e.dev.key, "%IP-4-DUPADDR: Duplicate address " + Ip.format(e.ip)
                            + " on " + e.ifaceName + ", sourced by " + io.github.horonet.net.Mac.cisco(other.dev.mac)
                            + (i > 0 ? " - this interface is disabled" : "")});
                }
            }
        }
    }

    private List<Route> buildRoutes(Dev d) {
        List<Route> out = new ArrayList<>();
        List<Ep> own = epsByDev.getOrDefault(d.key, List.of());
        for (Ep e : own) {
            if (!e.disabled) {
                out.add(new Route("C", Ip.network(e.ip, e.prefix), e.prefix, 0, e));
            }
        }
        for (RouterConfig.StaticRoute r : d.rc.routes) {
            for (Ep e : own) {
                if (!e.disabled && Ip.inSubnet(r.nextHop(), e.ip, e.prefix)) {
                    out.add(new Route(r.prefix() == 0 ? "S*" : "S", r.net(), r.prefix(), r.nextHop(), e));
                    break;
                }
            }
        }
        // longest prefix first; connected before static on equal prefixes (stable sort)
        out.sort((a, b) -> Integer.compare(b.prefix(), a.prefix()));
        return out;
    }

    @Nullable
    Route lookup(Dev router, int dst) {
        for (Route r : routes.getOrDefault(router.key, List.of())) {
            if (Ip.inSubnet(dst, r.net(), r.prefix())) {
                return r;
            }
        }
        return null;
    }

    /** The endpoint a host / switch talks from (its NIC or SVI), or null. Routers have none. */
    @Nullable
    Ep primaryEp(Dev d) {
        if (d.rc != null) {
            return null;
        }
        List<Ep> l = epsByDev.get(d.key);
        return l == null || l.isEmpty() ? null : l.get(0);
    }

    @Nullable
    Ep arp(int domain, int ip, @Nullable Ep exclude) {
        for (Ep e : epsByDomain.getOrDefault(domain, List.of())) {
            if (e.ip == ip && !e.disabled && e != exclude) {
                return e;
            }
        }
        return null;
    }

    /** Any endpoint with this address (src's domain first). */
    @Nullable
    Ep findEp(int ip, int preferDomain) {
        Ep any = null;
        for (Ep e : eps) {
            if (e.ip == ip && !e.disabled) {
                if (e.domain == preferDomain) {
                    return e;
                }
                if (any == null) {
                    any = e;
                }
            }
        }
        return any;
    }

    private boolean owns(Dev d, int ip) {
        for (Ep e : epsByDev.getOrDefault(d.key, List.of())) {
            if (e.ip == ip && !e.disabled) {
                return true;
            }
        }
        return false;
    }

    // ================================================================== traces

    private static Hop hop(Ep e) {
        return new Hop(e.dev.name(), e.dev.kind, e.ifaceName, e.ip);
    }

    /** Why a device cannot send at all (lang key), or "" when it can. */
    String sendFailure(Dev d) {
        if (d.rc != null) {
            return epsByDev.getOrDefault(d.key, List.of()).isEmpty() ? TraceResult.NO_LINK : "";
        }
        if (d.kind.isHost()) {
            if (!hostLink(d)) {
                return TraceResult.NO_LINK;
            }
            Ep e = primaryEp(d);
            if (e == null) {
                return TraceResult.NO_IP;
            }
            return e.disabled ? TraceResult.DUPLICATE : "";
        }
        Ep e = primaryEp(d);
        return e == null ? TraceResult.NO_IP : e.disabled ? TraceResult.DUPLICATE : "";
    }

    /** One-way trace from a device to an address. reply = this is the answer of a reach(): no service check. */
    TraceResult trace(Dev src, int dst, Proto proto, boolean reply, Sink sink) {
        List<Hop> hops = new ArrayList<>();
        String why = sendFailure(src);
        if (!why.isEmpty()) {
            return TraceResult.fail(why, "", hops);
        }
        if (src.rc != null) {
            if (owns(src, dst)) {
                hops.add(new Hop(src.name(), src.kind, "", dst));
                return deliver(src, proto, reply, hops);
            }
            Route r = lookup(src, dst);
            if (r == null) {
                hops.add(new Hop(src.name(), src.kind, "", 0));
                return TraceResult.fail(TraceResult.NO_ROUTE, src.name(), hops);
            }
            hops.add(hop(r.ep()));
            // locally generated traffic is not filtered by outbound ACLs (like IOS)
            return walk(r.ep(), r.via() == 0 ? dst : r.via(), r.ep().ip, dst, proto, reply, sink, hops);
        }
        Ep start = primaryEp(src);
        hops.add(hop(start));
        if (dst == start.ip) {
            return deliver(src, proto, reply, hops);
        }
        int next;
        if (Ip.inSubnet(dst, start.ip, start.prefix)) {
            next = dst;
        } else {
            if (start.gateway == 0 || !Ip.inSubnet(start.gateway, start.ip, start.prefix)) {
                return TraceResult.fail(TraceResult.NO_GATEWAY, "", hops);
            }
            next = start.gateway;
        }
        return walk(start, next, start.ip, dst, proto, reply, sink, hops);
    }

    private TraceResult walk(Ep cur, int next, int srcIp, int dst, Proto proto, boolean reply, Sink sink,
                             List<Hop> hops) {
        for (int ttl = TTL; ttl > 0; ttl--) {
            Ep t = arp(cur.domain, next, cur);
            if (t == null) {
                return TraceResult.fail(next == dst ? TraceResult.HOST_DOWN : TraceResult.ARP_FAILED,
                        Ip.format(next), hops);
            }
            sink.arp(cur.dev, cur.ifaceName, t.ip, t.dev.mac);
            sink.arp(t.dev, t.ifaceName, cur.ip, cur.dev.mac);
            hops.add(hop(t));
            if (!t.router) {
                if (t.ip == dst) {
                    return deliver(t.dev, proto, reply, hops);
                }
                return TraceResult.fail(TraceResult.NO_ROUTE, t.dev.name(), hops);
            }
            String denied = acl(t, true, srcIp, dst, proto, sink);
            if (denied != null) {
                return TraceResult.fail(TraceResult.ACL_DENIED, t.dev.name() + " " + denied, hops);
            }
            if (owns(t.dev, dst)) {
                return deliver(t.dev, proto, reply, hops);
            }
            Route r = lookup(t.dev, dst);
            if (r == null) {
                return TraceResult.fail(TraceResult.NO_ROUTE, t.dev.name(), hops);
            }
            denied = acl(r.ep(), false, srcIp, dst, proto, sink);
            if (denied != null) {
                return TraceResult.fail(TraceResult.ACL_DENIED, t.dev.name() + " " + denied, hops);
            }
            if (r.ep() != t) {
                hops.add(hop(r.ep()));
            }
            cur = r.ep();
            next = r.via() == 0 ? dst : r.via();
        }
        return TraceResult.fail(TraceResult.TTL, "", hops);
    }

    private static TraceResult deliver(Dev d, Proto proto, boolean reply, List<Hop> hops) {
        if (!reply && !d.host.serviceUp(proto)) {
            return TraceResult.fail(TraceResult.SERVICE_OFF, d.name(), hops);
        }
        return new TraceResult(true, "", "", List.copyOf(hops), d.host);
    }

    /** Applies the interface's ACL; returns the ACL name when the packet is denied, null when permitted. */
    @Nullable
    private String acl(Ep e, boolean in, int src, int dst, Proto proto, Sink sink) {
        if (e.iface == null || e.dev.rc == null) {
            return null;
        }
        String name = in ? e.iface.aclIn : e.iface.aclOut;
        if (name.isEmpty()) {
            return null;
        }
        Acl acl = e.dev.rc.acls.get(name);
        if (acl == null) {
            return null; // a missing list permits everything, like IOS
        }
        for (Acl.Rule r : acl.rules) {
            if (r.matches(proto, src, dst)) {
                if (sink.counts()) {
                    r.hits++;
                    sink.aclHit(e.dev);
                }
                if (r.permit) {
                    return null;
                }
                sink.aclDeny(e.dev, name, e.ifaceName, in, proto, src, dst);
                return name;
            }
        }
        sink.aclDeny(e.dev, name, e.ifaceName, in, proto, src, dst);
        return name;
    }

    /** Source address a device's packets towards dst carry (0 if it cannot send). */
    int sourceIp(Dev d, int dst) {
        if (d.rc != null) {
            if (owns(d, dst)) {
                return dst;
            }
            Route r = lookup(d, dst);
            return r == null ? 0 : r.ep().ip;
        }
        Ep e = primaryEp(d);
        return e == null ? 0 : e.ip;
    }

    /** Trace there and back. */
    TraceResult reach(Dev src, int dst, Proto proto, Sink sink) {
        TraceResult there = trace(src, dst, proto, false, sink);
        if (!there.ok() || there.target() == null) {
            return there;
        }
        Dev target = devs.get(there.target().netKey());
        int back = sourceIp(src, dst);
        if (target == null || back == 0) {
            return there;
        }
        TraceResult reply = trace(target, back, proto, true, sink);
        if (!reply.ok() || reply.target() == null || !reply.target().netKey().equals(src.key)) {
            return TraceResult.fail(reply.ok() ? TraceResult.HOST_DOWN : reply.reason(),
                    reply.detail().isEmpty() ? "reply" : reply.detail(), reply.hops());
        }
        return there;
    }

    // ================================================================== diagnostics

    /** MAC address table of a switch: (vlan, mac, port name) learned through each up port. */
    List<String[]> macTable(Dev sw) {
        List<String[]> out = new ArrayList<>();
        if (sw.sc == null) {
            return out;
        }
        String own = "S:" + sw.key + ":";
        Map<String, List<L2Edge>> adj = new HashMap<>();
        for (L2Edge e : edges) {
            adj.computeIfAbsent(e.a(), k -> new ArrayList<>()).add(e);
            adj.computeIfAbsent(e.b(), k -> new ArrayList<>()).add(e);
        }
        for (L2Edge e : edges) {
            PortRef local;
            String near;
            String far;
            if (e.pa() != null && e.pa().dev().equals(sw.key) && e.a().startsWith(own)) {
                local = e.pa();
                near = e.a();
                far = e.b();
            } else if (e.pb() != null && e.pb().dev().equals(sw.key) && e.b().startsWith(own)) {
                local = e.pb();
                near = e.b();
                far = e.a();
            } else {
                continue;
            }
            int vlan = Integer.parseInt(near.substring(own.length()));
            Set<String> seen = new HashSet<>();
            ArrayDeque<String> q = new ArrayDeque<>();
            seen.add(far);
            q.add(far);
            Set<Long> macs = new java.util.TreeSet<>();
            while (!q.isEmpty()) {
                String n = q.poll();
                Dev d = devOfNode(n);
                if (d != null && !d.kind.isSwitch()) {
                    macs.add(d.mac);
                }
                for (L2Edge x : adj.getOrDefault(n, List.of())) {
                    String o = x.a().equals(n) ? x.b() : x.a();
                    if (!o.startsWith(own) && seen.add(o)) {
                        q.add(o);
                    }
                }
            }
            for (long m : macs) {
                out.add(new String[] {String.valueOf(vlan), io.github.horonet.net.Mac.cisco(m), sw.portName(local.port())});
            }
        }
        return out;
    }

    @Nullable
    private Dev devOfNode(String node) {
        int first = node.indexOf(':');
        if (first < 0) {
            return null;
        }
        String rest = node.substring(first + 1);
        int second = rest.indexOf(':');
        return devs.get(second < 0 ? rest : rest.substring(0, second));
    }
}
