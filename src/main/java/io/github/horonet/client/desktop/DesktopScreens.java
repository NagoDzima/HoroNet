package io.github.horonet.client.desktop;

import io.github.horonet.network.CliOutputPayload;
import io.github.horonet.network.DeviceSyncPayload;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;

/**
 * Client entry points for the PC / tablet Desktop (Command Prompt, IP Configuration, Wi-Fi, Event log, Network
 * map). Called on the client thread.
 */
public final class DesktopScreens {
    /** Console buffers per device, so closing and reopening keeps the scroll-back. */
    private static final Map<String, Console> CONSOLES = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Console> e) {
            return size() > 16;
        }
    };

    private DesktopScreens() {}

    static String key(BlockPos pos, boolean tablet) {
        return tablet ? "tablet" : String.valueOf(pos.asLong());
    }

    static Console console(String key) {
        return CONSOLES.computeIfAbsent(key, k -> new Console());
    }

    private static boolean tablet(DeviceSyncPayload p) {
        return p.kindEnum() == io.github.horonet.net.Kind.TABLET;
    }

    /** Right-click on a PC or use of the tablet: open the Desktop. */
    public static void open(DeviceSyncPayload payload) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen instanceof DesktopScreen d && d.matches(payload.pos(), tablet(payload))) {
            d.setData(payload.data());
            return;
        }
        mc.setScreen(new DesktopScreen(payload.pos(), tablet(payload), payload.data()));
    }

    /** Fresh data after a command: refresh the open Desktop of this device, otherwise ignore. */
    public static void update(DeviceSyncPayload payload) {
        if (Minecraft.getInstance().screen instanceof DesktopScreen d && d.matches(payload.pos(), tablet(payload))) {
            d.setData(payload.data());
        }
    }

    /** Output of a command line (Command Prompt or an app that sent it). */
    public static void cliOutput(CliOutputPayload payload) {
        if (Minecraft.getInstance().screen instanceof DesktopScreen d && d.matches(payload.pos(), payload.tablet())) {
            d.output(payload);
        }
    }
}
