package io.github.horonet.client.device;

import io.github.horonet.me.MeText;
import io.github.horonet.net.Ip;
import io.github.horonet.net.Kind;
import io.github.horonet.net.config.Text;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;

import static io.github.horonet.client.device.DeviceScreen.CW;
import static io.github.horonet.client.device.DeviceScreen.tr;
import static io.github.horonet.client.device.Pages.FX;

/** The "ME" tab of ME devices (controller, drive, terminals, buses). Every change is a command line. */
final class MePages {
    private MePages() {}

    /** Called from {@link Pages#tabs}: adds the ME tab for ME kinds. */
    static void tabs(DeviceScreen s, List<DeviceScreen.Tab> t) {
        if (s.kind().isMe()) {
            t.add(new DeviceScreen.Tab("me", MePages::me));
        }
        CraftPages.tabs(s, t);
    }

    private static boolean target(String v) {
        return Ip.parse(v).isPresent() || Text.DNS_NAME.matcher(v).matches();
    }

    static void me(Ui.Page p) {
        DeviceScreen s = p.s;
        CompoundTag me = s.data().getCompound("me");
        int y;
        if (s.kind() == Kind.ME_CONTROLLER) {
            y = controller(p, me);
        } else {
            y = membership(p, me);
            if (s.kind() == Kind.ME_DRIVE) {
                drive(p, me, y);
            } else if (s.kind() == Kind.ME_IMPORT_BUS || s.kind() == Kind.ME_EXPORT_BUS) {
                bus(p, me, y);
            } else if (CraftPages.me(p, me, y)) {
                return;
            } else {
                p.text(0, y, CW, tr("me.terminal_hint"), Ui.GREY);
            }
        }
    }

    /** "ME server" row + state; returns the next y. */
    private static int membership(Ui.Page p, CompoundTag me) {
        DeviceScreen s = p.s;
        p.caption(0, 0, "me.server");
        Ui.Field f = p.field("me.server", FX, 0, 150, me.getString("server"), v -> v.matches("[a-z0-9.-]{0,64}"), 64)
                .hint(RouterPages.hint("me.server_hint"));
        Runnable apply = () -> {
            String v = f.value();
            if (v.isEmpty()) {
                s.config("no me server");
            } else if (!target(v)) {
                s.error(tr("err.target"));
                return;
            } else {
                s.config("me server " + v);
            }
            s.applied(f);
        };
        f.enter(apply);
        p.button(FX + 154, 0, 60, tr("apply"), apply);
        boolean online = me.getBoolean("online");
        Component state = online ? tr("me.online", me.getString("controller"))
                : tr("me.offline", MeText.reason(me.getString("reason"), me.getString("detail")));
        int h = p.text(0, 20, CW, state, online ? Ui.OK : Ui.BAD);
        return 20 + h + 8;
    }

    private static int controller(Ui.Page p, CompoundTag me) {
        DeviceScreen s = p.s;
        int y = p.text(0, 0, CW, tr("me.stats", me.getLong("bytesUsed"), me.getLong("bytesTotal"), me.getInt("types"),
                me.getLong("items"), me.getInt("cells"), me.getInt("drives"), me.getInt("members")), Ui.TEXT) + 6;
        p.caption(0, y, "me.public");
        p.toggle(FX, y + 1, me.getBoolean("public"), on -> s.config("me public " + (on ? "on" : "off")));
        y += 20;
        // allowed players
        ListTag allowed = me.getList("allowed", Tag.TAG_STRING);
        p.heading(0, y, "me.allowed");
        List<String[]> rows = new ArrayList<>();
        for (int i = 0; i < allowed.size(); i++) {
            rows.add(new String[] {allowed.getString(i)});
        }
        Ui.Table t = p.table(0, y + 11, 150, new String[] {"col.player"}, new int[] {150}, rows)
                .remove(i -> s.config("me deny " + allowed.getString(i)), i -> true);
        t.empty = tr("me.allowed_none");
        int ty = t.y + t.h + 4;
        Ui.Field pf = p.field("me.allow", 0, ty, 100, "", v -> v.matches("[A-Za-z0-9_]{0,16}"), 16)
                .hint(RouterPages.hint("me.allow_hint"));
        Runnable addPlayer = () -> {
            if (pf.value().isEmpty()) {
                return;
            }
            s.config("me allow " + pf.value());
            pf.force("");
            s.applied(pf);
        };
        pf.enter(addPlayer);
        p.button(104, ty, 46, tr("add"), addPlayer);
        // external storages
        int ex = 160;
        ListTag ext = me.getList("external", Tag.TAG_COMPOUND);
        p.heading(ex, y, "me.external");
        List<String[]> er = new ArrayList<>();
        for (int i = 0; i < ext.size(); i++) {
            CompoundTag e = ext.getCompound(i);
            String state = e.getBoolean("ok") ? e.getString("host")
                    : MeText.reason(e.getString("reason"), e.getString("detail")).getString();
            er.add(new String[] {e.getString("target"), String.valueOf(e.getInt("priority")), state});
        }
        Ui.Table et = p.table(ex, y + 11, CW - ex, new String[] {"col.target", "col.priority", "col.state"},
                        new int[] {90, 40, CW - ex - 130}, er)
                .remove(i -> s.config("me storage remove " + ext.getCompound(i).getString("target")), i -> true);
        et.empty = tr("me.external_none");
        int ey = et.y + et.h + 4;
        Ui.Field tf = p.field("me.ext", ex, ey, 110, "", v -> v.matches("[a-z0-9.-]{0,64}"), 64)
                .hint(RouterPages.hint("me.ext_hint"));
        Ui.Field pr = p.field("me.ext_pri", ex + 114, ey, 30, "0", v -> v.matches("[0-9]{0,3}"), 3);
        Runnable addExt = () -> {
            String v = tf.value();
            if (!target(v)) {
                s.error(tr("err.target"));
                return;
            }
            int n = pr.value().isEmpty() ? 0 : Math.min(100, Integer.parseInt(pr.value()));
            s.config("me storage add " + v + " priority " + n);
            tf.force("");
            s.applied(tf, pr);
        };
        tf.enter(addExt);
        p.button(ex + 148, ey, CW - ex - 148, tr("add"), addExt);
        return Math.max(ty, ey) + 20;
    }

    private static void drive(Ui.Page p, CompoundTag me, int y) {
        DeviceScreen s = p.s;
        p.caption(0, y, "me.priority");
        Ui.Field f = p.field("me.priority", FX, y, 40, String.valueOf(me.getInt("priority")),
                v -> v.matches("[0-9]{0,3}"), 3);
        Runnable apply = () -> {
            if (f.value().isEmpty()) {
                return;
            }
            s.config("priority " + Math.min(100, Integer.parseInt(f.value())));
            s.applied(f);
        };
        f.enter(apply);
        p.button(FX + 44, y, 60, tr("apply"), apply);
        y += 20;
        ListTag cells = me.getList("cells", Tag.TAG_COMPOUND);
        List<String[]> rows = new ArrayList<>();
        for (int i = 0; i < cells.size(); i++) {
            CompoundTag c = cells.getCompound(i);
            if (!c.contains("item")) {
                continue;
            }
            rows.add(new String[] {String.valueOf(c.getInt("slot") + 1), c.getString("item"),
                    c.getLong("used") + " / " + c.getLong("total"), String.valueOf(c.getInt("types"))});
        }
        Ui.Table t = p.table(0, y, CW, new String[] {"col.slot", "col.cell", "col.bytes", "col.types"},
                new int[] {30, CW - 180, 100, 50}, rows);
        t.empty = tr("me.no_cells");
    }

    private static void bus(Ui.Page p, CompoundTag me, int y) {
        DeviceScreen s = p.s;
        boolean export = me.getBoolean("export");
        p.caption(0, y, "me.mode");
        p.cycle(FX, y, 110, List.of(tr("me.whitelist"), tr("me.blacklist")), me.getBoolean("blacklist") ? 1 : 0,
                i -> s.config("mode " + (i == 1 ? "blacklist" : "whitelist")));
        y += 18;
        p.caption(0, y, "me.speed");
        Ui.Field sp = p.field("me.speed", FX, y, 40, String.valueOf(me.getInt("speed")), v -> v.matches("[0-9]{0,2}"), 2);
        Runnable apply = () -> {
            if (sp.value().isEmpty()) {
                return;
            }
            s.config("speed " + Math.max(1, Math.min(64, Integer.parseInt(sp.value()))));
            s.applied(sp);
        };
        sp.enter(apply);
        p.button(FX + 44, y, 60, tr("apply"), apply);
        y += 18;
        if (export) {
            p.caption(0, y, "me.craft");
            p.toggle(FX, y + 1, me.getBoolean("craft"), on -> s.config("craft " + (on ? "on" : "off")));
            y += 18;
        }
        ListTag filter = me.getList("filter", Tag.TAG_STRING);
        List<String[]> rows = new ArrayList<>();
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < filter.size(); i++) {
            if (!filter.getString(i).isEmpty()) {
                rows.add(new String[] {filter.getString(i)});
                ids.add(filter.getString(i));
            }
        }
        p.heading(0, y, "me.filter");
        Ui.Table t = p.table(0, y + 11, 220, new String[] {"col.item"}, new int[] {220}, rows)
                .remove(i -> s.config("filter remove " + ids.get(i)), i -> true);
        t.empty = tr(export && !me.getBoolean("blacklist") ? "me.filter_none_export" : "me.filter_none");
        int fy = t.y + t.h + 4;
        Ui.Field ff = p.field("me.filter_add", 0, fy, 170, "", v -> v.matches("[a-z0-9_.:/-]{0,100}"), 100)
                .hint(RouterPages.hint("me.filter_hint"));
        Runnable add = () -> {
            if (ff.value().isEmpty()) {
                return;
            }
            s.config("filter add " + ff.value());
            ff.force("");
            s.applied(ff);
        };
        ff.enter(add);
        p.button(174, fy, 46, tr("add"), add);
        int right = 230;
        String last = me.getString("last");
        p.text(right, y + 11, CW - right, tr(me.getBoolean("inventory") ? "me.bus_inventory" : "me.bus_no_inventory"),
                me.getBoolean("inventory") ? Ui.GREY : Ui.BAD);
        p.text(right, y + 35, CW - right, tr("me.bus_last", last.isEmpty() ? "-" : last), Ui.GREY);
    }
}
