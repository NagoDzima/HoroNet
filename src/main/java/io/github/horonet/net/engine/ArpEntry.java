package io.github.horonet.net.engine;

/** An ARP cache line: ip -> mac learned on iface at game time. */
public record ArpEntry(int ip, long mac, String iface, long time) {
}
