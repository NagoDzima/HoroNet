package io.github.horonet.terminal;

/**
 * A slot of a network device inside the terminal menu, whatever backs it (a real vanilla container or an item
 * handler). The screen places these and hides the ones that are not visible (other tabs, scrolled-out rows).
 */
public interface TerminalSlot {
    /** Index of the device (link) this slot belongs to. */
    int link();

    /** Client only: drawn and clickable right now. */
    boolean shown();

    void setShown(boolean shown);
}
