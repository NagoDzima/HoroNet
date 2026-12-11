package io.github.horonet.client.me.craft;

import io.github.horonet.client.ScreenKeys;
import io.github.horonet.client.me.MeTerminalScreen;
import io.github.horonet.me.MeTerminalMenu;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * Base of the crafting screens shown over an ME terminal (the terminal's menu stays open on the server). Closing
 * (Esc, the inventory key when nobody types, "Back") returns to the terminal.
 */
abstract class CraftScreen extends Screen {
    static final int TEXT = 0xFF404040;
    static final int GREY = 0xFF707070;
    static final int OK = 0xFF2E7D32;
    static final int BAD = 0xFFC62828;
    static final int BLUE = 0xFF1565C0;

    final Screen parent;
    final MeTerminalMenu menu;
    final int w;
    final int h;
    int left;
    int top;

    CraftScreen(Screen parent, MeTerminalMenu menu, Component title, int w, int h) {
        super(title);
        this.parent = parent;
        this.menu = menu;
        this.w = w;
        this.h = h;
    }

    @Override
    protected void init() {
        left = (width - w) / 2;
        top = (height - h) / 2;
    }

    @Override
    public void onClose() {
        if (minecraft != null) {
            minecraft.setScreen(parent);
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void tick() {
        super.tick();
        if (minecraft != null && minecraft.player != null && minecraft.player.containerMenu != menu) {
            minecraft.setScreen(null); // the terminal was closed by the server
        }
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if (ScreenKeys.closeOnInventoryKey(this, key, scan, ScreenKeys.typing(this))) {
            return true;
        }
        return super.keyPressed(key, scan, mods);
    }

    @Override
    public void renderBackground(GuiGraphics g, int mx, int my, float partial) {
        super.renderBackground(g, mx, my, partial);
        MeTerminalScreen.panel(g, left, top, w, h);
    }
}
