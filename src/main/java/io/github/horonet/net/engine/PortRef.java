package io.github.horonet.net.engine;

/** One port of one device (dev = NetHost.netKey(); port 0..5 for routers / switches, 0 otherwise). */
public record PortRef(String dev, int port) {
}
