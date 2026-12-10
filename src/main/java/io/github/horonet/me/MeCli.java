package io.github.horonet.me;

import io.github.horonet.net.Kind;
import io.github.horonet.net.NetDeviceBlockEntity;
import io.github.horonet.net.NetHost;
import io.github.horonet.net.cli.CliExtensions;
import io.github.horonet.net.cli.CliExtensions.Call;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/** ME commands (docs/commands-0.14.md, section "ME storage"), registered through {@link CliExtensions}. */
public final class MeCli {
    private static boolean done;

    private MeCli() {}

    public static synchronized void register() {
        if (done) {
            return;
        }
        done = true;
        // ---- every ME device but the controller
        CliExtensions.register(k -> k.isMe() && k != Kind.ME_CONTROLLER,
                "me#ME_storage_settings server#Choose_the_ME_controller TARGET", c -> server(c, c.arg(2)));
        CliExtensions.register(k -> k.isMe() && k != Kind.ME_CONTROLLER, "no me server", c -> server(c, ""));
        CliExtensions.register(Kind::isMe, "show me#ME_storage_state", MeCli::showMe);

        // ---- controller
        CliExtensions.register(k -> k == Kind.ME_CONTROLLER, "show me status", c -> {
            if (c.be() instanceof MeControllerBlockEntity ctl) {
                c.print(ctl.statusLines());
            }
        });
        CliExtensions.register(k -> k == Kind.ME_CONTROLLER, "show me items", c -> items(c, ""));
        CliExtensions.register(k -> k == Kind.ME_CONTROLLER, "show me items WORD", c -> items(c, c.arg(3)));
        CliExtensions.register(k -> k == Kind.ME_CONTROLLER,
                "me storage#External_storage_(storage_interfaces) add TARGET", c -> storageAdd(c, c.arg(3), 0));
        CliExtensions.register(k -> k == Kind.ME_CONTROLLER, "me storage add TARGET priority <0-100>",
                c -> storageAdd(c, c.arg(3), c.num(5)));
        CliExtensions.register(k -> k == Kind.ME_CONTROLLER, "me storage remove TARGET", c -> {
            if (c.be() instanceof MeControllerBlockEntity ctl) {
                if (ctl.removeExternal(c.arg(3))) {
                    c.changed();
                    c.log("%ME-5-STORAGE: external storage " + c.arg(3) + " removed by " + c.origin());
                } else {
                    c.print("% No such external storage: " + c.arg(3));
                }
            }
        });
        CliExtensions.register(k -> k == Kind.ME_CONTROLLER, "me public#Anyone_may_join_and_use_the_grid on",
                c -> pub(c, true));
        CliExtensions.register(k -> k == Kind.ME_CONTROLLER, "me public off", c -> pub(c, false));
        CliExtensions.register(k -> k == Kind.ME_CONTROLLER, "me allow#Let_a_player's_devices_join PLAYER",
                c -> allow(c, c.arg(2), true));
        CliExtensions.register(k -> k == Kind.ME_CONTROLLER, "me deny#Remove_a_player_from_the_list PLAYER",
                c -> allow(c, c.arg(2), false));

        // ---- drive
        CliExtensions.register(k -> k == Kind.ME_DRIVE, "priority#Cells_with_higher_priority_fill_first <0-100>", c -> {
            if (c.be() instanceof MeDriveBlockEntity d) {
                d.setPriority(c.num(1));
                c.changed();
            }
        });

        // ---- buses
        CliExtensions.register(MeCli::bus, "filter#Item_filter add WORD", c -> filter(c, "add", c.arg(2)));
        CliExtensions.register(MeCli::bus, "filter remove WORD", c -> filter(c, "remove", c.arg(2)));
        CliExtensions.register(MeCli::bus, "filter clear", c -> filter(c, "clear", ""));
        CliExtensions.register(MeCli::bus, "mode#Filter_mode whitelist", c -> mode(c, false));
        CliExtensions.register(MeCli::bus, "mode blacklist", c -> mode(c, true));
        CliExtensions.register(MeCli::bus, "speed#Items_per_operation <1-64>", c -> {
            if (c.be() instanceof MeBusBlockEntity b) {
                b.setSpeed(c.num(1));
                c.changed();
            }
        });
        CliExtensions.register(k -> k == Kind.ME_EXPORT_BUS, "craft#Request_crafting_when_storage_runs_out on",
                c -> craft(c, true));
        CliExtensions.register(k -> k == Kind.ME_EXPORT_BUS, "craft off", c -> craft(c, false));

        // ---- PC / tablet Command Prompt
        CliExtensions.registerPc("me server TARGET", c -> hostServer(c, c.arg(2)));
        CliExtensions.registerPc("no me server", c -> hostServer(c, ""));
        CliExtensions.registerPc("me terminal", MeCli::hostTerminal);
        CliExtensions.registerPc("me show", MeCli::hostShow);
    }

    private static boolean bus(Kind k) {
        return k == Kind.ME_IMPORT_BUS || k == Kind.ME_EXPORT_BUS;
    }

    // ------------------------------------------------------------------ devices

    private static void server(Call c, String target) {
        if (!(c.be() instanceof MeDeviceBlockEntity d)) {
            return;
        }
        if (!d.setMeServer(target)) {
            c.print("% Invalid address or name: " + target);
            return;
        }
        c.changed();
        c.log("%ME-5-CONFIG: me server " + (target.isEmpty() ? "removed" : target) + " by " + c.origin());
    }

    private static void showMe(Call c) {
        if (c.be() instanceof MeControllerBlockEntity ctl) {
            c.print(ctl.statusLines());
        } else if (c.be() instanceof MeDeviceBlockEntity d) {
            c.print(d.showMeLines());
        }
    }

    private static void items(Call c, String filter) {
        if (!(c.be() instanceof MeControllerBlockEntity ctl)) {
            return;
        }
        String f = filter.toLowerCase(Locale.ROOT);
        List<Map.Entry<MeKey, Long>> list = new ArrayList<>();
        for (Map.Entry<MeKey, Long> e : ctl.grid().entries().entrySet()) {
            if (f.isEmpty() || e.getKey().itemId().toString().contains(f)
                    || e.getKey().view().getHoverName().getString().toLowerCase(Locale.ROOT).contains(f)) {
                list.add(e);
            }
        }
        list.sort(Map.Entry.<MeKey, Long>comparingByValue(Comparator.reverseOrder()));
        List<String> out = new ArrayList<>();
        out.add(String.format(Locale.ROOT, "%-12s %s", "Count", "Item"));
        for (int i = 0; i < list.size() && i < 40; i++) {
            Map.Entry<MeKey, Long> e = list.get(i);
            out.add(String.format(Locale.ROOT, "%-12d %s", e.getValue(), e.getKey().itemId()));
        }
        if (list.size() > 40) {
            out.add("... " + (list.size() - 40) + " more (show me items WORD)");
        }
        if (list.isEmpty()) {
            out.add("(nothing stored" + (f.isEmpty() ? "" : " matching \"" + f + "\"") + ")");
        }
        c.print(out);
    }

    private static void storageAdd(Call c, String target, int priority) {
        if (!(c.be() instanceof MeControllerBlockEntity ctl)) {
            return;
        }
        String err = ctl.addExternal(target, priority);
        if (err != null) {
            c.print(err);
            return;
        }
        c.changed();
        c.log("%ME-5-STORAGE: external storage " + target + " (priority " + priority + ") added by " + c.origin());
    }

    private static void pub(Call c, boolean on) {
        if (c.be() instanceof MeControllerBlockEntity ctl) {
            ctl.setPublic(on);
            c.changed();
        }
    }

    private static void allow(Call c, String name, boolean add) {
        if (c.be() instanceof MeControllerBlockEntity ctl) {
            if (!ctl.allow(name, add)) {
                c.print(add ? "% The list is full (" + MeControllerBlockEntity.MAX_ALLOWED + " players)"
                        : "% " + name + " is not on the list");
                return;
            }
            c.changed();
        }
    }

    private static void filter(Call c, String op, String word) {
        if (!(c.be() instanceof MeBusBlockEntity b)) {
            return;
        }
        if (op.equals("clear")) {
            b.clearFilter();
            c.changed();
            return;
        }
        ResourceLocation id = ResourceLocation.tryParse(word.toLowerCase(Locale.ROOT).contains(":")
                ? word.toLowerCase(Locale.ROOT) : "minecraft:" + word.toLowerCase(Locale.ROOT));
        Item item = id == null ? null : BuiltInRegistries.ITEM.getOptional(id).orElse(null);
        if (item == null || item == net.minecraft.world.item.Items.AIR) {
            c.print("% Unknown item: " + word);
            return;
        }
        boolean ok = op.equals("add") ? b.addFilter(new ItemStack(item)) : b.removeFilter(item);
        if (!ok) {
            c.print(op.equals("add") ? "% Filter is full or already has " + id : "% " + id + " is not in the filter");
            return;
        }
        c.changed();
    }

    private static void mode(Call c, boolean blacklist) {
        if (c.be() instanceof MeBusBlockEntity b) {
            b.setBlacklist(blacklist);
            c.changed();
        }
    }

    private static void craft(Call c, boolean on) {
        if (c.be() instanceof MeBusBlockEntity b) {
            b.setCraftMissing(on);
            c.changed();
        }
    }

    // ------------------------------------------------------------------ PC / tablet

    private static void hostServer(Call c, String target) {
        String t = target.toLowerCase(Locale.ROOT);
        if (t.length() > MeDeviceBlockEntity.MAX_TARGET) {
            c.print("The name is too long.");
            return;
        }
        if (!MeHostLinks.set(c.level(), c.host(), t)) {
            c.print("Too many saved ME servers on this world.");
            return;
        }
        c.print(t.isEmpty() ? "ME server cleared." : "ME server set to " + t + ".");
    }

    private static void hostShow(Call c) {
        String t = MeHostLinks.target(c.level(), c.host());
        c.print("ME server ........ " + (t.isEmpty() ? "(not set: me server IP|NAME)" : t));
        if (!t.isEmpty()) {
            MeWorld.Link l = MeWorld.link(c.level(), c.host(), t, false);
            c.print("State ............ " + (l.ok() ? "reachable, controller " + l.controller().hostname()
                    : "unavailable: " + MeWorld.shortReason(l.reason(), l.detail())));
        }
    }

    private static void hostTerminal(Call c) {
        String t = MeHostLinks.target(c.level(), c.host());
        if (t.isEmpty()) {
            c.print("No ME server set. Use: me server IP|NAME");
            return;
        }
        if (c.remote() || c.player() == null) {
            c.print("The storage terminal opens only on the local console.");
            return;
        }
        MeWorld.Link l = MeWorld.link(c.level(), c.host(), t, true); // explicit: counts on ACLs
        if (!l.ok()) {
            c.print("Cannot open storage: " + MeWorld.shortReason(l.reason(), l.detail()));
            return;
        }
        NetHost host = c.host();
        NetDeviceBlockEntity be = c.be();
        BlockPos pc = be == null ? null : be.getBlockPos();
        MeTerminalMenu.open(c.player(), MeTerminalMenu.remoteAccess(host, t, pc), false,
                Component.literal(l.controller().hostname()));
        c.print("Storage opened.");
    }
}
