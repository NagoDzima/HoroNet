package io.github.horonet.net.config;

import io.github.horonet.net.Ip;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.annotation.Nullable;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

/** DHCP service: on/off, address pools and the leases handed out (mac -> lease). */
public final class DhcpConfig {
    public static final int MAX_POOLS = 8;
    public static final int MAX_LEASES = 512;
    /** One lease minute = 1200 ticks (one real minute). 20 minutes = one Minecraft day. */
    public static final long TICKS_PER_MINUTE = 1200;

    public static final class Pool {
        public String name = "";
        public int network;
        public int prefix = 24;
        public int router;
        public int dns;
        public int start;
        public int maxUsers = 50;
        public int leaseMinutes = 20;

        public boolean contains(int ip) {
            return network != 0 && Ip.inSubnet(ip, network, prefix);
        }

        Pool validate() {
            name = Text.clean(name, 24);
            prefix = Text.clamp(prefix, 8, 30);
            network = Ip.network(network, prefix);
            maxUsers = Text.clamp(maxUsers, 1, 1024);
            leaseMinutes = Text.clamp(leaseMinutes, 1, 1440);
            return this;
        }

        CompoundTag save() {
            CompoundTag t = new CompoundTag();
            t.putString("name", name);
            t.putInt("net", network);
            t.putInt("prefix", prefix);
            t.putInt("router", router);
            t.putInt("dns", dns);
            t.putInt("start", start);
            t.putInt("max", maxUsers);
            t.putInt("lease", leaseMinutes);
            return t;
        }

        static Pool load(CompoundTag t) {
            Pool p = new Pool();
            p.name = t.getString("name");
            p.network = t.getInt("net");
            p.prefix = t.contains("prefix") ? t.getInt("prefix") : 24;
            p.router = t.getInt("router");
            p.dns = t.getInt("dns");
            p.start = t.getInt("start");
            p.maxUsers = t.contains("max") ? t.getInt("max") : 50;
            p.leaseMinutes = t.contains("lease") ? t.getInt("lease") : 20;
            return p.validate();
        }
    }

    /** An address handed out. expires is a game time. */
    public record Lease(int ip, long expires, String hostname) {
    }

    public boolean enabled;
    public final List<Pool> pools = new ArrayList<>();
    public final LinkedHashMap<Long, Lease> leases = new LinkedHashMap<>();

    @Nullable
    public Pool pool(String name) {
        for (Pool p : pools) {
            if (p.name.equalsIgnoreCase(name)) {
                return p;
            }
        }
        return null;
    }

    /** Drops leases that ran out. Returns true if any was removed. */
    public boolean expire(long now) {
        return leases.values().removeIf(l -> l.expires() <= now);
    }

    public DhcpConfig validate() {
        while (pools.size() > MAX_POOLS) {
            pools.remove(pools.size() - 1);
        }
        return this;
    }

    public CompoundTag save() {
        CompoundTag t = new CompoundTag();
        t.putBoolean("enabled", enabled);
        ListTag pools = new ListTag();
        for (Pool p : this.pools) {
            pools.add(p.save());
        }
        t.put("pools", pools);
        ListTag leases = new ListTag();
        for (Map.Entry<Long, Lease> e : this.leases.entrySet()) {
            CompoundTag l = new CompoundTag();
            l.putLong("mac", e.getKey());
            l.putInt("ip", e.getValue().ip());
            l.putLong("expires", e.getValue().expires());
            l.putString("host", e.getValue().hostname());
            leases.add(l);
        }
        t.put("leases", leases);
        return t;
    }

    public static DhcpConfig load(CompoundTag t) {
        DhcpConfig c = new DhcpConfig();
        c.enabled = t.getBoolean("enabled");
        ListTag pools = t.getList("pools", Tag.TAG_COMPOUND);
        for (int i = 0; i < pools.size() && c.pools.size() < MAX_POOLS; i++) {
            c.pools.add(Pool.load(pools.getCompound(i)));
        }
        ListTag leases = t.getList("leases", Tag.TAG_COMPOUND);
        for (int i = 0; i < leases.size() && c.leases.size() < MAX_LEASES; i++) {
            CompoundTag l = leases.getCompound(i);
            c.leases.put(l.getLong("mac"), new Lease(l.getInt("ip"), l.getLong("expires"),
                    Text.clean(l.getString("host"), 24)));
        }
        return c.validate();
    }
}
