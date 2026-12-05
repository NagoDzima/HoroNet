package io.github.horonet.client.device;

import io.github.horonet.network.CliOutputPayload;
import io.github.horonet.network.DeviceSyncPayload;

/**
 * Client entry points for device config screens (everything but PC / tablet). STUB of package F: package G
 * implements the Packet-Tracer-style screens. Called on the client thread.
 */
public final class DeviceScreens {
    private DeviceScreens() {}

    /** Right-click: open the screen for this device (replace any open one). */
    public static void open(DeviceSyncPayload payload) {
    }

    /** Fresh data after a command: refresh the screen if it shows this device, otherwise ignore. */
    public static void update(DeviceSyncPayload payload) {
    }

    /** Command output for a device (also forwarded here when the desktop handled it). */
    public static void cliOutput(CliOutputPayload payload) {
    }
}
