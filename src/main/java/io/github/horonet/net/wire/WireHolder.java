package io.github.horonet.net.wire;

import io.github.horonet.net.NetDeviceBlockEntity;
import javax.annotation.Nullable;
import net.minecraft.world.level.block.entity.BlockEntity;

/** A block entity that stores wires: a standalone network device or a server cabinet. */
public interface WireHolder {
    WireStore wireStore();

    BlockEntity wireEntity();

    /** Is this end a port of this entity? */
    boolean ownsEnd(WireEnd end);

    /** The device whose port the end is (rights, kind), or null when there is none. */
    @Nullable
    NetDeviceBlockEntity deviceAt(WireEnd end);

    /** Does the port still exist (device present, port number valid)? Checked by the periodic validation. */
    boolean portExists(WireEnd end);

    /** Saves, syncs to clients and tells the engine; also keeps {@link WireIndex} current. */
    void wiresChanged();

    /** The wire that ends on this port number of this entity. */
    @Nullable
    default Wire wireOn(int port) {
        for (Wire w : wireStore().all()) {
            if (ownsEnd(w.a) && w.a.port() == port || ownsEnd(w.b) && w.b.port() == port) {
                return w;
            }
        }
        return null;
    }
}
