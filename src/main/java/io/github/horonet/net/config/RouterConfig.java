package io.github.horonet.net.config;

import io.github.horonet.net.Ip;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import javax.annotation.Nullable;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

/**
 * Router configuration: 6 physical interfaces Gi0/0..Gi0/5 (index = face order DOWN, UP, NORTH, SOUTH, WEST, EAST),
 * sub-interfaces, static routes, ACLs and passwords. The hostname lives in the block entity.
 */
public final class RouterConfig {
    public static final int PORTS = 6;
    public static final int MAX_SUBS = 24;
    public static final int MAX_ROUTES = 32;
    public static final int MAX_ACLS = 16;

    /** A static route; prefix 0 + net 0 = default route. */
    public record StaticRoute(int net, int prefix, int nextHop) {
    }

    public final Iface[] ports = new Iface[PORTS];
    /** Sub-interfaces by {@link #subKey(int, int)}. */
    public final TreeMap<Integer, Iface> subs = new TreeMap<>();
    public final List<StaticRoute> routes = new ArrayList<>();
    public final LinkedHashMap<String, Acl> acls = new LinkedHashMap<>();
    public String enableSecret = "";
    public String vtyPassword = "";

    public RouterConfig() {
        for (int i = 0; i < PORTS; i++) {
            ports[i] = new Iface(true);
        }
    }

    public static int subKey(int port, int sub) {
        return port * 10000 + sub;
    }

    public static int portOf(int subKey) {
        return subKey / 10000;
    }

    public static int subOf(int subKey) {
        return subKey % 10000;
    }

    /** "Gi0/2" or "Gi0/2.10". */
    public static String ifaceName(int port, int sub) {
        return sub == 0 ? "Gi0/" + port : "Gi0/" + port + "." + sub;
    }

    /** The interface (physical when sub == 0), or null if that sub-interface does not exist. */
    @Nullable
    public Iface iface(int port, int sub) {
        if (port < 0 || port >= PORTS) {
            return null;
        }
        return sub == 0 ? ports[port] : subs.get(subKey(port, sub));
    }

    /** Gets or creates a sub-interface (null if the limit is reached or numbers are out of range). */
    @Nullable
    public Iface subOrCreate(int port, int sub) {
        if (port < 0 || port >= PORTS || sub < 1 || sub > 9999) {
            return null;
        }
        Iface f = subs.get(subKey(port, sub));
        if (f == null && subs.size() < MAX_SUBS) {
            f = new Iface(false);
            subs.put(subKey(port, sub), f);
        }
        return f;
    }

    /** Adds a static route unless it already exists; false if full or invalid. */
    public boolean addRoute(int net, int prefix, int nextHop) {
        StaticRoute r = new StaticRoute(Ip.network(net, prefix), prefix, nextHop);
        if (routes.contains(r)) {
            return true;
        }
        if (routes.size() >= MAX_ROUTES || nextHop == 0 || prefix < 0 || prefix > 32) {
            return false;
        }
        routes.add(r);
        return true;
    }

    public RouterConfig validate() {
        enableSecret = Text.clean(enableSecret, Text.MAX_PASSWORD);
        vtyPassword = Text.clean(vtyPassword, Text.MAX_PASSWORD);
        while (routes.size() > MAX_ROUTES) {
            routes.remove(routes.size() - 1);
        }
        return this;
    }

    public CompoundTag save(boolean withSecrets) {
        CompoundTag t = new CompoundTag();
        ListTag ports = new ListTag();
        for (Iface f : this.ports) {
            ports.add(f.save());
        }
        t.put("ports", ports);
        ListTag subs = new ListTag();
        for (Map.Entry<Integer, Iface> e : this.subs.entrySet()) {
            CompoundTag s = e.getValue().save();
            s.putInt("port", portOf(e.getKey()));
            s.putInt("sub", subOf(e.getKey()));
            subs.add(s);
        }
        t.put("subs", subs);
        ListTag routes = new ListTag();
        for (StaticRoute r : this.routes) {
            CompoundTag s = new CompoundTag();
            s.putInt("net", r.net());
            s.putInt("prefix", r.prefix());
            s.putInt("via", r.nextHop());
            routes.add(s);
        }
        t.put("routes", routes);
        ListTag acls = new ListTag();
        for (Acl a : this.acls.values()) {
            acls.add(a.save());
        }
        t.put("acls", acls);
        if (withSecrets) {
            t.putString("enableSecret", enableSecret);
            t.putString("vtyPassword", vtyPassword);
        }
        return t;
    }

    public static RouterConfig load(CompoundTag t) {
        RouterConfig c = new RouterConfig();
        ListTag ports = t.getList("ports", Tag.TAG_COMPOUND);
        for (int i = 0; i < PORTS && i < ports.size(); i++) {
            Iface f = Iface.load(ports.getCompound(i));
            f.dot1q = 0;
            c.ports[i] = f;
        }
        ListTag subs = t.getList("subs", Tag.TAG_COMPOUND);
        for (int i = 0; i < subs.size() && c.subs.size() < MAX_SUBS; i++) {
            CompoundTag s = subs.getCompound(i);
            int port = s.getInt("port");
            int sub = s.getInt("sub");
            if (port >= 0 && port < PORTS && sub >= 1 && sub <= 9999) {
                c.subs.put(subKey(port, sub), Iface.load(s));
            }
        }
        ListTag routes = t.getList("routes", Tag.TAG_COMPOUND);
        for (int i = 0; i < routes.size(); i++) {
            CompoundTag s = routes.getCompound(i);
            c.addRoute(s.getInt("net"), Text.clamp(s.getInt("prefix"), 0, 32), s.getInt("via"));
        }
        ListTag acls = t.getList("acls", Tag.TAG_COMPOUND);
        for (int i = 0; i < acls.size() && c.acls.size() < MAX_ACLS; i++) {
            Acl a = Acl.load(acls.getCompound(i));
            if (!a.name.isEmpty()) {
                c.acls.put(a.name, a);
            }
        }
        c.enableSecret = t.getString("enableSecret");
        c.vtyPassword = t.getString("vtyPassword");
        return c.validate();
    }
}
