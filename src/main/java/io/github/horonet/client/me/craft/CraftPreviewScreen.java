package io.github.horonet.client.me.craft;

import io.github.horonet.client.TextFit;
import io.github.horonet.me.MeTerminalMenu;
import io.github.horonet.me.craft.CraftPayloads;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

/**
 * Plan preview: every item of the job with what comes from storage, what gets crafted and what is missing; the
 * CPU to use (auto = the smallest free one that fits) and the bytes the job needs. Start sends the order (the server
 * plans again with the stock of that moment).
 */
public class CraftPreviewScreen extends CraftScreen {
    private static final int ROW = 18;
    private static final int LIST_Y = 24;
    private final CraftPayloads.PlanResult plan;
    private final List<CraftPayloads.CpuInfo> cpus;
    /** -1 = auto */
    private int cpu = -1;
    private int scroll;
    private Button start;
    private Button cpuButton;
    private boolean sent;

    CraftPreviewScreen(Screen parent, MeTerminalMenu menu, CraftPayloads.PlanResult plan) {
        super(parent, menu, Component.translatable("horonet.me.craft.preview.title"), 280, 214);
        this.plan = plan;
        this.cpus = plan.cpus();
    }

    private int rows() {
        return (h - LIST_Y - 64) / ROW;
    }

    @Override
    protected void init() {
        super.init();
        int bw = (w - 24) / 3;
        addRenderableWidget(Button.builder(TextFit.clip(font, Component.translatable("horonet.me.craft.back"), bw - 6),
                b -> back()).bounds(left + 8, top + h - 24, bw, 16).build());
        cpuButton = addRenderableWidget(Button.builder(Component.empty(), b -> {
            cpu = cpu + 1 >= cpus.size() ? -1 : cpu + 1;
            refresh();
        }).bounds(left + 12 + bw, top + h - 24, bw, 16).build());
        start = addRenderableWidget(Button.builder(TextFit.clip(font, Component.translatable("horonet.me.craft.start"), bw - 6),
                b -> start()).bounds(left + w - 8 - bw, top + h - 24, bw, 16).build());
        refresh();
    }

    private void back() {
        if (minecraft != null) {
            minecraft.setScreen(new CraftAmountScreen(parent, menu, plan.key(), plan.amount()));
        }
    }

    /** The CPU that would run the job, or null. */
    private CraftPayloads.CpuInfo chosen() {
        if (cpu >= 0 && cpu < cpus.size()) {
            return cpus.get(cpu);
        }
        for (CraftPayloads.CpuInfo c : cpus) {
            if (!c.busy() && c.bytes() >= plan.bytes()) {
                return c;
            }
        }
        return null;
    }

    private void refresh() {
        int bw = (w - 24) / 3;
        Component label = cpu < 0 ? Component.translatable("horonet.me.craft.cpu_auto")
                : Component.literal(cpus.get(cpu).name());
        cpuButton.setMessage(TextFit.clip(font, label, bw - 6));
        cpuButton.active = !cpus.isEmpty();
        CraftPayloads.CpuInfo c = chosen();
        List<Component> tip = new ArrayList<>();
        tip.add(Component.translatable("horonet.me.craft.cpu_tip"));
        for (CraftPayloads.CpuInfo i : cpus) {
            tip.add(Component.literal(i.name() + ": " + CraftClient.num(i.bytes()) + " B, " + i.threads() + "×")
                    .withStyle(i.busy() ? ChatFormatting.GRAY : ChatFormatting.WHITE)
                    .append(i.busy() ? Component.translatable("horonet.me.craft.cpu_busy") : Component.empty()));
        }
        Component all = Component.empty();
        for (int i = 0; i < tip.size(); i++) {
            all = all.copy().append(i == 0 ? Component.empty() : Component.literal("\n")).append(tip.get(i));
        }
        cpuButton.setTooltip(Tooltip.create(all));
        start.active = !sent && plan.ok() && c != null && !c.busy() && c.bytes() >= plan.bytes();
    }

    private void start() {
        CraftPayloads.CpuInfo c = cpu >= 0 && cpu < cpus.size() ? cpus.get(cpu) : null;
        sent = true;
        CraftClient.request(menu, CraftPayloads.Request.START, plan.key(), plan.amount(), c == null ? "" : c.name(), 0);
        onClose();
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        int max = Math.max(0, plan.rows().size() - rows());
        scroll = Mth.clamp(scroll - (int) Math.signum(sy), 0, max);
        return true;
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float partial) {
        super.render(g, mx, my, partial);
        TextFit.draw(g, font, Component.translatable("horonet.me.craft.preview.head", CraftClient.num(plan.amount()),
                plan.key().getHoverName()), left + 8, top + 8, w - 16, TEXT, false, mx, my);
        int y = top + LIST_Y;
        int n = rows();
        List<CraftPayloads.Row> rows = plan.rows();
        g.fill(left + 7, y - 1, left + w - 7, y + n * ROW + 1, 0xFF8B8B8B);
        g.fill(left + 8, y, left + w - 8, y + n * ROW, 0xFFDADADA);
        for (int i = 0; i < n && scroll + i < rows.size(); i++) {
            CraftPayloads.Row r = rows.get(scroll + i);
            int ry = y + i * ROW;
            if (r.c() > 0) {
                g.fill(left + 8, ry, left + w - 8, ry + ROW, 0x30FF0000);
            }
            g.renderItem(r.key(), left + 10, ry + 1);
            int nameW = 100;
            TextFit.draw(g, font, r.key().getHoverName(), left + 30, ry + 5, nameW, TEXT, false, mx, my);
            int x = left + 30 + nameW + 4;
            int colW = (w - 8 - (x - left) - 4) / 3;
            cell(g, Component.translatable("horonet.me.craft.col.stock", CraftClient.num(r.a())), x, ry + 5, colW,
                    r.a() > 0 ? TEXT : GREY, mx, my);
            cell(g, Component.translatable("horonet.me.craft.col.craft", CraftClient.num(r.b())), x + colW, ry + 5, colW,
                    r.b() > 0 ? BLUE : GREY, mx, my);
            if (r.c() > 0) {
                cell(g, Component.translatable("horonet.me.craft.col.missing", CraftClient.num(r.c())), x + 2 * colW, ry + 5,
                        colW, BAD, mx, my);
            }
            if (mx >= left + 10 && mx < left + 26 && my >= ry + 1 && my < ry + 17) {
                g.renderTooltip(font, r.key(), mx, my);
            }
        }
        if (rows.size() > n) {
            int barH = n * ROW;
            int max = rows.size() - n;
            int ty = barH * scroll / Math.max(1, rows.size());
            int th = Math.max(8, barH * n / rows.size());
            g.fill(left + w - 11, y + ty, left + w - 8, y + Math.min(barH, ty + th), 0xFF606060);
            if (max == 0) {
                scroll = 0;
            }
        }
        int fy = y + n * ROW + 6;
        CraftPayloads.CpuInfo c = chosen();
        Component bytes = Component.translatable("horonet.me.craft.bytes", CraftClient.num(plan.bytes()),
                c == null ? "-" : CraftClient.num(c.bytes()));
        TextFit.draw(g, font, bytes, left + 8, fy, w - 16, c != null && c.bytes() >= plan.bytes() ? TEXT : BAD, false, mx, my);
        Component status;
        int color;
        if (!plan.error().isEmpty()) {
            status = Component.translatable(plan.error());
            color = BAD;
        } else if (!plan.ok()) {
            status = Component.translatable("horonet.me.craft.err.missing");
            color = BAD;
        } else if (cpus.isEmpty()) {
            status = Component.translatable("horonet.me.craft.err.no_cpu");
            color = BAD;
        } else if (c == null) {
            status = Component.translatable("horonet.me.craft.err.bytes");
            color = BAD;
        } else if (c.busy()) {
            status = Component.translatable("horonet.me.craft.err.cpu_busy");
            color = BAD;
        } else {
            status = Component.translatable("horonet.me.craft.ready", c.name());
            color = OK;
        }
        TextFit.draw(g, font, status, left + 8, fy + 12, w - 16, color, false, mx, my);
    }

    private void cell(GuiGraphics g, Component c, int x, int y, int w, int color, int mx, int my) {
        TextFit.draw(g, font, c, x, y, w - 2, color, false, mx, my);
    }
}
