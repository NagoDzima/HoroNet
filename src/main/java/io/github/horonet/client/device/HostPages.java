package io.github.horonet.client.device;

import io.github.horonet.client.TextFit;
import io.github.horonet.net.Ip;
import io.github.horonet.net.Kind;
import io.github.horonet.net.config.Text;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

import static io.github.horonet.client.device.DeviceScreen.CW;
import static io.github.horonet.client.device.DeviceScreen.tr;
import static io.github.horonet.client.device.Pages.FX;

/** Kind-specific panels of host devices: sensors, relay, activator, storage interface, terminal, scenario. */
final class HostPages {
    private HostPages() {}

    /** Big "value / 15" reading with a bar and an LED; returns the next y. */
    private static int reading(Ui.Page p, int y, String captionKey, int value, boolean active, Component extra) {
        p.heading(0, y, captionKey);
        y += 12;
        p.draw(0, y, 200, 30, (g, f, x, yy) -> {
            String v = String.valueOf(value);
            g.pose().pushPose();
            g.pose().translate(x, yy, 0);
            g.pose().scale(3f, 3f, 1f);
            g.drawString(f, v, 0, 0, active ? Ui.OK : Ui.TEXT, false);
            g.pose().popPose();
            g.drawString(f, "/ 15", x + f.width(v) * 3 + 4, yy + 15, Ui.GREY, false);
            Ui.led(g, x + 90, yy + 2, active ? Ui.LED_G : Ui.LED_OFF);
            TextFit.draw(g, f, tr(active ? "sensor.active" : "sensor.idle"), x + 100, yy + 2, 100,
                    active ? Ui.OK : Ui.GREY, false);
            TextFit.draw(g, f, extra, x + 90, yy + 15, 110, Ui.GREY, false);
        });
        y += 30;
        p.add(new Ui.Bar(0, y, 200, 8, value, 15, active ? Ui.LED_G : 0xFF4F7FC0));
        return y + 14;
    }

    // ------------------------------------------------------------------ sensors

    static void sensor(Ui.Page p) {
        DeviceScreen s = p.s;
        Kind k = s.kind();
        CompoundTag sn = s.data().getCompound("sensor");
        CompoundTag c = s.cfg("sensor");
        int y = reading(p, 0, "sensor.reading", sn.getInt("value"), sn.getBoolean("active"),
                tr("sensor.raw", sn.getInt("raw")));
        p.text(214, 12, CW - 214, tr("sensor.desc." + k.id()), Ui.GREY);
        p.heading(0, y, "sensor.settings");
        y += 12;
        p.caption(0, y, "sensor.redstone");
        p.toggle(FX, y + 1, c.getBoolean("redstoneOut"), on -> s.config("set redstone " + (on ? "on" : "off")));
        y += 18;
        if (k == Kind.MOTION_SENSOR || k == Kind.PLAYER_SENSOR) {
            p.caption(0, y, "sensor.radius");
            Ui.Field r = p.field("sensor.radius", FX, y, 40, String.valueOf(c.getInt("radius")), DeviceScreen.DIGITS, 2);
            Runnable set = () -> {
                int v = s.parseInt(r, 2, 12, "sensor.radius");
                if (v != Integer.MIN_VALUE) {
                    s.config("set radius " + v);
                    s.applied(r);
                }
            };
            r.enter(set);
            p.button(FX + 44, y, 50, tr("set"), set);
            y += 18;
        }
        if (k == Kind.MOTION_SENSOR) {
            p.caption(0, y, "sensor.players_only");
            p.toggle(FX, y + 1, c.getBoolean("playersOnly"),
                    on -> s.config("set players-only " + (on ? "on" : "off")));
            y += 18;
        }
        if (k == Kind.LIGHT_SENSOR) {
            p.caption(0, y, "sensor.sky");
            p.toggle(FX, y + 1, c.getBoolean("sky"), on -> s.config("set sky " + (on ? "on" : "off")));
            y += 18;
        }
        if (k == Kind.PLAYER_SENSOR) {
            y += 2;
            p.heading(0, y, "sensor.names");
            ListTag names = c.getList("names", Tag.TAG_STRING);
            List<String[]> rows = new ArrayList<>();
            for (int i = 0; i < names.size(); i++) {
                rows.add(new String[] {names.getString(i)});
            }
            Ui.Table t = p.table(0, y + 11, 200, new String[] {"col.player"}, new int[] {200}, rows)
                    .remove(i -> s.config("player remove " + names.getString(i)), i -> true);
            t.empty = tr("sensor.names_empty");
            y = t.y + t.h + 5;
            Ui.Field nf = p.field("sensor.name", 0, y, 140, "", n -> n.matches("[A-Za-z0-9_]{0,16}"), 16)
                    .hint(RouterPages.hint("col.player"));
            Runnable add = () -> {
                if (nf.value().isEmpty()) {
                    return;
                }
                s.config("player add " + nf.value());
                nf.force("");
                s.applied(nf);
            };
            nf.enter(add);
            p.button(144, y, 56, tr("add"), add);
            y += 18;
        }
        p.text(0, y + 2, CW, tr("sensor.hint"), Ui.GREY);
    }

    // ------------------------------------------------------------------ actuators

    private static int output(Ui.Page p) {
        int out = p.s.data().getCompound("actuator").getInt("output");
        return reading(p, 0, "act.output", out, out > 0, Component.empty());
    }

    static void relay(Ui.Page p) {
        DeviceScreen s = p.s;
        CompoundTag a = s.cfg("actuator");
        int y = output(p);
        p.text(214, 12, CW - 214, tr("act.relay_desc"), Ui.GREY);
        p.heading(0, y, "act.test");
        y += 12;
        String[] cmds = {"on", "off", "toggle", "pulse"};
        for (int i = 0; i < cmds.length; i++) {
            String c = cmds[i];
            p.button(i * 64, y, 60, tr("act." + c), () -> s.config(c));
        }
        y += 20;
        p.caption(0, y, "act.level");
        Ui.Field lvl = p.field("act.level", FX, y, 40, String.valueOf(a.getInt("level")), DeviceScreen.DIGITS, 2);
        Runnable setLvl = () -> {
            int v = s.parseInt(lvl, 0, 15, "act.level");
            if (v != Integer.MIN_VALUE) {
                s.config("set " + v);
                s.applied(lvl);
            }
        };
        lvl.enter(setLvl);
        p.button(FX + 44, y, 50, tr("set"), setLvl);
        y += 18;
        p.caption(0, y, "act.pulse_len");
        Ui.Field pl = p.field("act.pulse", FX, y, 40, String.valueOf(a.getInt("pulse")), DeviceScreen.DIGITS, 4);
        Runnable setPulse = () -> {
            int v = s.parseInt(pl, 1, io.github.horonet.net.config.ActuatorConfig.MAX_PULSE, "act.pulse_len");
            if (v != Integer.MIN_VALUE) {
                s.config("set pulse " + v);
                s.applied(pl);
            }
        };
        pl.enter(setPulse);
        p.button(FX + 44, y, 50, tr("set"), setPulse);
        y += 20;
        p.text(0, y, CW, tr("act.relay_hint"), Ui.GREY);
    }

    static void activator(Ui.Page p) {
        DeviceScreen s = p.s;
        int y = output(p);
        p.text(214, 12, CW - 214, tr("act.activator_desc"), Ui.GREY);
        p.heading(0, y, "act.test");
        y += 12;
        String[] cmds = {"use", "on", "off", "pulse"};
        for (int i = 0; i < cmds.length; i++) {
            String c = cmds[i];
            p.button(i * 64, y, 60, tr("act." + c), () -> s.config(c));
        }
        y += 20;
        p.text(0, y, CW, tr("act.activator_hint"), Ui.GREY);
    }

    // ------------------------------------------------------------------ storage interface

    static void storage(Ui.Page p) {
        DeviceScreen s = p.s;
        CompoundTag sg = s.data().getCompound("storage");
        boolean present = sg.getBoolean("present");
        ResourceLocation id = ResourceLocation.tryParse(sg.getString("block"));
        ItemStack stack = id == null ? ItemStack.EMPTY : new ItemStack(BuiltInRegistries.ITEM.get(id));
        p.heading(0, 0, "storage.faced");
        p.draw(0, 12, 40, 40, (g, f, x, y) -> {
            g.fill(x, y, x + 38, y + 38, 0xFF8B8B8B);
            g.fill(x + 1, y + 1, x + 37, y + 37, 0xFF6A6A6A);
            if (!stack.isEmpty()) {
                Ui.item(g, stack, x + 3, y + 3, 2f);
            }
        });
        if (present) {
            Component name = stack.isEmpty() ? Component.literal(sg.getString("block")) : stack.getHoverName();
            p.label(46, 14, name, Ui.TEXT);
            p.label(46, 26, tr("storage.slots", sg.getInt("slots")), Ui.GREY);
            int fill = sg.getInt("fill");
            p.label(46, 38, tr("storage.fill", fill), Ui.GREY);
            p.add(new Ui.Bar(120, 38, 120, 8, fill, 15, fill >= 15 ? Ui.LED_R : fill >= 11 ? Ui.LED_A : Ui.LED_G));
        } else {
            p.text(46, 14, CW - 46, tr("storage.none"), Ui.BAD);
        }
        p.caption(0, 60, "storage.shared");
        p.toggle(FX, 61, sg.getBoolean("shared"), on -> s.config("shared " + (on ? "on" : "off")));
        p.text(0, 80, CW, tr("storage.shared_hint"), Ui.GREY);
        p.text(0, 104, CW, tr("storage.hint"), Ui.GREY);
    }

    // ------------------------------------------------------------------ terminal

    static void terminal(Ui.Page p) {
        DeviceScreen s = p.s;
        ListTag mapped = s.cfg("terminal").getList("mapped", Tag.TAG_STRING);
        p.heading(0, 0, "term.mapped");
        List<String[]> rows = new ArrayList<>();
        for (int i = 0; i < mapped.size(); i++) {
            rows.add(new String[] {mapped.getString(i)});
        }
        Ui.Table t = p.table(0, 11, 240, new String[] {"col.target"}, new int[] {240}, rows)
                .remove(i -> s.config("storage remove " + mapped.getString(i)), i -> true);
        t.empty = tr("term.none");
        int y = t.y + t.h + 5;
        Ui.Field f = p.field("term.add", 0, y, 180, "", n -> n.matches("[a-z0-9.-]{0,99}"), 99)
                .hint(RouterPages.hint("term.add_hint"));
        Runnable add = () -> {
            String v = f.value();
            if (Ip.parse(v).isEmpty() && !Text.DNS_NAME.matcher(v).matches()) {
                s.error(tr("err.target"));
                return;
            }
            s.config("storage add " + v);
            f.force("");
            s.applied(f);
        };
        f.enter(add);
        p.button(184, y, 56, tr("add"), add);
        p.text(250, 11, CW - 250, tr("term.hint"), Ui.GREY);
    }

    // ------------------------------------------------------------------ scenario controller

    static void scenario(Ui.Page p) {
        DeviceScreen s = p.s;
        int y = p.text(0, 0, CW, tr("scen.intro"), Ui.GREY) + 6;
        p.caption(0, y, "scen.service");
        p.button(FX, y, 60, tr("on"), () -> s.config("service scenario on"));
        p.button(FX + 64, y, 60, tr("off"), () -> s.config("service scenario off"));
        y += 22;
        Ui.Btn rules = p.button(0, y, 180, tr("scen.rules"), () -> DeviceScreens.openScenarioRules(s.pos()));
        rules.active = true;
    }
}
