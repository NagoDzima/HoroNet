package io.github.horonet.client.me;

import io.github.horonet.me.MePayloads;
import io.github.horonet.me.MeRegistry;
import io.github.horonet.me.MeTerminalMenu;
import java.util.function.Consumer;
import javax.annotation.Nullable;
import net.minecraft.client.Minecraft;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;

/** Client side of ME storage: screens, the drive LED renderer, list packets and the JEI / EMI search bridge. */
public final class MeClient {
    /** Set by the JEI / EMI plugins: pushes the terminal search text into their search field. */
    @Nullable public static Consumer<String> jeiSearch;
    @Nullable public static Consumer<String> emiSearch;

    private MeClient() {}

    public static void register(IEventBus modBus) {
        modBus.addListener((RegisterMenuScreensEvent event) -> {
            event.register(MeRegistry.TERMINAL_MENU.get(), MeTerminalScreen::new);
            event.register(MeRegistry.DRIVE_MENU.get(), MeDriveScreen::new);
            event.register(MeRegistry.BUS_MENU.get(), MeBusScreen::new);
            event.register(io.github.horonet.me.craft.CraftRegistry.PROVIDER_MENU.get(),
                    io.github.horonet.client.me.craft.PatternProviderScreen::new);
        });
        modBus.addListener((EntityRenderersEvent.RegisterRenderers event) -> {
            event.registerBlockEntityRenderer(MeRegistry.DRIVE_BE.get(), MeDriveRenderer::new);
            event.registerBlockEntityRenderer(io.github.horonet.terminal.HoroRegistry.CABINET_BE.get(),
                    io.github.horonet.client.CabinetRenderer::new);
            // lid blocks: servers share DEVICE_BE with other devices, DoorRenderer returns at once for blocks without OPEN
            event.registerBlockEntityRenderer(io.github.horonet.terminal.HoroRegistry.DEVICE_BE.get(),
                    io.github.horonet.client.DoorRenderer::new);
            event.registerBlockEntityRenderer(MeRegistry.CONTROLLER_BE.get(), io.github.horonet.client.DoorRenderer::new);
            event.registerBlockEntityRenderer(io.github.horonet.me.craft.CraftRegistry.CPU_BE.get(),
                    io.github.horonet.client.DoorRenderer::new);
            event.registerBlockEntityRenderer(io.github.horonet.me.craft.CraftRegistry.ASSEMBLER_BE.get(),
                    AssemblerRenderer::new);
        });
        modBus.addListener((net.neoforged.neoforge.client.event.ModelEvent.RegisterAdditional event) ->
                io.github.horonet.client.DoorRenderer.registerModels(event));
        modBus.addListener((net.neoforged.neoforge.client.event.ModelEvent.RegisterAdditional event) ->
                io.github.horonet.client.CabinetRenderer.registerModels(event));
        io.github.horonet.client.CabinetRenderer.registerHighlight();
    }

    public static void handleList(MePayloads.ListSync p) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null && mc.player.containerMenu instanceof MeTerminalMenu m && m.containerId == p.containerId()) {
            m.list.apply(p);
            m.info = p.info();
        }
    }

    /** Pushes the search text to JEI / EMI (sync toggle on). */
    static void pushSearch(String text) {
        try {
            if (jeiSearch != null) {
                jeiSearch.accept(text);
            }
            if (emiSearch != null) {
                emiSearch.accept(text);
            }
        } catch (RuntimeException ignored) {
            // a viewer API change must never break the terminal
        }
    }

    /** "1234" -> "1.2K"; at most 4 characters. */
    public static String shortCount(long n) {
        if (n < 1000) {
            return Long.toString(n);
        }
        String[] units = {"K", "M", "G", "T", "P"};
        double v = n;
        int u = -1;
        while (v >= 1000 && u < units.length - 1) {
            v /= 1000;
            u++;
        }
        if (v < 10) {
            String s = String.format(java.util.Locale.ROOT, "%.1f", Math.floor(v * 10) / 10);
            return (s.endsWith(".0") ? s.substring(0, s.length() - 2) : s) + units[u];
        }
        return (long) Math.floor(v) + units[u];
    }
}
