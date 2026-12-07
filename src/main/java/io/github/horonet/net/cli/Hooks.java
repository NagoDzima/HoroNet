package io.github.horonet.net.cli;

import io.github.horonet.net.NetDeviceBlockEntity;
import io.github.horonet.net.NetHost;
import java.util.List;
import net.minecraft.server.level.ServerLevel;

/**
 * The CLI's only links to package S (sensors / actuators / storage / terminal / scenario). Placeholders until the
 * coordinator wires them: {@link #control} -> {@code net.device.Control.send}, {@link #apply} ->
 * {@code net.device.Control.apply}, the show methods -> the block entities' {@code show...Lines()}.
 */
final class Hooks {
    private static final List<String> NA = List.of("% not available");

    private Hooks() {}

    /** {@code control TARGET CMD} from a PC / tablet: resolve, check CONTROL reach, apply. Lines; "%" = failed. */
    static List<String> control(ServerLevel level, NetHost from, String target, String cmd) {
        var r = io.github.horonet.net.device.Control.send(level, from, target, cmd);
        return List.of(r.text());
    }

    /** A CONTROL-type line typed on the device's own console (relay / activator commands). */
    static List<String> apply(ServerLevel level, NetHost target, String cmd) {
        return List.of(io.github.horonet.net.device.Control.apply(level, target, cmd));
    }

    /** {@code service scenario on|off} on a scenario controller. */
    static List<String> scenarioService(NetDeviceBlockEntity be, boolean on) {
        if (!(be instanceof io.github.horonet.scenario.ScenarioBlockEntity sc)) {
            return NA;
        }
        sc.setService(on);
        return List.of("Scenario service " + (on ? "enabled" : "disabled"));
    }

    /** {@code show scenario}. */
    static List<String> showScenario(NetDeviceBlockEntity be) {
        return be instanceof io.github.horonet.scenario.ScenarioBlockEntity sc ? sc.showLines() : NA;
    }

    /** {@code show storage} of a storage interface. */
    static List<String> showStorage(NetDeviceBlockEntity be) {
        return be instanceof io.github.horonet.net.device.StorageInterfaceBlockEntity si ? si.showLines() : NA;
    }

    /** {@code show storage} of a network terminal (local + mapped, reachable or reason). */
    static List<String> showTerminal(NetDeviceBlockEntity be) {
        return be instanceof io.github.horonet.terminal.TerminalBlockEntity t ? t.showStorageLines() : NA;
    }
}
