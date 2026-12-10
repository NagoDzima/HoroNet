package io.github.horonet.client.me;

import io.github.horonet.me.MeBusMenu;
import java.util.List;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;

/** Bus filter: 9 ghost slots, whitelist / blacklist, speed, "craft if missing" (export). */
public class MeBusScreen extends AbstractContainerScreen<MeBusMenu> {
    private Button mode;
    private Button craft;

    public MeBusScreen(MeBusMenu menu, Inventory inv, Component title) {
        super(menu, inv, title);
        imageWidth = 176;
        imageHeight = 166;
        inventoryLabelY = 73;
    }

    @Override
    protected void init() {
        super.init();
        mode = addRenderableWidget(Button.builder(Component.empty(), b -> click(MeBusMenu.BUTTON_MODE))
                .bounds(leftPos + 8, topPos + 19, 50, 14).build());
        addRenderableWidget(Button.builder(Component.literal("-"), b -> click(MeBusMenu.BUTTON_SLOWER))
                .bounds(leftPos + 8, topPos + 37, 14, 14)
                .tooltip(Tooltip.create(Component.translatable("horonet.me.bus.slower"))).build());
        addRenderableWidget(Button.builder(Component.literal("+"), b -> click(MeBusMenu.BUTTON_FASTER))
                .bounds(leftPos + 44, topPos + 37, 14, 14)
                .tooltip(Tooltip.create(Component.translatable("horonet.me.bus.faster"))).build());
        craft = addRenderableWidget(Button.builder(Component.empty(), b -> click(MeBusMenu.BUTTON_CRAFT))
                .bounds(leftPos + 8, topPos + 55, 50, 14).build());
        addRenderableWidget(Button.builder(Component.literal("≡"), b -> click(MeBusMenu.BUTTON_SETTINGS))
                .bounds(leftPos + imageWidth - 24, topPos + 4, 16, 14)
                .tooltip(Tooltip.create(Component.translatable("horonet.me.term.settings"))).build());
        refresh();
    }

    private void click(int id) {
        if (minecraft != null && minecraft.gameMode != null) {
            minecraft.gameMode.handleInventoryButtonClick(menu.containerId, id);
        }
    }

    private void refresh() {
        boolean black = menu.data.get(0) == 1;
        mode.setMessage(fit(Component.translatable(black ? "horonet.me.bus.blacklist" : "horonet.me.bus.whitelist"), 46));
        mode.setTooltip(Tooltip.create(Component.translatable(black ? "horonet.me.bus.blacklist.tip"
                : menu.data.get(3) == 1 ? "horonet.me.bus.whitelist.tip_export" : "horonet.me.bus.whitelist.tip")));
        boolean export = menu.data.get(3) == 1;
        craft.visible = export;
        boolean on = menu.data.get(2) == 1;
        craft.setMessage(fit(Component.translatable(on ? "horonet.me.bus.craft_on" : "horonet.me.bus.craft_off"), 46));
        craft.setTooltip(Tooltip.create(Component.translatable("horonet.me.bus.craft.tip")));
    }

    private Component fit(Component c, int width) {
        String s = c.getString();
        if (font.width(s) <= width) {
            return c;
        }
        return Component.literal(font.plainSubstrByWidth(s, width - font.width("...")) + "...");
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        refresh();
    }

    @Override
    protected void renderBg(GuiGraphics g, float partial, int mx, int my) {
        MeTerminalScreen.panel(g, leftPos, topPos, imageWidth, imageHeight);
        for (Slot s : menu.slots) {
            MeTerminalScreen.slotBg(g, leftPos + s.x - 1, topPos + s.y - 1);
        }
        String speed = Integer.toString(menu.data.get(1));
        g.drawString(font, speed, leftPos + 33 - font.width(speed) / 2, topPos + 40, 0xFF404040, false);
    }

    @Override
    protected void renderLabels(GuiGraphics g, int mx, int my) {
        String t = title.getString();
        int max = imageWidth - 36;
        if (font.width(t) > max) {
            t = font.plainSubstrByWidth(t, max - font.width("...")) + "...";
        }
        g.drawString(font, t, 8, 6, 0xFF404040, false);
        g.drawString(font, playerInventoryTitle, 8, inventoryLabelY, 0xFF404040, false);
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float partial) {
        super.render(g, mx, my, partial);
        renderTooltip(g, mx, my);
        int sx = mx - leftPos;
        int sy = my - topPos;
        if (sx >= 22 && sx < 44 && sy >= 37 && sy < 51) {
            g.renderComponentTooltip(font, List.of(Component.translatable("horonet.me.bus.speed", menu.data.get(1))), mx, my);
        }
    }
}
