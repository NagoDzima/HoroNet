package io.github.horonet.net.config;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntArrayTag;

/** A router interface: a physical port (Gi0/N) or a sub-interface (Gi0/N.S with dot1Q). */
public final class Iface {
    public static final int MAX_HELPERS = 4;

    public int ip;
    public int prefix = 24;
    /** Administratively down. Physical router ports start shut down, like Cisco. */
    public boolean shutdown;
    /** dot1Q VLAN of a sub-interface (0 = none / physical). */
    public int dot1q;
    public String description = "";
    public String aclIn = "";
    public String aclOut = "";
    /** ip helper-address list (DHCP relay targets). */
    public final List<Integer> helpers = new ArrayList<>();

    public Iface() {
    }

    public Iface(boolean shutdown) {
        this.shutdown = shutdown;
    }

    public Iface validate() {
        prefix = Text.clamp(prefix, 8, 30);
        dot1q = Text.clamp(dot1q, 0, 4094);
        description = Text.clean(description, Text.MAX_DESCRIPTION);
        aclIn = Text.clean(aclIn, 24);
        aclOut = Text.clean(aclOut, 24);
        helpers.removeIf(h -> h == 0);
        while (helpers.size() > MAX_HELPERS) {
            helpers.remove(helpers.size() - 1);
        }
        return this;
    }

    public CompoundTag save() {
        CompoundTag t = new CompoundTag();
        t.putInt("ip", ip);
        t.putInt("prefix", prefix);
        t.putBoolean("shutdown", shutdown);
        if (dot1q != 0) {
            t.putInt("dot1q", dot1q);
        }
        t.putString("desc", description);
        t.putString("aclIn", aclIn);
        t.putString("aclOut", aclOut);
        t.put("helpers", new IntArrayTag(helpers.stream().mapToInt(Integer::intValue).toArray()));
        return t;
    }

    public static Iface load(CompoundTag t) {
        Iface f = new Iface();
        f.ip = t.getInt("ip");
        f.prefix = t.contains("prefix") ? t.getInt("prefix") : 24;
        f.shutdown = t.getBoolean("shutdown");
        f.dot1q = t.getInt("dot1q");
        f.description = t.getString("desc");
        f.aclIn = t.getString("aclIn");
        f.aclOut = t.getString("aclOut");
        for (int h : t.getIntArray("helpers")) {
            f.helpers.add(h);
        }
        return f.validate();
    }
}
