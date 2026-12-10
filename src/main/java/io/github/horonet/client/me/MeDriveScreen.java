package io.github.horonet.client.me;

import io.github.horonet.me.MeCellItem;
import io.github.horonet.me.MeDriveMenu;
import io.github.horonet.me.MeRegistry;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

/** The drive's cell bays: 10 slots with a fill bar under each cell. */
public class MeDriveScreen extends AbstractContainerScreen<MeDriveMenu> {
    public MeDriveScreen(MeDriveMenu menu, Inventory inv, Component title) {
        super(menu, inv, title);
        imageWidth = 176;
        imageHeight = 152;
        inventoryLabelY = 59;
    }

    @Override
    protected void init() {
        super.init();
        addRenderableWidget(Button.builder(Component.literal("≡"), b -> {
            if (minecraft != null && minecraft.gameMode != null) {
                minecraft.gameMode.handleInventoryButtonClick(menu.containerId, MeDriveMenu.BUTTON_SETTINGS);
            }
        }).bounds(leftPos + imageWidth - 24, topPos + 4, 16, 14)
                .tooltip(Tooltip.create(Component.translatable("horonet.me.term.settings"))).build());
    }

    @Override
    protected void renderBg(GuiGraphics g, float partial, int mx, int my) {
        MeTerminalScreen.panel(g, leftPos, topPos, imageWidth, imageHeight);
        for (Slot s : menu.slots) {
            MeTerminalScreen.slotBg(g, leftPos + s.x - 1, topPos + s.y - 1);
        }
        for (int i = 0; i < 10; i++) {
            Slot s = menu.slots.get(i);
            ItemStack st = s.getItem();
            int x = leftPos + s.x - 1;
            int y = topPos + s.y + 17;
            if (st.getItem() instanceof MeCellItem c) {
                MeCellItem.Summary sum = st.get(MeRegistry.CELL_SUMMARY.get());
                long used = sum == null ? 0 : sum.bytes();
                int w = (int) Math.min(18, used * 18 / Math.max(1, c.bytes()));
                int col = used * 4 >= c.bytes() * 3 ? 0xFFE0A030 : 0xFF40C040;
                g.fill(x, y - 1, x + 18, y, 0xFF373737);
                g.fill(x, y - 1, x + w, y, col);
            }
        }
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
    }
}
