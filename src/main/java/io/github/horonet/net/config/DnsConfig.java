package io.github.horonet.net.config;

import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

/** DNS service: on/off and A records (name -> ip). Names are lower case. */
public final class DnsConfig {
    public static final int MAX_RECORDS = 64;

    public boolean enabled;
    public final TreeMap<String, Integer> records = new TreeMap<>();

    /** Adds or replaces a record; false if the name is invalid or the table is full. */
    public boolean put(String name, int ip) {
        String n = name.toLowerCase(Locale.ROOT);
        if (!Text.DNS_NAME.matcher(n).matches() || n.length() > 64 || ip == 0) {
            return false;
        }
        if (!records.containsKey(n) && records.size() >= MAX_RECORDS) {
            return false;
        }
        records.put(n, ip);
        return true;
    }

    public Integer lookup(String name) {
        return records.get(name.toLowerCase(Locale.ROOT));
    }

    public CompoundTag save() {
        CompoundTag t = new CompoundTag();
        t.putBoolean("enabled", enabled);
        ListTag list = new ListTag();
        for (Map.Entry<String, Integer> e : records.entrySet()) {
            CompoundTag r = new CompoundTag();
            r.putString("name", e.getKey());
            r.putInt("ip", e.getValue());
            list.add(r);
        }
        t.put("records", list);
        return t;
    }

    public static DnsConfig load(CompoundTag t) {
        DnsConfig c = new DnsConfig();
        c.enabled = t.getBoolean("enabled");
        ListTag list = t.getList("records", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag r = list.getCompound(i);
            c.put(r.getString("name"), r.getInt("ip"));
        }
        return c;
    }
}
