package io.github.horonet.client;

import com.mojang.blaze3d.systems.RenderSystem;
import io.github.horonet.HoroNet;
import io.github.horonet.mixin.AbstractContainerScreenAccessor;
import io.github.horonet.mixin.MouseHandlerAccessor;
import io.github.horonet.network.PinActionPayload;
import io.github.horonet.network.SlotView;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.annotation.Nullable;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.gui.screens.recipebook.RecipeUpdateListener;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ScreenEvent;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL11;

/**
 * Your own screen:
 * <ul>
 *   <li>pinned windows appear as creative-style tabs on top of the open window; click a tab to switch;</li>
 *   <li>drag a tab (or a docked window by its title bar) to the left or right of the main window to dock it
 *       there (docks are columns, the drop position follows the cursor height); drag it onto the main window
 *       to turn it back into a tab. While dragging, everything already slides to where it would be;</li>
 *   <li>the pin button above the window pins / unpins the block you have open;</li>
 *   <li>the x of a docked window, or the pin button, unpins it.</li>
 * </ul>
 */
@EventBusSubscriber(modid = HoroNet.MODID, value = Dist.CLIENT)
public final class ScreenHandler {
    private static final int TITLE_BAR = 14;
    private static final int TEXT = 0xFF404040;

    /** What is drawn this frame (the real layout, or a preview while dragging over a free spot). */
    @Nullable private static WindowLayout.Frame frame;
    /** The real layout, without preview. */
    @Nullable private static WindowLayout.Frame baseFrame;
    /** We moved the open window away from where vanilla put it (so we must bring it back later). */
    private static boolean movedByUs;
    /** Animated on-screen position of every cell key, so windows slide instead of jumping. */
    private static final Map<Long, float[]> ANIM = new HashMap<>();
    private static final boolean EMI_LOADED = net.neoforged.fml.ModList.get().isLoaded("emi");
    private static long lastFrameNanos;
    /** The screen whose background hook drew our windows this frame (null: it did not run). */
    @Nullable private static Screen paintedFor;
    /** Per screen class: must our windows be drawn at the very end (see {@link #latePaint})? */
    private static final Map<Class<?>, Boolean> LATE = new HashMap<>();

    private enum Press { NONE, TAB, STATIC_TITLE, ACTIVE_TITLE }

    private static Press press = Press.NONE;
    private static long pressPin;
    private static double pressX;
    private static double pressY;
    private static boolean dragging;
    /** The last mouse press was handled by us (so its release must not reach vanilla as a "throw"). */
    private static boolean consumedPress;
    private static double curX;
    private static double curY;
    private static int dragW;
    private static int dragH;
    /** While dragging: where the window would go if dropped now, and whether there is room for it there. */
    @Nullable private static WindowLayout.Target dragTarget;
    private static boolean targetOk;

    @Nullable private static double[] pendingCursor;
    private static long pendingCursorTime;

    private ScreenHandler() {}

    // ------------------------------------------------------------------ helpers

    @Nullable
    private static AbstractContainerScreen<?> windowed(Screen screen) {
        // Creative has its own tabs; owo-lib screens (Oritech...) lay out their own panel and cannot be moved
        // safely; the Window Manager has its own layout. All of those stay exactly as their mod made them.
        if (screen instanceof AbstractContainerScreen<?> s && !(screen instanceof CreativeModeInventoryScreen)
                && !(screen instanceof ManagerScreen) && !latePaint(s)) {
            return s;
        }
        return null;
    }

    private static AbstractContainerScreenAccessor acc(AbstractContainerScreen<?> s) {
        return (AbstractContainerScreenAccessor) s;
    }

    @Nullable
    private static WindowLayout.Frame frameFor(Screen s) {
        return frame != null && frame.screen == s ? frame : null;
    }

    private static boolean insideActive(AbstractContainerScreen<?> s, double mx, double my) {
        AbstractContainerScreenAccessor a = acc(s);
        return mx >= a.horonet$getLeftPos() && my >= a.horonet$getTopPos()
                && mx < a.horonet$getLeftPos() + a.horonet$getImageWidth()
                && my < a.horonet$getTopPos() + a.horonet$getImageHeight();
    }

    private static boolean recipeBookOpen(AbstractContainerScreen<?> s) {
        return s instanceof RecipeUpdateListener r && r.getRecipeBookComponent().isVisible();
    }

    /** Moves the open window together with all its buttons. */
    private static void moveActive(AbstractContainerScreen<?> s, int dx, int dy) {
        if (dx == 0 && dy == 0) {
            return;
        }
        AbstractContainerScreenAccessor a = acc(s);
        a.horonet$setLeftPos(a.horonet$getLeftPos() + dx);
        a.horonet$setTopPos(a.horonet$getTopPos() + dy);
        for (GuiEventListener child : s.children()) {
            if (child instanceof AbstractWidget widget) {
                widget.setX(widget.getX() + dx);
                widget.setY(widget.getY() + dy);
            }
        }
    }

    private static int[] pinButton(AbstractContainerScreen<?> s) {
        AbstractContainerScreenAccessor a = acc(s);
        int left = a.horonet$getLeftPos();
        int top = a.horonet$getTopPos();
        int w = a.horonet$getImageWidth();
        if (top >= 13) {
            return new int[] {left + w - 16, top - 12, 14, 13};
        }
        return new int[] {left + w + 1, top + 2, 14, 13};
    }

    private static boolean in(int[] r, double mx, double my) {
        return mx >= r[0] && my >= r[1] && mx < r[0] + r[2] && my < r[1] + r[3];
    }

    private static void click() {
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1f));
    }

    /** Current (animated) top-left corner of a cell. */
    private static int[] pos(long key, int[] target) {
        float[] p = ANIM.get(key);
        return p == null ? new int[] {target[0], target[1]} : new int[] {Math.round(p[0]), Math.round(p[1])};
    }

    @Nullable
    private static PinnedWindow staticWindow(WindowLayout.Frame f, long key) {
        if (key == f.activeKey) {
            return null;
        }
        return key == WindowLayout.MAIN ? f.mainStatic : ClientPins.PINS.get(key);
    }

    /** Read-only window under the mouse, with its on-screen position. */
    @Nullable
    private static Object[] staticAt(WindowLayout.Frame f, double mx, double my) {
        for (Map.Entry<Long, int[]> e : f.rects.entrySet()) {
            PinnedWindow w = staticWindow(f, e.getKey());
            if (w == null) {
                continue;
            }
            int[] p = pos(e.getKey(), e.getValue());
            if (mx >= p[0] && my >= p[1] && mx < p[0] + w.width() && my < p[1] + w.height()) {
                return new Object[] {w, p};
            }
        }
        return null;
    }

    @Nullable
    private static WindowLayout.Tab tabAt(WindowLayout.Frame f, double mx, double my) {
        for (WindowLayout.Tab t : f.tabs) {
            // the visible part of a tab is above the window edge
            if (mx >= t.x() && mx < t.x() + WindowLayout.TAB_W && my >= t.y() && my < t.y() + WindowLayout.TAB_H) {
                return t;
            }
        }
        return null;
    }

    private static Component tabTitle(AbstractContainerScreen<?> s, long pinId) {
        if (pinId == ClientPins.INVENTORY) {
            return Component.translatable("container.inventory");
        }
        PinnedWindow w = ClientPins.PINS.get(pinId);
        if (w != null && !w.snapshot.title().getString().isEmpty()) {
            return w.snapshot.title();
        }
        if (pinId == ClientPins.activePinId) {
            return s.getTitle();
        }
        ItemStack icon = ClientPins.icon(pinId);
        return icon.is(net.minecraft.world.item.Items.CHEST) ? Component.translatable("horonet.pinned") : icon.getHoverName();
    }

    /**
     * Is this point on our UI: a read-only window, a tab, the pin button, or a gap inside the window group?
     * Used so that vanilla never treats a click there as "outside the window" (which throws the carried item).
     */
    public static boolean coversPoint(AbstractContainerScreen<?> s, double mx, double my) {
        if (windowed(s) == null) {
            return false;
        }
        if (ClientPins.pinnable && in(pinButton(s), mx, my)) {
            return true;
        }
        WindowLayout.Frame f = frameFor(s);
        if (f == null || !f.managed) {
            return false;
        }
        if (tabAt(f, mx, my) != null || staticAt(f, mx, my) != null) {
            return true;
        }
        if (f.rects.size() <= 1 && f.tabs.isEmpty()) {
            return false;
        }
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE;
        for (int[] r : f.rects.values()) {
            minX = Math.min(minX, r[0]);
            minY = Math.min(minY, r[1]);
            maxX = Math.max(maxX, r[0] + r[2]);
            maxY = Math.max(maxY, r[1] + r[3]);
        }
        if (!f.tabs.isEmpty()) {
            minY = Math.min(minY, f.tabs.get(0).y());
        }
        return mx >= minX && my >= minY && mx < maxX && my < maxY;
    }

    // ------------------------------------------------------------------ for JEI / EMI

    /** Rectangles JEI / EMI must keep clear: read-only windows, the tab bar and the pin button. */
    public static List<int[]> exclusionAreas() {
        List<int[]> out = new ArrayList<>();
        Minecraft mc = Minecraft.getInstance();
        WindowLayout.Frame f = mc.screen != null ? frameFor(mc.screen) : null;
        if (f == null || !f.managed) {
            return out;
        }
        for (Map.Entry<Long, int[]> e : f.rects.entrySet()) {
            if (e.getKey() != f.activeKey) {
                out.add(e.getValue().clone());
            }
        }
        if (!f.tabs.isEmpty()) {
            WindowLayout.Tab first = f.tabs.get(0);
            out.add(new int[] {first.x(), first.y(), f.tabs.size() * WindowLayout.TAB_STEP, WindowLayout.TAB_H});
        }
        if (ClientPins.pinnable && mc.screen instanceof AbstractContainerScreen<?> s) {
            out.add(pinButton(s));
        }
        return out;
    }

    // ------------------------------------------------------------------ screen lifecycle

    @SubscribeEvent
    public static void onInit(ScreenEvent.Init.Post event) {
        if (EMI_LOADED && event.getScreen() instanceof AbstractContainerScreen<?>) {
            io.github.horonet.compat.emi.EmiPull.install(); // cheap; re-wraps after EMI reloads
        }
        restoreCursor();
        consumedPress = false;
        cancelPress();
        movedByUs = false; // vanilla just placed the window from scratch
    }

    @SubscribeEvent
    public static void onClosing(ScreenEvent.Closing event) {
        cancelPress();
    }

    private static void restoreCursor() {
        if (pendingCursor == null) {
            return;
        }
        double[] c = pendingCursor;
        pendingCursor = null;
        if (System.currentTimeMillis() - pendingCursorTime > 1500) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        GLFW.glfwSetCursorPos(mc.getWindow().getWindow(), c[0], c[1]);
        ((MouseHandlerAccessor) mc.mouseHandler).horonet$setXpos(c[0]);
        ((MouseHandlerAccessor) mc.mouseHandler).horonet$setYpos(c[1]);
    }

    static void reset() {
        frame = null;
        baseFrame = null;
        ANIM.clear();
        cancelPress();
    }

    // ------------------------------------------------------------------ layout + animation (before the screen renders)

    @SubscribeEvent
    public static void onRenderPre(ScreenEvent.Render.Pre event) {
        AbstractContainerScreen<?> s = windowed(event.getScreen());
        if (s == null) {
            return;
        }
        ClientPins.refresh();
        if (press != Press.NONE && pressPin != ClientPins.INVENTORY && !ClientPins.PINS.containsKey(pressPin)) {
            cancelPress(); // the window was unpinned while you held it
        }
        AbstractContainerScreenAccessor a = acc(s);
        int left = a.horonet$getLeftPos();
        int top = a.horonet$getTopPos();
        int iw = a.horonet$getImageWidth();
        int ih = a.horonet$getImageHeight();

        long now = System.nanoTime();
        float dt = lastFrameNanos == 0 ? 1f : Math.min(1f, (now - lastFrameNanos) / 1.0e9f);
        lastFrameNanos = now;
        float t = 1f - (float) Math.exp(-dt * 16f);

        WindowLayout.Frame base = WindowLayout.build(s, iw, ih, null);
        baseFrame = base;
        WindowLayout.Frame f = base;
        if (dragging) {
            // live preview: everything already moves to where it would be after dropping here
            if (dragTarget != null) {
                WindowLayout.Frame preview = WindowLayout.preview(s, iw, ih, pressPin, dragTarget, null);
                targetOk = WindowLayout.landed(preview, pressPin, dragTarget);
                if (targetOk) {
                    f = preview;
                }
            }
        }
        frame = f;

        if (!f.managed) {
            // nothing pinned any more: glide the window back to where vanilla wants it
            if (movedByUs && !recipeBookOpen(s)) {
                int cx = (s.width - iw) / 2;
                int cy = (s.height - ih) / 2;
                float[] p = ANIM.computeIfAbsent(WindowLayout.MAIN, k -> new float[] {left, top});
                p[0] += (cx - p[0]) * t;
                p[1] += (cy - p[1]) * t;
                if (Math.abs(cx - p[0]) < 0.5f && Math.abs(cy - p[1]) < 0.5f) {
                    p[0] = cx;
                    p[1] = cy;
                }
                moveActive(s, Math.round(p[0]) - left, Math.round(p[1]) - top);
                if (Math.round(p[0]) == cx && Math.round(p[1]) == cy) {
                    movedByUs = false;
                    ANIM.clear();
                }
            } else {
                ANIM.clear();
            }
            return;
        }

        ANIM.keySet().retainAll(f.rects.keySet());
        for (Map.Entry<Long, int[]> e : f.rects.entrySet()) {
            int[] r = e.getValue();
            float[] p = ANIM.get(e.getKey());
            if (p == null) {
                if (e.getKey() == f.activeKey) {
                    p = new float[] {left, top}; // start from where the window is now
                    ANIM.put(e.getKey(), p);
                } else {
                    ANIM.put(e.getKey(), new float[] {r[0], r[1]});
                    continue;
                }
            }
            p[0] += (r[0] - p[0]) * t;
            p[1] += (r[1] - p[1]) * t;
            if (Math.abs(r[0] - p[0]) < 0.5f && Math.abs(r[1] - p[1]) < 0.5f) {
                p[0] = r[0];
                p[1] = r[1];
            }
        }

        // put the real window where the layout wants it (done before render, so background and slots agree)
        if (!recipeBookOpen(s)) {
            int[] target = f.rects.get(f.activeKey);
            if (target != null) {
                int[] p = pos(f.activeKey, target);
                int dx = p[0] - left;
                int dy = p[1] - top;
                if (dx != 0 || dy != 0) {
                    moveActive(s, dx, dy);
                    movedByUs = true;
                }
            }
        }
    }

    // ------------------------------------------------------------------ drawing (called from the mixin)

    /**
     * Screens that draw their own UI after the window background (owo-lib, used by Oritech and others) can cover
     * the whole screen with it, which hid our windows while they still took clicks. For those our windows and
     * tabs are drawn at the very end instead (they never overlap the open window, so nothing is hidden).
     */
    private static boolean latePaint(Screen s) {
        return LATE.computeIfAbsent(s.getClass(), c -> {
            for (Class<?> k = c; k != null && k != AbstractContainerScreen.class; k = k.getSuperclass()) {
                if (k.getName().startsWith("io.wispforest.owo.")) {
                    return true;
                }
            }
            return false;
        });
    }

    /** Behind the open window: read-only windows and the inactive tabs. */
    public static void beforeWindowBackground(AbstractContainerScreen<?> s, GuiGraphics g, int mx, int my) {
        if (windowed(s) == null) {
            return;
        }
        paintedFor = s;
        if (latePaint(s)) {
            return; // drawn in onRenderPost instead
        }
        paintWindows(s, g, mx, my, false);
    }

    /** Our read-only windows and the inactive tabs. late = drawn on top of a finished screen (tabs clipped). */
    private static void paintWindows(AbstractContainerScreen<?> s, GuiGraphics g, int mx, int my, boolean late) {
        WindowLayout.Frame f = frameFor(s);
        if (f == null || !f.managed) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        boolean overActive = insideActive(s, mx, my);
        Object[] hovered = overActive || dragging ? null : staticAt(f, mx, my);

        for (Map.Entry<Long, int[]> e : f.rects.entrySet()) {
            PinnedWindow w = staticWindow(f, e.getKey());
            if (w == null || w.layout == null) {
                continue;
            }
            int[] p = pos(e.getKey(), e.getValue());
            boolean hover = hovered != null && hovered[0] == w;
            g.pose().pushPose();
            g.pose().translate(p[0], p[1], 0f);
            PanelPainter.draw(g, w.layout, w.snapshot, mc.font);
            if (hover) { // vanilla-like slot highlight
                SlotView sv = w.slotAt(mx - p[0] + w.x, my - p[1] + w.y);
                if (sv != null && !sv.playerInv() && w.id != ClientPins.INVENTORY) {
                    g.pose().pushPose();
                    g.pose().translate(0f, 0f, 300f);
                    g.fill(sv.x(), sv.y(), sv.x() + 16, sv.y() + 16, 0x80FFFFFF);
                    g.pose().popPose();
                }
            }
            if (e.getKey() != WindowLayout.MAIN) { // docked windows get a close button
                boolean overClose = hover && w.inCloseButton(mx - p[0] + w.x, my - p[1] + w.y);
                g.drawString(mc.font, "x", w.width() - 10, 4, overClose ? 0xFFAA0000 : TEXT, false);
            }
            g.pose().popPose();
            if (w.id == ClientPins.INVENTORY && mc.player != null && w.layout.kind == Layout.Kind.INVENTORY) {
                // the read-only inventory shows you, like the real one (instead of an empty black box)
                InventoryScreen.renderEntityInInventoryFollowsMouse(g, p[0] + 26, p[1] + 8, p[0] + 75, p[1] + 78,
                        30, 0.0625f, mx, my, mc.player);
            }
            if (hover) {
                g.renderOutline(p[0] - 1, p[1] - 1, w.width() + 2, w.height() + 2, 0xFFFFFFFF);
            }
            float flash = ClientPull.flash(w.id);
            if (flash > 0f) {
                int a = (int) (flash * 0xFF) << 24;
                g.renderOutline(p[0] - 1, p[1] - 1, w.width() + 2, w.height() + 2, a | 0xFFD040);
                g.renderOutline(p[0] - 2, p[1] - 2, w.width() + 4, w.height() + 4, a | 0xFFD040);
            }
            // items of this window must not show through whatever is drawn next
            g.flush();
            RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
        }

        if (late) {
            // on top of the screen the inactive tabs must still look tucked behind the window: clip at its top
            int windowTop = f.activeKey == WindowLayout.MAIN
                    ? acc(s).horonet$getTopPos()
                    : pos(WindowLayout.MAIN, f.mainRect)[1];
            g.enableScissor(0, 0, s.width, Math.max(0, windowTop));
        }
        for (WindowLayout.Tab t : f.tabs) {
            if (!t.selected()) {
                drawTab(g, t, !dragging && tabAt(f, mx, my) == t);
            }
        }
        if (late) {
            g.disableScissor();
        }
        g.flush();
        RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
    }

    /** On top of the window edge: the selected tab, exactly like the creative inventory. */
    public static void afterWindowBackground(AbstractContainerScreen<?> s, GuiGraphics g, int mx, int my) {
        if (windowed(s) == null || latePaint(s)) {
            return;
        }
        WindowLayout.Frame f = frameFor(s);
        if (f == null || !f.managed) {
            return;
        }
        for (WindowLayout.Tab t : f.tabs) {
            if (t.selected()) {
                drawTab(g, t, false);
            }
        }
    }

    /**
     * Vanilla-styled tab. The selected one is light grey and flows into the window frame below it;
     * the others are a bit lower, darker and sit behind the window (lighter on hover).
     */
    private static void drawTab(GuiGraphics g, WindowLayout.Tab t, boolean hover) {
        drawTab(g, t, hover, true);
    }

    /** {@code markUnpinned}: draw tabs of blocks that are not pinned faded (pin tabs only). */
    static void drawTab(GuiGraphics g, WindowLayout.Tab t, boolean hover, boolean markUnpinned) {
        final int black = 0xFF000000;
        final int white = 0xFFFFFFFF;
        final int shadow = 0xFF555555;
        int x = t.x();
        int w = WindowLayout.TAB_W;
        if (t.selected()) {
            int y = t.y();
            int bottom = y + WindowLayout.TAB_H + 3; // reaches over the window's top border
            g.fill(x + 2, y, x + w - 2, y + 1, black);
            g.fill(x + 1, y + 1, x + 2, y + 2, black);
            g.fill(x + w - 2, y + 1, x + w - 1, y + 2, black);
            g.fill(x, y + 2, x + 1, bottom - 3, black);
            g.fill(x + w - 1, y + 2, x + w, bottom - 3, black);
            g.fill(x + 1, y + 2, x + w - 1, bottom, 0xFFC6C6C6);
            g.fill(x + 2, y + 1, x + w - 2, y + 2, 0xFFC6C6C6);
            g.fill(x + 2, y + 1, x + w - 3, y + 3, white);
            g.fill(x + 1, y + 2, x + 3, bottom, white);
            g.fill(x + w - 3, y + 3, x + w - 1, bottom - 3, shadow);
            g.renderItem(ClientPins.icon(t.pinId()), x + 4, y + 3);
        } else {
            int y = t.y() + (hover ? 1 : 3); // lifts a little under the mouse
            int bottom = t.y() + WindowLayout.TAB_H + 2; // tucked behind the window
            int bg = hover ? 0xFFB4B4B4 : 0xFF9C9C9C;
            g.fill(x + 2, y, x + w - 2, y + 1, black);
            g.fill(x + 1, y + 1, x + 2, y + 2, black);
            g.fill(x + w - 2, y + 1, x + w - 1, y + 2, black);
            g.fill(x, y + 2, x + 1, bottom, black);
            g.fill(x + w - 1, y + 2, x + w, bottom, black);
            g.fill(x + 1, y + 2, x + w - 1, bottom, bg);
            g.fill(x + 2, y + 1, x + w - 2, y + 2, bg);
            g.fill(x + 2, y + 1, x + w - 3, y + 2, hover ? 0xFFE0E0E0 : 0xFFC6C6C6);
            g.fill(x + 1, y + 2, x + 2, bottom, hover ? 0xFFE0E0E0 : 0xFFC6C6C6);
            g.fill(x + w - 2, y + 2, x + w - 1, bottom, 0xFF6E6E6E);
            g.renderItem(ClientPins.icon(t.pinId()), x + 4, y + 2);
        }
        if (markUnpinned && t.pinId() != ClientPins.INVENTORY && !ClientPins.PINS.containsKey(t.pinId())) {
            // not pinned: faded icon and a dashed top edge, so it never looks like a real tab
            int top = t.selected() ? t.y() : t.y() + 3;
            g.pose().pushPose();
            g.pose().translate(0f, 0f, 200f);
            g.fill(x + 3, top + 2, x + w - 3, top + 18, 0x70C6C6C6);
            for (int dx = 3; dx < w - 3; dx += 4) {
                g.fill(x + dx, top + 1, x + dx + 2, top + 2, 0xFF8B8B8B);
            }
            g.pose().popPose();
        }
        float flash = ClientPull.flash(t.pinId());
        if (flash > 0f) { // items were just taken from this window for a JEI / EMI recipe
            int a = (int) (flash * 0xA0) << 24;
            int top = t.selected() ? t.y() : t.y() + 3;
            g.pose().pushPose();
            g.pose().translate(0f, 0f, 200f);
            g.fill(x + 1, top + 1, x + w - 1, t.y() + WindowLayout.TAB_H, a | 0xFFD040);
            g.pose().translate(0f, 0f, 10f);
            HarvestArt.wheat(g, x + w - 10, top - 4, flash); // a little ear of wheat: "gathered from here"
            g.pose().popPose();
        }
    }

    /** On top of everything: pin button, snap zones while dragging, tooltips. */
    @SubscribeEvent
    public static void onRenderPost(ScreenEvent.Render.Post event) {
        AbstractContainerScreen<?> s = windowed(event.getScreen());
        if (s == null) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        GuiGraphics g = event.getGuiGraphics();
        int mx = event.getMouseX();
        int my = event.getMouseY();
        WindowLayout.Frame f = frameFor(s);

        // screens that cover our windows, or that never ran our background hook: draw them now, on top
        if (f != null && f.managed && (latePaint(s) || paintedFor != s)) {
            g.flush();
            RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
            paintWindows(s, g, mx, my, true);
            for (WindowLayout.Tab t : f.tabs) {
                if (t.selected()) {
                    drawTab(g, t, false);
                }
            }
            g.flush();
            RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
        }
        paintedFor = null;

        g.pose().pushPose();
        g.pose().translate(0f, 0f, 400f);

        if (ClientPins.pinnable && !dragging) {
            int[] r = pinButton(s);
            boolean hover = in(r, mx, my);
            drawPinButton(g, r, ClientPins.activePinned, hover);
            if (hover) {
                g.renderTooltip(mc.font, Component.translatable(
                        ClientPins.activePinned ? "horonet.unpin" : "horonet.pin"), mx, my);
                g.pose().popPose();
                return;
            }
        }

        if (dragging && f != null) {
            drawDrag(g, s, f);
            g.pose().popPose();
            return;
        }
        g.pose().popPose();

        if (f == null || !f.managed || !s.getMenu().getCarried().isEmpty()) {
            return;
        }
        WindowLayout.Tab tab = tabAt(f, mx, my);
        if (tab != null) {
            List<Component> lines = new ArrayList<>();
            lines.add(tabTitle(s, tab.pinId()));
            boolean temporary = tab.pinId() != ClientPins.INVENTORY && !ClientPins.PINS.containsKey(tab.pinId());
            if (temporary) {
                lines.add(Component.translatable("horonet.hint.not_pinned").withStyle(ChatFormatting.GRAY));
            } else if (!tab.selected()) {
                lines.add(Component.translatable("horonet.hint.open").withStyle(ChatFormatting.GRAY));
                if (tab.pinId() != ClientPins.INVENTORY) {
                    lines.add(Component.translatable("horonet.hint.drag").withStyle(ChatFormatting.GRAY));
                }
            }
            lines.add(Component.translatable("horonet.hint.keys", f.tabs.indexOf(tab) + 1)
                    .withStyle(ChatFormatting.DARK_GRAY));
            g.renderComponentTooltip(mc.font, lines, mx, my);
            return;
        }
        if (insideActive(s, mx, my)) {
            return;
        }
        Object[] hit = staticAt(f, mx, my);
        if (hit == null) {
            return;
        }
        PinnedWindow w = (PinnedWindow) hit[0];
        int[] p = (int[]) hit[1];
        double lx = mx - p[0] + w.x;
        double ly = my - p[1] + w.y;
        if (WindowLayout.isDocked(w.id) && w.inCloseButton(lx, ly)) {
            g.renderTooltip(mc.font, Component.translatable("horonet.unpin"), mx, my);
            return;
        }
        SlotView slot = w.slotAt(lx, ly);
        List<Component> lines = new ArrayList<>();
        if (slot != null && !slot.stack().isEmpty()) {
            lines.addAll(Screen.getTooltipFromItem(mc, slot.stack()));
            if (slot.transferable()) {
                lines.add(Component.translatable("horonet.hint.take").withStyle(ChatFormatting.DARK_GRAY));
                lines.add(Component.translatable("horonet.hint.shift").withStyle(ChatFormatting.DARK_GRAY));
            } else if (!slot.playerInv()) {
                lines.add(Component.translatable("horonet.hint.open").withStyle(ChatFormatting.DARK_GRAY));
            }
        } else if (ly - w.y < TITLE_BAR || slot == null) {
            lines.add(tabTitle(s, w.id));
            lines.add(Component.translatable("horonet.hint.open").withStyle(ChatFormatting.GRAY));
            if (w.id != ClientPins.INVENTORY && WindowLayout.isDocked(w.id)) {
                lines.add(Component.translatable("horonet.hint.drag_back").withStyle(ChatFormatting.GRAY));
            }
        }
        if (!lines.isEmpty()) {
            g.renderComponentTooltip(mc.font, lines, mx, my);
        }
    }

    /**
     * While dragging: the three places a window can go, as plain labelled areas (left of the main window,
     * right of it, the main window itself = back to tabs). The one under the cursor lights up, and the spot
     * where the window will land gets a gold frame; red if there is no room there.
     */
    private static void drawDrag(GuiGraphics g, AbstractContainerScreen<?> s, WindowLayout.Frame f) {
        Minecraft mc = Minecraft.getInstance();
        WindowLayout.Frame base = baseFrame != null ? baseFrame : f;
        int[] m = base.mainRect;
        int pulse = (int) (0x30 + 0x18 * Math.sin(System.currentTimeMillis() / 140.0));
        WindowLayout.Side side = dragTarget != null ? dragTarget.side() : null;
        boolean overTabs = dragTarget != null && side == null;
        int good = (pulse << 24) | 0x90C8FF;
        int bad = (pulse << 24) | 0xFF5050;

        // left and right docks: the whole area beside the main window
        int top = Math.max(13, m[1] - WindowLayout.TAB_SPACE);
        int bottom = m[1] + m[3];
        // keep clear of JEI / EMI at the screen edges
        int reserve = Math.min(io.github.horonet.Config.CLIENT.reservedSideSpace.get(), Math.max(0, m[0] - 40));
        boolean ok = dragTarget == null || targetOk;
        drawSideArea(g, mc, reserve, m[0] - WindowLayout.GAP, top, bottom, side == WindowLayout.Side.LEFT,
                ok ? good : bad, Component.translatable("horonet.dock.left"));
        drawSideArea(g, mc, m[0] + m[2] + WindowLayout.GAP, s.width - reserve, top, bottom,
                side == WindowLayout.Side.RIGHT, ok ? good : bad, Component.translatable("horonet.dock.right"));

        // the main window (and its tabs): back to the tabs
        if (WindowLayout.isDocked(pressPin) || overTabs) {
            int c = overTabs ? (pulse << 24) | 0xFFD070 : 0x10FFFFFF;
            g.fill(m[0], top, m[0] + m[2], bottom, c);
            g.renderOutline(m[0], top, m[2], bottom - top, overTabs ? 0xFFFFE0A0 : 0x40FFFFFF);
            Component label = Component.translatable("horonet.dock.tabs");
            TextFit.drawCentered(g, mc.font, label, m[0], top - 11, m[2], overTabs ? 0xFFFFE0A0 : 0xA0FFFFFF, true,
                    Integer.MIN_VALUE, Integer.MIN_VALUE);
        }

        // where it lands
        if (dragTarget != null && targetOk) {
            int[] r = f.rects.get(pressPin);
            if (r != null && side != null) {
                int[] p = pos(pressPin, r);
                g.renderOutline(p[0] - 2, p[1] - 2, r[2] + 4, r[3] + 4, 0xFFFFD070);
                g.renderOutline(p[0] - 1, p[1] - 1, r[2] + 2, r[3] + 2, 0xFFFFD070);
            }
            if (overTabs) {
                for (WindowLayout.Tab t : f.tabs) {
                    if (t.pinId() == pressPin) {
                        g.renderOutline(t.x() - 1, t.y() - 1, WindowLayout.TAB_W + 2, WindowLayout.TAB_H + 2, 0xFFFFD070);
                    }
                }
            }
        }

        // a small label that follows the cursor: what you are dragging, and how to cancel
        Component title = TextFit.clip(mc.font, tabTitle(s, pressPin), Math.max(40, s.width / 2));
        Component hint = !ok
                ? Component.translatable("horonet.dock.no_room").withStyle(ChatFormatting.RED)
                : Component.translatable("horonet.hint.cancel_drag");
        hint = TextFit.clip(mc.font, hint, s.width - 8);
        int w = 24 + mc.font.width(title) + 4;
        // the hint line under the box is kept on screen too
        int gx = Math.max(2, Math.min((int) curX + 8, s.width - Math.max(w, mc.font.width(hint) + 4) - 2));
        int gy = Math.min((int) curY + 6, s.height - 34);
        g.fill(gx, gy, gx + w, gy + 20, 0xC0101010);
        g.renderOutline(gx, gy, w, 20, ok ? 0xB0FFFFFF : 0xFFFF6060);
        g.renderItem(ClientPins.icon(pressPin), gx + 2, gy + 2);
        g.drawString(mc.font, title, gx + 22, gy + 6, 0xFFFFFFFF, true);
        g.drawString(mc.font, hint, gx + 2, gy + 23, 0xFFB0B0B0, true);
    }

    private static void drawSideArea(GuiGraphics g, Minecraft mc, int x0, int x1, int y0, int y1, boolean hot,
                                     int hotColor, Component label) {
        if (x1 - x0 < 8) {
            return;
        }
        g.fill(x0, y0, x1, y1, hot ? hotColor : 0x0CFFFFFF);
        if (hot) {
            g.renderOutline(x0, y0, x1 - x0, y1 - y0, 0x90FFFFFF);
        }
        TextFit.drawCentered(g, mc.font, label, x0, y0 - 11, x1 - x0, hot ? 0xFFFFFFFF : 0xA0FFFFFF, true,
                Integer.MIN_VALUE, Integer.MIN_VALUE);
    }

    private static void drawPinButton(GuiGraphics g, int[] r, boolean pinned, boolean hover) {
        int x = r[0];
        int y = r[1];
        int w = r[2];
        int h = r[3];
        g.fill(x, y, x + w, y + h, 0xFF000000);
        int bg = pinned ? 0xFF8B8B8B : hover ? 0xFFDADADA : 0xFFC6C6C6;
        g.fill(x + 1, y + 1, x + w - 1, y + h, bg);
        int light = pinned ? 0xFF555555 : 0xFFFFFFFF;
        int dark = pinned ? 0xFFFFFFFF : 0xFF555555;
        g.fill(x + 1, y + 1, x + w - 1, y + 2, light);
        g.fill(x + 1, y + 1, x + 2, y + h, light);
        g.fill(x + w - 2, y + 2, x + w - 1, y + h, dark);
        int ox = x + (pinned ? 1 : 0);
        int oy = y + (pinned ? 1 : 0);
        // an apple as the pin head: pressed in (and a bit darker) while pinned
        if (pinned) {
            g.setColor(0.85f, 0.85f, 0.85f, 1f);
        }
        HarvestArt.apple(g, ox + 2, oy + 2);
        g.setColor(1f, 1f, 1f, 1f);
    }

    // ------------------------------------------------------------------ mouse

    @SubscribeEvent
    public static void onMousePressed(ScreenEvent.MouseButtonPressed.Pre event) {
        AbstractContainerScreen<?> s = windowed(event.getScreen());
        if (s == null) {
            return;
        }
        ClientPins.refresh();
        double mx = event.getMouseX();
        double my = event.getMouseY();
        int button = event.getButton();
        if (press != Press.NONE && button != 0) { // right click while dragging: cancel
            cancelPress();
            event.setCanceled(true);
            consumedPress = true;
            return;
        }

        if (button == 0 && ClientPins.pinnable && in(pinButton(s), mx, my)) {
            ClientPins.send(PinActionPayload.TOGGLE_ACTIVE, ClientPins.activePinId);
            click();
            event.setCanceled(true);
            return;
        }

        WindowLayout.Frame f = frameFor(s);
        if (f == null || !f.managed) {
            return;
        }

        // tabs
        WindowLayout.Tab tab = tabAt(f, mx, my);
        if (tab != null) {
            // unpinning only with the pin button / x, so a stray click never loses a tab
            event.setCanceled(true);
            consumedPress = true;
            if (button == 0) {
                beginPress(Press.TAB, tab.pinId(), mx, my);
            }
            return;
        }

        // the open window: only its title bar is ours (to drag it), the rest is vanilla
        if (insideActive(s, mx, my)) {
            boolean onTitle = my < acc(s).horonet$getTopPos() + TITLE_BAR && acc(s).horonet$getHoveredSlot() == null;
            if (button == 0 && onTitle && ClientPins.activePinned && s.getMenu().getCarried().isEmpty()) {
                beginPress(Press.ACTIVE_TITLE, ClientPins.activePinId, mx, my);
                event.setCanceled(true);
            }
            return;
        }

        // read-only windows
        Object[] hit = staticAt(f, mx, my);
        if (hit == null) {
            return;
        }
        event.setCanceled(true); // never let vanilla treat this as "clicked outside the window"
        consumedPress = true;
        PinnedWindow w = (PinnedWindow) hit[0];
        int[] p = (int[]) hit[1];
        double lx = mx - p[0] + w.x;
        double ly = my - p[1] + w.y;
        boolean docked = WindowLayout.isDocked(w.id);
        if (button == 0 && docked && w.inCloseButton(lx, ly)) {
            ClientPins.send(PinActionPayload.UNPIN, w.id);
            click();
            return;
        }
        // a slot of another window: move items without switching (the server decides if that is safe)
        // Rule: a click moves items only if there is something to move (item on the cursor or in the slot)
        // and the slot keeps its items in the block. Otherwise the click simply opens that window.
        SlotView slot = w.slotAt(lx, ly);
        boolean carrying = !s.getMenu().getCarried().isEmpty();
        if (slot != null && w.id != ClientPins.INVENTORY && (button == 0 || button == 1)) {
            if (slot.playerInv()) {
                return; // your own inventory is already in the open window
            }
            if (slot.transferable() && (carrying || !slot.stack().isEmpty())) {
                ClientPins.sendSlot(w.id, slot.index(), button, Screen.hasShiftDown());
                return;
            }
        }
        if (button != 0) {
            return;
        }
        if (my < p[1] + TITLE_BAR) {
            beginPress(Press.STATIC_TITLE, w.id, mx, my);
            return;
        }
        activate(w.id);
    }

    private static void beginPress(Press kind, long pinId, double mx, double my) {
        press = kind;
        pressPin = pinId;
        pressX = mx;
        pressY = my;
        curX = mx;
        curY = my;
        dragging = false;
    }

    private static void activate(long pinId) {
        Minecraft mc = Minecraft.getInstance();
        pendingCursor = new double[] {mc.mouseHandler.xpos(), mc.mouseHandler.ypos()};
        pendingCursorTime = System.currentTimeMillis();
        click();
        if (pinId == ClientPins.INVENTORY) {
            // The inventory is client-side, but the open container must really be closed on the server
            // first (like pressing E does). Otherwise the server still thinks that block is open: clicking
            // its tab again was ignored as "already active", and inventory clicks went to the wrong menu.
            if (mc.player != null && !(mc.screen instanceof InventoryScreen)) {
                net.minecraft.client.player.LocalPlayer player = mc.player;
                if (player.containerMenu != player.inventoryMenu) {
                    player.connection.send(new net.minecraft.network.protocol.game.ServerboundContainerClosePacket(
                            player.containerMenu.containerId));
                    player.containerMenu = player.inventoryMenu;
                }
                mc.setScreen(new InventoryScreen(player));
            }
            return;
        }
        ClientPins.expectedPin = pinId;
        ClientPins.expectedTime = System.currentTimeMillis();
        ClientPins.send(PinActionPayload.ACTIVATE, pinId);
    }

    @SubscribeEvent
    public static void onMouseDragged(ScreenEvent.MouseDragged.Pre event) {
        if (press == Press.NONE) {
            return;
        }
        event.setCanceled(true);
        AbstractContainerScreen<?> s = windowed(event.getScreen());
        WindowLayout.Frame f = s != null ? frameFor(s) : null;
        if (f == null) {
            return;
        }
        curX = event.getMouseX();
        curY = event.getMouseY();
        if (!dragging) {
            if (Math.abs(curX - pressX) + Math.abs(curY - pressY) < 5 || !ClientPins.PINS.containsKey(pressPin)) {
                return;
            }
            dragging = true;
            if (pressPin == ClientPins.activePinId) {
                dragW = acc(s).horonet$getImageWidth();
                dragH = acc(s).horonet$getImageHeight();
            } else {
                PinnedWindow w = ClientPins.PINS.get(pressPin);
                dragW = w.width();
                dragH = w.height();
            }
        }
        WindowLayout.Frame base = baseFrame != null && baseFrame.screen == s ? baseFrame : f;
        dragTarget = WindowLayout.targetAt(base, pressPin, curX, curY);
    }

    @SubscribeEvent
    public static void onMouseReleased(ScreenEvent.MouseButtonReleased.Pre event) {
        if (press == Press.NONE) {
            // Vanilla treats "released outside the open window with an item on the cursor" as a throw.
            // Never throw over our windows / tabs, and never for a click that started on them.
            // A press we consumed never reached vanilla, so its release must not either (it would act as a
            // click / throw). A press vanilla handled keeps its release, so quick-craft drags always finish;
            // throwing over our windows is prevented by ClickedOutsideMixin instead.
            if (consumedPress) {
                consumedPress = false;
                event.setCanceled(true);
                return;
            }
            // safety net for modded screens whose own hasClickedOutside() we do not hook:
            // releasing a carried item over our windows / tabs never throws it (unless a quick-craft drag runs)
            AbstractContainerScreen<?> s = windowed(event.getScreen());
            WindowLayout.Frame f = s != null ? frameFor(s) : null;
            if (s != null && f != null && !s.getMenu().getCarried().isEmpty() && !acc(s).horonet$isQuickCrafting()
                    && !insideActive(s, event.getMouseX(), event.getMouseY())
                    && (staticAt(f, event.getMouseX(), event.getMouseY()) != null
                        || tabAt(f, event.getMouseX(), event.getMouseY()) != null)) {
                event.setCanceled(true);
            }
            return;
        }
        consumedPress = false;
        event.setCanceled(true);
        if (dragging) {
            if (dragTarget != null && targetOk) {
                boolean change = dragTarget.side() != null || WindowLayout.isDocked(pressPin);
                WindowLayout.apply(pressPin, dragTarget);
                if (change) {
                    click();
                }
            }
        } else if (press == Press.TAB || press == Press.STATIC_TITLE) {
            boolean alreadyOpen = pressPin == ClientPins.INVENTORY
                    ? Minecraft.getInstance().screen instanceof InventoryScreen
                    : pressPin == ClientPins.activePinId;
            if (!alreadyOpen) {
                activate(pressPin);
            }
        }
        cancelPress();
    }

    private static void cancelPress() {
        press = Press.NONE;
        dragging = false;
        dragTarget = null;
        targetOk = false;
    }

    // ------------------------------------------------------------------ keyboard

    /**
     * Esc while dragging: cancel the drag (not the screen). Ctrl+Tab / Ctrl+Shift+Tab: next / previous tab.
     * Alt+1..9: open tab N. Bare digits stay vanilla (they swap the hovered slot with the hotbar).
     */
    @SubscribeEvent
    public static void onKeyPressed(ScreenEvent.KeyPressed.Pre event) {
        AbstractContainerScreen<?> s = windowed(event.getScreen());
        if (s == null) {
            return;
        }
        int key = event.getKeyCode();
        if (press != Press.NONE && key == GLFW.GLFW_KEY_ESCAPE) {
            cancelPress();
            event.setCanceled(true);
            return;
        }
        WindowLayout.Frame f = frameFor(s);
        if (f == null || !f.managed || f.tabs.isEmpty() || !s.getMenu().getCarried().isEmpty()) {
            return;
        }
        int mods = event.getModifiers();
        boolean ctrl = (mods & GLFW.GLFW_MOD_CONTROL) != 0;
        boolean alt = (mods & GLFW.GLFW_MOD_ALT) != 0;
        int target = -1;
        if (ctrl && key == GLFW.GLFW_KEY_TAB) {
            int cur = 0;
            for (int i = 0; i < f.tabs.size(); i++) {
                if (f.tabs.get(i).selected()) {
                    cur = i;
                }
            }
            int step = (mods & GLFW.GLFW_MOD_SHIFT) != 0 ? -1 : 1;
            for (int n = 1; n < f.tabs.size(); n++) {
                int i = Math.floorMod(cur + step * n, f.tabs.size());
                if (switchable(f.tabs.get(i))) {
                    target = i;
                    break;
                }
            }
        } else if (alt && key >= GLFW.GLFW_KEY_1 && key <= GLFW.GLFW_KEY_9) {
            target = key - GLFW.GLFW_KEY_1;
        }
        if (target < 0 || target >= f.tabs.size()) {
            return;
        }
        event.setCanceled(true);
        WindowLayout.Tab t = f.tabs.get(target);
        if (!t.selected() && switchable(t)) {
            activate(t.pinId());
        }
    }

    private static boolean switchable(WindowLayout.Tab t) {
        return t.pinId() == ClientPins.INVENTORY || ClientPins.PINS.containsKey(t.pinId());
    }
}
