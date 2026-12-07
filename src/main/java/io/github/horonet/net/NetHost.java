package io.github.horonet.net;

import io.github.horonet.net.config.HostConfig;
import javax.annotation.Nullable;
import net.minecraft.world.phys.Vec3;

/**
 * Anything the network engine knows as a device: every {@link NetDeviceBlockEntity} and the players' tablets
 * ({@link TabletHost}). The engine identifies devices by {@link #netKey()}.
 */
public interface NetHost {
    /** Unique and stable within a level: "b&lt;pos.asLong&gt;" for blocks, "t&lt;uuid&gt;" for tablets. */
    String netKey();

    Kind kind();

    long mac();

    /** Effective hostname (configured or the default "Kind-abcd"). */
    String hostname();

    /** Where the device is (block centre or the player's eye), for Wi-Fi distances. */
    Vec3 netPosition();

    /** NIC configuration of hosts; null for routers, switches, access points and repeaters. */
    @Nullable
    HostConfig hostConfig();

    EventLog log();

    /** The block entity behind it, or null for a tablet. */
    @Nullable
    default NetDeviceBlockEntity device() {
        return null;
    }

    /** The player who owns the device (a tablet: its player), or null for an ownerless (pre-0.14) block. */
    @Nullable
    default java.util.UUID ownerId() {
        NetDeviceBlockEntity be = device();
        return be == null ? null : be.owner();
    }

    /** Does the device answer this protocol right now (kind + service switches)? */
    default boolean serviceUp(Proto proto) {
        return kind().accepts(proto);
    }

    /** Config or log changed: persist it. Config changes also mark the engine dirty. */
    void configChanged();

    /** Only the log (or engine-owned data like leases / counters) changed: persist without a topology rebuild. */
    void dataChanged();
}
