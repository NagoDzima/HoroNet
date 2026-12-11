package io.github.horonet.client.me.craft;

import io.github.horonet.client.TextFit;
import io.github.horonet.me.MeTerminalMenu;
import io.github.horonet.me.craft.CraftPayloads;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import org.lwjgl.glfw.GLFW;

/** "How many?": amount field with +/- steps; Next asks the server for a plan (the preview opens when it is ready). */
public class CraftAmountScreen extends CraftScreen {
    private static final int[] STEPS = {1, 10, 100, 1000};
    private final ItemStack key;
    private final long initial;
    private EditBox amount;
    private Button next;
    private boolean waiting;

    CraftAmountScreen(Screen parent, MeTerminalMenu menu, ItemStack key, long initial) {
        super(parent, menu, Component.translatable("horonet.me.craft.amount.title"), 200, 112);
        this.key = key.copyWithCount(1);
        this.initial = initial;
    }

    @Override
    protected void init() {
        super.init();
        String old = amount == null ? Long.toString(initial) : amount.getValue();
        amount = new EditBox(font, left + 60, top + 30, 80, 16, Component.translatable("horonet.me.craft.amount.title"));
        amount.setMaxLength(7);
        amount.setFilter(s -> s.matches("[0-9]*"));
        amount.setValue(old);
        addRenderableWidget(amount);
        setInitialFocus(amount);
        int bw = 42;
        int gap = (w - 16 - 4 * bw) / 3;
        for (int i = 0; i < STEPS.length; i++) {
            int step = STEPS[i];
            addRenderableWidget(Button.builder(Component.literal("+" + step), b -> add(step))
                    .bounds(left + 8 + i * (bw + gap), top + 52, bw, 14).build());
            addRenderableWidget(Button.builder(Component.literal("-" + step), b -> add(-step))
                    .bounds(left + 8 + i * (bw + gap), top + 68, bw, 14).build());
        }
        int half = (w - 20) / 2;
        addRenderableWidget(Button.builder(TextFit.clip(font, Component.translatable("horonet.me.craft.back"), half - 6),
                b -> onClose()).bounds(left + 8, top + h - 24, half, 16).build());
        next = addRenderableWidget(Button.builder(TextFit.clip(font, Component.translatable("horonet.me.craft.next"), half - 6),
                b -> next()).bounds(left + w - 8 - half, top + h - 24, half, 16).build());
    }

    private long value() {
        try {
            return amount.getValue().isEmpty() ? 0 : Long.parseLong(amount.getValue());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private void add(int step) {
        long v = Math.max(1, Math.min(CraftPayloads.MAX_AMOUNT, value() + step * (hasShiftDown() ? 10L : 1L)));
        if (value() <= 1 && step > 1) {
            v = Math.min(CraftPayloads.MAX_AMOUNT, step * (hasShiftDown() ? 10L : 1L)); // 1 -> +10 gives 10, not 11
        }
        amount.setValue(Long.toString(v));
    }

    private void next() {
        long v = value();
        if (v < 1 || v > CraftPayloads.MAX_AMOUNT || waiting) {
            return;
        }
        waiting = true;
        CraftClient.request(menu, CraftPayloads.Request.PLAN, key, v, "", 0);
    }

    @Override
    public void tick() {
        super.tick();
        long v = value();
        if (next != null) {
            next.active = !waiting && v >= 1 && v <= CraftPayloads.MAX_AMOUNT;
        }
    }

    @Override
    public boolean keyPressed(int k, int scan, int mods) {
        if (k == GLFW.GLFW_KEY_ENTER || k == GLFW.GLFW_KEY_KP_ENTER) {
            next();
            return true;
        }
        return super.keyPressed(k, scan, mods);
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float partial) {
        super.render(g, mx, my, partial);
        g.renderItem(key, left + 8, top + 6);
        TextFit.draw(g, font, Component.translatable("horonet.me.craft.amount.head", key.getHoverName()), left + 28, top + 10,
                w - 36, TEXT, false, mx, my);
        g.drawString(font, "×", left + 48, top + 34, TEXT, false);
        if (waiting) {
            TextFit.drawCentered(g, font, Component.translatable("horonet.me.craft.planning"), left + 8, top + 86, w - 16,
                    GREY, false, mx, my);
        }
        if (mx >= left + 8 && mx < left + 24 && my >= top + 6 && my < top + 22) {
            g.renderTooltip(font, key, mx, my);
        }
    }
}
