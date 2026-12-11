package io.github.horonet.client.me.craft;

import io.github.horonet.me.MeTerminalMenu;
import io.github.horonet.me.craft.CraftPayloads;
import javax.annotation.Nullable;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;

/** Client side of autocrafting: opens the amount / preview / jobs screens over the terminal and sends requests. */
public final class CraftClient {
    private CraftClient() {}

    @Nullable
    private static MeTerminalMenu menu(int containerId) {
        Minecraft mc = Minecraft.getInstance();
        return mc.player != null && mc.player.containerMenu instanceof MeTerminalMenu m && m.containerId == containerId ? m : null;
    }

    /** The terminal screen under our screens (or the current screen when it is the terminal). */
    @Nullable
    static Screen terminal() {
        Screen s = Minecraft.getInstance().screen;
        while (s instanceof CraftScreen c) {
            s = c.parent;
        }
        return s instanceof AbstractContainerScreen<?> ? s : null;
    }

    public static void openAmount(CraftPayloads.OpenAmount p) {
        MeTerminalMenu m = menu(p.containerId());
        Screen parent = terminal();
        if (m != null && parent != null && !p.key().isEmpty()) {
            Minecraft.getInstance().setScreen(new CraftAmountScreen(parent, m, p.key(), 1));
        }
    }

    public static void plan(CraftPayloads.PlanResult p) {
        MeTerminalMenu m = menu(p.containerId());
        Screen parent = terminal();
        if (m != null && parent != null) {
            Minecraft.getInstance().setScreen(new CraftPreviewScreen(parent, m, p));
        }
    }

    public static void jobs(CraftPayloads.Jobs p) {
        if (Minecraft.getInstance().screen instanceof CraftJobsScreen s && s.menu.containerId == p.containerId()) {
            s.update(p);
        }
    }

    /** Opens the job list over the terminal (it asks the server for the jobs). */
    public static void openJobs(Screen terminal, MeTerminalMenu m) {
        Minecraft.getInstance().setScreen(new CraftJobsScreen(terminal, m));
    }

    static void request(MeTerminalMenu m, int op, ItemStack key, long amount, String cpu, int job) {
        PacketDistributor.sendToServer(new CraftPayloads.Request(m.containerId, op, key.isEmpty() ? ItemStack.EMPTY
                : key.copyWithCount(1), amount, cpu.length() > 64 ? cpu.substring(0, 64) : cpu, job));
    }

    /** "1234" -> "1,234" */
    static String num(long n) {
        return String.format(java.util.Locale.ROOT, "%,d", n);
    }

    /** A job state: "running" or the reason with its detail. */
    static Component state(String reason, String detail) {
        if (reason == null || reason.isEmpty()) {
            return Component.translatable("horonet.me.craft.why.running");
        }
        Component c = Component.translatable(reason);
        return detail == null || detail.isEmpty() ? c : c.copy().append(" (" + detail + ")");
    }
}
