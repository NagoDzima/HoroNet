package io.github.horonet.net.engine;

import io.github.horonet.net.config.Iface;
import javax.annotation.Nullable;

/**
 * An L3 endpoint: an address on an interface, attached to an L2 node. router = forwards packets (router
 * interfaces); hosts and switch SVIs do not.
 */
final class Ep {
    final Dev dev;
    final String ifaceName;
    final int port;
    final int ip;
    final int prefix;
    final int gateway;
    final String node;
    final boolean router;
    @Nullable final Iface iface;
    int domain;
    boolean disabled;

    Ep(Dev dev, String ifaceName, int port, int ip, int prefix, int gateway, String node, boolean router,
       @Nullable Iface iface) {
        this.dev = dev;
        this.ifaceName = ifaceName;
        this.port = port;
        this.ip = ip;
        this.prefix = prefix;
        this.gateway = gateway;
        this.node = node;
        this.router = router;
        this.iface = iface;
    }
}
