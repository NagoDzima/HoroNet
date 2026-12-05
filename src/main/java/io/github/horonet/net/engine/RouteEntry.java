package io.github.horonet.net.engine;

/** A routing-table line. code: "C" connected, "S" static, "S*" static default. via 0 for connected routes. */
public record RouteEntry(String code, int net, int prefix, int via, String iface) {
}
