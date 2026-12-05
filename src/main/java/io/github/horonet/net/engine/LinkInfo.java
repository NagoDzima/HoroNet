package io.github.horonet.net.engine;

/** A cable link for diagnostics (map, show cdp-like views). */
public record LinkInfo(String aHost, String aPort, String bHost, String bPort, PortState aState, PortState bState,
                       int length) {
}
