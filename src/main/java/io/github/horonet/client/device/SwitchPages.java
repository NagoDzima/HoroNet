package io.github.horonet.client.device;

import io.github.horonet.net.config.Text;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;

import static io.github.horonet.client.device.DeviceScreen.CW;
import static io.github.horonet.client.device.DeviceScreen.ip;
import static io.github.horonet.client.device.DeviceScreen.list;
import static io.github.horonet.client.device.DeviceScreen.mask;
import static io.github.horonet.client.device.DeviceScreen.tr;
import static io.github.horonet.client.device.Pages.tags;

/** Switch tabs: Ports, VLANs, MAC table, plus the management interface (shown on the Config tab). */
final class SwitchPages {
    private SwitchPages() {}

    /** "10,20,30-35" from a sorted VLAN list; null / absent = "all". */
    static String vlanList(CompoundTag port) {
        if (!port.contains("allowed")) {
            return "all";
        }
        int[] v = port.getIntArray("allowed");
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < v.length; i++) {
            int j = i;
            while (j + 1 < v.length && v[j + 1] == v[j] + 1) {
                j++;
            }
            if (b.length() > 0) {
                b.append(',');
            }
            b.append(v[i]);
            if (j > i) {
                b.append('-').append(v[j]);
            }
            i = j;
        }
        return b.length() == 0 ? "none" : b.toString();
    }

    private static CompoundTag livePort(DeviceScreen s, int i) {
        for (CompoundTag t : tags(list(s.st(), "ports"))) {
            if (t.getInt("i") == i) {
                return t;
            }
        }
        return new CompoundTag();
    }

    // ------------------------------------------------------------------ ports

    static void ports(Ui.Page p) {
        DeviceScreen s = p.s;
        List<CompoundTag> ports = tags(list(s.cfg("switch"), "ports"));
        int sel = Math.min(s.sel("port", 0), ports.size() - 1);
        List<String[]> rows = new ArrayList<>();
        for (int i = 0; i < ports.size(); i++) {
            CompoundTag c = ports.get(i);
            CompoundTag lv = livePort(s, i);
            String state = lv.getString("state");
            String peer = lv.getString("peer");
            boolean trunk = c.getBoolean("trunk");
            rows.add(new String[] {Ui.portLed(state), "Fa0/" + (i + 1),
                    state.isEmpty() ? "" : Component.translatable("horonet.port." + state).getString(),
                    tr(trunk ? "sw.trunk" : "sw.access").getString(),
                    trunk ? "-" : String.valueOf(c.getInt("access")),
                    trunk ? String.valueOf(c.getInt("native")) : "-",
                    trunk ? vlanList(c) : "-",
                    peer.isEmpty() ? "-" : peer + " " + lv.getString("peerPort")});
        }
        Ui.Table t = p.table(0, 0, CW, new String[] {"col.blank", "col.port", "col.state", "col.mode", "col.vlan",
                        "col.native", "col.allowed", "col.neighbour"},
                new int[] {12, 36, 96, 46, 32, 40, 58, 80}, rows).select(sel, i -> s.select("port", i));
        if (sel < 0) {
            return;
        }
        int y = t.y + t.h + 6;
        CompoundTag c = ports.get(sel);
        String name = "Fa0/" + (sel + 1);
        String id = "sw." + sel + ".";
        p.label(0, y, Component.literal(name), Ui.BLUE);
        y += 11;
        int fx = 86;
        int x2 = 204;
        int fx2 = 290;
        p.caption(0, y, "if.port_status");
        p.toggle(fx, y + 1, !c.getBoolean("shutdown"),
                on -> s.config("interface " + name, on ? "no shutdown" : "shutdown"));
        boolean trunk = c.getBoolean("trunk");
        p.caption(x2, y, "sw.mode");
        p.cycle(fx2, y, CW - fx2, List.of(tr("sw.access"), tr("sw.trunk")), trunk ? 1 : 0,
                i -> s.config("interface " + name, "switchport mode " + (i == 1 ? "trunk" : "access")));
        y += 18;
        p.caption(0, y, "sw.access_vlan");
        Ui.Field fAccess = p.field(id + "access", fx, y, 60, String.valueOf(c.getInt("access")), DeviceScreen.DIGITS, 4);
        p.caption(x2, y, "sw.native");
        Ui.Field fNative = p.field(id + "native", fx2, y, 60, String.valueOf(c.getInt("native")), DeviceScreen.DIGITS, 4);
        y += 18;
        p.caption(0, y, "sw.allowed");
        Ui.Field fAllowed = p.field(id + "allowed", fx, y, 110, vlanList(c), v -> v.matches("[0-9,\\-a-z]{0,64}"), 64);
        p.caption(x2, y, "if.desc");
        Ui.Field fDesc = p.field(id + "desc", fx2, y, CW - fx2, c.getString("desc"), DeviceScreen.ANY,
                Text.MAX_DESCRIPTION);
        y += 20;
        Runnable apply = () -> {
            List<String> l = new ArrayList<>();
            if (!fAccess.value().equals(String.valueOf(c.getInt("access")))) {
                int v = s.parseInt(fAccess, 1, 4094, "sw.access_vlan");
                if (v == Integer.MIN_VALUE) {
                    return;
                }
                l.add("switchport access vlan " + v);
            }
            if (!fNative.value().equals(String.valueOf(c.getInt("native")))) {
                int v = s.parseInt(fNative, 1, 4094, "sw.native");
                if (v == Integer.MIN_VALUE) {
                    return;
                }
                l.add("switchport trunk native vlan " + v);
            }
            String allowed = fAllowed.value();
            if (!allowed.equals(vlanList(c))) {
                if (!allowed.equals("all") && !allowed.matches("[0-9]{1,4}(-[0-9]{1,4})?(,[0-9]{1,4}(-[0-9]{1,4})?)*")) {
                    s.error(tr("err.vlan_list"));
                    return;
                }
                l.add("switchport trunk allowed vlan " + allowed);
            }
            String desc = fDesc.box.getValue().strip();
            if (!desc.equals(c.getString("desc"))) {
                l.add(desc.isEmpty() ? "no description" : "description " + desc);
            }
            if (!l.isEmpty()) {
                l.add(0, "interface " + name);
                s.config(l);
            }
            s.applied(fAccess, fNative, fAllowed, fDesc);
        };
        for (Ui.Field f : new Ui.Field[] {fAccess, fNative, fAllowed, fDesc}) {
            f.enter(apply);
        }
        p.button(fx, y, 110, tr("apply"), apply);
        y += 20;
        p.text(0, y, CW, tr("sw.hint"), Ui.GREY);
    }

    // ------------------------------------------------------------------ VLANs

    static void vlans(Ui.Page p) {
        DeviceScreen s = p.s;
        CompoundTag sw = s.cfg("switch");
        List<CompoundTag> vlans = tags(list(sw, "vlans"));
        List<CompoundTag> ports = tags(list(sw, "ports"));
        int sel = Math.min(s.sel("vlan", -1), vlans.size() - 1);
        List<String[]> rows = new ArrayList<>();
        for (CompoundTag v : vlans) {
            int id = v.getInt("id");
            StringBuilder members = new StringBuilder();
            for (int i = 0; i < ports.size(); i++) {
                CompoundTag c = ports.get(i);
                if (!c.getBoolean("trunk") && c.getInt("access") == id) {
                    members.append(members.length() > 0 ? ", " : "").append("Fa0/").append(i + 1);
                }
            }
            rows.add(new String[] {String.valueOf(id), v.getString("name"), members.toString()});
        }
        Ui.Table t = p.table(0, 0, CW, new String[] {"col.vlan", "col.name", "col.ports"}, new int[] {44, 150, 206},
                rows).select(sel, i -> s.select("vlan", i)).remove(i -> {
                    s.select("vlan", -1);
                    s.config("no vlan " + vlans.get(i).getInt("id"));
                }, i -> vlans.get(i).getInt("id") != 1);
        int y = t.y + t.h + 6;
        p.heading(0, y, "vlan.add");
        y += 11;
        Ui.Field fId = p.field("vlan.id", 0, y, 50, "", DeviceScreen.DIGITS, 4).hint(RouterPages.hint("col.vlan"));
        Ui.Field fName = p.field("vlan.name", 54, y, 140, "", v -> v.matches("[A-Za-z0-9_-]{0,24}"), 24)
                .hint(RouterPages.hint("col.name"));
        Runnable add = () -> {
            int id = s.parseInt(fId, 2, 4094, "col.vlan");
            if (id == Integer.MIN_VALUE) {
                return;
            }
            List<String> l = new ArrayList<>();
            l.add("vlan " + id);
            if (!fName.value().isEmpty()) {
                l.add("name " + fName.value());
            }
            l.add("exit");
            s.config(l);
            fId.force("");
            fName.force("");
            s.applied(fId, fName);
        };
        fId.enter(add);
        fName.enter(add);
        p.button(198, y, 90, tr("add"), add);
        y += 20;
        if (sel >= 0) {
            CompoundTag v = vlans.get(sel);
            int id = v.getInt("id");
            p.heading(0, y, "vlan.rename");
            y += 11;
            p.label(0, y + 3, Component.literal("VLAN " + id), Ui.TEXT);
            Ui.Field fr = p.field("vlan.rename." + id, 54, y, 140, v.getString("name"),
                    n -> n.matches("[A-Za-z0-9_-]{0,24}"), 24);
            Runnable rename = () -> {
                if (!Text.NAME.matcher(fr.value()).matches()) {
                    s.error(tr("err.name"));
                    return;
                }
                s.config("vlan " + id, "name " + fr.value(), "exit");
                s.applied(fr);
            };
            fr.enter(rename);
            p.button(198, y, 90, tr("rename"), rename);
            y += 20;
        }
        p.text(0, y, CW, tr("vlan.hint"), Ui.GREY);
    }

    // ------------------------------------------------------------------ MAC table

    static void macTable(Ui.Page p) {
        DeviceScreen s = p.s;
        List<String[]> rows = new ArrayList<>();
        for (CompoundTag m : tags(list(s.st(), "macTable"))) {
            rows.add(new String[] {String.valueOf(m.getInt("vlan")), m.getString("mac"), "DYNAMIC", m.getString("port")});
        }
        Ui.Table t = p.table(0, 0, CW, new String[] {"col.vlan", "col.mac", "col.type", "col.port"},
                new int[] {50, 140, 90, 120}, rows);
        t.empty = tr("mac.empty");
        p.text(0, t.y + t.h + 6, CW, tr("mac.hint"), Ui.GREY);
    }

    // ------------------------------------------------------------------ management SVI (Config tab)

    static void management(Ui.Page p, int y) {
        DeviceScreen s = p.s;
        CompoundTag sw = s.cfg("switch");
        int fx = Pages.FX;
        p.heading(0, y, "sw.mgmt");
        y += 12;
        int vlan = sw.getInt("sviVlan") <= 0 ? 1 : sw.getInt("sviVlan");
        p.caption(0, y, "sw.svi_vlan");
        Ui.Field fVlan = p.field("svi.vlan", fx, y, 50, String.valueOf(vlan), DeviceScreen.DIGITS, 4);
        p.caption(fx + 60, y, "if.port_status");
        p.toggle(fx + 150, y + 1, !sw.getBoolean("sviShutdown"),
                on -> s.config("interface vlan " + vlan, on ? "no shutdown" : "shutdown"));
        y += 18;
        p.caption(0, y, "ip.address");
        Ui.Field fIp = p.field("svi.ip", fx, y, 110, ip(sw.getInt("sviIp")), DeviceScreen.IP_CHARS, 15);
        y += 18;
        p.caption(0, y, "ip.mask");
        Ui.Field fMask = p.field("svi.mask", fx, y, 110, mask(sw.getInt("sviPrefix")), DeviceScreen.IP_CHARS, 15);
        y += 18;
        p.caption(0, y, "ip.gateway");
        Ui.Field fGw = p.field("svi.gw", fx, y, 110, ip(sw.getInt("gw")), DeviceScreen.IP_CHARS, 15);
        y += 20;
        Runnable apply = () -> {
            int v = s.parseInt(fVlan, 1, 4094, "sw.svi_vlan");
            if (v == Integer.MIN_VALUE) {
                return;
            }
            List<String> l = new ArrayList<>();
            boolean moved = v != vlan;
            if (fIp.value().isEmpty()) {
                if (sw.getInt("sviIp") != 0 || moved) {
                    l.addAll(List.of("interface vlan " + v, "no ip address", "exit"));
                }
            } else {
                OptionalInt a = s.parseIp(fIp, "ip.address");
                int prefix = s.parseMask(fMask);
                if (a.isEmpty() || prefix < 0) {
                    return;
                }
                if (moved || a.getAsInt() != sw.getInt("sviIp") || prefix != sw.getInt("sviPrefix")) {
                    l.addAll(List.of("interface vlan " + v, "ip address " + fIp.value() + " " + fMask.value(), "exit"));
                }
            }
            if (!Pages.optionalIp(s, l, fGw, sw.getInt("gw"), "ip default-gateway", "ip.gateway")) {
                return;
            }
            s.config(l);
            s.applied(fVlan, fIp, fMask, fGw);
        };
        for (Ui.Field f : new Ui.Field[] {fVlan, fIp, fMask, fGw}) {
            f.enter(apply);
        }
        p.button(fx, y, 110, tr("apply"), apply);
        y += 20;
        p.text(0, y, CW, tr("sw.mgmt_hint"), Ui.GREY);
    }
}
