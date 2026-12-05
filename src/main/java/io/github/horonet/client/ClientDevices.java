package io.github.horonet.client;

import io.github.horonet.client.desktop.DesktopScreens;
import io.github.horonet.client.device.DeviceScreens;
import io.github.horonet.net.Kind;
import io.github.horonet.network.CliOutputPayload;
import io.github.horonet.network.DeviceSyncPayload;

/** Routes device packets to the Desktop (PC / tablet) or to the device config screens. Client only. */
public final class ClientDevices {
    private ClientDevices() {}

    private static boolean desktop(Kind kind) {
        return kind == Kind.PC || kind == Kind.TABLET;
    }

    public static void handleSync(DeviceSyncPayload payload) {
        if (desktop(payload.kindEnum())) {
            if (payload.open()) {
                DesktopScreens.open(payload);
            } else {
                DesktopScreens.update(payload);
            }
        } else if (payload.open()) {
            DeviceScreens.open(payload);
        } else {
            DeviceScreens.update(payload);
        }
    }

    /** CLI output goes to the Desktop (Command Prompt) and to the device screens (their console tabs). */
    public static void handleOutput(CliOutputPayload payload) {
        DesktopScreens.cliOutput(payload);
        DeviceScreens.cliOutput(payload);
    }
}
