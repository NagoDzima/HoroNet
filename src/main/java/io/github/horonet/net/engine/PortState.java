package io.github.horonet.net.engine;

/** State of one port after a rebuild. Only UP forwards traffic. {@link #id()} is what clients get. */
public enum PortState {
    UP,
    /** Cable fine, but the other end is shut down / disabled. */
    DOWN,
    /** shutdown on this port. */
    ADMIN_DOWN,
    /** No cable, or a cable with no device at the other end. */
    UNPLUGGED,
    /** Cable segment with three or more ends. */
    INVALID,
    TOO_LONG,
    /** The cable runs into an unloaded chunk. */
    UNLOADED,
    /** Switch loop: put in err-disable. */
    ERR_DISABLED,
    /** Extra cabled face of a single-NIC device (only the first cabled face is used). */
    IN_USE,
    /** Wired NIC of a device that is configured as wireless. */
    NOT_USED;

    public String id() {
        return name().toLowerCase(java.util.Locale.ROOT);
    }

    /** Lang key for the GUIs: horonet.port.&lt;id&gt;. */
    public String key() {
        return "horonet.port." + id();
    }
}
