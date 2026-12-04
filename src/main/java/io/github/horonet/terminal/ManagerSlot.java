package io.github.horonet.terminal;

import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.SlotItemHandler;

/**
 * A slot of a device that is not a plain vanilla container (modded machines etc.) inside the terminal menu,
 * backed by its item handler. Every click on it is handled by ManagerMenu.clicked() through insert / extract.
 * Plain containers use {@link DeviceSlot} instead.
 */
public class ManagerSlot extends SlotItemHandler implements TerminalSlot {
    /** Index of the link this slot belongs to. */
    public final int link;
    /** Can items be placed directly (the storage supports setting a slot)? Otherwise only taking works. */
    private final boolean placeable;
    /** Client only: drawn and clickable right now. */
    public boolean shown = true;

    public ManagerSlot(IItemHandler handler, int index, int link, boolean placeable) {
        super(handler, index, 0, 0);
        this.link = link;
        this.placeable = placeable;
    }

    /**
     * Truthful (the storage's own rule), so other mods see which items fit. Vanilla never writes here anyway:
     * ManagerMenu.clicked() handles every click type on these slots itself, drag-splitting and pick-all included
     * (ignored), and canDragTo() refuses them.
     */
    @Override
    public boolean mayPlace(ItemStack stack) {
        return !stack.isEmpty() && getItemHandler().isItemValid(getSlotIndex(), stack);
    }

    /** Whether this storage takes items through clicks at all (only a hint for the screen). */
    public boolean placeable() {
        return placeable;
    }

    @Override
    public int link() {
        return link;
    }

    @Override
    public boolean shown() {
        return shown;
    }

    @Override
    public void setShown(boolean shown) {
        this.shown = shown;
    }

    @Override
    public boolean isActive() {
        return shown;
    }
}
