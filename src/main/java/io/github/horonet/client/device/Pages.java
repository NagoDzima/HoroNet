package io.github.horonet.client.device;

import io.github.horonet.client.TextFit;
import io.github.horonet.net.EventLog;
import io.github.horonet.net.Kind;
import io.github.horonet.net.config.Text;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.Component;

import static io.github.horonet.client.device.DeviceScreen.CH;
import static io.github.horonet.client.device.DeviceScreen.CW;
import static io.github.horonet.client.device.DeviceScreen.ip;
import static io.github.horonet.client.device.DeviceScreen.list;
import static io.github.horonet.client.device.DeviceScreen.mask;
import static io.github.horonet.client.device.DeviceScreen.tr;

/** Tab list per kind and the pages every device has: Physical, Config (global), IP Configuration, CLI, Log. */
final class Pages {
    private Pages() {}

    /** Form column: caption at 0, widget at {@link #FX}. */
    static final int FX = 104;

    static void tabs(DeviceScreen s, List<DeviceScreen.Tab> t) {
        Kind k = s.kind();
        t.add(new DeviceScreen.Tab("physical", Pages::physical));
        t.add(new DeviceScreen.Tab("config", Pages::global));
        if (k.isRouter()) {
            t.add(new DeviceScreen.Tab("interfaces", RouterPages::interfaces));
            t.add(new DeviceScreen.Tab("routing", RouterPages::routing));
            t.add(new DeviceScreen.Tab("acl", RouterPages::firewall));
        } else if (k.isSwitch()) {
            t.add(new DeviceScreen.Tab("ports", SwitchPages::ports));
            t.add(new DeviceScreen.Tab("vlans", SwitchPages::vlans));
            t.add(new DeviceScreen.Tab("mac", SwitchPages::macTable));
        } else if (k.isRadio()) {
            t.add(new DeviceScreen.Tab("wireless", ServicePages::wireless));
        }
        if (k.isHost()) {
            t.add(new DeviceScreen.Tab("ipconfig", Pages::ipConfig));
            switch (k) {
                case DHCP_SERVER -> {
                    t.add(new DeviceScreen.Tab("dhcp", ServicePages::dhcp));
                    t.add(new DeviceScreen.Tab("leases", ServicePages::leases));
                }
                case DNS_SERVER -> t.add(new DeviceScreen.Tab("dns", ServicePages::dns));
                case TERMINAL -> t.add(new DeviceScreen.Tab("terminal", HostPages::terminal));
                case STORAGE_INTERFACE -> t.add(new DeviceScreen.Tab("storage", HostPages::storage));
                case SCENARIO -> t.add(new DeviceScreen.Tab("scenario", HostPages::scenario));
                case RELAY -> t.add(new DeviceScreen.Tab("relay", HostPages::relay));
                case ACTIVATOR -> t.add(new DeviceScreen.Tab("activator", HostPages::activator));
                default -> {
                    if (k.isSensor()) {
                        t.add(new DeviceScreen.Tab("sensor", HostPages::sensor));
                    }
                }
            }
        }
        MePages.tabs(s, t);
        t.add(new DeviceScreen.Tab("cli", Pages::cli));
        t.add(new DeviceScreen.Tab("log", Pages::log));
    }

    // ------------------------------------------------------------------ locked

    static void locked(Ui.Page p) {
        DeviceScreen s = p.s;
        p.draw(0, 0, 36, 36, (g, f, x, y) -> Ui.item(g, s.blockIcon(), x + 2, y + 2, 2f));
        p.label(44, 4, tr("locked.title"), Ui.TEXT);
        p.text(44, 18, CW - 44, tr("locked.text", s.data().getString("owner")), Ui.GREY);
        p.caption(44, 50, "locked.password");
        Ui.Field f = p.field("pw", 44 + 70, 50, 150, "", DeviceScreen.NO_SPACE, Text.MAX_PASSWORD).masked();
        f.box.setEditable(true);
        Runnable send = () -> {
            if (!f.value().isEmpty()) {
                s.password(f.value());
                f.force("");
            }
        };
        f.enter(send);
        Ui.Btn ok = p.add(new Ui.Btn(44 + 226, 50, 60, tr("unlock"), send));
        ok.active = true;
    }

    // ------------------------------------------------------------------ physical

    static void physical(Ui.Page p) {
        DeviceScreen s = p.s;
        CompoundTag d = s.data();
        CompoundTag st = s.st();
        p.draw(0, 0, 40, 40, (g, f, x, y) -> {
            g.fill(x, y, x + 38, y + 38, 0xFF8B8B8B);
            g.fill(x + 1, y + 1, x + 37, y + 37, 0xFF6A6A6A);
            Ui.item(g, s.blockIcon(), x + 3, y + 3, 2f);
        });
        p.label(46, 1, Component.literal(d.getString("hostname")), Ui.TEXT);
        p.label(46, 12, tr("phys.model", Component.translatable("horonet.kind." + s.kind().id())), Ui.GREY);
        p.label(46, 23, tr("phys.mac", d.getString("mac")), Ui.GREY);
        BlockPos bp = s.pos();
        p.label(220, 1, tr("phys.pos", bp.getX(), bp.getY(), bp.getZ()), Ui.GREY);
        String owner = d.getString("owner");
        p.label(220, 12, owner.isEmpty() ? tr("phys.no_owner") : tr("phys.owner", owner), Ui.GREY);
        if (s.kind().emitsRedstone()) {
            p.label(220, 23, tr("phys.power", d.getInt("power")), Ui.GREY);
        }
        boolean link = st.getBoolean("link");
        p.draw(46, 33, 120, 9, (g, f, x, y) -> {
            Ui.led(g, x, y, link ? Ui.LED_G : Ui.LED_R);
            TextFit.draw(g, f, tr(link ? "phys.link_up" : "phys.link_down"), x + 10, y, 110, link ? Ui.OK : Ui.BAD,
                    false);
        });

        int y = 48;
        p.heading(0, y, "phys.ports");
        List<String[]> rows = new ArrayList<>();
        for (CompoundTag port : tags(list(st, "ports"))) {
            String peer = port.getString("peer");
            String peerPort = port.getString("peerPort");
            int len = port.getInt("len");
            rows.add(new String[] {
                    Ui.portLed(port.getString("state")),
                    port.getString("name"),
                    Component.translatable("horonet.port." + port.getString("state")).getString(),
                    peer.isEmpty() ? "-" : peer + (peerPort.isEmpty() ? "" : " " + peerPort),
                    len > 0 ? tr("phys.blocks", len).getString() : "",
                    face(port.getString("face"))});
        }
        Ui.Table t = p.table(0, y + 11, CW,
                new String[] {"col.blank", "col.port", "col.state", "col.neighbour", "col.cable", "col.face"},
                new int[] {12, 52, 150, 106, 40, 40}, rows);
        y = t.y + t.h + 6;
        if (s.kind().isRadio() && st.contains("radio")) {
            CompoundTag r = st.getCompound("radio");
            p.heading(0, y, "phys.radio");
            Component radio = r.getBoolean("on")
                    ? tr("phys.radio_on", Math.round(r.getFloat("range")), s.cfg("wifi").getInt("channel"))
                    : tr("phys.radio_off");
            p.label(0, y + 11, radio, r.getBoolean("on") ? Ui.TEXT : Ui.GREY);
            if (r.getBoolean("interference")) {
                p.label(0, y + 22, tr("phys.interference"), Ui.WARN);
            }
            y += 34;
        }
        p.text(0, y, CW, tr(s.kind().isHost() ? "phys.hint_host" : "phys.hint"), Ui.GREY);
    }

    private static String face(String face) {
        return face.isEmpty() ? "" : tr("face." + face).getString();
    }

    static List<CompoundTag> tags(ListTag l) {
        List<CompoundTag> out = new ArrayList<>(l.size());
        for (int i = 0; i < l.size(); i++) {
            out.add(l.getCompound(i));
        }
        return out;
    }

    // ------------------------------------------------------------------ global config

    static void global(Ui.Page p) {
        DeviceScreen s = p.s;
        CompoundTag sec = s.data().getCompound("secrets");
        p.heading(0, 0, "global.title");
        int y = 12;
        p.caption(0, y, "global.hostname");
        Ui.Field host = p.field("host", FX, y, 150, s.data().getString("hostname"),
                v -> v.matches("[A-Za-z0-9-]{0,24}"), 24);
        Runnable applyHost = () -> {
            String v = host.value();
            if (!Text.HOSTNAME.matcher(v).matches()) {
                s.error(tr("err.hostname"));
                return;
            }
            if (!v.equals(s.data().getString("hostname"))) {
                s.config("hostname " + v);
            }
            s.applied(host);
        };
        host.enter(applyHost);
        p.button(FX + 156, y, 70, tr("apply"), applyHost);

        y += 24;
        p.heading(0, y, "global.security");
        y += 12;
        y = secret(p, y, "console", sec.getBoolean("console"));
        if (s.ios()) {
            y = secret(p, y, "enable", sec.getBoolean("enable"));
            y = secret(p, y, "vty", sec.getBoolean("vty"));
        }
        y += p.text(0, y + 2, CW, tr(s.ios() ? "global.hint_ios" : "global.hint"), Ui.GREY) + 8;
        if (s.kind().isSwitch()) {
            SwitchPages.management(p, y);
        }
    }

    /** One password row: masked field, Set, Remove; the caption is green when the password is set. */
    private static int secret(Ui.Page p, int y, String which, boolean set) {
        DeviceScreen s = p.s;
        p.add(new Ui.Label(0, y + 3, tr("global." + which), set ? Ui.OK : Ui.GREY));
        Ui.Field f = p.field("pw." + which, FX, y, 120, "", DeviceScreen.NO_SPACE, Text.MAX_PASSWORD).masked()
                .hint(Component.literal(set ? "********" : "").withStyle(net.minecraft.ChatFormatting.DARK_GRAY));
        Runnable apply = () -> {
            String v = f.value();
            if (v.isEmpty()) {
                s.error(tr("err.empty_password"));
                return;
            }
            s.config(secretLines(s, which, v));
            f.force("");
            s.applied(f);
        };
        f.enter(apply);
        p.button(FX + 124, y, 56, tr("set"), apply);
        Ui.Btn rm = p.button(FX + 184, y, 56, tr("remove"), () -> s.config(secretLines(s, which, null)));
        rm.active &= set;
        p.add(new Ui.Label(FX + 246, y + 3, tr(set ? "global.is_set" : "global.not_set"), set ? Ui.OK : Ui.GREY));
        return y + 18;
    }

    /** Lines that set (value != null) or remove a password. */
    private static List<String> secretLines(DeviceScreen s, String which, String value) {
        String pw = value == null ? "no password" : "password " + value;
        if (!s.ios()) {
            return List.of(pw);
        }
        return switch (which) {
            case "enable" -> List.of(value == null ? "no enable secret" : "enable secret " + value);
            case "vty" -> List.of("line vty 0 4", pw, "exit");
            default -> List.of("line console 0", pw, "exit");
        };
    }

    // ------------------------------------------------------------------ IP configuration (all hosts)

    static void ipConfig(Ui.Page p) {
        DeviceScreen s = p.s;
        CompoundTag h = s.cfg("host");
        CompoundTag st = s.st();
        int y = 0;
        p.heading(0, y, "ip.interface");
        y += 12;
        boolean wireless = s.draft("conn", h.getBoolean("wireless") ? "1" : "0").equals("1");
        p.caption(0, y, "ip.connection");
        p.cycle(FX, y, 124, List.of(tr("ip.wired"), tr("ip.wireless")), wireless ? 1 : 0, i -> {
            if (i == 0) {
                s.clearDraft("conn");
                if (h.getBoolean("wireless")) {
                    s.config("wired");
                }
                s.rebuild();
            } else {
                s.setDraft("conn", "1");
            }
        });
        y += 18;
        if (wireless) {
            p.caption(0, y, "ip.ssid");
            Ui.Field ssid = p.field("ip.ssid", FX, y, 124, h.getString("ssid"), DeviceScreen.NO_SPACE, Text.MAX_SSID);
            y += 18;
            p.caption(0, y, "ip.key");
            Ui.Field key = p.field("ip.psk", FX, y, 124, h.getString("psk"), DeviceScreen.NO_SPACE, Text.MAX_PSK)
                    .hint(tr("ip.key_hint").withStyle(net.minecraft.ChatFormatting.DARK_GRAY));
            y += 18;
            Runnable connect = () -> {
                if (ssid.value().isEmpty()) {
                    s.error(tr("err.ssid"));
                    return;
                }
                if (!key.value().isEmpty() && !Text.validPsk(key.value())) {
                    s.error(tr("err.psk"));
                    return;
                }
                s.config("wifi connect " + ssid.value() + (key.value().isEmpty() ? "" : " " + key.value()));
                s.clearDraft("conn");
                s.applied(ssid, key);
            };
            ssid.enter(connect);
            key.enter(connect);
            p.button(FX, y, 124, tr("ip.connect"), connect);
            y += 22;
        }

        p.heading(0, y, "ip.ipconfig");
        y += 12;
        boolean statik = s.draft("ipmode", h.getBoolean("dhcp") ? "0" : "1").equals("1");
        p.caption(0, y, "ip.mode");
        p.cycle(FX, y, 124, List.of(tr("ip.dhcp"), tr("ip.static")), statik ? 1 : 0, i -> {
            if (i == 0) {
                s.clearDraft("ipmode");
                if (!h.getBoolean("dhcp")) {
                    s.config("ip dhcp");
                }
                s.rebuild();
            } else {
                s.setDraft("ipmode", "1");
            }
        });
        y += 18;
        // DHCP: show what the host got (read-only); static: the configured values
        boolean live = !statik;
        String vIp = live ? st.getString("ip") : ip(h.getInt("ip"));
        String vMask = live ? st.getString("mask") : mask(h.getInt("prefix"));
        String vGw = live ? st.getString("gw") : ip(h.getInt("gw"));
        String vDns = live ? st.getString("dns") : ip(h.getInt("dns"));
        String m = live ? "d." : "s.";
        Ui.Field fIp = ipRow(p, y, "ip.address", "ip." + m + "ip", vIp, statik);
        Ui.Field fMask = ipRow(p, y + 18, "ip.mask", "ip." + m + "mask", vMask, statik);
        Ui.Field fGw = ipRow(p, y + 36, "ip.gateway", "ip." + m + "gw", vGw, statik);
        Ui.Field fDns = ipRow(p, y + 54, "ip.dns", "ip." + m + "dns", vDns, statik);
        y += 72;
        if (statik) {
            Runnable apply = () -> applyStatic(s, h, fIp, fMask, fGw, fDns);
            for (Ui.Field f : new Ui.Field[] {fIp, fMask, fGw, fDns}) {
                f.enter(apply);
            }
            p.button(FX, y, 124, tr("apply"), apply);
            y += 18;
        }
        p.text(0, y + 2, 232, tr(statik ? "ip.hint_static" : "ip.hint_dhcp"), Ui.GREY);

        status(p, 244, 0, CW - 244);
    }

    private static Ui.Field ipRow(Ui.Page p, int y, String caption, String id, String value, boolean editable) {
        p.caption(0, y, caption);
        Ui.Field f = p.field(id, FX, y, 124, value, DeviceScreen.IP_CHARS, 15);
        f.box.setEditable(editable && p.s.canEdit());
        return f;
    }

    private static void applyStatic(DeviceScreen s, CompoundTag h, Ui.Field fIp, Ui.Field fMask, Ui.Field fGw,
            Ui.Field fDns) {
        List<String> l = new ArrayList<>();
        boolean wasDhcp = h.getBoolean("dhcp");
        if (fIp.value().isEmpty()) {
            if (wasDhcp || h.getInt("ip") != 0) {
                l.add("no ip address");
            }
        } else {
            OptionalInt a = s.parseIp(fIp, "ip.address");
            int prefix = s.parseMask(fMask);
            if (a.isEmpty() || prefix < 0) {
                return;
            }
            if (wasDhcp || a.getAsInt() != h.getInt("ip") || prefix != h.getInt("prefix")) {
                l.add("ip address " + fIp.value() + " " + fMask.value());
            }
        }
        if (!optionalIp(s, l, fGw, h.getInt("gw"), "ip default-gateway", "ip.gateway")
                || !optionalIp(s, l, fDns, h.getInt("dns"), "ip dns-server", "ip.dns")) {
            return;
        }
        s.clearDraft("ipmode");
        s.config(l);
        s.applied(fIp, fMask, fGw, fDns);
    }

    /** Adds "CMD IP" / "no CMD" when the field differs from the current value; false on a bad address. */
    static boolean optionalIp(DeviceScreen s, List<String> l, Ui.Field f, int current, String cmd, String what) {
        if (f.value().isEmpty()) {
            if (current != 0) {
                l.add("no " + cmd);
            }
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

    /** Live status column of a host (link, effective address, Wi-Fi, lease, why it is offline). */
    static void status(Ui.Page p, int x, int y, int w) {
        DeviceScreen s = p.s;
        CompoundTag st = s.st();
        p.heading(x, y, "ip.status");
        y += 12;
        boolean link = st.getBoolean("link");
        boolean usable = st.getBoolean("usable");
        p.draw(x, y, w, 9, (g, f, xx, yy) -> {
            Ui.led(g, xx, yy, !link ? Ui.LED_R : usable ? Ui.LED_G : Ui.LED_A);
            Component c = tr(!link ? "ip.st.no_link" : usable ? "ip.st.online" : "ip.st.no_traffic");
            TextFit.draw(g, f, c, xx + 10, yy, w - 10, !link ? Ui.BAD : usable ? Ui.OK : Ui.WARN, false);
        });
        y += 12;
        boolean wl = st.getBoolean("wireless");
        y = kv(p, x, y, w, "ip.st.iface", wl ? "Wlan0" : "Fa0");
        String src = st.getString("src");
        String addr = st.getString("ip");
        y = kv(p, x, y, w, "ip.address", addr.isEmpty() ? "-" : addr + "/" + st.getInt("prefix"));
        y = kv(p, x, y, w, "ip.gateway", dash(st.getString("gw")));
        y = kv(p, x, y, w, "ip.dns", dash(st.getString("dns")));
        y = kv(p, x, y, w, "ip.st.source", tr("ip.src." + (src.isEmpty() ? "none" : src)).getString());
        if (wl) {
            y = kv(p, x, y, w, "ip.ssid", dash(st.getString("ssid")));
            y = kv(p, x, y, w, "ip.st.ap", dash(st.getString("ap")));
            int bars = st.getInt("bars");
            int pct = Math.round(st.getFloat("signal") * 100);
            p.caption(x, y - 3, "ip.st.signal");
            p.draw(x + 70, y, 60, 9, (g, f, xx, yy) -> {
                Ui.bars(g, xx, yy, bars);
                g.drawString(f, pct + "%", xx + 16, yy, Ui.TEXT, false);
            });
            y += 11;
        }
        if (st.contains("lease")) {
            CompoundTag lease = st.getCompound("lease");
            long left = Math.max(0, lease.getLong("left"));
            y = kv(p, x, y, w, "ip.st.server", dash(lease.getString("server")));
            y = kv(p, x, y, w, "ip.st.lease", tr("minutes", (left + 1199) / 1200).getString());
        }
        String reason = st.getString("reason");
        if (!reason.isEmpty()) {
            y += 3;
            p.text(x, y, w, Component.translatable(reason), Ui.BAD);
        }
    }

    private static String dash(String v) {
        return v.isEmpty() ? "-" : v;
    }

    /** "Caption  value" status line; returns the next y. */
    static int kv(Ui.Page p, int x, int y, int w, String key, String value) {
        Component cap = tr(key);
        int capW = p.s.font().width(cap);
        int valW = p.s.font().width(value);
        int col = Math.max(KV_COL, capW + 6);
        if (col + valW <= w || capW + 6 <= KV_COL) {
            p.add(new Ui.Label(x, y, cap, Ui.GREY).width(col - 4));
            p.add(new Ui.Label(x + col, y, Component.literal(value), Ui.TEXT).width(w - col));
            return y + 11;
        }
        // a long caption (translations) and a long value: the value goes under the caption
        p.add(new Ui.Label(x, y, cap, Ui.GREY).width(w));
        p.add(new Ui.Label(x + 8, y + 10, Component.literal(value), Ui.TEXT).width(w - 8));
        return y + 21;
    }

    /** Value column of {@link #kv} status lines (wider captions push their own value right). */
    static final int KV_COL = 70;

    // ------------------------------------------------------------------ CLI

    static void cli(Ui.Page p) {
        DeviceScreen s = p.s;
        p.add(new Ui.Console(0, 0, CW, CH - 18, s.console));
        String prompt = s.prompt();
        int pw = Math.min(160, s.font().width(prompt));
        p.draw(0, CH - 15, pw + 2, 12, (g, f, x, y) -> TextFit.draw(g, f, Component.literal(s.prompt()), x, y + 2, pw + 2,
                Ui.TEXT, false));
        Ui.Field in = p.field("cli", pw + 4, CH - 16, CW - pw - 4, "", DeviceScreen.ANY, 256);
        in.box.setEditable(true);
        in.enter(() -> {
            String line = in.box.getValue();
            in.force("");
            in.dirty = false;
            s.typed(line);
        });
        p.height = CH;
    }

    // ------------------------------------------------------------------ log

    static void log(Ui.Page p) {
        DeviceScreen s = p.s;
        List<CompoundTag> log = tags(list(s.data(), "log"));
        if (log.isEmpty()) {
            p.label(0, 2, tr("log.empty"), Ui.GREY);
            return;
        }
        int y = 0;
        for (CompoundTag e : log) {
            String m = e.getString("m");
            p.label(0, y, Component.literal(EventLog.clock(e.getLong("t"))), Ui.GREY);
            int color = m.contains("-3-") || m.contains("-2-") ? 0xFF8B3030 : m.contains("-4-") ? Ui.WARN : Ui.TEXT;
            y += Math.max(10, p.text(34, y, CW - 40, Component.literal(m), color));
        }
    }
}
