package io.github.horonet.client.me.craft;

import io.github.horonet.client.TextFit;
import io.github.horonet.me.MeTerminalMenu;
import io.github.horonet.me.craft.CraftPayloads;
import java.util.List;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;

/** Crafting jobs of the terminal's grid: list on the left, progress per item of the selected job, cancel. */
public class CraftJobsScreen extends CraftScreen {
    private static final int LIST_W = 96;
    private static final int ROW = 18;
    private List<CraftPayloads.JobInfo> jobs = List.of();
    private boolean loaded;
    private int selected = -1;
    private int scroll;
    private int ticks;
    private Button cancel;

    CraftJobsScreen(Screen parent, MeTerminalMenu menu) {
        super(parent, menu, Component.translatable("horonet.me.craft.jobs.title"), 300, 214);
    }

    @Override
    protected void init() {
        super.init();
        int bw = 90;
        addRenderableWidget(Button.builder(TextFit.clip(font, Component.translatable("horonet.me.craft.back"), bw - 6),
                b -> onClose()).bounds(left + 8, top + h - 24, bw, 16).build());
        cancel = addRenderableWidget(Button.builder(TextFit.clip(font, Component.translatable("horonet.me.craft.cancel"), bw - 6),
                b -> {
                    CraftPayloads.JobInfo j = job();
                    if (j != null) {
                        CraftClient.request(menu, CraftPayloads.Request.CANCEL, ItemStack.EMPTY, 1, "", j.id());
                    }
                }).bounds(left + w - 8 - bw, top + h - 24, bw, 16).build());
        cancel.active = false;
        CraftClient.request(menu, CraftPayloads.Request.JOBS, ItemStack.EMPTY, 1, "", 0);
    }

    void update(CraftPayloads.Jobs p) {
        int id = job() == null ? -1 : job().id();
        jobs = p.jobs();
        loaded = true;
        selected = -1;
        for (int i = 0; i < jobs.size(); i++) {
            if (jobs.get(i).id() == id) {
                selected = i;
            }
        }
        if (selected < 0 && !jobs.isEmpty()) {
            selected = 0;
        }
    }

    private CraftPayloads.JobInfo job() {
        return selected >= 0 && selected < jobs.size() ? jobs.get(selected) : null;
    }

    @Override
    public void tick() {
        super.tick();
        if (++ticks % 20 == 0) {
            CraftClient.request(menu, CraftPayloads.Request.JOBS, ItemStack.EMPTY, 1, "", 0);
        }
        if (cancel != null) {
            cancel.active = job() != null;
        }
    }

    private int detailRows() {
        return (h - 24 - 70) / ROW;
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        int lx = (int) mx - left - 8;
        int ly = (int) my - top - 24;
        if (button == 0 && lx >= 0 && lx < LIST_W && ly >= 0) {
            int i = ly / 20;
            if (i < jobs.size()) {
                selected = i;
                scroll = 0;
                return true;
            }
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        CraftPayloads.JobInfo j = job();
        if (j != null) {
            scroll = Mth.clamp(scroll - (int) Math.signum(sy), 0, Math.max(0, j.rows().size() - detailRows()));
        }
        return true;
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float partial) {
        super.render(g, mx, my, partial);
        TextFit.draw(g, font, title, left + 8, top + 8, w - 16, TEXT, false, mx, my);
        int x0 = left + 8;
        int y0 = top + 24;
        g.fill(x0 - 1, y0 - 1, x0 + LIST_W + 1, top + h - 30, 0xFF8B8B8B);
        g.fill(x0, y0, x0 + LIST_W, top + h - 31, 0xFFDADADA);
        if (jobs.isEmpty()) {
            Component empty = Component.translatable(loaded ? "horonet.me.craft.jobs.none" : "horonet.me.craft.jobs.loading");
            List<net.minecraft.util.FormattedCharSequence> lines = font.split(empty, w - LIST_W - 36);
            for (int i = 0; i < lines.size() && i < 4; i++) {
                g.drawString(font, lines.get(i), x0 + LIST_W + 10, y0 + 4 + i * 10, GREY, false);
            }
        }
        for (int i = 0; i < jobs.size() && y0 + i * 20 + 20 <= top + h - 31; i++) {
            CraftPayloads.JobInfo j = jobs.get(i);
            int ry = y0 + i * 20;
            if (i == selected) {
                g.fill(x0, ry, x0 + LIST_W, ry + 20, 0xFFB0C8E0);
            }
            g.renderItem(j.target(), x0 + 2, ry + 2);
            TextFit.draw(g, font, Component.literal("#" + j.id()), x0 + 20, ry + 2, LIST_W - 22, TEXT, false, mx, my);
            TextFit.draw(g, font, Component.literal(j.percent() + "%"), x0 + 20, ry + 11, LIST_W - 22, GREY, false, mx, my);
        }
        CraftPayloads.JobInfo j = job();
        if (j == null) {
            return;
        }
        int dx = x0 + LIST_W + 8;
        int dw = left + w - 8 - dx;
        g.renderItem(j.target(), dx, y0);
        TextFit.draw(g, font, Component.translatable("horonet.me.craft.jobs.head", CraftClient.num(j.amount()),
                j.target().getHoverName()), dx + 20, y0 + 1, dw - 20, TEXT, false, mx, my);
        TextFit.draw(g, font, Component.translatable("horonet.me.craft.jobs.cpu", j.cpu()), dx + 20, y0 + 10, dw - 20,
                GREY, false, mx, my);
        // progress bar
        int by = y0 + 22;
        g.fill(dx, by, dx + dw, by + 6, 0xFF555555);
        g.fill(dx + 1, by + 1, dx + 1 + (dw - 2) * Math.min(100, j.percent()) / 100, by + 5, 0xFF4CAF50);
        boolean bad = !j.reason().isEmpty() && !j.reason().endsWith(".waiting");
        TextFit.draw(g, font, CraftClient.state(j.reason(), j.detail()), dx, by + 10, dw, bad ? BAD : OK, false, mx, my);
        int ly = by + 24;
        for (int i = 0; i < detailRows() && scroll + i < j.rows().size(); i++) {
            CraftPayloads.Row r = j.rows().get(scroll + i);
            int ry = ly + i * ROW;
            g.renderItem(r.key(), dx, ry);
            TextFit.draw(g, font, Component.translatable("horonet.me.craft.jobs.row", CraftClient.num(r.a()),
                    CraftClient.num(r.b()), CraftClient.num(r.c())), dx + 20, ry + 4, dw - 20, TEXT, false, mx, my);
            if (mx >= dx && mx < dx + 16 && my >= ry && my < ry + 16) {
                g.renderTooltip(font, r.key(), mx, my);
            }
        }
    }
}
