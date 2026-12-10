package io.github.horonet.net.device;

import io.github.horonet.net.NetHost;
import io.github.horonet.net.Proto;
import io.github.horonet.net.engine.TraceResult;
import javax.annotation.Nullable;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;

/**
 * TELEMETRY reads over the network: a sensor's value / raw / active, or a storage interface's fill level and item
 * counts. Every read resolves the target from the reader and checks reach both ways (ACLs apply).
 */
public final class Telemetry {
    private Telemetry() {}

    /**
     * One reading. ok = reached and the target publishes telemetry; otherwise reason / detail say why.
     * Storage interfaces: value = fill level 0..15, raw = items (or of the asked item), active = inventory present.
     */
    public record Reading(boolean ok, int value, long raw, boolean active, @Nullable NetHost host, String reason,
                          String detail) {
        static Reading fail(String reason, String detail) {
            return new Reading(false, 0, 0, false, null, reason, detail);
        }
    }

    public static final String NOT_A_SENSOR = "horonet.telemetry.not_sensor";

    /** Reads a sensor or a storage interface; item (storage only) narrows raw to that item. */
    public static Reading read(ServerLevel level, NetHost from, String target, @Nullable Item item) {
        Remote.Found f = Remote.find(level, from, target, Proto.TELEMETRY);
        if (!f.ok()) {
            return Reading.fail(f.reason(), f.detail());
        }
        if (f.host().device() instanceof SensorBlockEntity s) {
            return new Reading(true, s.value(), s.raw(), s.active(), s, "", "");
        }
        if (f.host().device() instanceof StorageInterfaceBlockEntity si) {
            long n = si.count(item);
            if (n < 0) {
                return Reading.fail(TraceResult.SERVICE_OFF, si.hostname());
            }
            return new Reading(true, si.comparator(), n, true, si, "", "");
        }
        if (f.host().device() instanceof io.github.horonet.me.MeControllerBlockEntity me) {
            // ME stock: value = how full the cells are (0..15), raw = stock of the item (or all items)
            return new Reading(true, me.fillLevel(), me.stock(item), true, me, "", "");
        }
        return Reading.fail(NOT_A_SENSOR, f.host().hostname());
    }
}
