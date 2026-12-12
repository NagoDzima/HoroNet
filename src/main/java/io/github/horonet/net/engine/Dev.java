package io.github.horonet.net.engine;

import io.github.horonet.net.Kind;
import io.github.horonet.net.NetDeviceBlockEntity;
import io.github.horonet.net.NetHost;
import io.github.horonet.net.config.HostConfig;
import io.github.horonet.net.config.RouterConfig;
import io.github.horonet.net.config.SwitchConfig;
import io.github.horonet.net.config.WifiConfig;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/** A device as the engine sees it during one rebuild. Config objects are the live ones of the device. */
final class Dev {
    final String key;
    final Kind kind;
    final long mac;
    final NetHost host;
    final Vec3 pos;
    /** Position of a device block in the world; null for tablets and cabinet shelves (see {@link #slot}). */
    @Nullable final BlockPos blockPos;
    /** Position of the cabinet holding this device, or null. */
    @Nullable final BlockPos cabinetPos;
    final int slot;
    @Nullable final NetDeviceBlockEntity be;
    @Nullable final HostConfig hc;
    @Nullable final RouterConfig rc;
    @Nullable final SwitchConfig sc;
    @Nullable final WifiConfig wc;

    Dev(NetHost host) {
        this.host = host;
        this.key = host.netKey();
        this.kind = host.kind();
        this.mac = host.mac();
        this.pos = host.netPosition();
        this.be = host.device();
        this.slot = be != null ? be.slot() : -1;
        this.blockPos = be != null && slot < 0 ? be.getBlockPos() : null;
        this.cabinetPos = slot >= 0 ? be.getBlockPos() : null;
        this.hc = host.hostConfig();
        this.rc = be != null ? be.router : null;
        this.sc = be != null ? be.sw : null;
        this.wc = be != null ? be.wifi : null;
    }

    boolean wireless() {
        return hc != null && (hc.wireless || kind == Kind.TABLET);
    }

    String name() {
        return host.hostname();
    }

    String portName(int port) {
        return kind.portName(port, wireless());
    }
}
