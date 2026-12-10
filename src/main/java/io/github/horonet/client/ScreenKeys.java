package io.github.horonet.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;

/**
 * Shared key handling of the HoroNet screens: the inventory key (E by default) closes them like a vanilla container
 * screen, except while the player is typing into a text field or a console (then E is just a letter).
 * Escape is handled by {@link Screen#keyPressed} ({@code shouldCloseOnEsc}).
 */
public final class ScreenKeys {
    private ScreenKeys() {}

    public static boolean isInventoryKey(int key, int scan) {
        Minecraft mc = Minecraft.getInstance();
        return mc.options != null && mc.options.keyInventory.matches(key, scan);
    }

    /** True when a vanilla text field of the screen has keyboard focus. */
    public static boolean typing(Screen s) {
        return s.getFocused() instanceof EditBox box && box.isFocused();
    }

    /**
     * Closes the screen when the inventory key was pressed and nobody is typing; returns true when it did (the key
     * is then consumed).
     */
    public static boolean closeOnInventoryKey(Screen s, int key, int scan, boolean typing) {
        if (typing || !isInventoryKey(key, scan)) {
            return false;
        }
        s.onClose();
        return true;
    }
}
