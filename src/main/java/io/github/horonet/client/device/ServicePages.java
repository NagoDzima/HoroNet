package io.github.horonet.client.device;

import io.github.horonet.client.TextFit;
import io.github.horonet.net.Ip;
import io.github.horonet.net.Kind;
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
import static io.github.horonet.client.device.Pages.FX;
import static io.github.horonet.client.device.Pages.tags;

/** Access point / repeater (Wireless), DHCP server (pools, leases) and DNS server (records). */
final class ServicePages {
    private ServicePages() {}

    private static final int[] CHANNELS = {1, 6, 11};

    // ------------------------------------------------------------------ Wi-Fi

    static void wireless(Ui.Page p) {
        DeviceScreen s = p.s;
        CompoundTag w = s.cfg("wifi");
        CompoundTag st = s.st();
        boolean repeater = s.kind() == Kind.WIFI_REPEATER;
        int y = 0;
        p.heading(0, y, repeater ? "wifi.settings_repeater" : "wifi.settings");
        y += 12;
        p.caption(0, y, "wifi.radio");
        p.toggle(FX, y + 1, w.getBoolean("radio"), on -> s.config("service radio " + (on ? "on" : "off")));
        y += 18;
        p.caption(0, y, "ip.ssid");
        Ui.Field fSsid = p.field("wifi.ssid", FX, y, 124, w.getString("ssid"), DeviceScreen.NO_SPACE, Text.MAX_SSID);
        y += 18;
        boolean wpa2 = s.draft("wifi.sec", w.getBoolean("wpa2") ? "1" : "0").equals("1");
        p.caption(0, y, "wifi.security");
        p.cycle(FX, y, 124, List.of(tr("wifi.open"), tr("wifi.wpa2")), wpa2 ? 1 : 0,
                i -> s.setDraft("wifi.sec", String.valueOf(i)));
        y += 18;
        Ui.Field fKey = null;
        if (wpa2) {
            p.caption(0, y, "ip.key");
            fKey = p.field("wifi.psk", FX, y, 124, w.getString("psk"), DeviceScreen.NO_SPACE, Text.MAX_PSK);
            y += 18;
        }
        int ch = w.getInt("channel");
        int chIdx = Math.max(0, ch == 6 ? 1 : ch == 11 ? 2 : 0);
        p.caption(0, y, "wifi.channel");
        p.cycle(FX, y, 124, List.of(Component.literal("1"), Component.literal("6"), Component.literal("11")), chIdx,
                i -> s.config("wifi channel " + CHANNELS[i]));
        y += 20;
        Ui.Field key = fKey;
        Runnable apply = () -> {
            List<String> l = new ArrayList<>();
            String ssid = fSsid.value();
            if (!ssid.equals(w.getString("ssid"))) {
                if (!Text.validSsid(ssid)) {
                    s.error(tr("err.ssid"));
                    return;
                }
                l.add("wifi ssid " + ssid);
            }
            if (wpa2) {
                String k = key.value();
                if (!w.getBoolean("wpa2") || !k.equals(w.getString("psk"))) {
                    if (!Text.validPsk(k)) {
                        s.error(tr("err.psk"));
                        return;
                    }
                    l.add("wifi security wpa2 " + k);
                }
            } else if (w.getBoolean("wpa2")) {
                l.add("wifi security open");
            }
            s.clearDraft("wifi.sec");
            s.config(l);
            s.applied(fSsid, key);
        };
        fSsid.enter(apply);
        if (key != null) {
            key.enter(apply);
        }
        p.button(FX, y, 124, tr("apply"), apply);
        y += 20;
        y += p.text(0, y, 230, tr(repeater ? "wifi.hint_repeater" : "wifi.hint"), Ui.GREY) + 4;

        // status column
        int x = 244;
        int sy = 0;
        p.heading(x, sy, "ip.status");
        sy += 12;
        CompoundTag r = st.getCompound("radio");
        boolean on = r.getBoolean("on");
        p.draw(x, sy, CW - x, 9, (g, f, xx, yy) -> {
            Ui.led(g, xx, yy, on ? Ui.LED_G : Ui.LED_OFF);
            TextFit.draw(g, f, tr(on ? "wifi.radio_on" : "wifi.radio_off"), xx + 10, yy, CW - x - 10,
                    on ? Ui.OK : Ui.GREY, false);
        });
        sy += 12;
        sy = Pages.kv(p, x, sy, CW - x, "wifi.range", tr("phys.blocks", Math.round(r.getFloat("range"))).getString());
        if (r.getBoolean("interference")) {
            p.label(x, sy, tr("phys.interference"), Ui.WARN);
            sy += 11;
        }
        if (repeater) {
            int depth = r.getInt("depth");
            sy = Pages.kv(p, x, sy, CW - x, "wifi.uplink", st.getString("ap").isEmpty() ? "-" : st.getString("ap"));
            int bars = st.getInt("bars");
            p.caption(x, sy - 3, "ip.st.signal");
            p.draw(x + 70, sy, 40, 9, (g, f, xx, yy) -> Ui.bars(g, xx, yy, bars));
            sy += 11;
            sy = Pages.kv(p, x, sy, CW - x, "wifi.depth", depth < 0 ? "-" : String.valueOf(depth));
        }
        String reason = st.getString("reason");
        if (!reason.isEmpty()) {
            sy += p.text(x, sy + 2, CW - x, Component.translatable(reason), Ui.BAD) + 2;
        }

        y = Math.max(y, sy) + 4;
        p.heading(0, y, "wifi.clients");
        List<String[]> rows = new ArrayList<>();
        for (CompoundTag c : tags(list(st, "clients"))) {
            rows.add(new String[] {c.getString("name"), c.getString("mac"),
                    Component.translatable("horonet.kind." + c.getString("kind")).getString(),
                    Math.round(c.getFloat("signal") * 100) + "%"});
        }
        Ui.Table t = p.table(0, y + 11, CW, new String[] {"col.name", "col.mac", "col.type", "col.signal"},
                new int[] {120, 110, 110, 60}, rows);
        t.empty = tr("wifi.no_clients");
    }

    // ------------------------------------------------------------------ DHCP

    static void dhcp(Ui.Page p) {
        DeviceScreen s = p.s;
        CompoundTag d = s.cfg("dhcp");
        p.caption(0, 0, "dhcp.service");
        p.toggle(FX, 1, d.getBoolean("enabled"), on -> s.config("service dhcp " + (on ? "on" : "off")));
        List<CompoundTag> pools = tags(list(d, "pools"));
        int sel = Math.min(s.sel("pool", pools.isEmpty() ? -1 : 0), pools.size() - 1);
        List<String[]> rows = new ArrayList<>();
        for (CompoundTag pool : pools) {
            rows.add(new String[] {pool.getString("name"), pool.getInt("net") == 0 ? tr("dhcp.no_network_short").getString()
                    : Ip.cidr(pool.getInt("net"), pool.getInt("prefix")),
                    ip(pool.getInt("router")), ip(pool.getInt("dns")), ip(pool.getInt("start")),
                    String.valueOf(pool.getInt("max"))});
        }
        Ui.Table t = p.table(0, 18, CW, new String[] {"col.pool", "col.network", "col.gateway", "col.dns", "col.start",
                "col.max"}, new int[] {54, 96, 74, 74, 74, 28}, rows).select(sel, i -> s.select("pool", i))
                .remove(i -> {
                    s.select("pool", -1);
                    s.config("no ip dhcp pool " + pools.get(i).getString("name"));
                }, i -> true);
        t.empty = tr("dhcp.no_pools");
        int y = t.y + t.h + 6;
        CompoundTag e = sel >= 0 ? pools.get(sel) : new CompoundTag();
        p.heading(0, y, sel >= 0 ? "dhcp.edit" : "dhcp.new");
        if (sel >= 0) {
            p.button(CW - 90, y - 2, 90, tr("dhcp.new_btn"), () -> s.select("pool", -1));
        }
        y += 13;
        if (sel >= 0 && e.getInt("net") == 0) {
            y += p.text(0, y, CW, tr("dhcp.no_network"), Ui.BAD) + 3;
        }
        String id = "pool." + sel + ".";
        int x2 = 204;
        int fx2 = x2 + 90;
        p.caption(0, y, "dhcp.name");
        Ui.Field fName = p.field(id + "name", 90, y, 100, e.getString("name"), n -> n.matches("[A-Za-z0-9_-]{0,24}"), 24);
        p.caption(x2, y, "ip.dns");
        Ui.Field fDns = p.field(id + "dns", fx2, y, CW - fx2, ip(e.getInt("dns")), DeviceScreen.IP_CHARS, 15);
        y += 18;
        p.caption(0, y, "col.network");
        Ui.Field fNet = p.field(id + "net", 90, y, 100, ip(e.getInt("net")), DeviceScreen.IP_CHARS, 15);
        p.caption(x2, y, "dhcp.start");
        Ui.Field fStart = p.field(id + "start", fx2, y, CW - fx2, ip(e.getInt("start")), DeviceScreen.IP_CHARS, 15);
        y += 18;
        p.caption(0, y, "ip.mask");
        Ui.Field fMask = p.field(id + "mask", 90, y, 100, mask(e.getInt("prefix")), DeviceScreen.IP_CHARS, 15);
        p.caption(x2, y, "dhcp.max");
        Ui.Field fMax = p.field(id + "max", fx2, y, 50, e.contains("max") ? String.valueOf(e.getInt("max")) : "",
                DeviceScreen.DIGITS, 4);
        y += 18;
        p.caption(0, y, "ip.gateway");
        Ui.Field fGw = p.field(id + "gw", 90, y, 100, ip(e.getInt("router")), DeviceScreen.IP_CHARS, 15);
        p.caption(x2, y, "dhcp.lease");
        Ui.Field fLease = p.field(id + "lease", fx2, y, 50, e.contains("lease") ? String.valueOf(e.getInt("lease")) : "",
                DeviceScreen.DIGITS, 4);
        y += 20;
        Runnable save = () -> savePool(s, pools, fName, fNet, fMask, fGw, fDns, fStart, fMax, fLease);
        for (Ui.Field f : new Ui.Field[] {fName, fNet, fMask, fGw, fDns, fStart, fMax, fLease}) {
            f.enter(save);
        }
        p.button(90, y, 100, tr("dhcp.save"), save);
        y += 20;
        p.text(0, y, CW, tr("dhcp.hint"), Ui.GREY);
    }

    private static void savePool(DeviceScreen s, List<CompoundTag> pools, Ui.Field fName, Ui.Field fNet,
            Ui.Field fMask, Ui.Field fGw, Ui.Field fDns, Ui.Field fStart, Ui.Field fMax, Ui.Field fLease) {
        String name = fName.value();
        if (!Text.NAME.matcher(name).matches()) {
            s.error(tr("err.name"));
            return;
        }
        CompoundTag old = null;
        for (CompoundTag pool : pools) {
            if (pool.getString("name").equals(name)) {
                old = pool;
            }
        }
        CompoundTag e = old != null ? old : new CompoundTag();
        List<String> l = new ArrayList<>();
        l.add("ip dhcp pool " + name);
        if (!fNet.value().isEmpty() || !fMask.value().isEmpty()) {
            OptionalInt n = s.parseIp(fNet, "col.network");
            int prefix = s.parseMask(fMask);
            if (n.isEmpty() || prefix < 0) {
                return;
            }
            if (old == null || n.getAsInt() != e.getInt("net") || prefix != e.getInt("prefix")) {
                l.add("network " + fNet.value() + " " + fMask.value());
            }
        } else if (old == null) {
            s.error(tr("err.pool_network"));
            return;
        }
        if (!ipLine(s, l, fGw, e.getInt("router"), "default-router", "ip.gateway")
                || !ipLine(s, l, fDns, e.getInt("dns"), "dns-server", "ip.dns")
                || !ipLine(s, l, fStart, e.getInt("start"), "start", "dhcp.start")) {
            return;
        }
        if (!fMax.value().isEmpty() && (old == null || !fMax.value().equals(String.valueOf(e.getInt("max"))))) {
            int v = s.parseInt(fMax, 1, 1024, "dhcp.max");
            if (v == Integer.MIN_VALUE) {
                return;
            }
            l.add("max-users " + v);
        }
        if (!fLease.value().isEmpty() && (old == null || !fLease.value().equals(String.valueOf(e.getInt("lease"))))) {
            int v = s.parseInt(fLease, 1, 1440, "dhcp.lease");
            if (v == Integer.MIN_VALUE) {
                return;
            }
            l.add("lease " + v);
        }
        l.add("exit");
        if (l.size() > 2 || old == null) {
            s.config(l);
        }
        s.applied(fName, fNet, fMask, fGw, fDns, fStart, fMax, fLease);
        if (old == null) {
            s.select("pool", pools.size()); // the new pool is appended
        }
    }

    /** Pool option line when set and changed (pool options have no "no" form in the reference). */
    private static boolean ipLine(DeviceScreen s, List<String> l, Ui.Field f, int current, String cmd, String what) {
        if (f.value().isEmpty()) {
            return true;
        }
        OptionalInt v = s.parseIp(f, what);
        if (v.isEmpty()) {
            return false;
        }
        if (v.getAsInt() != current) {
            l.add(cmd + " " + f.value());
        }
        return true;
    }

    static void leases(Ui.Page p) {
        DeviceScreen s = p.s;
        long now = s.data().getLong("time");
        List<String[]> rows = new ArrayList<>();
        for (CompoundTag l : tags(list(s.cfg("dhcp"), "leases"))) {
            long left = Math.max(0, l.getLong("expires") - now);
            rows.add(new String[] {ip(l.getInt("ip")), mac(l.getLong("mac")), l.getString("host"),
                    tr("minutes", (left + 1199) / 1200).getString()});
        }
        Ui.Table t = p.table(0, 0, CW, new String[] {"col.ip", "col.mac", "col.host", "col.expires"},
                new int[] {96, 100, 124, 80}, rows);
        t.empty = tr("leases.empty");
        int y = t.y + t.h + 6;
        p.button(0, y, 140, tr("leases.clear"), () -> s.config("clear ip dhcp binding *"));
        p.text(0, y + 20, CW, tr("leases.hint"), Ui.GREY);
    }

    /** Cisco format "0200.ab12.cd34". */
    static String mac(long mac) {
        String h = String.format("%012x", mac & 0xFFFFFFFFFFFFL);
        return h.substring(0, 4) + "." + h.substring(4, 8) + "." + h.substring(8);
    }

    // ------------------------------------------------------------------ DNS

    static void dns(Ui.Page p) {
        DeviceScreen s = p.s;
        CompoundTag d = s.cfg("dns");
        p.caption(0, 0, "dns.service");
        p.toggle(FX, 1, d.getBoolean("enabled"), on -> s.config("service dns " + (on ? "on" : "off")));
        List<CompoundTag> records = tags(list(d, "records"));
        List<String[]> rows = new ArrayList<>();
        for (CompoundTag r : records) {
            rows.add(new String[] {r.getString("name"), "A", ip(r.getInt("ip"))});
        }
        Ui.Table t = p.table(0, 18, CW, new String[] {"col.name", "col.type", "col.ip"}, new int[] {220, 40, 140},
                rows).remove(i -> s.config("dns remove " + records.get(i).getString("name")), i -> true);
        t.empty = tr("dns.empty");
        int y = t.y + t.h + 6;
        Ui.Field fName = p.field("dns.name", 0, y, 200, "", n -> n.matches("[a-z0-9.-]{0,99}"), 99)
                .hint(RouterPages.hint("col.name"));
        Ui.Field fIp = p.field("dns.ip", 204, y, 110, "", DeviceScreen.IP_CHARS, 15).hint(RouterPages.hint("col.ip"));
        Runnable add = () -> {
            if (!Text.DNS_NAME.matcher(fName.value()).matches()) {
                s.error(tr("err.dns_name"));
                return;
            }
            if (s.parseIp(fIp, "col.ip").isEmpty()) {
                return;
            }
            s.config("dns add " + fName.value() + " " + fIp.value());
            fName.force("");
            fIp.force("");
            s.applied(fName, fIp);
        };
        fName.enter(add);
        fIp.enter(add);
        p.button(318, y, CW - 318, tr("add"), add);
        p.text(0, y + 20, CW, tr("dns.hint"), Ui.GREY);
    }
}
