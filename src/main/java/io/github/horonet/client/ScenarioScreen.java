package io.github.horonet.client;

import io.github.horonet.net.engine.TraceResult;
import io.github.horonet.network.ScenarioData;
import io.github.horonet.network.ScenarioPayloads;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * The Scenario Controller: a list of rules on the left, the selected rule on the right as two halves,
 * WHEN (trigger + its settings) and THEN (action + its settings), and the rule's last result underneath.
 * Devices are typed as IP addresses or DNS names; items are taken from the main hand. The screen asks the server
 * for fresh status every two seconds without touching what is being typed.
 */
public class ScenarioScreen extends Screen {
    private static final int W = 340;
    private static final int H = 222;
    private static final int LIST_W = 104;
    private static final int TEXT = 0xFF404040;
    private static final int GREY = 0xFF707070;
    private static final int OK = 0xFF2E7D32;
    private static final int BAD = 0xFF8B3030;
    private static final int REFRESH_TICKS = 40;
    private static final String[] CMP = {">=", "<=", "="};

    private ScenarioPayloads.Sync data;
    private int selected;
    /** The selected rule as it is being edited (saved with the Save / Run buttons). */
    private ScenarioData edit;
    /** The server's version of the selected rule when it was loaded into {@link #edit}. */
    private ScenarioData base;
    private int left;
    private int top;
    private int ticks;
    private final long openedAt = System.currentTimeMillis();

    private EditBox nameBox;
    private EditBox secondsBox;
    private EditBox tTargetBox;
    private EditBox valueBox;
    private EditBox countBox;
    private EditBox aTargetBox;
    private EditBox commandBox;
    private EditBox fromBox;
    private EditBox toBox;
    private EditBox moveCountBox;
    private EditBox textBox;

    public ScenarioScreen(ScenarioPayloads.Sync data) {
        super(Component.translatable("block.horonet.scenario_controller"));
        this.data = data;
        select(0);
    }

    BlockPos pos() {
        return data.pos();
    }

    /**
     * Fresh data from the server. If the selected rule did not change there (a status refresh), what is typed stays;
     * otherwise (saved, item from hand, added, deleted) the screen reloads it.
     */
    void update(ScenarioPayloads.Sync fresh) {
        boolean sameList = fresh.scenarios().size() == data.scenarios().size();
        this.data = fresh;
        List<ScenarioData> list = fresh.scenarios();
        if (sameList && edit != null && base != null && selected < list.size() && sameRule(base, list.get(selected))) {
            pull();
            edit.keepState(list.get(selected));
            base = list.get(selected).copy();
            return;
        }
        select(Math.min(selected, Math.max(0, list.size() - 1)));
        if (minecraft != null) {
            rebuild();
        }
    }

    /** Same settings (ignoring the counter and status)? */
    private static boolean sameRule(ScenarioData a, ScenarioData b) {
        ScenarioData blank = new ScenarioData();
        return a.copy().keepState(blank).save().equals(b.copy().keepState(blank).save());
    }

    private void select(int i) {
        List<ScenarioData> list = data.scenarios();
        selected = Math.max(0, i);
        edit = selected < list.size() ? list.get(selected).copy() : null;
        base = edit == null ? null : edit.copy();
    }

    @Override
    protected void init() {
        left = (width - W) / 2;
        top = Math.max(2, (height - H) / 2);
        rebuild();
    }

    @Override
    public void tick() {
        super.tick();
        if (++ticks % REFRESH_TICKS == 0 && minecraft != null && minecraft.getConnection() != null) {
            PacketDistributor.sendToServer(new ScenarioPayloads.Edit(data.pos(), ScenarioPayloads.Edit.REFRESH, -1,
                    new ScenarioData()));
        }
    }

    // ------------------------------------------------------------------ widgets

    private int ex() {
        return left + LIST_W + 14;
    }

    private int right() {
        return left + W - 8;
    }

    private EditBox number(int x, int y, int w, int value, int max) {
        EditBox b = new EditBox(font, x, y, w, 16, Component.empty());
        b.setMaxLength(max);
        b.setFilter(s -> s.matches("[0-9]*"));
        b.setValue(String.valueOf(value));
        b.setEditable(data.owner());
        return addRenderableWidget(b);
    }

    /** IP address or DNS name. */
    private EditBox target(int x, int y, int w, String value) {
        EditBox b = new EditBox(font, x, y, w, 16, Component.empty());
        b.setMaxLength(ScenarioData.MAX_TARGET);
        b.setFilter(s -> s.matches("[A-Za-z0-9.-]*"));
        b.setValue(value);
        b.setHint(Component.translatable("horonet.scenario.target_hint").withStyle(ChatFormatting.DARK_GRAY));
        b.setEditable(data.owner());
        return addRenderableWidget(b);
    }

    private EditBox text(int x, int y, int w, String value, int max, String hint) {
        EditBox b = new EditBox(font, x, y, w, 16, Component.empty());
        b.setMaxLength(max);
        b.setValue(value);
        b.setHint(Component.translatable(hint).withStyle(ChatFormatting.DARK_GRAY));
        b.setEditable(data.owner());
        return addRenderableWidget(b);
    }

    private Button button(Component text, int x, int y, int w, Button.OnPress press) {
        Button b = addRenderableWidget(Button.builder(text, press).bounds(x, y, w, 16).build());
        b.active = data.owner();
        return b;
    }

    private void rebuild() {
        clearWidgets();
        setFocused(null);
        nameBox = secondsBox = tTargetBox = valueBox = countBox = aTargetBox = commandBox = null;
        fromBox = toBox = moveCountBox = textBox = null;
        addRenderableWidget(Button.builder(Component.literal("?"),
                        b -> io.github.horonet.client.manual.ManualOpener.open("scenarios"))
                .bounds(left + W - 22, top + 3, 16, 14).build());
        Button net = button(Component.literal("IP"), left + W - 42, top + 3, 18, b -> send(ScenarioPayloads.Edit.SETTINGS));
        net.setHeight(14);
        net.setTooltip(Tooltip.create(Component.translatable("horonet.scenario.settings")));
        button(Component.translatable(data.service() ? "horonet.scenario.service.on" : "horonet.scenario.service.off"),
                left + LIST_W - 16, top + H - 24, 24, b -> send(ScenarioPayloads.Edit.SERVICE))
                .setTooltip(Tooltip.create(Component.translatable(data.service() ? "horonet.scenario.service.tip_on"
                        : "horonet.scenario.service.tip_off")));
        if (data.scenarios().size() < ScenarioPayloads.MAX) {
            button(Component.translatable("horonet.scenario.add"), left + 8, top + H - 24, LIST_W - 28, b -> {
                selected = data.scenarios().size();
                send(ScenarioPayloads.Edit.ADD);
            });
        }
        if (edit == null) {
            return;
        }
        int x = ex();
        int r = right();
        nameBox = text(x, top + 32, 120, edit.name, 24, "horonet.scenario.name_hint");
        button(Component.translatable(edit.enabled ? "horonet.scenario.rule.on" : "horonet.scenario.rule.off"),
                r - 84, top + 32, 84, b -> {
                    pull();
                    edit.enabled = !edit.enabled;
                    rebuild();
                });
        // WHEN
        button(Component.translatable("horonet.scenario.trigger." + edit.trigger), x + 40, top + 56, r - x - 40, b -> {
            pull();
            edit.trigger = (edit.trigger + (hasShiftDown() ? ScenarioData.TRIGGERS - 1 : 1)) % ScenarioData.TRIGGERS;
            rebuild();
        });
        int row1 = top + 78;
        int row2 = top + 98;
        switch (edit.trigger) {
            case ScenarioData.T_INTERVAL -> secondsBox = number(x + 40, row1, 40, edit.tSeconds, 4);
            case ScenarioData.T_SENSOR -> {
                tTargetBox = target(x + 40, row1, r - x - 40, edit.tTarget);
                button(Component.literal(CMP[edit.tCmp]), x + 40, row2, 26, b -> {
                    pull();
                    edit.tCmp = (edit.tCmp + 1) % ScenarioData.CMPS;
                    rebuild();
                });
                valueBox = number(x + 70, row2, 26, edit.tValue, 2);
            }
            case ScenarioData.T_ACTIVE -> tTargetBox = target(x + 40, row1, r - x - 40, edit.tTarget);
            case ScenarioData.T_BELOW, ScenarioData.T_ABOVE -> {
                tTargetBox = target(x + 40, row1, r - x - 40 - 66, edit.tTarget);
                countBox = number(r - 50, row1, 50, edit.tCount, 6);
                hand(x + 22, row2, ScenarioPayloads.Edit.HAND_TRIGGER);
            }
            default -> { }
        }
        // THEN
        button(Component.translatable("horonet.scenario.action." + edit.action), x + 40, top + 122, r - x - 40, b -> {
            pull();
            edit.action = (edit.action + (hasShiftDown() ? ScenarioData.ACTIONS - 1 : 1)) % ScenarioData.ACTIONS;
            rebuild();
        });
        int arow1 = top + 144;
        int arow2 = top + 164;
        switch (edit.action) {
            case ScenarioData.A_CONTROL -> {
                aTargetBox = target(x + 40, arow1, r - x - 40, edit.aTarget);
                commandBox = text(x + 40, arow2, r - x - 40, edit.aCommand, ScenarioData.MAX_COMMAND,
                        "horonet.scenario.command_hint");
                commandBox.setTooltip(Tooltip.create(Component.translatable("horonet.scenario.command_tip")));
            }
            case ScenarioData.A_MOVE -> {
                int w = (r - x - 40 - 14) / 2;
                fromBox = target(x + 40, arow1, w, edit.aFrom);
                toBox = target(r - w, arow1, w, edit.aTo);
                moveCountBox = number(r - 50, arow2, 50, edit.aCount, 6);
                hand(x + 22, arow2, ScenarioPayloads.Edit.HAND_ACTION);
            }
            case ScenarioData.A_MESSAGE -> textBox = text(x, arow1, r - x, edit.aText, 64, "horonet.scenario.text_hint");
            default -> { }
        }
        // bottom row
        int bw = (r - x - 8) / 3;
        button(Component.translatable("horonet.scenario.save"), x, top + H - 24, bw, b -> send(ScenarioPayloads.Edit.SAVE));
        button(Component.translatable("horonet.scenario.run"), x + bw + 4, top + H - 24, bw, b -> send(ScenarioPayloads.Edit.RUN));
        button(Component.translatable("horonet.scenario.delete"), x + 2 * (bw + 4), top + H - 24, bw,
                b -> send(ScenarioPayloads.Edit.DELETE));
    }

    /** The "take from hand" button next to an item slot. */
    private void hand(int x, int y, int op) {
        Button b = button(Component.literal("✋"), x, y, 18, btn -> send(op));
        b.setTooltip(Tooltip.create(Component.translatable("horonet.scenario.hand")));
    }

    /** Copies what is typed into the edited rule. */
    private void pull() {
        if (edit == null) {
            return;
        }
        if (nameBox != null) {
            edit.name = nameBox.getValue().strip();
        }
        if (secondsBox != null) {
            edit.tSeconds = parse(secondsBox, edit.tSeconds);
        }
        if (tTargetBox != null) {
            edit.tTarget = tTargetBox.getValue();
        }
        if (valueBox != null) {
            edit.tValue = parse(valueBox, edit.tValue);
        }
        if (countBox != null) {
            edit.tCount = parse(countBox, 0);
        }
        if (aTargetBox != null) {
            edit.aTarget = aTargetBox.getValue();
        }
        if (commandBox != null) {
            edit.aCommand = commandBox.getValue();
        }
        if (fromBox != null) {
            edit.aFrom = fromBox.getValue();
            edit.aTo = toBox.getValue();
        }
        if (moveCountBox != null) {
            edit.aCount = parse(moveCountBox, edit.aCount);
        }
        if (textBox != null) {
            edit.aText = textBox.getValue();
        }
        edit.clean();
    }

    private static int parse(EditBox b, int fallback) {
        try {
            return b.getValue().isEmpty() ? fallback : Integer.parseInt(b.getValue());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private void send(int op) {
        pull();
        if (minecraft != null && minecraft.getConnection() != null) {
            ScenarioData d = edit != null ? edit : new ScenarioData();
            PacketDistributor.sendToServer(new ScenarioPayloads.Edit(data.pos(), op, edit != null ? selected : -1, d));
            minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1f));
        }
    }

    // ------------------------------------------------------------------ drawing

    @Override
    public void renderBackground(GuiGraphics g, int mx, int my, float partial) {
        super.renderBackground(g, mx, my, partial);
        g.pose().pushPose();
        g.pose().translate(left, top, 0f);
        PanelPainter.drawWindow(g, W, H);
        g.pose().popPose();
        // the list column
        g.fill(left + 6, top + 20, left + LIST_W + 8, top + H - 28, 0x18000000);
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float partial) {
        float t = Math.min(1f, (System.currentTimeMillis() - openedAt) / 160f);
        float s = 0.95f + 0.05f * (1f - (1f - t) * (1f - t));
        g.pose().pushPose();
        g.pose().translate(width / 2f, height / 2f, 0);
        g.pose().scale(s, s, 1f);
        g.pose().translate(-width / 2f, -height / 2f, 0);
        super.render(g, mx, my, partial);
        g.drawString(font, title, left + 8, top + 6, TEXT, false);
        Component net = data.online() ? Component.translatable("horonet.scenario.network", data.name(), data.address())
                : Component.translatable("horonet.scenario.no_network", data.name());
        int nx = left + W - 46 - font.width(net);
        g.drawString(font, net, Math.max(left + 8 + font.width(title) + 8, nx), top + 6, data.online() ? OK : BAD, false);
        drawList(g, mx, my);
        drawEditor(g);
        g.pose().popPose();
    }

    private void drawList(GuiGraphics g, int mx, int my) {
        List<ScenarioData> list = data.scenarios();
        int y = top + 24;
        for (int i = 0; i < list.size(); i++) {
            ScenarioData d = list.get(i);
            boolean sel = i == selected;
            boolean hover = mx >= left + 6 && mx < left + LIST_W + 8 && my >= y - 2 && my < y + 18;
            if (sel || hover) {
                g.fill(left + 6, y - 2, left + LIST_W + 8, y + 18, sel ? 0x3A3F6FB5 : 0x18000000);
            }
            int dot = !d.enabled || !data.service() ? 0xFF909090
                    : d.statusCode == ScenarioData.S_WHEN || d.statusCode == ScenarioData.S_DO ? 0xFFD04030 : 0xFF3FBF50;
            g.fill(left + 10, y + 2, left + 14, y + 6, dot);
            String name = d.name.isEmpty() ? "#" + (i + 1) : d.name;
            g.drawString(font, font.plainSubstrByWidth(name, LIST_W - 12), left + 18, y, TEXT, false);
            g.drawString(font, font.plainSubstrByWidth(
                            Component.translatable("horonet.scenario.trigger." + d.trigger).getString(), LIST_W - 12),
                    left + 18, y + 9, GREY, false);
            y += 20;
        }
        if (list.isEmpty()) {
            int yy = top + 26;
            for (var line : font.split(Component.translatable("horonet.scenario.empty"), LIST_W - 4)) {
                g.drawString(font, line, left + 10, yy, GREY, false);
                yy += 10;
            }
        }
    }

    private void drawEditor(GuiGraphics g) {
        int x = ex();
        int r = right();
        if (edit == null) {
            int y = top + 40;
            for (var line : font.split(Component.translatable("horonet.scenario.intro"), r - x)) {
                g.drawString(font, line, x, y, GREY, false);
                y += 10;
            }
            return;
        }
        g.drawString(font, Component.translatable("horonet.scenario.fired", edit.fired), x, top + 20, GREY, false);
        g.drawString(font, Component.translatable("horonet.scenario.when"), x, top + 60, 0xFF3F6FB5, false);
        int row1 = top + 82;
        int row2 = top + 102;
        switch (edit.trigger) {
            case ScenarioData.T_INTERVAL -> {
                g.drawString(font, Component.translatable("horonet.scenario.every"), x, row1, GREY, false);
                g.drawString(font, Component.translatable("horonet.scenario.seconds"), x + 86, row1, GREY, false);
            }
            case ScenarioData.T_SENSOR -> {
                g.drawString(font, Component.translatable("horonet.scenario.sensor"), x, row1, GREY, false);
                g.drawString(font, Component.translatable("horonet.scenario.value"), x, row2, GREY, false);
                g.drawString(font, Component.translatable("horonet.scenario.value_range"), x + 100, row2, GREY, false);
            }
            case ScenarioData.T_ACTIVE -> {
                g.drawString(font, Component.translatable("horonet.scenario.sensor"), x, row1, GREY, false);
                hint(g, x, row2, r - x, "horonet.scenario.hint.t" + edit.trigger);
            }
            case ScenarioData.T_BELOW, ScenarioData.T_ABOVE -> {
                g.drawString(font, Component.translatable("horonet.scenario.storage"), x, row1, GREY, false);
                g.drawString(font, edit.trigger == ScenarioData.T_BELOW ? "<" : ">", r - 62, row1, TEXT, false);
                drawItem(g, x, top + 97, edit.tItem);
            }
            default -> hint(g, x, row1, r - x, "horonet.scenario.hint.t" + edit.trigger);
        }
        g.drawString(font, Component.translatable("horonet.scenario.do"), x, top + 126, 0xFFB07000, false);
        int arow1 = top + 148;
        int arow2 = top + 168;
        switch (edit.action) {
            case ScenarioData.A_CONTROL -> {
                g.drawString(font, Component.translatable("horonet.scenario.device"), x, arow1, GREY, false);
                g.drawString(font, Component.translatable("horonet.scenario.command"), x, arow2, GREY, false);
            }
            case ScenarioData.A_MOVE -> {
                g.drawString(font, Component.translatable("horonet.scenario.from"), x, arow1, GREY, false);
                int w = (r - x - 40 - 14) / 2;
                g.drawString(font, "→", x + 40 + w + 3, arow1, TEXT, false);
                g.drawString(font, Component.translatable("horonet.scenario.max"), r - 50 - 4 - font.width(
                        Component.translatable("horonet.scenario.max")), arow2, GREY, false);
                drawItem(g, x, top + 163, edit.aItem);
            }
            case ScenarioData.A_MESSAGE -> { }
            default -> hint(g, x, arow1, r - x, "horonet.scenario.hint.a" + edit.action);
        }
        drawStatus(g, x, top + 186, r - x);
        if (!data.owner()) {
            g.drawString(font, Component.translatable("horonet.scenario.read_only"), x, top + H - 36, BAD, false);
        }
    }

    /** The rule's last result (green) or why it failed (red). */
    private void drawStatus(GuiGraphics g, int x, int y, int w) {
        Component line;
        int color;
        if (edit.statusCode == ScenarioData.S_NONE || edit.status.isEmpty()) {
            line = Component.translatable("horonet.scenario.status.none");
            color = GREY;
        } else {
            MutableComponent c = edit.statusCode == ScenarioData.S_WHEN ? Component.translatable("horonet.scenario.status.when")
                    : edit.statusCode == ScenarioData.S_DO ? Component.translatable("horonet.scenario.status.do")
                    : Component.empty();
            line = c.append(statusText(edit.status, edit.statusArg));
            color = edit.statusCode == ScenarioData.S_OK ? OK : BAD;
        }
        List<net.minecraft.util.FormattedCharSequence> lines = font.split(line, w);
        for (int i = 0; i < Math.min(2, lines.size()); i++) {
            g.drawString(font, lines.get(i), x, y + i * 9, color, false);
        }
    }

    /** Network reasons have no placeholder: their detail (ACL / router name) goes in brackets. */
    private static Component statusText(String key, String arg) {
        if (key.startsWith(TraceResult.PREFIX) || key.startsWith("horonet.wifi.") || key.startsWith("horonet.telemetry.")) {
            MutableComponent c = Component.translatable(key);
            return arg.isEmpty() ? c : c.append(" (" + arg + ")");
        }
        return Component.translatable(key, arg);
    }

    private void hint(GuiGraphics g, int x, int y, int w, String key) {
        for (var line : font.split(Component.translatable(key), w)) {
            g.drawString(font, line, x, y, GREY, false);
            y += 10;
        }
    }

    /** An item slot with the chosen item (empty = any item). */
    private void drawItem(GuiGraphics g, int x, int y, String id) {
        g.fill(x, y, x + 18, y + 18, 0xFF8B8B8B);
        g.fill(x + 1, y + 1, x + 17, y + 17, 0xFF373737);
        ResourceLocation rl = id.isEmpty() ? null : ResourceLocation.tryParse(id);
        ItemStack st = rl == null ? ItemStack.EMPTY : new ItemStack(BuiltInRegistries.ITEM.get(rl));
        if (!st.isEmpty()) {
            g.renderItem(st, x + 1, y + 1);
        }
        Component label = st.isEmpty() ? Component.translatable("horonet.scenario.item_any") : st.getHoverName();
        g.drawString(font, font.plainSubstrByWidth(label.getString(), 90), x + 44, y + 5, TEXT, false);
    }

    // ------------------------------------------------------------------ input

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (button == 0 && mx >= left + 6 && mx < left + LIST_W + 8 && my < top + H - 28) {
            int y = top + 24;
            for (int i = 0; i < data.scenarios().size(); i++) {
                if (my >= y - 2 && my < y + 18) {
                    if (i != selected) {
                        select(i);
                        rebuild();
                        minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1f));
                    }
                    return true;
                }
                y += 20;
            }
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        boolean typing = getFocused() instanceof EditBox;
        if (!typing && minecraft != null && minecraft.options.keyInventory.matches(key, scan)) {
            onClose();
            return true;
        }
        return super.keyPressed(key, scan, mods);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
