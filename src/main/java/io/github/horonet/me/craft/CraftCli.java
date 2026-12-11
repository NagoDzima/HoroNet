package io.github.horonet.me.craft;

import io.github.horonet.me.MeControllerBlockEntity;
import io.github.horonet.me.MeGrid;
import io.github.horonet.me.MeHostLinks;
import io.github.horonet.me.MeKey;
import io.github.horonet.me.MeWorld;
import io.github.horonet.net.Kind;
import io.github.horonet.net.cli.CliExtensions;
import io.github.horonet.net.cli.CliExtensions.Call;
import javax.annotation.Nullable;

/** Autocrafting commands (docs/commands-0.14.md, "ME autocrafting"), registered through {@link CliExtensions}. */
public final class CraftCli {
    private static boolean done;

    private CraftCli() {}

    public static synchronized void register() {
        if (done) {
            return;
        }
        done = true;
        // ---- controller
        CliExtensions.register(k -> k == Kind.ME_CONTROLLER, "show me jobs", c -> {
            if (c.be() instanceof MeControllerBlockEntity ctl) {
                c.print(CraftService.jobsLines(ctl.grid()));
            }
        });
        CliExtensions.register(k -> k == Kind.ME_CONTROLLER, "show me patterns", c -> {
            if (c.be() instanceof MeControllerBlockEntity ctl) {
                c.print(CraftService.patternLines(ctl.grid()));
            }
        });
        CliExtensions.register(k -> k == Kind.ME_CONTROLLER, "me craft#Order_autocrafting WORD <1-1000000>",
                c -> craft(c, c.be() instanceof MeControllerBlockEntity ctl ? ctl.grid() : null, c.arg(2), c.num(3)));
        CliExtensions.register(k -> k == Kind.ME_CONTROLLER, "me cancel#Cancel_a_crafting_job <1-99999>",
                c -> cancel(c, c.be() instanceof MeControllerBlockEntity ctl ? ctl.grid() : null, c.num(2)));

        // ---- crafting CPU / pattern provider
        CliExtensions.register(k -> k == Kind.ME_CRAFTING_CPU, "cancel#Cancel_the_running_job", c -> {
            if (c.be() instanceof CraftingCpuBlockEntity cpu) {
                c.print(cpu.cancel() ? "Job cancelled: its items go back to storage." : "% No job is running.");
            }
        });
        CliExtensions.register(k -> k == Kind.ME_PATTERN_PROVIDER,
                "blocking#Push_again_only_when_the_machine_has_no_inputs_left on", c -> blocking(c, true));
        CliExtensions.register(k -> k == Kind.ME_PATTERN_PROVIDER, "blocking off", c -> blocking(c, false));

        // ---- PC / tablet
        CliExtensions.registerPc("me craft WORD <1-1000000>", c -> craft(c, hostGrid(c), c.arg(2), c.num(3)));
        CliExtensions.registerPc("me cancel <1-99999>", c -> cancel(c, hostGrid(c), c.num(2)));
        CliExtensions.registerPc("me jobs", c -> {
            MeGrid g = hostGrid(c);
            if (g != null) {
                c.print(CraftService.jobsLines(g));
            }
        });
        CliExtensions.registerPc("me patterns", c -> {
            MeGrid g = hostGrid(c);
            if (g != null) {
                c.print(CraftService.patternLines(g));
            }
        });
    }

    private static void blocking(Call c, boolean on) {
        if (c.be() instanceof PatternProviderBlockEntity p) {
            p.setBlocking(on);
            c.changed();
        }
    }

    /** The grid a PC / tablet reaches through its "me server" (explicit traffic: counts on ACLs). */
    @Nullable
    private static MeGrid hostGrid(Call c) {
        String t = MeHostLinks.target(c.level(), c.host());
        if (t.isEmpty()) {
            c.print("No ME server set. Use: me server IP|NAME");
            return null;
        }
        MeWorld.Link l = MeWorld.link(c.level(), c.host(), t, true);
        if (!l.ok()) {
            c.print("ME server unavailable: " + MeWorld.shortReason(l.reason(), l.detail()));
            return null;
        }
        return l.controller().grid();
    }

    private static void craft(Call c, @Nullable MeGrid g, String word, int amount) {
        if (g == null) {
            return;
        }
        MeKey key = CraftService.craftableKey(g, word);
        if (key == null) {
            c.print("% Unknown item: " + word);
            return;
        }
        if (!CraftService.INSTANCE.craftables(g).contains(key)) {
            c.print("% No pattern makes " + key.itemId() + " (show me patterns / me patterns)");
            return;
        }
        CraftPlanner.Plan plan = CraftService.planNow(g, key, amount);
        if (!plan.missing.isEmpty()) {
            c.print("% Cannot craft " + amount + " x " + key.itemId() + ", missing:");
            int n = 0;
            for (var e : plan.missing.entrySet()) {
                if (n++ >= 12) {
                    break;
                }
                c.print("    " + e.getValue() + " x " + e.getKey().itemId());
            }
            return;
        }
        String who = c.player() != null ? c.player().getGameProfile().getName() : c.origin();
        String err = CraftService.start(g, plan, null, c.player() == null ? null : c.player().getUUID(), who);
        if (!err.isEmpty()) {
            c.print("% Cannot start: " + errText(err));
            return;
        }
        CraftingCpuBlockEntity cpu = CraftService.running(g, key);
        c.print("Crafting " + amount + " x " + key.itemId() + (cpu != null && cpu.job() != null
                ? " as job " + cpu.job().id + " on " + cpu.hostname() : "") + " (" + plan.bytes + " bytes).");
        c.log("%ME-5-CRAFT: " + amount + " x " + key.itemId() + " ordered by " + c.origin());
    }

    /** English text of an error key (the server has no mod translations). */
    public static String errText(String key) {
        return switch (key) {
            case CraftService.ERR_STOCK -> "storage changed, try again";
            case CraftService.ERR_NO_CPU -> "no free crafting CPU in this grid";
            case CraftService.ERR_CPU_BUSY -> "that CPU is busy";
            case CraftService.ERR_BYTES -> "no free CPU has enough bytes for this job";
            case CraftService.ERR_MISSING -> "items are missing";
            case CraftPlanner.ERR_COMPLEX -> "the plan is too complex";
            case CraftPlanner.ERR_CYCLE -> "the patterns make a loop";
            case CraftPlanner.ERR_NOT_CRAFTABLE -> "no pattern makes this item";
            default -> key;
        };
    }

    private static void cancel(Call c, @Nullable MeGrid g, int id) {
        if (g == null) {
            return;
        }
        CraftingCpuBlockEntity cpu = CraftService.byJob(g, id);
        if (cpu == null) {
            c.print("% No such job: " + id);
            return;
        }
        if (c.player() != null && cpu.job() != null && !c.player().getUUID().equals(cpu.job().player)
                && !g.controller().canConfigure(c.player()) && !cpu.canConfigure(c.player())) {
            c.print("% Job " + id + " belongs to " + cpu.job().who);
            return;
        }
        cpu.cancel();
        c.print("Job " + id + " cancelled: its items go back to storage.");
    }
}
