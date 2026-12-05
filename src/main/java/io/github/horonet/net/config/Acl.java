package io.github.horonet.net.config;

import io.github.horonet.net.Ip;
import io.github.horonet.net.Proto;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

/**
 * An access list: numbered (1..99 standard, 100..199 extended) or named extended. Rules are checked in order;
 * the first match decides; no match = implicit deny. Each rule counts its matches.
 */
public final class Acl {
    public static final int MAX_RULES = 32;

    public final String name;
    public final boolean extended;
    public final List<Rule> rules = new ArrayList<>();

    public Acl(String name, boolean extended) {
        this.name = name;
        this.extended = extended;
    }

    /** "1".."99" standard, "100".."199" extended; any other valid name is a named extended list. */
    public static boolean isStandardNumber(String name) {
        try {
            int n = Integer.parseInt(name);
            return n >= 1 && n <= 99;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    /** One ACE. Standard lists use proto ANY and dst "any". */
    public static final class Rule {
        public boolean permit;
        public Proto proto = Proto.ANY;
        public int src;
        /** Wildcard bits; -1 = any. */
        public int srcWild = -1;
        public int dst;
        public int dstWild = -1;
        public long hits;

        public boolean matches(Proto p, int s, int d) {
            return (proto == Proto.ANY || proto == p)
                    && Ip.matchesWildcard(s, src, srcWild)
                    && Ip.matchesWildcard(d, dst, dstWild);
        }

        /** Cisco-like text without the list name, e.g. "permit icmp 10.0.0.0 0.0.0.255 any". */
        public String describe(boolean extended) {
            StringBuilder b = new StringBuilder(permit ? "permit" : "deny");
            if (extended) {
                b.append(' ').append(proto.keyword());
            }
            b.append(' ').append(addr(src, srcWild));
            if (extended) {
                b.append(' ').append(addr(dst, dstWild));
            }
            return b.toString();
        }

        private static String addr(int ip, int wild) {
            if (wild == -1) {
                return "any";
            }
            if (wild == 0) {
                return "host " + Ip.format(ip);
            }
            return Ip.format(ip) + " " + Ip.format(wild);
        }

        CompoundTag save() {
            CompoundTag t = new CompoundTag();
            t.putBoolean("permit", permit);
            t.putString("proto", proto.keyword());
            t.putInt("src", src);
            t.putInt("srcWild", srcWild);
            t.putInt("dst", dst);
            t.putInt("dstWild", dstWild);
            t.putLong("hits", hits);
            return t;
        }

        static Rule load(CompoundTag t) {
            Rule r = new Rule();
            r.permit = t.getBoolean("permit");
            Proto p = Proto.parse(t.getString("proto"));
            r.proto = p == null ? Proto.ANY : p;
            r.src = t.getInt("src");
            r.srcWild = t.contains("srcWild") ? t.getInt("srcWild") : -1;
            r.dst = t.getInt("dst");
            r.dstWild = t.contains("dstWild") ? t.getInt("dstWild") : -1;
            r.hits = Math.max(0, t.getLong("hits"));
            return r;
        }
    }

    public CompoundTag save() {
        CompoundTag t = new CompoundTag();
        t.putString("name", name);
        t.putBoolean("extended", extended);
        ListTag list = new ListTag();
        for (Rule r : rules) {
            list.add(r.save());
        }
        t.put("rules", list);
        return t;
    }

    public static Acl load(CompoundTag t) {
        Acl a = new Acl(Text.clean(t.getString("name"), 24), t.getBoolean("extended"));
        ListTag list = t.getList("rules", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size() && i < MAX_RULES; i++) {
            a.rules.add(Rule.load(list.getCompound(i)));
        }
        return a;
    }
}
