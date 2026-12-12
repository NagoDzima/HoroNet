package io.github.horonet.client.device;

import io.github.horonet.network.CliOutputPayload;
import io.github.horonet.network.DeviceSyncPayload;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;

/**
 * Client entry points for the device config screens (everything but PC / tablet).
 * Called on the client thread.
 */
public final class DeviceScreens {
    private DeviceScreens() {}

    /** One console line with its colour. */
    record ConsoleLine(String text, int color) {
    }

    /** Console output and command history of one device, kept for the session (survives closing the screen). */
    static final class ConsoleState {
        static final int MAX_LINES = 600;
        static final int MAX_HISTORY = 50;
        final List<ConsoleLine> lines = new ArrayList<>();
        final List<String> history = new ArrayList<>();
        int historyIndex = -1;
        int scroll;
        int version;

        void add(String text, int color) {
            for (String part : text.split("\n", -1)) {
                lines.add(new ConsoleLine(part.replace("\t", "    "), color));
            }
            while (lines.size() > MAX_LINES) {
                lines.remove(0);
            }
            scroll = 0;
            version++;
        }

        void remember(String line) {
            if (!line.isBlank() && (history.isEmpty() || !history.get(history.size() - 1).equals(line))) {
                history.add(line);
                if (history.size() > MAX_HISTORY) {
                    history.remove(0);
                }
            }
            historyIndex = -1;
        }
    }

    private record Target(BlockPos pos, int slot) {
    }

    private static final Map<Target, ConsoleState> CONSOLES = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Target, ConsoleState> eldest) {
            return size() > 32;
        }
    };

    static ConsoleState console(BlockPos pos, int slot) {
        return CONSOLES.computeIfAbsent(new Target(pos.immutable(), slot), p -> new ConsoleState());
    }

    private static DeviceScreen current(BlockPos pos, int slot) {
        return Minecraft.getInstance().screen instanceof DeviceScreen s && s.pos().equals(pos) && s.slot() == slot
                ? s : null;
    }

    /** Right-click: open the screen for this device (replace any open one). */
    public static void open(DeviceSyncPayload payload) {
        DeviceScreen open = current(payload.pos(), payload.slot());
        if (open != null && open.kind() == payload.kindEnum()) {
            open.update(payload);
            return;
        }
        Minecraft.getInstance().setScreen(new DeviceScreen(payload));
    }

    /** Fresh data after a command: refresh the screen if it shows this device, otherwise ignore. */
    public static void update(DeviceSyncPayload payload) {
        DeviceScreen open = current(payload.pos(), payload.slot());
        if (open != null) {
            open.update(payload);
        }
    }

    /** Command output for a device (also forwarded here when the desktop handled it). */
    public static void cliOutput(CliOutputPayload payload) {
        if (payload.tablet()) {
            return;
        }
        DeviceScreen open = current(payload.pos(), payload.slot());
        if (open != null) {
            open.onOutput(payload);
        }
    }

    /**
     * HOOK for package S: open the rules editor of a scenario controller from its device window. There is no
     * command line for this in docs/commands-0.14.md; package S should send its own "open rules" request here
     * (e.g. a ScenarioPayloads request answered with the rules sync). Until then the button only closes the
     * device window and asks the player to use the controller directly.
     */
    public static void openScenarioRules(BlockPos pos) {
        net.neoforged.neoforge.network.PacketDistributor.sendToServer(
                new io.github.horonet.network.DeviceCommandPayload(pos, -1, false, io.github.horonet.net.DeviceUi.OPEN_RULES));
    }
}
