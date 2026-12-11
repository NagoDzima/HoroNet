package io.github.horonet.client.device;

import io.github.horonet.net.Kind;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;

import static io.github.horonet.client.device.DeviceScreen.CW;
import static io.github.horonet.client.device.DeviceScreen.tr;
import static io.github.horonet.client.device.Pages.FX;

/** Autocrafting parts of the device window: controller "Crafting" tab, pattern provider, assembler, crafting CPU. */
final class CraftPages {
    private CraftPages() {}

    static void tabs(DeviceScreen s, List<DeviceScreen.Tab> t) {
        if (s.kind() == Kind.ME_CONTROLLER) {
            t.add(new DeviceScreen.Tab("me_craft", CraftPages::controller));
        }
    }

    /** Extra rows of the ME tab for autocrafting devices; returns false for other kinds. */
    static boolean me(Ui.Page p, CompoundTag me, int y) {
        Kind k = p.s.kind();
        if (k == Kind.ME_PATTERN_PROVIDER) {
            provider(p, me, y);
        } else if (k == Kind.ME_ASSEMBLER) {
            assembler(p, me, y);
        } else if (k == Kind.ME_CRAFTING_CPU) {
            cpu(p, me, y);
        } else {
            return false;
        }
        return true;
    }

    private static Component state(String reason, String detail) {
        if (reason.isEmpty()) {
            return tr("me.job_running");
        }
        Component c = Component.translatable(reason);
        return detail.isEmpty() ? c : c.copy().append(" (" + detail + ")");
    }

    /** One job: header, state, item rows; returns the next y. */
    private static int job(Ui.Page p, CompoundTag j, String cpu, int y) {
        DeviceScreen s = p.s;
        y += p.text(0, y, CW, tr("me.job", j.getInt("id"), j.getLong("amount"), j.getString("item"), j.getInt("percent"),
                cpu, j.getString("who")), Ui.TEXT) + 2;
        String reason = j.getString("reason");
        y += p.text(0, y, CW, state(reason, j.getString("detail")), reason.isEmpty() || reason.endsWith(".waiting")
                ? Ui.OK : Ui.BAD) + 2;
        ListTag rows = j.getList("rows", Tag.TAG_COMPOUND);
        List<String[]> r = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            CompoundTag t = rows.getCompound(i);
            r.add(new String[] {t.getString("item"), String.valueOf(t.getLong("held")), String.valueOf(t.getLong("todo")),
                    String.valueOf(t.getLong("active"))});
        }
        int id = j.getInt("id");
        String cmd = s.kind() == Kind.ME_CONTROLLER ? "me cancel " + id : "cancel";
        p.button(CW - 70, y - 14, 70, tr("me.cancel_job"), () -> s.config(cmd));
        Ui.Table t = p.table(0, y, CW, new String[] {"col.item", "col.held", "col.to_make", "col.active"},
                new int[] {CW - 180, 60, 60, 60}, r);
        return t.y + t.h + 8;
    }

    private static void controller(Ui.Page p) {
        CompoundTag me = p.s.data().getCompound("me");
        ListTag cpus = me.getList("cpus", Tag.TAG_COMPOUND);
        int y = p.text(0, 0, CW, tr("me.craft_stats", cpus.size(), me.getInt("patterns")), Ui.TEXT) + 6;
        p.heading(0, y, "me.cpus");
        List<String[]> rows = new ArrayList<>();
        for (int i = 0; i < cpus.size(); i++) {
            CompoundTag c = cpus.getCompound(i);
            rows.add(new String[] {c.getString("name"), String.valueOf(c.getLong("bytes")), String.valueOf(c.getInt("threads")),
                    c.contains("job") ? "#" + c.getCompound("job").getInt("id") : tr("me.idle").getString()});
        }
        Ui.Table t = p.table(0, y + 11, CW, new String[] {"col.host", "col.bytes", "col.threads", "col.job"},
                new int[] {CW - 200, 80, 60, 60}, rows);
        t.empty = tr("me.no_cpus");
        y = t.y + t.h + 8;
        p.heading(0, y, "me.jobs");
        y += 12;
        boolean any = false;
        for (int i = 0; i < cpus.size(); i++) {
            CompoundTag c = cpus.getCompound(i);
            if (c.contains("job")) {
                any = true;
                y = job(p, c.getCompound("job"), c.getString("name"), y);
            }
        }
        if (!any) {
            p.text(0, y, CW, tr("me.no_jobs"), Ui.GREY);
        }
    }

    private static void provider(Ui.Page p, CompoundTag me, int y) {
        DeviceScreen s = p.s;
        p.caption(0, y, "me.blocking");
        p.toggle(FX, y + 1, me.getBoolean("blocking"), on -> s.config("blocking " + (on ? "on" : "off")));
        y += 18;
        y += p.text(0, y, CW, tr(me.getBoolean("assembler") ? "me.provider_assembler"
                : me.getBoolean("inventory") ? "me.provider_machine" : "me.provider_nothing"),
                me.getBoolean("assembler") || me.getBoolean("inventory") ? Ui.OK : Ui.BAD) + 4;
        if (!me.getString("last").isEmpty()) {
            String last = me.getString("last");
            y += p.text(0, y, CW, tr("me.provider_last", Component.translatable(last)),
                    last.endsWith(".pushed") ? Ui.OK : Ui.BAD) + 4;
        }
        ListTag l = me.getList("patterns", Tag.TAG_STRING);
        List<String[]> rows = new ArrayList<>();
        for (int i = 0; i < l.size(); i++) {
            rows.add(new String[] {l.getString(i)});
        }
        Ui.Table t = p.table(0, y, CW, new String[] {"col.pattern"}, new int[] {CW}, rows);
        t.empty = tr("me.no_patterns");
    }

    private static void assembler(Ui.Page p, CompoundTag me, int y) {
        y += p.text(0, y, CW, me.getBoolean("busy") ? tr("me.assembler_busy", me.getString("making"), me.getInt("progress"))
                : tr("me.idle"), Ui.TEXT) + 4;
        y += p.text(0, y, CW, tr("me.assembler_crafted", me.getLong("crafted")), Ui.TEXT) + 4;
        if (!me.getBoolean("provider")) {
            p.text(0, y, CW, tr("me.assembler_alone"), Ui.BAD);
        }
    }

    private static void cpu(Ui.Page p, CompoundTag me, int y) {
        y += p.text(0, y, CW, tr("me.cpu_tier", me.getLong("bytes"), me.getInt("threads")), Ui.TEXT) + 6;
        if (me.contains("job")) {
            job(p, me.getCompound("job"), p.s.data().getString("hostname"), y);
        } else {
            p.text(0, y, CW, tr("me.idle"), Ui.GREY);
        }
    }
}
