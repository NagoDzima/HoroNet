package io.github.horonet.client;

import io.github.horonet.Config;
import io.github.horonet.terminal.ManagerMenu;
import io.github.horonet.terminal.TerminalSlot;
import io.github.horonet.terminal.TerminalBlockEntity;
import io.github.horonet.mixin.SlotAccessor;
import io.github.horonet.network.ManagerLayoutPayload;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

/**
 * The Window Manager's window. Same layout as your own pinned windows: the main window in the middle (one
 * linked block on top of your inventory, switched instantly with the tabs above it), and a left and a right
 * dock with more linked blocks, every slot live and usable at once. Drag a tab or a docked window's title:
 * left of the main window = left dock, right = right dock, on it = back to the tabs. The layout is saved in
 * the block.
 */
public class ManagerScreen extends AbstractContainerScreen<ManagerMenu> {
    private static final int GAP = WindowLayout.GAP;
    private static final int TITLE_BAR = 14;
    private static final int TEXT = 0xFF404040;
    private static final int MAIN_W = 176;
    /** Room a scrollbar takes next to a grid. */
    private static final int SCROLLBAR = 8;
    /** Fixed height of the main window besides its device grid: title, inventory title, inventory, hotbar. */
    private static final int MAIN_EXTRA = 18 + 14 + 54 + 4 + 18 + 7;

    private final int n;
    private final int[] sides;
    private final int[] ranks;
    /** The link shown in the main window (-1: none). */
    private int focus = -1;

    /** The layout being shown. */
    private Plan plan;

    private int pressLink = -1;
    private boolean pressOnTab;
    private double pressX;
    private double pressY;
    private boolean dragging;
    private double curX;
    private double curY;
    private int targetSide = -1;
    private int targetBefore = -1;
    private boolean targetOk;
    /** The layout as it was when the drag started: the drop areas are judged and drawn on it. */
    private Plan dragBase;
    /** pos.asLong() -> link index. */
    private final Map<Long, Integer> linkByPos = new HashMap<>();
    /** Per link: the first visible row of its grid. */
    private final int[] scroll;
    /** The link whose scrollbar is being dragged (-1: none). */
    private int scrollDrag = -1;
    /** Mods that use the mouse wheel over slots (then the wheel scrolls a grid only off its slots). */
    private static final boolean WHEEL_MODS = ModList.get().isLoaded("mousetweaks")
            || ModList.get().isLoaded("clientsort");

    /** One computed layout. Rects are absolute screen coordinates {x, y, w, h}. */
    private static final class Plan {
        final Map<Integer, int[]> panels = new HashMap<>();
        final List<Integer> tabs = new ArrayList<>();
        final List<Integer> left = new ArrayList<>();
        final List<Integer> right = new ArrayList<>();
        final List<WindowLayout.Tab> tabRects = new ArrayList<>();
        int[] main = new int[4];
        int focus = -1;
        /** Rows of the focused device shown in the main window. */
        int mainVis;
        int gridEnd;
        int tabRows;
    }

    private static final int TABS_PER_ROW = 6;

    public ManagerScreen(ManagerMenu menu, Inventory inv, Component title) {
        super(menu, inv, title);
        this.n = menu.links.size();
        this.sides = new int[n];
        this.ranks = new int[n];
        this.scroll = new int[n];
        for (int i = 0; i < n; i++) {
            sides[i] = menu.links.get(i).side;
            ranks[i] = menu.links.get(i).rank;
            linkByPos.put(menu.links.get(i).pos.asLong(), i);
        }
    }

    // ------------------------------------------------------------------ layout

    @Override
    protected void init() {
        super.init();
        focusSent = Integer.MIN_VALUE;
        relayout();
    }

    private int focusSent = Integer.MIN_VALUE;

    private void relayout() {
        plan = compute(sides, ranks, focus);
        focus = plan.focus;
        if (focus != focusSent) {
            sendFocus();
        }
        place(plan, false);
    }

    /** 9 columns up to 81 slots (a 9x9 grid), 12 for bigger storages (Iron Chests: 108 = 12x9). */
    private static int cols(int count) {
        return count <= 0 ? 1 : count <= 81 ? Math.min(9, count) : 12;
    }

    private static int rows(int count) {
        if (count <= 0) {
            return 1;
        }
        int c = cols(count);
        return (count + c - 1) / c;
    }

    private int count(int link) {
        return menu.links.get(link).count;
    }

    /** Rows of a docked window that fit on the screen (more scroll). */
    private int dockVis(int link) {
        return Math.min(rows(count(link)), Math.max(1, (this.height - 4 - TITLE_BAR - 11) / 18));
    }

    private static int tabTop(int tabRows) {
        return tabRows == 0 ? 2 : WindowLayout.TAB_SPACE + (tabRows - 1) * (WindowLayout.TAB_H + 1);
    }

    private static int tabRows(int tabs) {
        return tabs == 0 ? 0 : (tabs + TABS_PER_ROW - 1) / TABS_PER_ROW;
    }

    /** Rows of the focused device that fit in the main window with your inventory below (more scroll). */
    private int mainVis(int link, int tabRows) {
        int fit = Math.max(1, (this.height - 2 - tabTop(tabRows) - MAIN_EXTRA) / 18);
        return Math.min(rows(count(link)), fit);
    }

    private int gridW(int link, int vis) {
        int count = count(link);
        return cols(count) * 18 + (rows(count) > vis ? SCROLLBAR : 0);
    }

    private int mainW(int focus, int tabRows) {
        return focus < 0 ? MAIN_W : Math.max(MAIN_W, 14 + gridW(focus, mainVis(focus, tabRows)));
    }

    private int panelW(int link) {
        return Math.max(110, 14 + gridW(link, dockVis(link)));
    }

    private int panelH(int link) {
        return TITLE_BAR + 4 + dockVis(link) * 18 + 7;
    }

    private static int pickFocus(List<Integer> tabs, int want) {
        return tabs.contains(want) ? want : tabs.isEmpty() ? -1 : tabs.get(0);
    }

    private List<Integer> column(int[] s, int[] r, int side) {
        List<Integer> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            if (s[i] == side) {
                out.add(i);
            }
        }
        out.sort((a, b) -> Integer.compare(r[a], r[b]));
        return out;
    }

    private int width(List<Integer> ids) {
        int w = 0;
        for (int id : ids) {
            w = Math.max(w, panelW(id));
        }
        return w;
    }

    private int height(List<Integer> ids) {
        int h = 0;
        for (int id : ids) {
            h += panelH(id);
        }
        return ids.isEmpty() ? 0 : h + GAP * (ids.size() - 1);
    }

    private Plan compute(int[] s, int[] r, int wantFocus) {
        Plan p = new Plan();
        p.left.addAll(column(s, r, TerminalBlockEntity.LEFT));
        p.right.addAll(column(s, r, TerminalBlockEntity.RIGHT));
        p.tabs.addAll(column(s, r, TerminalBlockEntity.TABS));

        // what does not fit is shown as a tab for now (the saved layout is not changed)
        int reserve = Config.CLIENT.reservedSideSpace.get();
        for (int guard = 0; guard < 64; guard++) {
            int lw = width(p.left);
            int rw = width(p.right);
            int mw = mainW(pickFocus(p.tabs, wantFocus), tabRows(p.tabs.size()));
            int total = mw + (lw > 0 ? lw + GAP : 0) + (rw > 0 ? rw + GAP : 0);
            boolean fits = (p.left.isEmpty() && p.right.isEmpty() || total <= this.width - 2 * reserve)
                    && height(p.left) <= this.height - 4 && height(p.right) <= this.height - 4;
            if (fits) {
                break;
            }
            List<Integer> from = !p.right.isEmpty() && height(p.right) >= height(p.left) ? p.right : p.left;
            if (from.isEmpty()) {
                from = p.right;
            }
            if (from.isEmpty()) {
                break;
            }
            p.tabs.add(from.remove(from.size() - 1));
        }

        p.focus = pickFocus(p.tabs, wantFocus);
        int tabRows = tabRows(p.tabs.size());
        p.tabRows = tabRows;

        // the main window: [focused block grid] + your inventory
        p.mainVis = p.focus >= 0 ? mainVis(p.focus, tabRows) : 0;
        int gridEnd = p.focus >= 0 ? 18 + p.mainVis * 18 : 14;
        p.gridEnd = gridEnd;
        int mainH = gridEnd + 14 + 54 + 4 + 18 + 7;
        int mainW = mainW(p.focus, tabRows);
        int lw = width(p.left);
        int rw = width(p.right);
        int total = mainW + (lw > 0 ? lw + GAP : 0) + (rw > 0 ? rw + GAP : 0);
        int x0 = (this.width - total) / 2;
        int mainX = x0 + (lw > 0 ? lw + GAP : 0);
        int top = tabTop(tabRows);
        int mainY = Math.max(top, (this.height - mainH) / 2);
        if (mainY + mainH > this.height - 2) { // small screen: the window first, tabs may run off the top
            mainY = Math.max(2, this.height - mainH - 2);
        }
        p.main = new int[] {mainX, mainY, mainW, mainH};
        int centre = mainY + mainH / 2;
        stack(p, p.left, mainX - GAP, true, centre);
        stack(p, p.right, mainX + mainW + GAP, false, centre);

        List<Integer> order = new ArrayList<>(p.tabs);
        int fi = order.indexOf(p.focus);
        if (fi >= TABS_PER_ROW) { // the selected tab flows into the window: keep it in the first row
            order.set(fi, order.get(TABS_PER_ROW - 1));
            order.set(TABS_PER_ROW - 1, p.focus);
        }
        for (int i = 0; i < order.size(); i++) {
            int link = order.get(i);
            int row = i / TABS_PER_ROW;
            p.tabRects.add(new WindowLayout.Tab(menu.links.get(link).pos.asLong(), link == p.focus,
                    mainX + 4 + (i % TABS_PER_ROW) * WindowLayout.TAB_STEP,
                    mainY - WindowLayout.TAB_H - row * (WindowLayout.TAB_H + 1)));
        }
        return p;
    }

    private void stack(Plan p, List<Integer> ids, int edgeX, boolean leftSide, int centre) {
        int h = height(ids);
        int y = Math.max(2, Math.min(centre - h / 2, this.height - h - 2));
        for (int id : ids) {
            int w = panelW(id);
            p.panels.put(id, new int[] {leftSide ? edgeX - w : edgeX, y, w, panelH(id)});
            y += panelH(id) + GAP;
        }
    }

    /** Moves the real slots to where the plan draws them, and hides those of tabs that are not shown. */
    private void place(Plan p, boolean keepBounds) {
        int minX = p.main[0];
        int minY = p.main[1] - (p.tabRows == 0 ? 0 : WindowLayout.TAB_SPACE + (p.tabRows - 1) * (WindowLayout.TAB_H + 1));
        int maxX = p.main[0] + p.main[2];
        int maxY = p.main[1] + p.main[3];
        for (int[] r : p.panels.values()) {
            minX = Math.min(minX, r[0]);
            minY = Math.min(minY, r[1]);
            maxX = Math.max(maxX, r[0] + r[2]);
            maxY = Math.max(maxY, r[1] + r[3]);
        }
        if (!keepBounds) { // JEI / EMI re-read these: do not change them on every mouse move of a drag
            leftPos = minX;
            topPos = minY;
            imageWidth = maxX - minX;
            imageHeight = maxY - minY;
        }

        int[][] grids = new int[n][];
        for (int link = 0; link < n; link++) {
            grids[link] = grid(p, link);
            if (grids[link] != null) {
                scroll[link] = Math.max(0, Math.min(scroll[link], grids[link][4] - grids[link][3]));
            }
        }
        int invX = p.main[0] + invOffset(p);
        for (Slot slot : menu.slots) {
            if (slot instanceof TerminalSlot ts) {
                int link = ts.link();
                int[] gr = link >= 0 && link < n ? grids[link] : null;
                if (gr == null) {
                    ts.setShown(false);
                    continue;
                }
                int j = slot.getContainerSlot();
                int row = j / gr[2] - scroll[link];
                if (row < 0 || row >= gr[3]) { // scrolled out of view
                    ts.setShown(false);
                    continue;
                }
                ts.setShown(true);
                set(slot, gr[0] + (j % gr[2]) * 18, gr[1] + row * 18);
            } else {
                int i = slot.getContainerSlot(); // 0..8 hotbar, 9..35 main inventory
                int x = invX + (i % 9) * 18;
                int y = i < 9 ? p.main[1] + p.gridEnd + 14 + 58 : p.main[1] + p.gridEnd + 14 + (i / 9 - 1) * 18;
                set(slot, x, y);
            }
        }
    }

    /** x of your inventory's first slot inside the main window (centred). */
    private static int invOffset(Plan p) {
        return (p.main[2] - 162) / 2 + 1;
    }

    /**
     * A shown device grid: {x, y, columns, visible rows, total rows} in absolute coordinates (x / y of the first
     * slot's item area), or null when the device is not shown.
     */
    private int[] grid(Plan p, int link) {
        int[] origin;
        int vis;
        if (link == p.focus) {
            origin = p.main;
            vis = p.mainVis;
        } else if (p.panels.containsKey(link)) {
            origin = p.panels.get(link);
            vis = dockVis(link);
        } else {
            return null;
        }
        int count = count(link);
        int c = cols(count);
        int total = rows(count);
        int sb = total > vis ? SCROLLBAR : 0;
        return new int[] {origin[0] + (origin[2] - c * 18 - sb) / 2 + 1, origin[1] + 18, c, vis, total};
    }

    /** The scrollbar of a grid that scrolls {x, y, w, h}, or null. */
    private static int[] scrollbar(int[] gr) {
        if (gr == null || gr[4] <= gr[3]) {
            return null;
        }
        return new int[] {gr[0] + gr[2] * 18 + 1, gr[1] - 1, 6, gr[3] * 18};
    }

    private void set(Slot slot, int absX, int absY) {
        ((SlotAccessor) slot).horonet$setX(absX - leftPos);
        ((SlotAccessor) slot).horonet$setY(absY - topPos);
    }

    // ------------------------------------------------------------------ drawing

    @Override
    public void render(GuiGraphics g, int mx, int my, float partial) {
        super.render(g, mx, my, partial);
        g.pose().pushPose();
        g.pose().translate(0f, 0f, 400f);
        drawBindButton(g, mx, my);
        drawSettingsButton(g, mx, my);
        if (dragging) {
            drawDrag(g);
        }
        g.pose().popPose();
        if (!dragging) {
            renderTooltip(g, mx, my);
            tabTooltip(g, mx, my);
        }
    }

    @Override
    protected void renderBg(GuiGraphics g, float partial, int mx, int my) {
        Plan p = plan;
        for (WindowLayout.Tab t : p.tabRects) {
            if (!t.selected()) {
                ScreenHandler.drawTab(g, t, !dragging && tabAt(mx, my) == t, false);
            }
        }
        // main window
        drawPanel(g, p.main, p.focus >= 0 ? name(p.focus) : Component.literal(menu.ssid), 50); // room for the bind button
        if (p.focus >= 0) {
            slotFrames(g, p, p.main, p.focus, mx, my);
        }
        int invX = p.main[0] + invOffset(p);
        g.drawString(font, playerInventoryTitle, invX, p.main[1] + p.gridEnd + 3, TEXT, false);
        for (int i = 0; i < 36; i++) {
            int x = invX + (i % 9) * 18;
            int y = i < 27 ? p.main[1] + p.gridEnd + 14 + (i / 9) * 18 : p.main[1] + p.gridEnd + 14 + 58;
            PanelPainter.drawSlot(g, x, y);
        }
        // docked windows
        for (Map.Entry<Integer, int[]> e : p.panels.entrySet()) {
            drawPanel(g, e.getValue(), name(e.getKey()), 16);
            slotFrames(g, p, e.getValue(), e.getKey(), mx, my);
        }
        for (WindowLayout.Tab t : p.tabRects) {
            if (t.selected()) {
                ScreenHandler.drawTab(g, t, false, false);
            }
        }
    }

    @Override
    protected void renderLabels(GuiGraphics g, int mx, int my) {
        // titles are drawn with the panels
    }

    private void drawPanel(GuiGraphics g, int[] r, Component title, int titleMargin) {
        g.pose().pushPose();
        g.pose().translate(r[0], r[1], 0f);
        PanelPainter.drawWindow(g, r[2], r[3]);
        g.drawString(font, TextFit.clip(font, title, r[2] - titleMargin), 8, 6, TEXT, false);
        g.pose().popPose();
    }

    private void slotFrames(GuiGraphics g, Plan p, int[] origin, int link, int mx, int my) {
        int count = count(link);
        if (count == 0) {
            TextFit.draw(g, font, Component.translatable("horonet.manager.unavailable"), origin[0] + 8, origin[1] + 22,
                    origin[2] - 16, 0xFF8B3030, false);
            return;
        }
        int[] gr = grid(p, link);
        if (gr == null) {
            return;
        }
        int c = gr[2];
        int first = Math.max(0, Math.min(scroll[link], gr[4] - gr[3]));
        for (int r = 0; r < gr[3]; r++) {
            for (int col = 0; col < c; col++) {
                if ((first + r) * c + col >= count) {
                    break;
                }
                PanelPainter.drawSlot(g, gr[0] + col * 18, gr[1] + r * 18);
            }
        }
        int[] sb = scrollbar(gr);
        if (sb != null) {
            boolean hot = scrollDrag == link || in(sb, mx, my);
            g.fill(sb[0], sb[1], sb[0] + sb[2], sb[1] + sb[3], 0xFF373737);
            int max = gr[4] - gr[3];
            int th = Math.max(8, sb[3] * gr[3] / gr[4]);
            int ty = sb[1] + (sb[3] - th) * first / max;
            g.fill(sb[0], ty, sb[0] + sb[2], ty + th, hot ? 0xFFE0E0E0 : 0xFFC6C6C6);
            g.fill(sb[0], ty, sb[0] + sb[2] - 1, ty + 1, 0xFFFFFFFF);
            g.fill(sb[0], ty, sb[0] + 1, ty + th - 1, 0xFFFFFFFF);
            g.fill(sb[0] + 1, ty + th - 1, sb[0] + sb[2], ty + th, 0xFF555555);
            g.fill(sb[0] + sb[2] - 1, ty + 1, sb[0] + sb[2], ty + th, 0xFF555555);
        }
    }

    /** A device's DNS name, or its address when the network has no DNS server. */
    private Component name(int link) {
        return Component.literal(menu.links.get(link).label);
    }

    private Component blockName(int link) {
        return BuiltInRegistries.BLOCK.get(menu.links.get(link).block).getName();
    }

    /** Network settings (router): next to the bind button. */
    private int[] settingsButton() {
        int[] b = bindButton();
        return new int[] {b[0] - 16, b[1], 12, 12};
    }

    private void drawSettingsButton(GuiGraphics g, int mx, int my) {
        int[] b = settingsButton();
        boolean hover = in(b, mx, my);
        g.fill(b[0] - 1, b[1] - 1, b[0] + b[2] + 1, b[1] + b[3] + 1, hover ? 0xFFFFFFFF : 0xFF555555);
        g.fill(b[0], b[1], b[0] + b[2], b[1] + b[3], 0xFF8B8B8B);
        g.pose().pushPose();
        g.pose().translate(b[0] - 2, b[1] - 2 + hop(hover), 0f);
        g.renderItem(new ItemStack(Items.COMPARATOR), 0, 0);
        g.pose().popPose();
        if (hover && !dragging) {
            List<Component> lines = new ArrayList<>();
            lines.add(Component.translatable("horonet.terminal.settings"));
            lines.add(Component.translatable("horonet.terminal.settings_hint").withStyle(ChatFormatting.GRAY));
            g.renderComponentTooltip(font, lines, mx, my);
        }
    }

    private int[] bindButton() {
        int[] m = plan.main;
        return new int[] {m[0] + m[2] - 18, m[1] + 3, 12, 12}; // in the title bar, top right
    }

    /** A small hop for a hovered button. */
    private static int hop(boolean hover) {
        return hover ? -1 - (int) Math.round(Math.abs(Math.sin(System.currentTimeMillis() / 180.0))) : 0;
    }

    private void drawBindButton(GuiGraphics g, int mx, int my) {
        int[] b = bindButton();
        boolean bound = ClientBinding.isBound(menu.managerPos);
        boolean hover = in(b, mx, my);
        g.fill(b[0] - 1, b[1] - 1, b[0] + b[2] + 1, b[1] + b[3] + 1, hover ? 0xFFFFFFFF : 0xFF555555);
        g.fill(b[0], b[1], b[0] + b[2], b[1] + b[3], bound ? 0xFF7A5A20 : 0xFF8B8B8B);
        g.pose().pushPose();
        g.pose().translate(b[0] - 2, b[1] - 2 + hop(hover), 0f);
        g.renderItem(new ItemStack(bound ? Items.ENDER_EYE : Items.ENDER_PEARL), 0, 0);
        g.pose().popPose();
        if (hover && !dragging) {
            List<Component> lines = new ArrayList<>();
            lines.add(Component.translatable(bound ? "horonet.bind.button_on" : "horonet.bind.button_off"));
            lines.add(Component.translatable("horonet.bind.button_hint").withStyle(ChatFormatting.GRAY));
            g.renderComponentTooltip(font, lines, mx, my);
        }
    }

    private void tabTooltip(GuiGraphics g, int mx, int my) {
        WindowLayout.Tab t = tabAt(mx, my);
        if (t == null || !menu.getCarried().isEmpty()) {
            return;
        }
        int link = linkOf(t);
        if (link < 0) {
            return;
        }
        List<Component> lines = new ArrayList<>();
        lines.add(name(link));
        lines.add(blockName(link).copy().withStyle(ChatFormatting.GRAY));
        if (!t.selected()) {
            lines.add(Component.translatable("horonet.manager.tab_open").withStyle(ChatFormatting.GRAY));
        }
        lines.add(Component.translatable("horonet.hint.drag").withStyle(ChatFormatting.GRAY));
        g.renderComponentTooltip(font, lines, mx, my);
    }

    private void drawDrag(GuiGraphics g) {
        int[] m = (dragBase != null ? dragBase : plan).main;
        int pulse = (int) (0x30 + 0x18 * Math.sin(System.currentTimeMillis() / 140.0));
        int good = (pulse << 24) | 0x90C8FF;
        int bad = (pulse << 24) | 0xFF5050;
        int top = Math.max(13, m[1] - WindowLayout.TAB_SPACE);
        int bottom = m[1] + m[3];
        int reserve = Math.min(Config.CLIENT.reservedSideSpace.get(), Math.max(0, m[0] - 40));
        area(g, reserve, m[0] - GAP, top, bottom, targetSide == TerminalBlockEntity.LEFT, targetOk ? good : bad,
                Component.translatable("horonet.dock.left"));
        area(g, m[0] + m[2] + GAP, this.width - reserve, top, bottom, targetSide == TerminalBlockEntity.RIGHT,
                targetOk ? good : bad, Component.translatable("horonet.dock.right"));
        boolean overTabs = targetSide == TerminalBlockEntity.TABS;
        g.fill(m[0], top, m[0] + m[2], bottom, overTabs ? (pulse << 24) | 0xFFD070 : 0x10FFFFFF);
        Component tabs = Component.translatable("horonet.dock.tabs");
        TextFit.drawCentered(g, font, tabs, m[0], top - 11, m[2], overTabs ? 0xFFFFE0A0 : 0xA0FFFFFF, true,
                Integer.MIN_VALUE, Integer.MIN_VALUE);
        int[] r = plan.panels.get(pressLink);
        if (r != null && targetOk) {
            g.renderOutline(r[0] - 2, r[1] - 2, r[2] + 4, r[3] + 4, 0xFFFFD070);
            g.renderOutline(r[0] - 1, r[1] - 1, r[2] + 2, r[3] + 2, 0xFFFFD070);
        }
        Component title = TextFit.clip(font, name(pressLink), Math.max(40, this.width / 2));
        Component hint = targetOk ? Component.translatable("horonet.hint.cancel_drag")
                : Component.translatable("horonet.dock.no_room").withStyle(ChatFormatting.RED);
        hint = TextFit.clip(font, hint, this.width - 8);
        int w = 24 + font.width(title) + 4;
        // the hint line under the box is kept on screen too
        int gx = Math.max(2, Math.min((int) curX + 8, this.width - Math.max(w, font.width(hint) + 4) - 2));
        int gy = Math.min((int) curY + 6, this.height - 34);
        g.fill(gx, gy, gx + w, gy + 20, 0xC0101010);
        g.renderOutline(gx, gy, w, 20, targetOk ? 0xB0FFFFFF : 0xFFFF6060);
        g.renderItem(ClientPins.icon(menu.links.get(pressLink).pos.asLong()), gx + 2, gy + 2);
        g.drawString(font, title, gx + 22, gy + 6, 0xFFFFFFFF, true);
        g.drawString(font, hint, gx + 2, gy + 23, 0xFFB0B0B0, true);
    }

    private void area(GuiGraphics g, int x0, int x1, int y0, int y1, boolean hot, int hotColor, Component label) {
        if (x1 - x0 < 8) {
            return;
        }
        g.fill(x0, y0, x1, y1, hot ? hotColor : 0x0CFFFFFF);
        TextFit.drawCentered(g, font, label, x0, y0 - 11, x1 - x0, hot ? 0xFFFFFFFF : 0xA0FFFFFF, true,
                Integer.MIN_VALUE, Integer.MIN_VALUE);
    }

    // ------------------------------------------------------------------ mouse

    private static boolean in(int[] r, double x, double y) {
        return x >= r[0] && y >= r[1] && x < r[0] + r[2] && y < r[1] + r[3];
    }

    private WindowLayout.Tab tabAt(double mx, double my) {
        for (WindowLayout.Tab t : plan.tabRects) {
            if (mx >= t.x() && mx < t.x() + WindowLayout.TAB_W && my >= t.y() && my < t.y() + WindowLayout.TAB_H) {
                return t;
            }
        }
        return null;
    }

    private int linkOf(WindowLayout.Tab t) {
        return linkByPos.getOrDefault(t.pinId(), -1);
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (pressLink >= 0 && button != 0) { // right click while dragging: cancel
            cancelDrag();
            return true;
        }
        if (button == 0 && pressLink < 0) {
            int sbLink = scrollbarAt(mx, my);
            if (sbLink >= 0) {
                scrollDrag = sbLink;
                dragScroll(sbLink, my);
                return true;
            }
        }
        if (button == 0 && in(settingsButton(), mx, my)) {
            click();
            if (minecraft != null && minecraft.gameMode != null) {
                minecraft.gameMode.handleInventoryButtonClick(menu.containerId, ManagerMenu.BUTTON_SETTINGS);
            }
            return true;
        }
        if (button == 0 && in(bindButton(), mx, my)) {
            click();
            if (minecraft != null && minecraft.gameMode != null) {
                minecraft.gameMode.handleInventoryButtonClick(menu.containerId, ManagerMenu.BUTTON_BIND);
            }
            return true;
        }
        WindowLayout.Tab tab = tabAt(mx, my);
        if (tab != null) {
            int link = linkOf(tab);
            if (button == 0 && link >= 0) {
                if (menu.getCarried().isEmpty()) {
                    press(link, true, mx, my);
                } else if (link != focus) { // carrying something: switch at once, so it can go into that block
                    focus = link;
                    relayout();
                    click();
                }
            }
            return true;
        }
        if (button == 0 && menu.getCarried().isEmpty()) {
            for (Map.Entry<Integer, int[]> e : plan.panels.entrySet()) {
                int[] r = e.getValue();
                if (in(r, mx, my) && my < r[1] + TITLE_BAR) {
                    press(e.getKey(), false, mx, my);
                    return true;
                }
            }
        }
        return super.mouseClicked(mx, my, button);
    }

    private void press(int link, boolean onTab, double mx, double my) {
        pressLink = link;
        pressOnTab = onTab;
        pressX = mx;
        pressY = my;
        dragging = false;
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (scrollDrag >= 0) {
            dragScroll(scrollDrag, my);
            return true;
        }
        if (pressLink < 0) {
            return super.mouseDragged(mx, my, button, dx, dy);
        }
        curX = mx;
        curY = my;
        if (!dragging && Math.abs(mx - pressX) + Math.abs(my - pressY) >= 5) {
            dragging = true;
            dragBase = compute(sides, ranks, focus);
            targetSide = -2; // force the first preview
        }
        if (dragging) {
            updateTarget(mx, my);
        }
        return true;
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        if (scrollDrag >= 0) {
            scrollDrag = -1;
            return true;
        }
        if (pressLink < 0) {
            return super.mouseReleased(mx, my, button);
        }
        if (dragging) {
            if (targetOk && targetSide >= 0) {
                int[][] moved = move(pressLink, targetSide, targetBefore);
                System.arraycopy(moved[0], 0, sides, 0, n);
                System.arraycopy(moved[1], 0, ranks, 0, n);
                sendLayout();
                click();
            }
        } else if (pressOnTab && pressLink != focus) {
            focus = pressLink;
            click();
        }
        cancelDrag();
        return true;
    }

    /**
     * Mouse wheel over a device grid that has more rows than fit scrolls it, one row per notch. Over a slot it
     * does so only when no mod uses the wheel over slots (Mouse Tweaks moves items, ClientSort sorts); then
     * scroll over the grid's margins, title bar or scrollbar, or drag the scrollbar.
     */
    @Override
    public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        if (pressLink < 0 && scrollDrag < 0 && sy != 0) {
            int link = gridAt(mx, my);
            int[] gr = link >= 0 ? grid(plan, link) : null;
            if (gr != null && gr[4] > gr[3]) {
                int[] sb = scrollbar(gr);
                boolean overSlot = getSlotUnderMouse() != null;
                if (!overSlot || !WHEEL_MODS || in(sb, mx, my)) {
                    scroll[link] += sy > 0 ? -1 : 1;
                    place(plan, true);
                    return true;
                }
            }
        }
        return super.mouseScrolled(mx, my, sx, sy);
    }

    /** The device whose grid area (its window, or the main window above your inventory) is under the mouse. */
    private int gridAt(double mx, double my) {
        int[] m = plan.main;
        if (plan.focus >= 0 && mx >= m[0] && mx < m[0] + m[2] && my >= m[1] && my < m[1] + plan.gridEnd) {
            return plan.focus;
        }
        for (Map.Entry<Integer, int[]> e : plan.panels.entrySet()) {
            if (in(e.getValue(), mx, my)) {
                return e.getKey();
            }
        }
        return -1;
    }

    private int scrollbarAt(double mx, double my) {
        int link = gridAt(mx, my);
        if (link < 0) {
            return -1;
        }
        int[] sb = scrollbar(grid(plan, link));
        return sb != null && mx >= sb[0] - 1 && mx < sb[0] + sb[2] + 1 && my >= sb[1] && my < sb[1] + sb[3]
                ? link : -1;
    }

    private void dragScroll(int link, double my) {
        int[] gr = grid(plan, link);
        int[] sb = scrollbar(gr);
        if (sb == null) {
            return;
        }
        int max = gr[4] - gr[3];
        int th = Math.max(8, sb[3] * gr[3] / gr[4]);
        double frac = (my - sb[1] - th / 2.0) / Math.max(1, sb[3] - th);
        scroll[link] = (int) Math.round(Math.max(0, Math.min(1, frac)) * max);
        place(plan, true);
    }

    private void cancelDrag() {
        pressLink = -1;
        dragging = false;
        targetSide = -1;
        targetBefore = -1;
        dragBase = null;
        relayout();
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if (pressLink >= 0 && key == GLFW.GLFW_KEY_ESCAPE) {
            cancelDrag();
            return true;
        }
        return super.keyPressed(key, scan, mods);
    }

    /** Where a drop at (mx, my) goes; shows it live by laying everything out as if it were there. */
    private void updateTarget(double mx, double my) {
        Plan base = dragBase != null ? dragBase : compute(sides, ranks, focus);
        int[] m = base.main;
        int side;
        List<Integer> column;
        if (mx < m[0]) {
            side = TerminalBlockEntity.LEFT;
            column = base.left;
        } else if (mx >= m[0] + m[2]) {
            side = TerminalBlockEntity.RIGHT;
            column = base.right;
        } else {
            side = TerminalBlockEntity.TABS;
            column = base.tabs;
        }
        int before = -1;
        for (int id : column) {
            if (id == pressLink) {
                continue;
            }
            if (side == TerminalBlockEntity.TABS) {
                WindowLayout.Tab t = null;
                long key = menu.links.get(id).pos.asLong();
                for (WindowLayout.Tab tr : base.tabRects) {
                    if (tr.pinId() == key) {
                        t = tr;
                    }
                }
                if (t != null && mx < t.x() + WindowLayout.TAB_W / 2.0) {
                    before = id;
                    break;
                }
            } else {
                int[] r = base.panels.get(id);
                if (r != null && my < r[1] + r[3] / 2.0) {
                    before = id;
                    break;
                }
            }
        }
        if (side == targetSide && before == targetBefore) {
            return; // same target as before: the preview is already shown
        }
        targetSide = side;
        targetBefore = before;
        int[][] moved = move(pressLink, side, before);
        Plan preview = compute(moved[0], moved[1], focus == pressLink && side != TerminalBlockEntity.TABS ? -1 : focus);
        targetOk = side == TerminalBlockEntity.TABS
                || (side == TerminalBlockEntity.LEFT ? preview.left : preview.right).contains(pressLink);
        plan = targetOk ? preview : base;
        place(plan, true);
    }

    /** sides / ranks after moving {@code link} into {@code side}, in front of {@code before} (-1: at the end). */
    private int[][] move(int link, int side, int before) {
        int[] s = sides.clone();
        int[] r = ranks.clone();
        List<Integer> col = column(s, r, side);
        col.remove(Integer.valueOf(link));
        int at = before >= 0 ? col.indexOf(before) : -1;
        col.add(at < 0 ? col.size() : at, link);
        s[link] = side;
        for (int i = 0; i < col.size(); i++) {
            r[col.get(i)] = i;
        }
        // keep the column the window came from tidy too
        for (int other : new int[] {TerminalBlockEntity.TABS, TerminalBlockEntity.LEFT,
                TerminalBlockEntity.RIGHT}) {
            if (other != side) {
                List<Integer> o = column(s, r, other);
                for (int i = 0; i < o.size(); i++) {
                    r[o.get(i)] = i;
                }
            }
        }
        return new int[][] {s, r};
    }

    private void sendLayout() {
        List<Integer> s = new ArrayList<>(n);
        List<Integer> r = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            s.add(sides[i]);
            r.add(ranks[i]);
            menu.links.get(i).side = sides[i];
            menu.links.get(i).rank = ranks[i];
        }
        if (Minecraft.getInstance().getConnection() != null) {
            PacketDistributor.sendToServer(new ManagerLayoutPayload(menu.containerId, s, r));
        }
    }

    private void sendFocus() {
        if (minecraft != null && minecraft.gameMode != null) {
            minecraft.gameMode.handleInventoryButtonClick(menu.containerId,
                    focus >= 0 ? ManagerMenu.BUTTON_FOCUS + focus : ManagerMenu.BUTTON_FOCUS_NONE);
            focusSent = focus;
        }
    }

    private void click() {
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1f));
    }

    /** Only really outside our windows counts as "outside" (that is where vanilla throws the carried item). */
    @Override
    protected boolean hasClickedOutside(double mx, double my, int left, int top, int button) {
        if (in(plan.main, mx, my) || tabAt(mx, my) != null || in(bindButton(), mx, my)
                || in(settingsButton(), mx, my)) {
            return false;
        }
        for (int[] r : plan.panels.values()) {
            if (in(r, mx, my)) {
                return false;
            }
        }
        return true;
    }
}
