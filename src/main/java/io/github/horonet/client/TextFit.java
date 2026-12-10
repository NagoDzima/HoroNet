package io.github.horonet.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * Shared helpers that keep text inside its box: ellipsize ("…") with the full text as a hover tooltip, or shrink a
 * short label (buttons, tabs) a little before clipping it. Ukrainian strings are often much longer than English
 * ones, so every fixed-width spot in the HoroNet screens draws its text through here.
 */
public final class TextFit {
    public static final String ELLIPSIS = "…";
    /** Smallest scale a button / tab label may shrink to before it is clipped. */
    public static final float MIN_SCALE = 0.75f;

    private TextFit() {}

    /** The string itself when it fits, otherwise its longest prefix that fits together with "…". */
    public static String clip(Font f, String s, int w) {
        if (w <= 0) {
            return "";
        }
        if (f.width(s) <= w) {
            return s;
        }
        int ew = f.width(ELLIPSIS);
        if (w <= ew) {
            return f.plainSubstrByWidth(s, w);
        }
        return f.plainSubstrByWidth(s, w - ew).stripTrailing() + ELLIPSIS;
    }

    /** {@link #clip(Font, String, int)} for a component (keeps its top-level style). */
    public static Component clip(Font f, Component c, int w) {
        if (f.width(c) <= w) {
            return c;
        }
        return Component.literal(clip(f, c.getString(), w)).withStyle(c.getStyle());
    }

    /**
     * Draws text clipped to {@code w}; when it was clipped and the mouse (same coordinates as x/y) is over it, the
     * full text becomes the screen's tooltip. Returns the drawn width.
     */
    public static int draw(GuiGraphics g, Font f, Component c, int x, int y, int w, int color, boolean shadow,
            int mx, int my) {
        int full = f.width(c);
        if (full <= w) {
            g.drawString(f, c, x, y, color, shadow);
            return full;
        }
        Component shown = clip(f, c, w);
        g.drawString(f, shown, x, y, color, shadow);
        int sw = f.width(shown);
        if (mx >= x && mx < x + Math.max(sw, 1) && my >= y - 1 && my < y + 9) {
            tooltip(c);
        }
        return sw;
    }

    /** Without hover tooltip. */
    public static int draw(GuiGraphics g, Font f, Component c, int x, int y, int w, int color, boolean shadow) {
        return draw(g, f, c, x, y, w, color, shadow, Integer.MIN_VALUE, Integer.MIN_VALUE);
    }

    /**
     * A label centred in [x, x + w): drawn as is when it fits, shrunk down to {@link #MIN_SCALE} when that is
     * enough, clipped otherwise (full text as tooltip on hover). {@code y} is the top of a 9 px line.
     */
    public static void drawCentered(GuiGraphics g, Font f, Component c, int x, int y, int w, int color,
            boolean shadow, int mx, int my) {
        drawShrunk(g, f, c, x, y, w, color, shadow, mx, my, true);
    }

    /** Like {@link #drawCentered} but left-aligned. */
    public static void drawShrunk(GuiGraphics g, Font f, Component c, int x, int y, int w, int color,
            boolean shadow, int mx, int my) {
        drawShrunk(g, f, c, x, y, w, color, shadow, mx, my, false);
    }

    private static void drawShrunk(GuiGraphics g, Font f, Component c, int x, int y, int w, int color,
            boolean shadow, int mx, int my, boolean center) {
        int full = f.width(c);
        if (full <= w) {
            g.drawString(f, c, center ? x + (w - full) / 2 : x, y, color, shadow);
            return;
        }
        float scale = Math.max(MIN_SCALE, w / (float) full);
        Component shown = full * scale <= w ? c : clip(f, c, (int) (w / scale));
        float sw = f.width(shown) * scale;
        g.pose().pushPose();
        g.pose().translate(center ? x + (w - sw) / 2f : x, y + (9 - 9 * scale) / 2f, 0);
        g.pose().scale(scale, scale, 1f);
        g.drawString(f, shown, 0, 0, color, shadow);
        g.pose().popPose();
        if (shown != c && mx >= x && mx < x + w && my >= y - 2 && my < y + 10) {
            tooltip(c);
        }
    }

    /** An EditBox placeholder that never runs past the box (vanilla draws hints unclipped). */
    public static void hint(EditBox box, Font f, Component hint) {
        box.setHint(clip(f, hint, box.getInnerWidth()));
    }

    /** Sets the tooltip of the current screen for this frame (drawn after everything else, in screen space). */
    public static void tooltip(Component c) {
        Screen s = Minecraft.getInstance().screen;
        if (s != null) {
            s.setTooltipForNextRenderPass(c);
        }
    }
}
