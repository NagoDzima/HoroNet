package io.github.horonet.net.config;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import javax.annotation.Nullable;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

/**
 * Switch configuration: 6 ports Fa0/1..Fa0/6 (index 0..5 = face order), the VLAN database and one management SVI
 * ({@code interface vlan N}) with a default gateway.
 */
public final class SwitchConfig {
    public static final int PORTS = 6;
    public static final int MAX_VLANS = 64;

    public static final class Port {
        public boolean trunk;
        public int accessVlan = 1;
        public int nativeVlan = 1;
        /** Allowed VLANs on a trunk; null = all. */
        @Nullable public List<Integer> allowed;
        public boolean shutdown;
        public String description = "";

        public boolean allows(int vlan) {
            return allowed == null || allowed.contains(vlan);
        }

        Port validate() {
            accessVlan = Text.clamp(accessVlan, 1, 4094);
            nativeVlan = Text.clamp(nativeVlan, 1, 4094);
            description = Text.clean(description, Text.MAX_DESCRIPTION);
            if (allowed != null) {
                allowed.removeIf(v -> v < 1 || v > 4094);
                while (allowed.size() > MAX_VLANS) {
                    allowed.remove(allowed.size() - 1);
                }
            }
            return this;
        }

        CompoundTag save() {
            CompoundTag t = new CompoundTag();
            t.putBoolean("trunk", trunk);
            t.putInt("access", accessVlan);
            t.putInt("native", nativeVlan);
            if (allowed != null) {
                t.put("allowed", new IntArrayTag(allowed.stream().mapToInt(Integer::intValue).toArray()));
            }
            t.putBoolean("shutdown", shutdown);
            t.putString("desc", description);
            return t;
        }

        static Port load(CompoundTag t) {
            Port p = new Port();
            p.trunk = t.getBoolean("trunk");
            p.accessVlan = t.contains("access") ? t.getInt("access") : 1;
            p.nativeVlan = t.contains("native") ? t.getInt("native") : 1;
            if (t.contains("allowed")) {
                p.allowed = new ArrayList<>();
                for (int v : t.getIntArray("allowed")) {
                    if (!p.allowed.contains(v)) {
                        p.allowed.add(v);
                    }
                }
            }
            p.shutdown = t.getBoolean("shutdown");
            p.description = t.getString("desc");
            return p.validate();
        }
    }

    public final Port[] ports = new Port[PORTS];
    /** VLAN id -> name. VLAN 1 "default" always exists. */
    public final TreeMap<Integer, String> vlans = new TreeMap<>();
    public int sviVlan = 1;
    public int sviIp;
    public int sviPrefix = 24;
    /** The SVI starts administratively down, like Cisco's Vlan1. */
    public boolean sviShutdown = true;
    public int defaultGateway;
    public String enableSecret = "";
    public String vtyPassword = "";

    public SwitchConfig() {
        for (int i = 0; i < PORTS; i++) {
            ports[i] = new Port();
        }
        vlans.put(1, "default");
    }

    /** Cisco names: "VLAN0010" for new VLANs. */
    public static String defaultVlanName(int id) {
        return String.format("VLAN%04d", id);
    }

    /** Creates the VLAN if missing (false if the database is full or the id is invalid). */
    public boolean addVlan(int id) {
        if (id < 1 || id > 4094) {
            return false;
        }
        if (vlans.containsKey(id)) {
            return true;
        }
        if (vlans.size() >= MAX_VLANS) {
            return false;
        }
        vlans.put(id, defaultVlanName(id));
        return true;
    }

    public SwitchConfig validate() {
        vlans.put(1, "default");
        vlans.entrySet().removeIf(e -> e.getKey() < 1 || e.getKey() > 4094);
        for (Map.Entry<Integer, String> e : vlans.entrySet()) {
            e.setValue(Text.clean(e.getValue(), 32));
        }
        sviVlan = Text.clamp(sviVlan, 1, 4094);
        sviPrefix = Text.clamp(sviPrefix, 8, 30);
        enableSecret = Text.clean(enableSecret, Text.MAX_PASSWORD);
        vtyPassword = Text.clean(vtyPassword, Text.MAX_PASSWORD);
        return this;
    }

    public CompoundTag save(boolean withSecrets) {
        CompoundTag t = new CompoundTag();
        ListTag ports = new ListTag();
        for (Port p : this.ports) {
            ports.add(p.save());
        }
        t.put("ports", ports);
        ListTag vlans = new ListTag();
        for (Map.Entry<Integer, String> e : this.vlans.entrySet()) {
            CompoundTag v = new CompoundTag();
            v.putInt("id", e.getKey());
            v.putString("name", e.getValue());
            vlans.add(v);
        }
        t.put("vlans", vlans);
        t.putInt("sviVlan", sviVlan);
        t.putInt("sviIp", sviIp);
        t.putInt("sviPrefix", sviPrefix);
        t.putBoolean("sviShutdown", sviShutdown);
        t.putInt("gw", defaultGateway);
        if (withSecrets) {
            t.putString("enableSecret", enableSecret);
            t.putString("vtyPassword", vtyPassword);
        }
        return t;
    }

    public static SwitchConfig load(CompoundTag t) {
        SwitchConfig c = new SwitchConfig();
        ListTag ports = t.getList("ports", Tag.TAG_COMPOUND);
        for (int i = 0; i < PORTS && i < ports.size(); i++) {
            c.ports[i] = Port.load(ports.getCompound(i));
        }
        ListTag vlans = t.getList("vlans", Tag.TAG_COMPOUND);
        for (int i = 0; i < vlans.size() && c.vlans.size() < MAX_VLANS; i++) {
            CompoundTag v = vlans.getCompound(i);
            c.vlans.put(v.getInt("id"), v.getString("name"));
        }
        c.sviVlan = t.contains("sviVlan") ? t.getInt("sviVlan") : 1;
        c.sviIp = t.getInt("sviIp");
        c.sviPrefix = t.contains("sviPrefix") ? t.getInt("sviPrefix") : 24;
        c.sviShutdown = !t.contains("sviShutdown") || t.getBoolean("sviShutdown");
        c.defaultGateway = t.getInt("gw");
        c.enableSecret = t.getString("enableSecret");
        c.vtyPassword = t.getString("vtyPassword");
        return c.validate();
    }
}
