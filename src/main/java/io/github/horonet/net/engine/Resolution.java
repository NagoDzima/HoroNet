package io.github.horonet.net.engine;

/** Result of {@link NetEngine#resolve}: the address, or 0 and a reason lang key. viaDns = answered by a DNS server. */
public record Resolution(int ip, String reason, boolean viaDns) {
    public boolean ok() {
        return ip != 0;
    }
}
