package io.github.horonet.net.cli;

import io.github.horonet.net.NetHost;
import net.minecraft.server.level.ServerPlayer;

/**
 * Entry point of the device command line (server side). STUB of package F: package C replaces the body with the
 * real interpreters (IOS-like for routers / switches, Windows-like for PCs / tablets, small sets for the rest).
 *
 * <p>Contract: called on the server thread after the permission check, once per received line. An empty line
 * returns just the current prompt. The device is a {@code NetDeviceBlockEntity} or a {@code TabletHost}.
 * After this returns, the caller sends the output and a fresh device sync to the player.
 */
public final class Cli {
    private Cli() {}

    public static CliResult exec(ServerPlayer player, NetHost device, String line) {
        String prompt = device.hostname() + ">";
        if (line.isBlank()) {
            return CliResult.of(prompt);
        }
        return CliResult.of(prompt, "% Unknown command");
    }

    /** The player left / closed the console: drop their session for this device (no-op in the stub). */
    public static void close(ServerPlayer player, NetHost device) {
    }
}
