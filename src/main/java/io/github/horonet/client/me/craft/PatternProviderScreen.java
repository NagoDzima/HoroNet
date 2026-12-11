package io.github.horonet.client.me.craft;

import io.github.horonet.client.TextFit;
import io.github.horonet.client.me.MeTerminalScreen;
import io.github.horonet.me.craft.PatternProviderMenu;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;

/** Pattern provider: 9 pattern slots, blocking mode, settings. */
public class PatternProviderScreen extends AbstractContainerScreen<PatternProviderMenu> {
    private Button blocking;
    private int mx = Integer.MIN_VALUE;
    private int my = Integer.MIN_VALUE;

    public PatternProviderScreen(PatternProviderMenu menu, Inventory inv, Component title) {
        super(menu, inv, title);
        imageWidth = 176;
        imageHeight = 152;
        inventoryLabelY = 59;
    }

    @Override
    protected void init() {
        super.init();
        blocking = addRenderableWidget(Button.builder(Component.empty(), b -> click(PatternProviderMenu.BUTTON_BLOCKING))
                .bounds(leftPos + 8, topPos + 40, 100, 14).build());
        addRenderableWidget(Button.builder(Component.literal("≡"), b -> click(PatternProviderMenu.BUTTON_SETTINGS))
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
        boolean on = menu.data.get(0) == 1;
        blocking.setMessage(TextFit.clip(font, Component.translatable(on ? "horonet.me.provider.blocking_on"
                : "horonet.me.provider.blocking_off"), 94));
        blocking.setTooltip(Tooltip.create(Component.translatable("horonet.me.provider.blocking.tip")));
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        refresh();
    }

    @Override
    protected void renderBg(GuiGraphics g, float partial, int x, int y) {
        MeTerminalScreen.panel(g, leftPos, topPos, imageWidth, imageHeight);
        for (Slot s : menu.slots) {
            MeTerminalScreen.slotBg(g, leftPos + s.x - 1, topPos + s.y - 1);
        }
    }

    @Override
    protected void renderLabels(GuiGraphics g, int x, int y) {
        TextFit.draw(g, font, title, 8, 6, imageWidth - 36, 0xFF404040, false, mx - leftPos, my - topPos);
        TextFit.draw(g, font, playerInventoryTitle, 8, inventoryLabelY, imageWidth - 16, 0xFF404040, false);
    }

    @Override
    public void render(GuiGraphics g, int x, int y, float partial) {
        mx = x;
        my = y;
        super.render(g, x, y, partial);
        renderTooltip(g, x, y);
    }
}
