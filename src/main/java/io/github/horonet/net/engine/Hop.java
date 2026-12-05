package io.github.horonet.net.engine;

import io.github.horonet.net.Kind;

/** One step of a trace: device, interface and its address. */
public record Hop(String hostname, Kind kind, String iface, int ip) {
}
