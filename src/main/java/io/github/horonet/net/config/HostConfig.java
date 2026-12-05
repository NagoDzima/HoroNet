package io.github.horonet.net.config;

import io.github.horonet.net.Ip;
import net.minecraft.nbt.CompoundTag;

/**
 * IP configuration of a host's NIC (every end device, the tablet included).
 * Static: ip / prefix / gateway / dns. DHCP: the lease fields are filled by the engine and saved, so a host keeps
 * its address across restarts until the lease expires.
 */
public final class HostConfig {
    public boolean dhcp;
    public int ip;
    public int prefix = 24;
    public int gateway;
    public int dns;
    /** Wireless NIC instead of the wired one. */
    public boolean wireless;
    public String ssid = "";
    public String psk = "";

    // DHCP lease (engine-owned)
    public int leaseIp;
    public int leasePrefix;
    public int leaseGw;
    public int leaseDns;
    public int leaseServer;
    public long leaseObtained;
    public long leaseExpires;

    public boolean hasLease(long now) {
        return leaseIp != 0 && now < leaseExpires;
    }

    public void clearLease() {
        leaseIp = 0;
        leasePrefix = 0;
        leaseGw = 0;
        leaseDns = 0;
        leaseServer = 0;
        leaseObtained = 0;
        leaseExpires = 0;
    }

    /** Clamps everything into valid ranges (after loading or editing). */
    public HostConfig validate() {
        prefix = Text.clamp(prefix, 8, 30);
        ssid = Text.clean(ssid, Text.MAX_SSID);
        psk = Text.clean(psk, Text.MAX_PSK);
        leasePrefix = leaseIp == 0 ? 0 : Text.clamp(leasePrefix, 8, 30);
        if (Ip.isApipa(ip)) {
            ip = 0;
        }
        return this;
    }

    public CompoundTag save(boolean withSecrets) {
        CompoundTag t = new CompoundTag();
        t.putBoolean("dhcp", dhcp);
        t.putInt("ip", ip);
        t.putInt("prefix", prefix);
        t.putInt("gw", gateway);
        t.putInt("dns", dns);
        t.putBoolean("wireless", wireless);
        t.putString("ssid", ssid);
        if (withSecrets) {
            t.putString("psk", psk);
        } else {
            t.putBoolean("hasPsk", !psk.isEmpty());
        }
        if (leaseIp != 0) {
            CompoundTag l = new CompoundTag();
            l.putInt("ip", leaseIp);
            l.putInt("prefix", leasePrefix);
            l.putInt("gw", leaseGw);
            l.putInt("dns", leaseDns);
            l.putInt("server", leaseServer);
            l.putLong("obtained", leaseObtained);
            l.putLong("expires", leaseExpires);
            t.put("lease", l);
        }
        return t;
    }

    public static HostConfig load(CompoundTag t) {
        HostConfig c = new HostConfig();
        c.dhcp = t.getBoolean("dhcp");
        c.ip = t.getInt("ip");
        c.prefix = t.contains("prefix") ? t.getInt("prefix") : 24;
        c.gateway = t.getInt("gw");
        c.dns = t.getInt("dns");
        c.wireless = t.getBoolean("wireless");
        c.ssid = t.getString("ssid");
        c.psk = t.getString("psk");
        if (t.contains("lease")) {
            CompoundTag l = t.getCompound("lease");
            c.leaseIp = l.getInt("ip");
            c.leasePrefix = l.getInt("prefix");
            c.leaseGw = l.getInt("gw");
            c.leaseDns = l.getInt("dns");
            c.leaseServer = l.getInt("server");
            c.leaseObtained = l.getLong("obtained");
            c.leaseExpires = l.getLong("expires");
        }
        return c.validate();
    }
}
