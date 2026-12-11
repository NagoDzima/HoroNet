package io.github.horonet.client.me;

import io.github.horonet.me.MeTerminalMenu;
import io.github.horonet.me.craft.CraftPayloads;
import io.github.horonet.me.craft.PatternData;
import io.github.horonet.me.craft.PatternEncoding;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import javax.annotation.Nullable;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * Pattern mode of the crafting terminal (client): the draft's ghost cells (3x3 inputs; crafting = the recipe's result
 * as a preview, processing = 3 output cells with counts). Ghost cells never hold items: a click with an item copies
 * it, an empty click clears (right click: one less), the wheel changes processing counts. Encoding happens on the
 * server.
 */
final class PatternPanel {
    /** Positions relative to the window (x) and to the top of the crafting area (y). */
    static final int IN_X = 30;
    static final int OUT_X = 124;
    private final MeTerminalMenu menu;
    private int previewHash = 1;
    private ItemStack preview = ItemStack.EMPTY;

    PatternPanel(MeTerminalMenu menu) {
        this.menu = menu;
    }

    PatternEncoding.Draft draft() {
        return menu.draft;
    }

    /** Ghost cell index under the mouse: 0..8 inputs, 9..11 outputs (processing), -1 none. */
    int cellAt(double rx, double ry) {
        for (int i = 0; i < 9; i++) {
            int x = IN_X + (i % 3) * 18;
            int y = 5 + (i / 3) * 18;
            if (rx >= x && rx < x + 18 && ry >= y && ry < y + 18) {
                return i;
            }
        }
        if (draft().processing) {
            for (int k = 0; k < 3; k++) {
                int y = 5 + k * 18;
                if (rx >= OUT_X && rx < OUT_X + 18 && ry >= y && ry < y + 18) {
                    return 9 + k;
                }
            }
        }
        return -1;
    }

    private ItemStack get(int cell) {
        return cell < 9 ? draft().inputs[cell] : draft().outputs[cell - 9];
    }

    private void set(int cell, ItemStack s) {
        if (cell < 9) {
            draft().inputs[cell] = s;
        } else {
            draft().outputs[cell - 9] = s;
        }
    }

    private int maxCount() {
        return draft().processing ? PatternData.MAX_COUNT : 1;
    }

    /** A click on a ghost cell (carried = the item on the cursor). */
    void click(int cell, int button, ItemStack carried) {
        ItemStack now = get(cell);
        if (!carried.isEmpty()) {
            boolean same = ItemStack.isSameItemSameComponents(now, carried);
            int count = button == 1 ? (same ? now.getCount() + 1 : 1) : carried.getCount();
            set(cell, carried.copyWithCount(Math.max(1, Math.min(maxCount(), count))));
        } else if (button == 1 && now.getCount() > 1) {
            set(cell, now.copyWithCount(now.getCount() - 1));
        } else {
            set(cell, ItemStack.EMPTY);
        }
    }

    void scroll(int cell, double delta) {
        ItemStack now = get(cell);
        if (!now.isEmpty() && draft().processing) {
            int n = Math.max(1, Math.min(maxCount(), now.getCount() + (delta > 0 ? 1 : -1)));
            set(cell, now.copyWithCount(n));
        }
    }

    void encode() {
        PacketDistributor.sendToServer(new CraftPayloads.Encode(menu.containerId, draft().processing, draft().substitutes,
                new ArrayList<>(Arrays.asList(draft().inputs)), new ArrayList<>(Arrays.asList(draft().outputs))));
    }

    /** The crafting result the draft would make (client recipes, preview only). */
    ItemStack preview() {
        int h = 1;
        for (ItemStack s : draft().inputs) {
            h = h * 31 + (s.isEmpty() ? 0 : ItemStack.hashItemAndComponents(s));
        }
        if (h != previewHash) {
            previewHash = h;
            preview = ItemStack.EMPTY;
            Minecraft mc = Minecraft.getInstance();
            if (mc.level != null) {
                CraftingInput in = CraftingInput.of(3, 3, Arrays.asList(draft().inputs));
                preview = mc.level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, in, mc.level)
                        .map(r -> r.value().assemble(in, mc.level.registryAccess())).orElse(ItemStack.EMPTY);
            }
        }
        return preview;
    }

    /** Draws the ghost cells; x0 / y0 = window left and crafting area top (screen coordinates). */
    void render(GuiGraphics g, Font font, int x0, int y0) {
        for (int i = 0; i < 9; i++) {
            int x = x0 + IN_X + (i % 3) * 18;
            int y = y0 + 5 + (i / 3) * 18;
            MeTerminalScreen.slotBg(g, x, y);
            ghost(g, font, draft().inputs[i], x + 1, y + 1, draft().processing);
        }
        if (draft().processing) {
            for (int k = 0; k < 3; k++) {
                int y = y0 + 5 + k * 18;
                MeTerminalScreen.slotBg(g, x0 + OUT_X, y);
                ghost(g, font, draft().outputs[k], x0 + OUT_X + 1, y + 1, true);
            }
            g.drawString(font, "→", x0 + 96 + 4, y0 + 28, 0xFF404040, false);
        } else {
            MeTerminalScreen.slotBg(g, x0 + OUT_X, y0 + 23);
            ghost(g, font, preview(), x0 + OUT_X + 1, y0 + 24, true);
            g.drawString(font, "→", x0 + 96 + 4, y0 + 28, 0xFF404040, false);
        }
    }

    private static void ghost(GuiGraphics g, Font font, ItemStack s, int x, int y, boolean count) {
        if (s.isEmpty()) {
            return;
        }
        g.renderItem(s, x, y);
        if (count && s.getCount() > 1) {
            g.renderItemDecorations(font, s, x, y);
        }
        g.pose().pushPose();
        g.pose().translate(0, 0, 250);
        g.fill(x, y, x + 16, y + 16, 0x408B8B8B);
        g.pose().popPose();
    }

    /** The ghost item under the mouse (for its tooltip), or null. */
    @Nullable
    ItemStack hovered(double rx, double ry) {
        int c = cellAt(rx, ry);
        if (c >= 0) {
            ItemStack s = get(c);
            return s.isEmpty() ? null : s;
        }
        if (!draft().processing && rx >= OUT_X && rx < OUT_X + 18 && ry >= 23 && ry < 41) {
            ItemStack p = preview();
            return p.isEmpty() ? null : p;
        }
        return null;
    }
}
