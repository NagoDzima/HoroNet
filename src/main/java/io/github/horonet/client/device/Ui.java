package io.github.horonet.client.device;

import io.github.horonet.client.TextFit;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.IntPredicate;
import java.util.function.Predicate;
import javax.annotation.Nullable;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;

/**
 * A tiny widget kit for the device screens. Widgets are not vanilla children: {@link DeviceScreen} places them
 * in its own (scaled, scrolled) coordinate space and dispatches input itself, so everything can be scaled down
 * on small windows. Pages are rebuilt on every sync; text fields survive rebuilds (see {@link Field}).
 */
final class Ui {
    static final int TEXT = 0xFF404040;
    static final int GREY = 0xFF707070;
    static final int BLUE = 0xFF3F6FB5;
    static final int OK = 0xFF2E7D32;
    static final int BAD = 0xFFB02020;
    static final int WARN = 0xFFB07000;
    static final int LED_G = 0xFF3FCF50;
    static final int LED_A = 0xFFE8A820;
    static final int LED_R = 0xFFD83A3A;
    static final int LED_OFF = 0xFF7A7A7A;
    /** Table cell marker: a cell "\u0000g" draws a green LED (g/a/r/o = green/amber/red/off). */
    static final char LED = '\u0000';

    private static final ResourceLocation BTN = ResourceLocation.withDefaultNamespace("widget/button");
    private static final ResourceLocation BTN_HI = ResourceLocation.withDefaultNamespace("widget/button_highlighted");
    private static final ResourceLocation BTN_OFF = ResourceLocation.withDefaultNamespace("widget/button_disabled");

    private Ui() {}

    static void sound() {
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1f));
    }

    static void led(GuiGraphics g, int x, int y, int color) {
        g.fill(x, y, x + 7, y + 7, 0xFF202020);
        g.fill(x + 1, y + 1, x + 6, y + 6, color);
        g.fill(x + 1, y + 1, x + 3, y + 3, 0x60FFFFFF);
    }

    static int ledColor(char c) {
        return switch (c) {
            case 'g' -> LED_G;
            case 'a' -> LED_A;
            case 'r' -> LED_R;
            default -> LED_OFF;
        };
    }

    /** Port state id (docs/sync-0.14.md) -> LED cell. */
    static String portLed(String state) {
        return LED + switch (state) {
            case "up" -> "g";
            case "admin_down", "err_disabled", "in_use", "not_used" -> "a";
            default -> "r";
        };
    }

    static void bars(GuiGraphics g, int x, int y, int bars) {
        for (int i = 0; i < 4; i++) {
            int h = 2 + i * 2;
            g.fill(x + i * 3, y + 8 - h, x + i * 3 + 2, y + 8, i < bars ? LED_G : 0xFF9A9A9A);
        }
    }

    // ------------------------------------------------------------------ base

    abstract static class W {
        int x;
        int y;
        int w;
        int h;

        W(int x, int y, int w, int h) {
            this.x = x;
            this.y = y;
            this.w = w;
            this.h = h;
        }

        boolean over(double mx, double my) {
            return mx >= x && my >= y && mx < x + w && my < y + h;
        }

        abstract void render(GuiGraphics g, Font f, int mx, int my);

        boolean click(double mx, double my, int button) {
            return false;
        }

        boolean scroll(double mx, double my, double delta) {
            return false;
        }
    }

    /** Collects the widgets of one tab (content coordinates). */
    static final class Page {
        final DeviceScreen s;
        final List<W> ws = new ArrayList<>();
        int height;

        Page(DeviceScreen s) {
            this.s = s;
        }

        <T extends W> T add(T w) {
            ws.add(w);
            height = Math.max(height, w.y + w.h);
            return w;
        }

        Label label(int x, int y, Component text, int color) {
            return add(new Label(x, y, text, color));
        }

        /** Grey label left of a form row, vertically centred on a 14 px widget. */
        Label caption(int x, int y, String key) {
            return add(new Label(x, y + 3, DeviceScreen.tr(key), GREY));
        }

        Label heading(int x, int y, String key) {
            return add(new Label(x, y, DeviceScreen.tr(key), BLUE));
        }

        Btn button(int x, int y, int w, Component text, Runnable action) {
            Btn b = add(new Btn(x, y, w, text, action));
            b.active = s.canEdit();
            return b;
        }

        Toggle toggle(int x, int y, boolean on, Consumer<Boolean> set) {
            Toggle t = add(new Toggle(x, y, on, set));
            t.active = s.canEdit();
            return t;
        }

        Cycle cycle(int x, int y, int w, List<Component> options, int index, IntConsumer pick) {
            Cycle c = add(new Cycle(x, y, w, options, index, pick));
            c.active = s.canEdit();
            return c;
        }

        Field field(String id, int x, int y, int w, String value, Predicate<String> filter, int max) {
            Field f = s.field(id, value, filter, max);
            f.x = x;
            f.y = y;
            f.w = w;
            f.h = 14;
            f.box.setEditable(s.canEdit());
            return add(f);
        }

        Table table(int x, int y, int w, String[] headKeys, int[] cols, List<String[]> rows) {
            Component[] head = new Component[headKeys.length];
            for (int i = 0; i < head.length; i++) {
                head[i] = DeviceScreen.tr(headKeys[i]);
            }
            return add(new Table(x, y, w, head, cols, rows));
        }

        Draw draw(int x, int y, int w, int h, Draw.Painter painter) {
            return add(new Draw(x, y, w, h, painter));
        }

        /**
         * Gives every label the room up to the next widget on its row (or the content edge), so captions,
         * headings and status lines never run into fields, buttons or each other; longer text is ellipsized
         * with the full text as tooltip. Called once the page is built.
         */
        void fit() {
            for (W w : ws) {
                if (!(w instanceof Label l) || l.fixed) {
                    continue;
                }
                int right = DeviceScreen.CW;
                for (W o : ws) {
                    if (o != w && o.x > l.x && o.y < l.y + l.h && o.y + o.h > l.y) {
                        right = Math.min(right, o.x - 4);
                    }
                }
                l.maxW = Math.max(8, right - l.x);
            }
        }

        /** Wrapped grey text; returns the height used. */
        int text(int x, int y, int w, Component text, int color) {
            List<FormattedCharSequence> lines = s.font().split(text, w);
            int yy = y;
            for (FormattedCharSequence l : lines) {
                add(new Seq(x, yy, l, color));
                yy += 10;
            }
            return yy - y;
        }
    }

    // ------------------------------------------------------------------ widgets

    static final class Label extends W {
        final Component text;
        final int color;
        float scale = 1f;
        /** Width available (set by {@link Page#fit}); longer text is ellipsized. */
        int maxW = Integer.MAX_VALUE;
        /** Width given by the page itself: {@link Page#fit} leaves it alone. */
        boolean fixed;

        Label(int x, int y, Component text, int color) {
            super(x, y, 0, 9);
            this.text = text;
            this.color = color;
        }

        Label width(int max) {
            maxW = max;
            fixed = true;
            return this;
        }

        Label scaled(float s) {
            scale = s;
            h = Math.round(9 * s);
            return this;
        }

        @Override
        void render(GuiGraphics g, Font f, int mx, int my) {
            if (scale == 1f) {
                w = TextFit.draw(g, f, text, x, y, maxW, color, false, mx, my);
                return;
            }
            g.pose().pushPose();
            g.pose().translate(x, y, 0);
            g.pose().scale(scale, scale, 1f);
            int lw = maxW == Integer.MAX_VALUE ? maxW : (int) (maxW / scale);
            w = Math.round(TextFit.draw(g, f, text, 0, 0, lw, color, false,
                    (int) Math.floor((mx - x) / scale), (int) Math.floor((my - y) / scale)) * scale);
            g.pose().popPose();
        }
    }

    static final class Seq extends W {
        final FormattedCharSequence text;
        final int color;

        Seq(int x, int y, FormattedCharSequence text, int color) {
            super(x, y, 0, 9);
            this.text = text;
            this.color = color;
        }

        @Override
        void render(GuiGraphics g, Font f, int mx, int my) {
            g.drawString(f, text, x, y, color, false);
        }
    }

    static final class Btn extends W {
        Component text;
        final Runnable action;
        boolean active = true;

        Btn(int x, int y, int w, Component text, Runnable action) {
            super(x, y, w, 14);
            this.text = text;
            this.action = action;
        }

        @Override
        void render(GuiGraphics g, Font f, int mx, int my) {
            boolean hover = active && over(mx, my);
            g.blitSprite(!active ? BTN_OFF : hover ? BTN_HI : BTN, x, y, w, h);
            TextFit.drawCentered(g, f, text, x + 2, y + (h - 8) / 2, w - 4, active ? 0xFFFFFFFF : 0xFFA0A0A0, true,
                    mx, my);
        }

        @Override
        boolean click(double mx, double my, int button) {
            if (!active || button != 0) {
                return false;
            }
            sound();
            action.run();
            return true;
        }
    }

    /** On / off switch with its state written next to it. */
    static final class Toggle extends W {
        final boolean on;
        final Consumer<Boolean> set;
        boolean active = true;

        Toggle(int x, int y, boolean on, Consumer<Boolean> set) {
            super(x, y, 62, 12);
            this.on = on;
            this.set = set;
        }

        @Override
        void render(GuiGraphics g, Font f, int mx, int my) {
            g.fill(x, y, x + 24, y + 12, 0xFF303030);
            g.fill(x + 1, y + 1, x + 23, y + 11, on ? (active ? 0xFF3FAF50 : 0xFF6F9F76) : 0xFF8A8A8A);
            int kx = on ? x + 13 : x + 1;
            g.fill(kx, y + 1, kx + 10, y + 11, over(mx, my) && active ? 0xFFFFFFFF : 0xFFE0E0E0);
            TextFit.draw(g, f, DeviceScreen.tr(on ? "on" : "off"), x + 28, y + 2, w - 28, on ? OK : GREY, false);
        }

        @Override
        boolean click(double mx, double my, int button) {
            if (!active || button != 0) {
                return false;
            }
            sound();
            set.accept(!on);
            return true;
        }
    }

    /** A button that cycles through options (left click forward, right click back). */
    static final class Cycle extends W {
        final List<Component> options;
        final int index;
        final IntConsumer pick;
        boolean active = true;

        Cycle(int x, int y, int w, List<Component> options, int index, IntConsumer pick) {
            super(x, y, w, 14);
            this.options = options;
            this.index = Mth.clamp(index, 0, Math.max(0, options.size() - 1));
            this.pick = pick;
        }

        @Override
        void render(GuiGraphics g, Font f, int mx, int my) {
            boolean hover = active && over(mx, my);
            g.blitSprite(!active ? BTN_OFF : hover ? BTN_HI : BTN, x, y, w, h);
            Component s = options.isEmpty() ? Component.empty() : options.get(index);
            int c = active ? 0xFFFFFFFF : 0xFFA0A0A0;
            g.drawString(f, "<", x + 3, y + 3, hover ? 0xFFFFFF80 : c, true);
            g.drawString(f, ">", x + w - 8, y + 3, hover ? 0xFFFFFF80 : c, true);
            TextFit.drawCentered(g, f, s, x + 10, y + 3, w - 20, c, true, mx, my);
        }

        @Override
        boolean click(double mx, double my, int button) {
            if (!active || options.size() < 2 || (button != 0 && button != 1)) {
                return false;
            }
            sound();
            boolean back = button == 1 || mx < x + 12;
            pick.accept(Math.floorMod(index + (back ? -1 : 1), options.size()));
            return true;
        }
    }

    /**
     * A text field. The object (and its EditBox) is kept by the screen across page rebuilds under its id, so the
     * caret, focus and typed-but-not-applied text survive a sync. A field the user edited stays "dirty" (not
     * overwritten by syncs) until the form is applied.
     */
    static final class Field extends W {
        final String id;
        final EditBox box;
        boolean dirty;
        private boolean setting;
        @Nullable
        Runnable onEnter;
        @Nullable
        private Component hint;
        private int hintW = -1;

        Field(Font f, String id) {
            super(0, 0, 10, 14);
            this.id = id;
            this.box = new EditBox(f, 0, 0, 10, 14, Component.empty());
            box.setResponder(s -> {
                if (!setting) {
                    dirty = true;
                }
            });
        }

        /** Shows the server value unless the user is editing. */
        void offer(String value) {
            if (!dirty && !box.isFocused() && !box.getValue().equals(value)) {
                force(value);
            }
        }

        void force(String value) {
            setting = true;
            Predicate<String> any = s -> true;
            box.setFilter(any);
            box.setValue(value);
            setting = false;
        }

        String value() {
            return box.getValue().strip();
        }

        Field masked() {
            box.setFormatter((s, i) -> FormattedCharSequence.forward("*".repeat(s.length()), Style.EMPTY));
            return this;
        }

        Field hint(Component hint) {
            this.hint = hint;
            return this;
        }

        Field enter(Runnable r) {
            onEnter = r;
            return this;
        }

        @Override
        void render(GuiGraphics g, Font f, int mx, int my) {
            box.setX(x);
            box.setY(y);
            box.setWidth(w);
            box.setHeight(h);
            if (hint != null && hintW != w) {
                hintW = w;
                TextFit.hint(box, f, hint);
            }
            box.render(g, mx, my, 0f);
        }

        @Override
        boolean click(double mx, double my, int button) {
            return box.mouseClicked(mx, my, button);
        }
    }

    /** A simple table: header, rows (text cells, LED cells), optional selection and a remove "x" per row. */
    static final class Table extends W {
        static final int RH = 11;
        final Component[] head;
        final int[] cols;
        final List<String[]> rows;
        int selected = -1;
        @Nullable
        IntConsumer onSelect;
        @Nullable
        IntConsumer onRemove;
        IntPredicate removable = i -> true;
        @Nullable
        List<Integer> colors;
        @Nullable
        Component empty;

        Table(int x, int y, int w, Component[] head, int[] cols, List<String[]> rows) {
            super(x, y, w, 12 + Math.max(1, rows.size()) * RH);
            this.head = head;
            this.cols = cols;
            this.rows = rows;
        }

        Table select(int sel, IntConsumer on) {
            selected = sel;
            onSelect = on;
            return this;
        }

        Table remove(IntConsumer on, IntPredicate can) {
            onRemove = on;
            removable = can;
            return this;
        }

        /** Room for the text of column c (the last one leaves space for the remove "x"). */
        private int cellW(int c) {
            int start = 2;
            for (int i = 0; i < c; i++) {
                start += cols[i];
            }
            int right = w - (onRemove != null ? 11 : 2);
            return Math.max(4, Math.min(cols[c] - 3, right - start));
        }

        private boolean canRemove(int i, Font f) {
            return onRemove != null && removable.test(i);
        }

        @Override
        void render(GuiGraphics g, Font f, int mx, int my) {
            g.fill(x, y, x + w, y + 11, 0x40000000);
            int cx = x + 2;
            for (int c = 0; c < head.length && c < cols.length; c++) {
                TextFit.draw(g, f, head[c], cx, y + 2, cellW(c), 0xFF303030, false, mx, my);
                cx += cols[c];
            }
            g.fill(x, y + h, x + w, y + h + 1, 0x40000000);
            if (rows.isEmpty()) {
                TextFit.draw(g, f, empty != null ? empty : DeviceScreen.tr("none"), x + 4, y + 13, w - 6, GREY, false,
                        mx, my);
                return;
            }
            for (int r = 0; r < rows.size(); r++) {
                int ry = y + 12 + r * RH;
                boolean hover = mx >= x && mx < x + w && my >= ry && my < ry + RH;
                if (r == selected) {
                    g.fill(x, ry, x + w, ry + RH, 0x503F6FB5);
                } else if (hover && onSelect != null) {
                    g.fill(x, ry, x + w, ry + RH, 0x20000000);
                } else if (r % 2 == 1) {
                    g.fill(x, ry, x + w, ry + RH, 0x10000000);
                }
                String[] row = rows.get(r);
                int color = colors != null && r < colors.size() ? colors.get(r) : TEXT;
                cx = x + 2;
                for (int c = 0; c < row.length && c < cols.length; c++) {
                    String cell = row[c] == null ? "" : row[c];
                    if (!cell.isEmpty() && cell.charAt(0) == LED) {
                        led(g, cx, ry + 2, ledColor(cell.length() > 1 ? cell.charAt(1) : 'o'));
                    } else {
                        TextFit.draw(g, f, Component.literal(cell), cx, ry + 2, cellW(c), color, false, mx, my);
                    }
                    cx += cols[c];
                }
                if (canRemove(r, f)) {
                    boolean hx = hover && mx >= x + w - 10;
                    g.drawString(f, "x", x + w - 8, ry + 1, hx ? BAD : 0xFF9A4A4A, false);
                }
            }
        }

        @Override
        boolean click(double mx, double my, int button) {
            if (button != 0 || my < y + 12) {
                return false;
            }
            int r = (int) ((my - y - 12) / RH);
            if (r < 0 || r >= rows.size()) {
                return false;
            }
            if (onRemove != null && removable.test(r) && mx >= x + w - 10) {
                if (!(Minecraft.getInstance().screen instanceof DeviceScreen ds) || ds.canEdit()) {
                    sound();
                    onRemove.accept(r);
                }
                return true;
            }
            if (onSelect != null) {
                sound();
                onSelect.accept(r);
                return true;
            }
            return false;
        }
    }

    /** A level bar 0..max. */
    static final class Bar extends W {
        final int value;
        final int max;
        final int color;

        Bar(int x, int y, int w, int h, int value, int max, int color) {
            super(x, y, w, h);
            this.value = value;
            this.max = max;
            this.color = color;
        }

        @Override
        void render(GuiGraphics g, Font f, int mx, int my) {
            g.fill(x, y, x + w, y + h, 0xFF303030);
            g.fill(x + 1, y + 1, x + w - 1, y + h - 1, 0xFF8B8B8B);
            int fw = max <= 0 ? 0 : (w - 2) * Mth.clamp(value, 0, max) / max;
            g.fill(x + 1, y + 1, x + 1 + fw, y + h - 1, color);
        }
    }

    /** Free drawing (icons, big numbers, LEDs). */
    static final class Draw extends W {
        interface Painter {
            void paint(GuiGraphics g, Font f, int x, int y);
        }

        final Painter painter;

        Draw(int x, int y, int w, int h, Painter painter) {
            super(x, y, w, h);
            this.painter = painter;
        }

        @Override
        void render(GuiGraphics g, Font f, int mx, int my) {
            painter.paint(g, f, x, y);
        }
    }

    static void item(GuiGraphics g, ItemStack stack, int x, int y, float scale) {
        g.pose().pushPose();
        g.pose().translate(x, y, 0);
        g.pose().scale(scale, scale, 1f);
        g.renderItem(stack, 0, 0);
        g.pose().popPose();
    }

    /** The console of the CLI tab: wrapped output, bottom-anchored, scrollable with the wheel. */
    static final class Console extends W {
        final DeviceScreens.ConsoleState state;
        private List<FormattedCharSequence> wrapped = List.of();
        private List<Integer> wrappedColors = List.of();
        private int builtVersion = -1;
        private int builtWidth = -1;

        Console(int x, int y, int w, int h, DeviceScreens.ConsoleState state) {
            super(x, y, w, h);
            this.state = state;
        }

        private void wrap(Font f) {
            if (builtVersion == state.version && builtWidth == w) {
                return;
            }
            List<FormattedCharSequence> out = new ArrayList<>();
            List<Integer> colors = new ArrayList<>();
            for (DeviceScreens.ConsoleLine l : state.lines) {
                List<FormattedCharSequence> parts = l.text().isEmpty()
                        ? List.of(FormattedCharSequence.EMPTY) : f.split(Component.literal(l.text()), w - 8);
                for (FormattedCharSequence p : parts) {
                    out.add(p);
                    colors.add(l.color());
                }
            }
            wrapped = out;
            wrappedColors = colors;
            builtVersion = state.version;
            builtWidth = w;
        }

        private int visible() {
            return (h - 6) / 9;
        }

        @Override
        void render(GuiGraphics g, Font f, int mx, int my) {
            wrap(f);
            g.fill(x, y, x + w, y + h, 0xFF101418);
            g.fill(x, y, x + w, y + 1, 0xFF303840);
            int vis = visible();
            int maxScroll = Math.max(0, wrapped.size() - vis);
            state.scroll = Mth.clamp(state.scroll, 0, maxScroll);
            int end = wrapped.size() - state.scroll;
            int start = Math.max(0, end - vis);
            int yy = y + 3 + (vis - (end - start)) * 9;
            for (int i = start; i < end; i++) {
                g.drawString(f, wrapped.get(i), x + 4, yy, wrappedColors.get(i), false);
                yy += 9;
            }
            if (maxScroll > 0) {
                int barH = Math.max(8, (h - 2) * vis / wrapped.size());
                int barY = y + 1 + (h - 2 - barH) * (maxScroll - state.scroll) / maxScroll;
                g.fill(x + w - 3, barY, x + w - 1, barY + barH, 0xFF707880);
            }
        }

        @Override
        boolean scroll(double mx, double my, double delta) {
            state.scroll += delta > 0 ? 3 : -3;
            state.scroll = Math.max(0, state.scroll);
            return true;
        }
    }
}
