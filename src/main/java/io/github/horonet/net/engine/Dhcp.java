package io.github.horonet.net.engine;

import io.github.horonet.net.Ip;
import io.github.horonet.net.Kind;
import io.github.horonet.net.Mac;
import io.github.horonet.net.Proto;
import io.github.horonet.net.config.DhcpConfig;
import io.github.horonet.net.config.HostConfig;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import javax.annotation.Nullable;

/**
 * DHCP: DORA over the computed topology (local servers in the client's broadcast domain, or relays: router
 * interfaces with {@code ip helper-address}), pool choice by giaddr, conflict check, renewal at 50 %, expiry.
 */
final class Dhcp {
    private Dhcp() {}

    record Offer(int ip, int prefix, int router, int dns, int server, long expires) {
    }

    private record Candidate(Dev server, Ep serverEp, int giaddr) {
    }

    /**
     * Runs the DHCP clients of all hosts. lastDomain remembers each client's broadcast domain between rebuilds:
     * a client that moved to another domain asks again (like reconnecting a cable). Returns true if any address
     * changed (the caller then recomputes L3).
     */
    static boolean process(Topology t, Map<String, String> lastDomain, Topology.Sink sink, BiConsumer<Dev, String> log) {
        boolean changed = false;
        for (Dev d : new ArrayList<>(t.devs.values())) {
            HostConfig hc = d.hc;
            if (hc == null || !hc.dhcp) {
                continue;
            }
            boolean link = t.hostLink(d);
            String sig = link ? t.uf.signature(t.domainOf(Topology.hostNode(d))) : "";
            String prev = lastDomain.put(d.key, sig);
            if (!link) {
                continue;
            }
            boolean moved = prev != null && !prev.equals(sig);
            if (hc.leaseIp != 0 && t.now >= hc.leaseExpires) {
                log.accept(d, "%DHCP-4-LEASE: lease of " + Ip.format(hc.leaseIp) + " expired");
                hc.clearLease();
                d.host.dataChanged();
                changed = true;
            }
            if (hc.leaseIp != 0) {
                long renewAt = hc.leaseObtained + (hc.leaseExpires - hc.leaseObtained) / 2;
                if (moved || t.now >= renewAt) {
                    Offer o = discover(t, d, sink, log);
                    if (o != null) {
                        changed |= o.ip() != hc.leaseIp;
                        apply(d, o, t.now, log, o.ip() != hc.leaseIp);
                    }
                }
                continue;
            }
            Offer o = discover(t, d, sink, log);
            if (o != null) {
                apply(d, o, t.now, log, true);
                changed = true;
            } else if (d.host.log().addOnce(t.now, "%DHCP-4-NO_SERVER: no DHCP server answered on " + d.portName(0)
                    + ", using " + Ip.format(Ip.apipa(d.mac)))) {
                d.host.dataChanged();
            }
        }
        return changed;
    }

    /** ipconfig /renew: asks now. Returns the offer applied, or null. */
    @Nullable
    static Offer renew(Topology t, Dev d, Topology.Sink sink, BiConsumer<Dev, String> log) {
        if (d.hc == null || !d.hc.dhcp || !t.hostLink(d)) {
            return null;
        }
        Offer o = discover(t, d, sink, log);
        if (o != null) {
            apply(d, o, t.now, log, o.ip() != d.hc.leaseIp);
        }
        return o;
    }

    /** ipconfig /release: gives the address back to its server and drops it. */
    static boolean release(Topology t, Dev d, BiConsumer<Dev, String> log) {
        HostConfig hc = d.hc;
        if (hc == null || hc.leaseIp == 0) {
            return false;
        }
        Ep server = t.findEp(hc.leaseServer, -1);
        if (server != null && server.dev.be != null && server.dev.be.dhcp != null) {
            DhcpConfig.Lease l = server.dev.be.dhcp.leases.get(d.mac);
            if (l != null && l.ip() == hc.leaseIp) {
                server.dev.be.dhcp.leases.remove(d.mac);
                server.dev.host.dataChanged();
            }
        }
        log.accept(d, "%DHCP-6-RELEASE: released " + Ip.format(hc.leaseIp));
        hc.clearLease();
        d.host.dataChanged();
        return true;
    }

    private static void apply(Dev d, Offer o, long now, BiConsumer<Dev, String> log, boolean announce) {
        HostConfig hc = d.hc;
        hc.leaseIp = o.ip();
        hc.leasePrefix = o.prefix();
        hc.leaseGw = o.router();
        hc.leaseDns = o.dns();
        hc.leaseServer = o.server();
        hc.leaseObtained = now;
        hc.leaseExpires = o.expires();
        d.host.dataChanged();
        if (announce) {
            log.accept(d, "%DHCP-6-ADDRESS_ASSIGN: " + d.portName(0) + " assigned DHCP address " + Ip.format(o.ip())
                    + ", mask " + Ip.format(Ip.mask(o.prefix())) + " from " + Ip.format(o.server()));
        }
    }

    @Nullable
    private static Offer discover(Topology t, Dev client, Topology.Sink sink, BiConsumer<Dev, String> log) {
        int dom = t.domainOf(Topology.hostNode(client));
        if (dom < 0) {
            return null;
        }
        List<Candidate> candidates = new ArrayList<>();
        List<Ep> local = new ArrayList<>(t.epsByDomain.getOrDefault(dom, List.of()));
        for (Ep e : local) {
            if (isServer(e) && e.dev != client) {
                candidates.add(new Candidate(e.dev, e, 0));
            }
        }
        for (Ep e : local) {
            if (!e.router || e.disabled || e.iface == null) {
                continue;
            }
            for (int helper : e.iface.helpers) {
                Ep s = t.findEp(helper, -1);
                if (s != null && isServer(s) && t.reach(e.dev, helper, Proto.DHCP, sink).ok()) {
                    candidates.add(new Candidate(s.dev, s, e.ip));
                }
            }
        }
        // the server that gave the current lease first
        int leaseServer = client.hc.leaseServer;
        candidates.sort((a, b) -> Boolean.compare(b.serverEp.ip == leaseServer, a.serverEp.ip == leaseServer));
        for (Candidate c : candidates) {
            Offer o = allocate(t, c, client, dom, log);
            if (o != null) {
                return o;
            }
        }
        return null;
    }

    private static boolean isServer(Ep e) {
        return e.dev.kind == Kind.DHCP_SERVER && !e.disabled && e.dev.be != null && e.dev.be.dhcp != null
                && e.dev.be.dhcp.enabled && e.dev.hc != null && !e.dev.hc.dhcp;
    }

    @Nullable
    private static Offer allocate(Topology t, Candidate c, Dev client, int dom, BiConsumer<Dev, String> log) {
        DhcpConfig dc = c.server.be.dhcp;
        if (dc.expire(t.now)) {
            c.server.host.dataChanged();
        }
        int ref = c.giaddr != 0 ? c.giaddr : c.serverEp.ip;
        DhcpConfig.Pool pool = null;
        for (DhcpConfig.Pool p : dc.pools) {
            if (p.contains(ref)) {
                pool = p;
                break;
            }
        }
        if (pool == null) {
            return null;
        }
        int ip = 0;
        DhcpConfig.Lease existing = dc.leases.get(client.mac);
        Ep self = t.primaryEp(client);
        if (existing != null && pool.contains(existing.ip()) && !inUse(t, dom, existing.ip(), self)) {
            ip = existing.ip();
        } else {
            int start = pool.start != 0 && pool.contains(pool.start) ? pool.start : pool.network + 1;
            java.util.Set<Integer> taken = taken(t, dc, dom, client.mac, self);
            for (int i = 0; i < pool.maxUsers && ip == 0; i++) {
                int a = start + i;
                if (!pool.contains(a)) {
                    break;
                }
                if (!Ip.isHostAddress(a, pool.prefix) || a == c.serverEp.ip || a == pool.router || a == pool.dns
                        || taken.contains(a)) {
                    continue;
                }
                ip = a;
            }
            if (ip == 0) {
                c.server.host.log().addOnce(t.now, "%DHCPD-4-POOL_EXHAUSTED: pool " + pool.name + " has no free address");
                c.server.host.dataChanged();
                return null;
            }
            if (!dc.leases.containsKey(client.mac) && dc.leases.size() >= DhcpConfig.MAX_LEASES) {
                return null;
            }
        }
        long expires = t.now + pool.leaseMinutes * DhcpConfig.TICKS_PER_MINUTE;
        boolean fresh = existing == null || existing.ip() != ip;
        dc.leases.put(client.mac, new DhcpConfig.Lease(ip, expires, client.name()));
        c.server.host.dataChanged();
        if (fresh) {
            log.accept(c.server, "%DHCPD-6-ACK: " + Ip.format(ip) + " to " + Mac.cisco(client.mac) + " (" + client.name()
                    + ")" + (c.giaddr != 0 ? " via relay " + Ip.format(c.giaddr) : ""));
        }
        return new Offer(ip, pool.prefix, pool.router, pool.dns, c.serverEp.ip, expires);
    }

    /** Addresses leased to other clients (unexpired) plus those answering ARP in the client's domain. */
    private static java.util.Set<Integer> taken(Topology t, DhcpConfig dc, int dom, long mac, @Nullable Ep self) {
        java.util.Set<Integer> out = new java.util.HashSet<>();
        for (Map.Entry<Long, DhcpConfig.Lease> e : dc.leases.entrySet()) {
            if (e.getKey() != mac && e.getValue().expires() > t.now) {
                out.add(e.getValue().ip());
            }
        }
        for (Ep e : t.epsByDomain.getOrDefault(dom, List.of())) {
            if (e != self) {
                out.add(e.ip);
            }
        }
        return out;
    }

    /** Someone in the client's domain already answers ARP for this address (conflict detection). */
    private static boolean inUse(Topology t, int dom, int ip, @Nullable Ep self) {
        for (Ep e : t.epsByDomain.getOrDefault(dom, List.of())) {
            if (e.ip == ip && e != self) {
                return true;
            }
        }
        return false;
    }
}
