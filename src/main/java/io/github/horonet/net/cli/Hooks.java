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
        return NA;
    }

    /** A CONTROL-type line typed on the device's own console (relay / activator commands). */
    static List<String> apply(ServerLevel level, NetHost target, String cmd) {
        return NA;
    }

    /** {@code service scenario on|off} on a scenario controller. */
    static List<String> scenarioService(NetDeviceBlockEntity be, boolean on) {
        return NA;
    }

    /** {@code show scenario}. */
    static List<String> showScenario(NetDeviceBlockEntity be) {
        return NA;
    }

    /** {@code show storage} of a storage interface. */
    static List<String> showStorage(NetDeviceBlockEntity be) {
        return NA;
    }

    /** {@code show storage} of a network terminal (local + mapped, reachable or reason). */
    static List<String> showTerminal(NetDeviceBlockEntity be) {
        return NA;
    }
}
