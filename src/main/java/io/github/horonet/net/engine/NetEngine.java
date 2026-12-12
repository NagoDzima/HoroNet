package io.github.horonet.net.engine;

import io.github.horonet.Config;
import io.github.horonet.HoroNet;
import io.github.horonet.net.Ip;
import io.github.horonet.net.Kind;
import io.github.horonet.net.Mac;
import io.github.horonet.net.NetDeviceBlockEntity;
import io.github.horonet.net.NetHost;
import io.github.horonet.net.Proto;
import io.github.horonet.net.TabletHost;
import io.github.horonet.net.cabinet.CabinetBlockEntity;
import io.github.horonet.net.cabinet.CabinetLayout;
import io.github.horonet.net.config.DnsConfig;
import io.github.horonet.net.config.Iface;
import io.github.horonet.net.config.RouterConfig;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

/**
 * The network of one server level. Rebuilds its {@link Topology} when marked dirty (devices / cables / config
 * changed) and every {@code network.rebuildInterval} ticks (Wi-Fi movement, DHCP timers). Owns runtime state:
 * ARP tables, link-change logging, ACL deny log rate limits.
 *
 * <p>Public API (server thread only; every call works on an up-to-date topology):
 * <ul>
 * <li>{@link #of(ServerLevel)}, {@link #markDirty()}, {@link #markDirty(Level)}</li>
 * <li>{@link #status(NetHost)} - link, effective IP config, Wi-Fi signal, reason key</li>
 * <li>{@link #trace(NetHost, int, Proto)} - one way; {@link #reach(NetHost, int, Proto)} /
 *     {@link #reach(NetHost, NetHost, Proto)} - there and back</li>
 * <li>{@link #resolve(NetHost, String)} - IP literal or DNS lookup via the host's DNS server</li>
 * <li>{@link #discover(NetHost, Proto, Set)} - reachable hosts of given kinds in src's broadcast domain</li>
 * <li>{@link #findByIp(NetHost, int)}, {@link #routerTable(NetHost)}, {@link #links()}, {@link #arp(NetHost)},
 *     {@link #macTable(NetHost)}, {@link #ports(NetHost)}, {@link #wifiClients(NetHost)},
 *     {@link #dhcpRenew(NetHost)}, {@link #dhcpRelease(NetHost)}, {@link #statusTag(NetHost)}</li>
 * </ul>
 */
@EventBusSubscriber(modid = HoroNet.MODID)
public final class NetEngine {
    /** ARP entries expire after 5 minutes. */
    public static final long ARP_TTL = 6000;
    private static final int MAX_ARP = 256;
    private static final long DENY_LOG_INTERVAL = 200;
    private static final Map<ServerLevel, NetEngine> ENGINES = new HashMap<>();

    private final ServerLevel level;
    private boolean dirty = true;
    private boolean physDirty = true;
    private long lastBuild = Long.MIN_VALUE / 2;
    private int builds;
    private boolean building;
    @Nullable private CableScan phys;
    @Nullable private Topology topo;

    private final Map<String, Map<Integer, ArpEntry>> arpTables = new HashMap<>();
    private final Map<String, String> lastDomain = new HashMap<>();
    private final Map<PortRef, PortState> lastPorts = new HashMap<>();
    private final Map<String, String> lastAssoc = new HashMap<>();
    private Set<String> lastWarnings = new HashSet<>();
    private final Map<String, Long> denyLogged = new HashMap<>();
    /** > 0 while background checks run: traces then neither count ACL hits nor log denies. */
    private int quiet;

    private NetEngine(ServerLevel level) {
        this.level = level;
    }

    public static NetEngine of(ServerLevel level) {
        return ENGINES.computeIfAbsent(level, NetEngine::new);
    }

    /**
     * Marks the engine of this level dirty (no-op on the client, and when the level has no engine yet: a new
     * engine starts dirty anyway, and chunk unloading at shutdown must not create engines).
     */
    public static void markDirty(Level level) {
        if (level instanceof ServerLevel sl) {
            NetEngine e = ENGINES.get(sl);
            if (e != null) {
                e.markDirty();
            }
        }
    }

    /** Physical change (cable / device block placed or broken, block entity loaded or unloaded): rescan cables. */
    public void markDirty() {
        dirty = true;
        physDirty = true;
    }

    /** Configuration-only change (CLI / GUI): rebuild the logical topology, keep the last cable scan. */
    public void markConfigDirty() {
        dirty = true;
    }

    /** As {@link #markConfigDirty()} for the engine of this level (no-op on the client / without an engine). */
    public static void markConfigDirty(Level level) {
        if (level instanceof ServerLevel sl) {
            NetEngine e = ENGINES.get(sl);
            if (e != null) {
                e.markConfigDirty();
            }
        }
    }

    /**
     * Runs a background check (periodic summaries, polling, screen refresh): traces inside still learn ARP but do
     * not count ACL hits or write ACL deny log lines. Only explicit traffic counts.
     */
    public <T> T quietly(java.util.function.Supplier<T> check) {
        quiet++;
        try {
            return check.get();
        } finally {
            quiet--;
        }
    }

    /** {@link #quietly(java.util.function.Supplier)} on the engine of this level. */
    public static <T> T quietly(ServerLevel level, java.util.function.Supplier<T> check) {
        return of(level).quietly(check);
    }

    public ServerLevel level() {
        return level;
    }

    // ================================================================== building

    private Topology fresh() {
        if (topo == null || (dirty && !building)) {
            rebuild();
        }
        return topo;
    }

    private Map<String, Dev> gather() {
        Map<String, Dev> devs = new LinkedHashMap<>();
        int max = Config.SERVER.maxDevicesPerLevel.get();
        for (Map.Entry<BlockPos, Kind> e : DeviceIndex.snapshot(level).entrySet()) {
            if (devs.size() >= max) {
                break;
            }
            BlockPos pos = e.getKey();
            if (!level.isLoaded(pos)) {
                continue;
            }
            BlockEntity be = level.getBlockEntity(pos);
            if (be instanceof NetDeviceBlockEntity d && !d.isRemoved()) {
                Dev dev = new Dev(d);
                devs.put(dev.key, dev);
            }
        }
        for (BlockPos pos : DeviceIndex.cabinets(level)) {
            if (!level.isLoaded(pos) || !(level.getBlockEntity(pos) instanceof CabinetBlockEntity c) || c.isRemoved()) {
                continue;
            }
            for (int slot = 0; slot < CabinetLayout.SLOTS; slot++) {
                NetDeviceBlockEntity d = c.device(slot);
                if (d != null && devs.size() < max) {
                    Dev dev = new Dev(d);
                    devs.put(dev.key, dev);
                }
            }
        }
        for (ServerPlayer p : new ArrayList<>(level.players())) {
            if (!p.isSpectator() && p.isAlive()) {
                TabletHost t = TabletHost.find(p);
                if (t != null) {
                    Dev dev = new Dev(t);
                    devs.put(dev.key, dev);
                }
            }
        }
        return devs;
    }

    private void rebuild() {
        building = true;
        try {
            long now = level.getGameTime();
            Map<String, Dev> devs = gather();
            if (phys == null || physDirty || builds % 5 == 0) {
                phys = CableScan.scan(level, devs, Config.SERVER.maxCableLength.get());
            }
            dirty = false;
            physDirty = false;
            Topology t = new Topology(devs, phys, Config.SERVER.wifiRange.get(), now);
            t.build();
            topo = t;
            if (Dhcp.process(t, lastDomain, sink(), this::log)) {
                t.l3();
            }
            lastDomain.keySet().retainAll(devs.keySet());
            logChanges(t);
            arpTables.keySet().retainAll(devs.keySet());
            lastBuild = now;
            builds++;
        } finally {
            building = false;
        }
    }

    private void log(Dev d, String text) {
        d.host.log().add(level.getGameTime(), text);
        d.host.dataChanged();
    }

    private void logChanges(Topology t) {
        for (Map.Entry<PortRef, PortState> e : t.ports.entrySet()) {
            PortState old = lastPorts.put(e.getKey(), e.getValue());
            PortState now = e.getValue();
            if (old != null && (old == PortState.UP) != (now == PortState.UP)) {
                Dev d = t.devs.get(e.getKey().dev());
                if (d != null) {
                    log(d, "%LINK-3-UPDOWN: Interface " + d.portName(e.getKey().port()) + ", changed state to "
                            + (now == PortState.UP ? "up" : "down (" + now.id().replace('_', ' ') + ")"));
                }
            }
        }
        lastPorts.keySet().retainAll(t.ports.keySet());
        for (Map.Entry<String, Topology.Assoc> e : t.assoc.entrySet()) {
            Topology.Assoc a = e.getValue();
            String sig = a.radio() != null ? "ok:" + a.radio().key : a.reason();
            String old = lastAssoc.put(e.getKey(), sig);
            Dev d = t.devs.get(e.getKey());
            if (d == null || sig.equals(old) || (old == null && a.radio() == null)) {
                continue;
            }
            if (a.radio() != null) {
                log(d, "%WLAN-6-ASSOC: associated to SSID \"" + a.radio().wc.ssid + "\" via " + a.radio().name());
            } else {
                log(d, "%WLAN-4-ASSOC_FAIL: " + switch (a.reason()) {
                    case "horonet.wifi.auth_failed" -> "authentication failed (wrong key)";
                    case "horonet.wifi.not_found" -> "SSID not found in range";
                    case "horonet.wifi.chain_too_long" -> "repeater chain too long";
                    default -> "no SSID configured";
                });
            }
        }
        lastAssoc.keySet().retainAll(t.assoc.keySet());
        Set<String> warnings = new HashSet<>();
        List<String[]> all = new ArrayList<>(t.warnings);
        all.addAll(phys.logs);
        for (String[] w : all) {
            String k = w[0] + "|" + w[1];
            if (warnings.add(k) && !lastWarnings.contains(k)) {
                Dev d = t.devs.get(w[0]);
                if (d != null) {
                    log(d, w[1]);
                }
            }
        }
        lastWarnings = warnings;
    }

    private Topology.Sink sink() {
        boolean counting = quiet == 0;
        return new Topology.Sink() {
            @Override
            public boolean counts() {
                return counting;
            }

            @Override
            public void arp(Dev on, String iface, int ip, long mac) {
                Map<Integer, ArpEntry> table = arpTables.computeIfAbsent(on.key, k -> new LinkedHashMap<>());
                table.remove(ip);
                table.put(ip, new ArpEntry(ip, mac, iface, level.getGameTime()));
                if (table.size() > MAX_ARP) {
                    table.remove(table.keySet().iterator().next());
                }
            }

            @Override
            public void aclHit(Dev router) {
                if (counting) {
                    router.host.dataChanged();
                }
            }

            @Override
            public void aclDeny(Dev router, String acl, String iface, boolean in, Proto proto, int src, int dst) {
                if (!counting) {
                    return;
                }
                String k = router.key + "|" + acl + "|" + iface + "|" + in;
                long now = level.getGameTime();
                Long last = denyLogged.get(k);
                if (last == null || now - last >= DENY_LOG_INTERVAL || now < last) {
                    denyLogged.put(k, now);
                    log(router, "%SEC-6-IPACCESSLOGP: list " + acl + " denied " + proto.keyword() + " "
                            + Ip.format(src) + " -> " + Ip.format(dst) + " on " + iface + (in ? " in" : " out"));
                }
            }
        };
    }

    private void tick() {
        long now = level.getGameTime();
        long interval = Config.SERVER.rebuildInterval.get();
        if ((dirty && now - lastBuild >= 2) || now - lastBuild >= interval || now < lastBuild) {
            rebuild();
        }
        if (now % 1200 == 0) {
            for (Map<Integer, ArpEntry> t : arpTables.values()) {
                t.values().removeIf(a -> now - a.time() > ARP_TTL);
            }
            denyLogged.values().removeIf(t -> now - t > DENY_LOG_INTERVAL);
        }
    }

    @SubscribeEvent
    public static void onLevelTick(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel sl)) {
            return;
        }
        NetEngine e = ENGINES.get(sl);
        if (e == null) {
            long interval = Config.SERVER.rebuildInterval.get();
            if (sl.getGameTime() % interval != 0 || (DeviceIndex.count(sl) == 0 && !anyTablet(sl))) {
                return;
            }
            e = of(sl);
        }
        e.tick();
    }

    private static boolean anyTablet(ServerLevel sl) {
        for (ServerPlayer p : sl.players()) {
            if (TabletHost.carries(p)) {
                return true;
            }
        }
        return false;
    }

    @SubscribeEvent
    public static void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel sl) {
            ENGINES.remove(sl);
        }
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        ENGINES.clear();
    }

    // ================================================================== API

    @Nullable
    private Dev dev(Topology t, NetHost h) {
        return t.devs.get(h.netKey());
    }

    /** Live NIC / management state of a device (see {@link HostStatus}). */
    public HostStatus status(NetHost host) {
        Topology t = fresh();
        Dev d = dev(t, host);
        if (d == null) {
            return HostStatus.none(TraceResult.NOT_IN_LEVEL);
        }
        if (d.kind.isHost()) {
            boolean wireless = d.wireless();
            Topology.Assoc a = wireless ? t.assoc.get(d.key) : null;
            double signal = a != null && a.radio() != null ? a.signal() : 0;
            String apName = a != null && a.radio() != null ? a.radio().name() : null;
            String ssid = wireless && d.hc != null ? d.hc.ssid : "";
            if (!t.hostLink(d)) {
                String reason = wireless ? (a != null ? a.reason() : "horonet.wifi.no_ssid") : TraceResult.NO_LINK;
                return new HostStatus(false, wireless, 0, 0, 0, 0, "none", false, 0, ssid, null, reason);
            }
            Topology.Addr addr = t.hostAddr(d);
            Ep ep = t.primaryEp(d);
            boolean usable = ep != null && !ep.disabled;
            String reason = usable ? "" : ep != null ? TraceResult.DUPLICATE : TraceResult.NO_IP;
            return new HostStatus(true, wireless, addr.ip(), addr.prefix(), addr.gw(), addr.dns(), addr.source(),
                    usable, signal, ssid, apName, reason);
        }
        List<Ep> eps = t.epsByDev.getOrDefault(d.key, List.of());
        Ep first = eps.isEmpty() ? null : eps.get(0);
        boolean link = false;
        for (int p = 0; p < d.kind.ports(); p++) {
            link |= t.port(new PortRef(d.key, p)) == PortState.UP;
        }
        if (d.kind.isRadio()) {
            Topology.Assoc a = t.assoc.get(d.key);
            boolean radioOn = t.radios.containsKey(d.key);
            String reason = link || radioOn ? "" : a != null && !a.reason().isEmpty() ? a.reason() : TraceResult.NO_LINK;
            return new HostStatus(link || radioOn, false, 0, 0, 0, 0, "none", false,
                    a != null && a.radio() != null ? a.signal() : 0, d.wc != null ? d.wc.ssid : "",
                    a != null && a.radio() != null ? a.radio().name() : null, reason);
        }
        if (first == null) {
            return new HostStatus(link, false, 0, 0, 0, 0, "none", false, 0, "", null,
                    link ? TraceResult.NO_IP : TraceResult.NO_LINK);
        }
        return new HostStatus(link, false, first.ip, first.prefix, first.gateway, 0, "static", !first.disabled, 0, "",
                null, first.disabled ? TraceResult.DUPLICATE : "");
    }

    /** One-way packet trace from src to dstIp (hops, target, reason key). Counts ACL hits and learns ARP. */
    public TraceResult trace(NetHost src, int dstIp, Proto proto) {
        Topology t = fresh();
        Dev d = dev(t, src);
        if (d == null) {
            return TraceResult.fail(TraceResult.NOT_IN_LEVEL, "", List.of());
        }
        return t.trace(d, dstIp, proto, false, sink());
    }

    /** Trace there and the answer back (asymmetric routing / return ACLs break it). */
    public TraceResult reach(NetHost src, int dstIp, Proto proto) {
        Topology t = fresh();
        Dev d = dev(t, src);
        if (d == null) {
            return TraceResult.fail(TraceResult.NOT_IN_LEVEL, "", List.of());
        }
        return t.reach(d, dstIp, proto, sink());
    }

    /** Can src talk to dst with this protocol, both ways? */
    public boolean reach(NetHost src, NetHost dst, Proto proto) {
        Topology t = fresh();
        Dev s = dev(t, src);
        Dev d = dev(t, dst);
        if (s == null || d == null) {
            return false;
        }
        List<Ep> eps = t.epsByDev.getOrDefault(d.key, List.of());
        for (Ep e : eps) {
            if (!e.disabled) {
                TraceResult r = t.reach(s, e.ip, proto, sink());
                if (r.ok() && r.target() != null && r.target().netKey().equals(d.key)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** An IP literal, or a name looked up on src's DNS server (DNS must be reachable both ways). */
    public Resolution resolve(NetHost src, String nameOrIp) {
        OptionalInt lit = Ip.parse(nameOrIp);
        if (lit.isPresent()) {
            return new Resolution(lit.getAsInt(), "", false);
        }
        Topology t = fresh();
        Dev d = dev(t, src);
        if (d == null) {
            return new Resolution(0, TraceResult.NOT_IN_LEVEL, false);
        }
        int dnsIp = d.kind.isHost() ? t.hostAddr(d).dns() : 0;
        if (dnsIp == 0) {
            return new Resolution(0, TraceResult.NO_DNS, false);
        }
        TraceResult r = t.reach(d, dnsIp, Proto.DNS, sink());
        if (!r.ok() || r.target() == null || r.target().device() == null) {
            return new Resolution(0, r.ok() ? TraceResult.NO_DNS : r.reason(), false);
        }
        DnsConfig dns = r.target().device().dns;
        Integer ip = dns != null ? dns.lookup(nameOrIp) : null;
        return ip == null ? new Resolution(0, TraceResult.NAME_NOT_FOUND, true) : new Resolution(ip, "", true);
    }

    /** Hosts of these kinds in src's broadcast domain that src reaches with proto (both ways). */
    public List<NetHost> discover(NetHost src, Proto proto, Set<Kind> kinds) {
        Topology t = fresh();
        Dev s = dev(t, src);
        List<NetHost> out = new ArrayList<>();
        Ep ep = s == null ? null : t.primaryEp(s);
        if (ep == null || ep.disabled) {
            return out;
        }
        for (Ep e : new ArrayList<>(t.epsByDomain.getOrDefault(ep.domain, List.of()))) {
            if (e.dev != s && !e.disabled && kinds.contains(e.dev.kind) && !out.contains(e.dev.host)) {
                TraceResult r = t.reach(s, e.ip, proto, sink());
                if (r.ok() && r.target() != null && r.target().netKey().equals(e.dev.key)) {
                    out.add(e.dev.host);
                }
            }
        }
        return out;
    }

    /** The device owning this address (src's broadcast domain first, then anywhere in the level). */
    @Nullable
    public NetHost findByIp(NetHost src, int ip) {
        Topology t = fresh();
        Dev s = dev(t, src);
        Ep own = s == null ? null : t.primaryEp(s);
        Ep e = t.findEp(ip, own == null ? -2 : own.domain);
        return e == null ? null : e.dev.host;
    }

    /** Routing table of a router (empty for other devices). */
    public List<RouteEntry> routerTable(NetHost router) {
        Topology t = fresh();
        List<RouteEntry> out = new ArrayList<>();
        for (Topology.Route r : t.routes.getOrDefault(router.netKey(), List.of())) {
            out.add(new RouteEntry(r.code(), r.net(), r.prefix(), r.via(), r.ep().ifaceName));
        }
        return out;
    }

    /** All cable links of the level. */
    public List<LinkInfo> links() {
        Topology t = fresh();
        List<LinkInfo> out = new ArrayList<>();
        for (Map.Entry<PortRef, PortRef> e : phys.peer.entrySet()) {
            PortRef a = e.getKey();
            PortRef b = e.getValue();
            Dev da = t.devs.get(a.dev());
            Dev db = t.devs.get(b.dev());
            if (da == null || db == null || (a.dev() + a.port()).compareTo(b.dev() + b.port()) > 0) {
                continue;
            }
            out.add(new LinkInfo(da.name(), da.portName(a.port()), db.name(), db.portName(b.port()), t.port(a),
                    t.port(b), phys.length.getOrDefault(a, 0)));
        }
        return out;
    }

    /** ARP cache of a device (entries younger than 5 minutes). */
    public List<ArpEntry> arp(NetHost dev) {
        long now = level.getGameTime();
        List<ArpEntry> out = new ArrayList<>();
        for (ArpEntry a : arpTables.getOrDefault(dev.netKey(), Map.of()).values()) {
            if (now - a.time() <= ARP_TTL && now >= a.time()) {
                out.add(a);
            }
        }
        return out;
    }

    /** Forgets a device's ARP cache (clear arp). */
    public void clearArp(NetHost dev) {
        arpTables.remove(dev.netKey());
    }

    /** MAC address table of a switch: {vlan, mac, port}. */
    public List<String[]> macTable(NetHost sw) {
        Topology t = fresh();
        Dev d = dev(t, sw);
        return d == null ? List.of() : t.macTable(d);
    }

    /** Port states of a device (index = port number). */
    public List<PortState> ports(NetHost dev) {
        Topology t = fresh();
        List<PortState> out = new ArrayList<>();
        for (int p = 0; p < dev.kind().ports(); p++) {
            out.add(t.port(new PortRef(dev.netKey(), p)));
        }
        return out;
    }

    /** Clients associated to an access point / repeater radio. */
    public List<NetHost> wifiClients(NetHost radio) {
        Topology t = fresh();
        List<NetHost> out = new ArrayList<>();
        for (Map.Entry<String, Topology.Assoc> e : t.assoc.entrySet()) {
            Topology.Assoc a = e.getValue();
            Dev c = t.devs.get(e.getKey());
            if (c != null && a.radio() != null && a.radio().key.equals(radio.netKey())) {
                out.add(c.host);
            }
        }
        return out;
    }

    /** ipconfig /renew: DORA now. Returns the address obtained, or 0. */
    public int dhcpRenew(NetHost host) {
        Topology t = fresh();
        Dev d = dev(t, host);
        if (d == null) {
            return 0;
        }
        Dhcp.Offer o = Dhcp.renew(t, d, sink(), this::log);
        if (o != null) {
            t.l3();
        }
        return o == null ? 0 : o.ip();
    }

    /** ipconfig /release. */
    public boolean dhcpRelease(NetHost host) {
        Topology t = fresh();
        Dev d = dev(t, host);
        if (d == null || !Dhcp.release(t, d, this::log)) {
            return false;
        }
        t.l3();
        return true;
    }

    // ================================================================== client sync

    /** The "st" tag of a device sync (keys in docs/sync-0.14.md). */
    public CompoundTag statusTag(NetHost host) {
        Topology t = fresh();
        HostStatus s = status(host);
        CompoundTag st = new CompoundTag();
        st.putBoolean("link", s.link());
        st.putBoolean("wireless", s.wireless());
        st.putString("ip", s.ip() == 0 ? "" : Ip.format(s.ip()));
        st.putInt("prefix", s.prefix());
        st.putString("mask", s.ip() == 0 ? "" : Ip.format(Ip.mask(s.prefix())));
        st.putString("gw", s.gateway() == 0 ? "" : Ip.format(s.gateway()));
        st.putString("dns", s.dns() == 0 ? "" : Ip.format(s.dns()));
        st.putString("src", s.source());
        st.putBoolean("usable", s.usable());
        st.putString("reason", s.reason());
        st.putString("ssid", s.ssid());
        st.putFloat("signal", (float) s.signal());
        st.putInt("bars", s.bars());
        st.putString("ap", s.apName() == null ? "" : s.apName());
        Dev d = dev(t, host);
        if (d == null) {
            return st;
        }
        if (d.hc != null && d.hc.leaseIp != 0) {
            CompoundTag l = new CompoundTag();
            l.putString("ip", Ip.format(d.hc.leaseIp));
            l.putString("server", Ip.format(d.hc.leaseServer));
            l.putLong("obtained", d.hc.leaseObtained);
            l.putLong("expires", d.hc.leaseExpires);
            l.putLong("left", Math.max(0, d.hc.leaseExpires - t.now));
            st.put("lease", l);
        }
        ListTag ports = new ListTag();
        for (int p = 0; p < d.kind.ports(); p++) {
            PortRef r = new PortRef(d.key, p);
            CompoundTag pt = new CompoundTag();
            pt.putInt("i", p);
            pt.putString("name", d.portName(p));
            pt.putString("state", t.port(r).id());
            PortRef peer = phys.peer.get(r);
            Dev pd = peer == null ? null : t.devs.get(peer.dev());
            pt.putString("peer", pd == null ? "" : pd.name());
            pt.putString("peerPort", pd == null ? "" : pd.portName(peer.port()));
            pt.putInt("len", phys.length.getOrDefault(r, 0));
            if (d.kind.ports() == 1) {
                pt.putString("face", !d.wireless() && phys.nicFace.containsKey(d.key) ? phys.nicFace.get(d.key).getName() : "");
            } else {
                pt.putString("face", d.slot >= 0 ? "" : net.minecraft.core.Direction.values()[p].getName());
            }
            ports.add(pt);
        }
        st.put("ports", ports);
        ListTag arp = new ListTag();
        long now = level.getGameTime();
        for (ArpEntry a : arp(host)) {
            CompoundTag at = new CompoundTag();
            at.putString("ip", Ip.format(a.ip()));
            at.putString("mac", Mac.cisco(a.mac()));
            at.putString("iface", a.iface());
            at.putInt("age", (int) ((now - a.time()) / 20));
            arp.add(at);
        }
        st.put("arp", arp);
        if (d.rc != null) {
            st.put("routes", routesTag(host));
            st.put("ifaces", ifacesTag(t, d));
        }
        if (d.sc != null) {
            ListTag mac = new ListTag();
            for (String[] m : t.macTable(d)) {
                CompoundTag mt = new CompoundTag();
                mt.putInt("vlan", Integer.parseInt(m[0]));
                mt.putString("mac", m[1]);
                mt.putString("port", m[2]);
                mac.add(mt);
            }
            st.put("macTable", mac);
        }
        if (d.kind.isRadio()) {
            Topology.Radio radio = t.radios.get(d.key);
            CompoundTag rt = new CompoundTag();
            rt.putBoolean("on", radio != null);
            rt.putFloat("range", radio == null ? 0 : (float) radio.range());
            rt.putBoolean("interference", radio != null && radio.interference());
            rt.putInt("depth", radio == null ? -1 : radio.depth());
            st.put("radio", rt);
            ListTag clients = new ListTag();
            for (Map.Entry<String, Topology.Assoc> e : t.assoc.entrySet()) {
                Topology.Assoc a = e.getValue();
                Dev c = t.devs.get(e.getKey());
                if (c != null && a.radio() == d) {
                    CompoundTag ct = new CompoundTag();
                    ct.putString("name", c.name());
                    ct.putString("mac", Mac.cisco(c.mac));
                    ct.putString("kind", c.kind.id());
                    ct.putFloat("signal", (float) a.signal());
                    clients.add(ct);
                }
            }
            st.put("clients", clients);
        }
        return st;
    }

    private ListTag routesTag(NetHost router) {
        ListTag list = new ListTag();
        for (RouteEntry r : routerTable(router)) {
            CompoundTag rt = new CompoundTag();
            rt.putString("code", r.code());
            rt.putString("net", Ip.format(r.net()));
            rt.putInt("prefix", r.prefix());
            rt.putString("mask", Ip.format(Ip.mask(r.prefix())));
            rt.putString("via", r.via() == 0 ? "" : Ip.format(r.via()));
            rt.putString("iface", r.iface());
            list.add(rt);
        }
        return list;
    }

    private static ListTag ifacesTag(Topology t, Dev d) {
        ListTag list = new ListTag();
        RouterConfig rc = d.rc;
        for (int p = 0; p < RouterConfig.PORTS; p++) {
            list.add(ifaceTag(t, d, p, 0, rc.ports[p]));
        }
        for (Map.Entry<Integer, Iface> e : rc.subs.entrySet()) {
            list.add(ifaceTag(t, d, RouterConfig.portOf(e.getKey()), RouterConfig.subOf(e.getKey()), e.getValue()));
        }
        return list;
    }

    private static CompoundTag ifaceTag(Topology t, Dev d, int port, int sub, Iface f) {
        PortState ps = t.port(new PortRef(d.key, port));
        boolean physUp = ps == PortState.UP;
        String status = f.shutdown || (sub != 0 && d.rc.ports[port].shutdown) ? "administratively down"
                : physUp ? "up" : "down";
        boolean protoUp = physUp && !f.shutdown && (sub == 0 || f.dot1q > 0);
        CompoundTag it = new CompoundTag();
        it.putString("name", RouterConfig.ifaceName(port, sub));
        it.putString("ip", f.ip == 0 ? "" : Ip.format(f.ip));
        it.putString("mask", f.ip == 0 ? "" : Ip.format(Ip.mask(f.prefix)));
        it.putInt("prefix", f.prefix);
        it.putString("status", status);
        it.putString("protocol", protoUp ? "up" : "down");
        it.putString("aclIn", f.aclIn);
        it.putString("aclOut", f.aclOut);
        it.putInt("vlan", f.dot1q);
        boolean dup = false;
        for (Ep e : t.epsByDev.getOrDefault(d.key, List.of())) {
            if (e.ifaceName.equals(RouterConfig.ifaceName(port, sub)) && e.disabled) {
                dup = true;
            }
        }
        it.putBoolean("duplicate", dup);
        return it;
    }
}
