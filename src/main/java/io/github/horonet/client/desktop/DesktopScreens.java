package io.github.horonet.client.desktop;

import io.github.horonet.network.CliOutputPayload;
import io.github.horonet.network.DeviceSyncPayload;

/**
 * Client entry points for the PC / tablet Desktop. STUB of package F: package C implements the Desktop
 * (Command Prompt, IP Configuration, Wi-Fi, Event log, Network map). Called on the client thread.
 */
public final class DesktopScreens {
    private DesktopScreens() {}

    /** Right-click on a PC or use of the tablet: open the Desktop. */
    public static void open(DeviceSyncPayload payload) {
    }

    /** Fresh data after a command: refresh the open Desktop of this device, otherwise ignore. */
    public static void update(DeviceSyncPayload payload) {
    }

    /** Output of a command line (Command Prompt). */
    public static void cliOutput(CliOutputPayload payload) {
    }
}
