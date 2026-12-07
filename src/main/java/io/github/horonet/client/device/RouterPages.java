package io.github.horonet.client.device;

import io.github.horonet.net.Ip;
import io.github.horonet.net.Proto;
import io.github.horonet.net.config.Text;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
import net.minecraft.ChatFormatting;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;

import static io.github.horonet.client.device.DeviceScreen.CW;
import static io.github.horonet.client.device.DeviceScreen.ip;
import static io.github.horonet.client.device.DeviceScreen.list;
import static io.github.horonet.client.device.DeviceScreen.mask;
import static io.github.horonet.client.device.DeviceScreen.tr;
import static io.github.horonet.client.device.Pages.tags;

/** Router tabs: Interfaces (ports + sub-interfaces), Routing (static routes + live table), ACL (firewall). */
final class RouterPages {
    private RouterPages() {}

    private record If(String name, CompoundTag tag, boolean sub, int port, int subId) {
    }

    private static List<If> interfaces(DeviceScreen s) {
        CompoundTag r = s.cfg("router");
        List<If> out = new ArrayList<>();
        List<CompoundTag> ports = tags(list(r, "ports"));
        for (int i = 0; i < ports.size(); i++) {
            out.add(new If("Gi0/" + i, ports.get(i), false, i, 0));
        }
        for (CompoundTag t : tags(list(r, "subs"))) {
            int port = t.getInt("port");
            int sub = t.getInt("sub");
            out.add(new If("Gi0/" + port + "." + sub, t, true, port, sub));
        }
        return out;
    }

    private static CompoundTag live(DeviceScreen s, String name) {
        for (CompoundTag t : tags(list(s.st(), "ifaces"))) {
            if (t.getString("name").equalsIgnoreCase(name)) {
                return t;
            }
        }
        return new CompoundTag();
    }

    private static List<String> aclNames(DeviceScreen s) {
        List<String> names = new ArrayList<>();
        for (CompoundTag a : tags(list(s.cfg("router"), "acls"))) {
            names.add(a.getString("name"));
        }
        return names;
    }

    // ------------------------------------------------------------------ interfaces

    static void interfaces(Ui.Page p) {
        DeviceScreen s = p.s;
        List<If> ifs = interfaces(s);
        int sel = Math.min(s.sel("if", 0), ifs.size() - 1);
        List<String[]> rows = new ArrayList<>();
        for (If f : ifs) {
            CompoundTag lv = live(s, f.name);
            String status = lv.getString("status");
            char led = "up".equals(status) && "up".equals(lv.getString("protocol")) ? 'g'
                    : "administratively down".equals(status) || f.tag.getBoolean("shutdown") ? 'a' : 'r';
            rows.add(new String[] {String.valueOf(Ui.LED) + led, f.name});
        }
        Ui.Table t = p.table(0, 0, 96, new String[] {"col.blank", "col.interface"}, new int[] {12, 84}, rows)
                .select(sel, i -> s.select("if", i));
        int ly = t.y + t.h + 6;
        if (sel < 0) {
            return;
        }
        If cur = ifs.get(sel);
        if (!cur.sub) {
            p.caption(0, ly, "if.vlan");
            Ui.Field vlan = p.field("if.subvlan", 40, ly, 56, "", DeviceScreen.DIGITS, 4)
                    .hint(Component.literal("10").withStyle(ChatFormatting.DARK_GRAY));
            Runnable add = () -> {
                int v = s.parseInt(vlan, 1, 4094, "if.vlan");
                if (v == Integer.MIN_VALUE) {
                    return;
                }
                String name = cur.name + "." + v;
                s.config("interface " + name, "encapsulation dot1Q " + v);
                vlan.force("");
                s.applied(vlan);
            };
            vlan.enter(add);
            p.button(0, ly + 18, 96, tr("if.add_sub"), add);
            p.text(0, ly + 36, 96, tr("if.sub_hint"), Ui.GREY);
        } else {
            p.button(0, ly, 96, tr("if.remove_sub"), () -> {
                s.select("if", cur.port);
                s.config("no interface " + cur.name);
            });
        }

        // the form of the selected interface
        int x = 108;
        int fx = x + 112;
        CompoundTag tag = cur.tag;
        CompoundTag lv = live(s, cur.name);
        String status = lv.getString("status");
        p.label(x, 0, Component.literal(cur.name), Ui.BLUE);
        if (!status.isEmpty()) {
            boolean up = "up".equals(status) && "up".equals(lv.getString("protocol"));
            p.label(x + 70, 0, tr("if.live", status, lv.getString("protocol")), up ? Ui.OK : Ui.GREY);
        }
        if (lv.getBoolean("duplicate")) {
            p.label(x + 200, 0, tr("if.duplicate"), Ui.BAD);
        }
        int y = 13;
        p.caption(x, y, "if.port_status");
        p.toggle(fx, y + 1, !tag.getBoolean("shutdown"),
                on -> s.config("interface " + cur.name, on ? "no shutdown" : "shutdown"));
        y += 18;
        String id = "if." + cur.name + ".";
        p.caption(x, y, "ip.address");
        Ui.Field fIp = p.field(id + "ip", fx, y, 110, ip(tag.getInt("ip")), DeviceScreen.IP_CHARS, 15);
        y += 18;
        p.caption(x, y, "ip.mask");
        Ui.Field fMask = p.field(id + "mask", fx, y, 110, mask(tag.getInt("prefix")), DeviceScreen.IP_CHARS, 15);
        y += 18;
        p.caption(x, y, "if.desc");
        Ui.Field fDesc = p.field(id + "desc", fx, y, CW - fx, tag.getString("desc"), DeviceScreen.ANY,
                Text.MAX_DESCRIPTION);
        y += 18;
        int[] helpers = tag.getIntArray("helpers");
        p.caption(x, y, "if.helper");
        Ui.Field fHelper = p.field(id + "helper", fx, y, 110, helpers.length > 0 ? Ip.format(helpers[0]) : "",
                DeviceScreen.IP_CHARS, 15);
        if (helpers.length > 1) {
            p.label(fx + 116, y + 3, tr("if.more_helpers", helpers.length - 1), Ui.GREY);
        }
        y += 18;
        Ui.Field fVlan = null;
        if (cur.sub) {
            p.caption(x, y, "if.dot1q");
            fVlan = p.field(id + "dot1q", fx, y, 50, String.valueOf(tag.getInt("dot1q")), DeviceScreen.DIGITS, 4);
            y += 18;
        }
        List<String> acls = aclNames(s);
        List<Component> options = new ArrayList<>();
        options.add(tr("acl.none"));
        acls.forEach(n -> options.add(Component.literal(n)));
        p.caption(x, y, "if.acl_in");
        p.cycle(fx, y, 110, options, acls.indexOf(tag.getString("aclIn")) + 1, i -> s.config("interface " + cur.name,
                i == 0 ? "no ip access-group in" : "ip access-group " + acls.get(i - 1) + " in"));
        y += 18;
        p.caption(x, y, "if.acl_out");
        p.cycle(fx, y, 110, options, acls.indexOf(tag.getString("aclOut")) + 1, i -> s.config("interface " + cur.name,
                i == 0 ? "no ip access-group out" : "ip access-group " + acls.get(i - 1) + " out"));
        y += 20;
        Ui.Field vlanField = fVlan;
        Runnable apply = () -> applyIface(s, cur, fIp, fMask, fDesc, fHelper, vlanField);
        for (Ui.Field f : new Ui.Field[] {fIp, fMask, fDesc, fHelper, fVlan}) {
            if (f != null) {
                f.enter(apply);
            }
        }
        p.button(fx, y, 110, tr("apply"), apply);
        y += 20;
        p.text(x, y, CW - x, tr("if.hint"), Ui.GREY);
    }

    private static void applyIface(DeviceScreen s, If cur, Ui.Field fIp, Ui.Field fMask, Ui.Field fDesc,
            Ui.Field fHelper, Ui.Field fVlan) {
        CompoundTag tag = cur.tag;
        List<String> l = new ArrayList<>();
        if (fVlan != null && !fVlan.value().equals(String.valueOf(tag.getInt("dot1q")))) {
            int v = s.parseInt(fVlan, 1, 4094, "if.dot1q");
            if (v == Integer.MIN_VALUE) {
                return;
            }
            l.add("encapsulation dot1Q " + v);
        }
        if (fIp.value().isEmpty()) {
            if (tag.getInt("ip") != 0) {
                l.add("no ip address");
            }
        } else {
            OptionalInt a = s.parseIp(fIp, "ip.address");
            int prefix = s.parseMask(fMask);
            if (a.isEmpty() || prefix < 0) {
                return;
            }
            if (a.getAsInt() != tag.getInt("ip") || prefix != tag.getInt("prefix")) {
                l.add("ip address " + fIp.value() + " " + fMask.value());
            }
        }
        String desc = fDesc.box.getValue().strip();
        if (!desc.equals(tag.getString("desc"))) {
            l.add(desc.isEmpty() ? "no description" : "description " + desc);
        }
        int[] helpers = tag.getIntArray("helpers");
        if (fHelper.value().isEmpty()) {
            if (helpers.length > 0) {
                l.add("no ip helper-address");
            }
        } else {
            OptionalInt h = s.parseIp(fHelper, "if.helper");
            if (h.isEmpty()) {
                return;
            }
            if (helpers.length == 0 || helpers[0] != h.getAsInt()) {
                if (helpers.length > 0) {
                    l.add("no ip helper-address " + Ip.format(helpers[0]));
                }
                l.add("ip helper-address " + fHelper.value());
            }
        }
        if (!l.isEmpty()) {
            l.add(0, "interface " + cur.name);
            s.config(l);
        }
        s.applied(fIp, fMask, fDesc, fHelper, fVlan);
    }

    // ------------------------------------------------------------------ routing

    static void routing(Ui.Page p) {
        DeviceScreen s = p.s;
        p.heading(0, 0, "rt.static");
        List<CompoundTag> routes = tags(list(s.cfg("router"), "routes"));
        List<String[]> rows = new ArrayList<>();
        for (CompoundTag r : routes) {
            rows.add(new String[] {ip(r.getInt("net")), Ip.format(Ip.mask(r.getInt("prefix"))), ip(r.getInt("via"))});
        }
        Ui.Table t = p.table(0, 11, CW, new String[] {"col.network", "col.mask", "col.next_hop"},
                new int[] {130, 130, 140}, rows).remove(i -> {
                    CompoundTag r = routes.get(i);
                    s.config("no ip route " + Ip.format(r.getInt("net")) + " "
                            + Ip.format(Ip.mask(r.getInt("prefix"))) + " " + Ip.format(r.getInt("via")));
                }, i -> true);
        t.empty = tr("rt.no_static");
        int y = t.y + t.h + 5;
        Ui.Field net = p.field("rt.net", 0, y, 110, "", DeviceScreen.IP_CHARS, 15).hint(hint("col.network"));
        Ui.Field msk = p.field("rt.mask", 114, y, 110, "", DeviceScreen.IP_CHARS, 15).hint(hint("col.mask"));
        Ui.Field via = p.field("rt.via", 228, y, 110, "", DeviceScreen.IP_CHARS, 15).hint(hint("col.next_hop"));
        Runnable add = () -> {
            OptionalInt n = s.parseIp(net, "col.network");
            int prefix = s.parseMask(msk);
            OptionalInt v = s.parseIp(via, "col.next_hop");
            if (n.isEmpty() || prefix < 0 || v.isEmpty()) {
                return;
            }
            s.config("ip route " + net.value() + " " + msk.value() + " " + via.value());
            net.force("");
            msk.force("");
            via.force("");
            s.applied(net, msk, via);
        };
        net.enter(add);
        msk.enter(add);
        via.enter(add);
        p.button(342, y, CW - 342, tr("add"), add);
        y += 18;
        y += p.text(0, y, CW, tr("rt.hint"), Ui.GREY) + 6;
        p.heading(0, y, "rt.table");
        List<String[]> live = new ArrayList<>();
        for (CompoundTag r : tags(list(s.st(), "routes"))) {
            String via2 = r.getString("via");
            live.add(new String[] {r.getString("code"), r.getString("net"), r.getString("mask"),
                    via2.isEmpty() ? tr("rt.connected").getString() : via2, r.getString("iface")});
        }
        Ui.Table lt = p.table(0, y + 11, CW, new String[] {"col.code", "col.network", "col.mask", "col.via",
                "col.interface"}, new int[] {34, 100, 100, 110, 56}, live);
        lt.empty = tr("rt.empty");
        p.text(0, lt.y + lt.h + 4, CW, tr("rt.codes"), Ui.GREY);
    }

    static Component hint(String key) {
        return tr(key).withStyle(ChatFormatting.DARK_GRAY);
    }

    // ------------------------------------------------------------------ firewall (ACLs)

    private static boolean numbered(String name) {
        try {
            Integer.parseInt(name);
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    /** "any", "host IP" or "IP WILD" (cfg tag convention: wildcard -1 = any, 0 = host). */
    private static String addr(int ip, int wild) {
        if (wild == -1) {
            return "any";
        }
        if (wild == 0) {
            return "host " + Ip.format(ip);
        }
        return Ip.format(ip) + " " + Ip.format(wild);
    }

    private static String ruleText(CompoundTag r, boolean extended) {
        StringBuilder b = new StringBuilder(r.getBoolean("permit") ? "permit" : "deny");
        if (extended) {
            b.append(' ').append(r.getString("proto"));
        }
        b.append(' ').append(addr(r.getInt("src"), r.contains("srcWild") ? r.getInt("srcWild") : -1));
        if (extended) {
            b.append(' ').append(addr(r.getInt("dst"), r.contains("dstWild") ? r.getInt("dstWild") : -1));
        }
        return b.toString();
    }

    private static String header(String name, boolean extended) {
        return "ip access-list " + (extended ? "extended " : "standard ") + name;
    }

    /** Lines that (re)write a whole list with these rules (rules cannot be removed one by one everywhere). */
    private static List<String> rewrite(String name, boolean extended, List<String> rules) {
        List<String> l = new ArrayList<>();
        if (numbered(name)) {
            l.add("no access-list " + name);
            rules.forEach(r -> l.add("access-list " + name + " " + r));
        } else {
            l.add("no " + header(name, extended));
            if (!rules.isEmpty()) {
                l.add(header(name, extended));
                l.addAll(rules);
                l.add("exit");
            }
        }
        return l;
    }

    static void firewall(Ui.Page p) {
        DeviceScreen s = p.s;
        List<CompoundTag> acls = tags(list(s.cfg("router"), "acls"));
        String draftName = s.draft("acl.sel", acls.isEmpty() ? "" : acls.get(0).getString("name"));
        CompoundTag acl = null;
        int selIndex = -1;
        for (int i = 0; i < acls.size(); i++) {
            if (acls.get(i).getString("name").equals(draftName)) {
                acl = acls.get(i);
                selIndex = i;
            }
        }
        // left: lists + new list
        p.heading(0, 0, "acl.lists");
        List<String[]> rows = new ArrayList<>();
        for (CompoundTag a : acls) {
            rows.add(new String[] {a.getString("name"), tr(a.getBoolean("extended") ? "acl.ext" : "acl.std").getString(),
                    String.valueOf(list(a, "rules").size())});
        }
        Ui.Table lt = p.table(0, 11, 118, new String[] {"col.name", "col.type", "col.rules"}, new int[] {58, 40, 20},
                rows).select(selIndex, i -> s.setDraft("acl.sel", acls.get(i).getString("name")));
        lt.empty = tr("acl.no_lists");
        int y = lt.y + lt.h + 6;
        p.heading(0, y, "acl.new");
        y += 11;
        Ui.Field nf = p.field("acl.newname", 0, y, 118, "", s2 -> s2.matches("[A-Za-z0-9_-]{0,24}"), 24)
                .hint(hint("acl.name_hint"));
        y += 17;
        boolean newExt = s.draft("acl.newext", "1").equals("1");
        p.cycle(0, y, 118, List.of(tr("acl.std"), tr("acl.ext")), newExt ? 1 : 0,
                i -> s.setDraft("acl.newext", i == 1 ? "1" : "0"));
        y += 17;
        Runnable create = () -> {
            String n = nf.value();
            if (!Text.NAME.matcher(n).matches()) {
                s.error(tr("err.acl_name"));
                return;
            }
            if (numbered(n)) {
                int v = s.parseInt(nf, 1, 199, "acl.number");
                if (v == Integer.MIN_VALUE) {
                    return;
                }
            } else {
                s.config(header(n, newExt), "exit");
            }
            nf.force("");
            s.applied(nf);
            s.setDraft("acl.sel", n);
        };
        nf.enter(create);
        p.button(0, y, 118, tr("acl.create"), create);
        y += 18;
        p.text(0, y, 118, tr("acl.number_hint"), Ui.GREY);

        // right: the selected list
        int x = 126;
        int w = CW - x;
        String name = draftName;
        if (name.isEmpty()) {
            p.text(x, 0, w, tr("acl.intro"), Ui.GREY);
            return;
        }
        boolean extended = acl != null ? acl.getBoolean("extended")
                : numbered(name) ? Integer.parseInt(name) >= 100 : newExt;
        List<CompoundTag> rules = acl == null ? List.of() : tags(list(acl, "rules"));
        p.label(x, 0, tr("acl.title", name, tr(extended ? "acl.ext" : "acl.std")), Ui.BLUE);
        if (acl == null) {
            p.label(x, 11, tr("acl.unsaved"), Ui.WARN);
        } else {
            p.button(CW - 128, 0, 62, tr("acl.reset"), () -> s.exec("clear access-list counters"));
            p.button(CW - 62, 0, 62, tr("acl.delete"), () -> {
                s.config(rewrite(name, extended, List.of()));
                s.clearDraft("acl.sel");
            });
        }
        List<String[]> rr = new ArrayList<>();
        List<String> texts = new ArrayList<>();
        for (int i = 0; i < rules.size(); i++) {
            CompoundTag r = rules.get(i);
            texts.add(ruleText(r, extended));
            int sw = r.contains("srcWild") ? r.getInt("srcWild") : -1;
            int dw = r.contains("dstWild") ? r.getInt("dstWild") : -1;
            rr.add(new String[] {String.valueOf(i + 1), r.getBoolean("permit") ? "permit" : "deny",
                    extended ? r.getString("proto") : "-", addr(r.getInt("src"), sw),
                    extended ? addr(r.getInt("dst"), dw) : "-", String.valueOf(r.getLong("hits"))});
        }
        Ui.Table rt = p.table(x, 16, w, new String[] {"col.num", "col.action", "col.proto", "col.source",
                "col.destination", "col.hits"}, new int[] {14, 36, 50, 74, 70, 30}, rr).remove(i -> {
                    List<String> keep = new ArrayList<>(texts);
                    keep.remove(i);
                    s.config(rewrite(name, extended, keep));
                }, i -> true);
        List<Integer> colors = new ArrayList<>();
        for (CompoundTag r : rules) {
            colors.add(r.getBoolean("permit") ? Ui.OK : Ui.BAD);
        }
        rt.colors = colors;
        rt.empty = tr("acl.no_rules");
        y = rt.y + rt.h + 2;
        p.label(x + 2, y, tr("acl.implicit"), Ui.GREY);
        y += 13;

        // rule editor
        p.heading(x, y, "acl.rule");
        y += 11;
        boolean permit = s.draft("acl.act", "permit").equals("permit");
        p.cycle(x, y, 64, List.of(Component.literal("permit"), Component.literal("deny")), permit ? 0 : 1,
                i -> s.setDraft("acl.act", i == 0 ? "permit" : "deny"));
        List<Component> protos = new ArrayList<>();
        Proto[] pv = Proto.values();
        for (Proto pr : pv) {
            protos.add(Component.literal(pr.keyword()));
        }
        int protoIdx = Integer.parseInt(s.draft("acl.proto", "0"));
        if (extended) {
            p.cycle(x + 68, y, 80, protos, protoIdx, i -> s.setDraft("acl.proto", String.valueOf(i)));
        }
        y += 18;
        Ui.Field[] src = endpoint(p, x, y, "src", "acl.src");
        y += 18;
        Ui.Field[] dst = extended ? endpoint(p, x, y, "dst", "acl.dst") : null;
        if (extended) {
            y += 18;
        }
        Runnable add = () -> {
            String a = spec(s, "src", src);
            String b = extended ? spec(s, "dst", dst) : "";
            if (a == null || b == null) {
                return;
            }
            String rule = (permit ? "permit" : "deny") + (extended ? " " + pv[protoIdx].keyword() : "") + " " + a
                    + (extended ? " " + b : "");
            if (numbered(name)) {
                s.config("access-list " + name + " " + rule);
            } else {
                s.config(header(name, extended), rule, "exit");
            }
            s.applied(src[0], src[1]);
            if (dst != null) {
                s.applied(dst[0], dst[1]);
            }
        };
        p.button(x, y, 100, tr("acl.add"), add);
        y += 20;
        p.text(x, y, w, tr("acl.note"), Ui.GREY);
    }

    /** any / host / network cycle + address + wildcard fields; returns {ip, wildcard} (null when hidden). */
    private static Ui.Field[] endpoint(Ui.Page p, int x, int y, String which, String caption) {
        DeviceScreen s = p.s;
        p.caption(x, y, caption);
        int mode = Integer.parseInt(s.draft("acl." + which + "m", "0"));
        p.cycle(x + 40, y, 60, List.of(tr("acl.any"), tr("acl.host"), tr("acl.net")), mode,
                i -> s.setDraft("acl." + which + "m", String.valueOf(i)));
        Ui.Field ipF = null;
        Ui.Field wildF = null;
        if (mode >= 1) {
            ipF = p.field("acl." + which + ".ip", x + 104, y, 84, "", DeviceScreen.IP_CHARS, 15)
                    .hint(hint("acl.address"));
        }
        if (mode == 2) {
            wildF = p.field("acl." + which + ".wild", x + 192, y, 82, "", DeviceScreen.IP_CHARS, 15)
                    .hint(hint("acl.wildcard"));
        }
        return new Ui.Field[] {ipF, wildF};
    }

    private static String spec(DeviceScreen s, String which, Ui.Field[] f) {
        int mode = Integer.parseInt(s.draft("acl." + which + "m", "0"));
        if (mode == 0) {
            return "any";
        }
        if (s.parseIp(f[0], "acl.address").isEmpty()) {
            return null;
        }
        if (mode == 1) {
            return "host " + f[0].value();
        }
        if (s.parseIp(f[1], "acl.wildcard").isEmpty()) {
            return null;
        }
        return f[0].value() + " " + f[1].value();
    }
}
