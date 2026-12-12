package io.github.horonet.client.me;

import io.github.horonet.me.MeClientList;
import io.github.horonet.me.MeKey;
import io.github.horonet.me.MePayloads;
import io.github.horonet.me.MeTerminalMenu;
import io.github.horonet.me.MeText;
import io.github.horonet.mixin.SlotAccessor;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import javax.annotation.Nullable;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

/**
 * The storage list: 9 columns, as many rows as the window height allows, search (text, @mod, #tag), sort by
 * name / count / mod, JEI / EMI search sync. Clicks are only requests: the server answers with the new cursor
 * stack and list deltas.
 */
public class MeTerminalScreen extends AbstractContainerScreen<MeTerminalMenu> {
    private static final int COLS = 9;
    private static final int GRID_X = 8;
    private static final int GRID_Y = 34;
    private static final int BAR_X = GRID_X + COLS * 18 + 4;
    private static final int CRAFT_H = 60;

    // remembered between openings (client session)
    private static int sortMode; // 0 name, 1 count, 2 mod
    private static boolean descending;
    private static boolean sync;

    private int rows = 4;
    private int scroll;
    private boolean draggingBar;
    private boolean swallowRelease;
    private EditBox search;
    private Button sortButton;
    private Button dirButton;
    private Button syncButton;
    private Button settingsButton;
    private Button clearButton;
    // ME-2: crafting jobs + pattern mode of the crafting terminal
    private Button jobsButton;
    private Button modeButton;
    private Button encodeButton;
    private Button wipeButton;
    private Button typeButton;
    private Button substButton;
    private PatternPanel patterns;
    private List<MeClientList.Item> view = List.of();
    private int viewVersion = -1;
    private String viewQuery = "";
    private int viewSort = -1;
    private boolean viewDesc;
    private String lastPushed;

    public MeTerminalScreen(MeTerminalMenu menu, Inventory inv, Component title) {
        super(menu, inv, title);
    }

    private int craftH() {
        return menu.crafting ? CRAFT_H : 0;
    }

    private int gridBottom() {
        return GRID_Y + rows * 18;
    }

    private int statusY() {
        return gridBottom() + craftH() + 3;
    }

    private int invLabelY() {
        return statusY() + 12;
    }

    private int invY() {
        return invLabelY() + 11;
    }

    @Override
    protected void init() {
        int fixed = GRID_Y + craftH() + 3 + 12 + 11 + 76 + 6;
        rows = Mth.clamp((height - 8 - fixed) / 18, 2, 8);
        imageWidth = BAR_X + 12 + 8;
        imageHeight = fixed + rows * 18;
        super.init();
        inventoryLabelY = invLabelY();
        placeSlots();

        String old = search == null ? "" : search.getValue();
        int buttons = 5 * 16 + 4 * 2; // jobs, sort, direction, sync, settings (hidden when not available)
        int searchW = imageWidth - 16 - buttons - 4;
        search = new EditBox(font, leftPos + 8, topPos + 18, searchW, 12, Component.translatable("horonet.me.term.search"));
        search.setMaxLength(64);
        search.setBordered(true);
        search.setValue(old);
        search.setHint(Component.translatable("horonet.me.term.search_hint").withStyle(ChatFormatting.DARK_GRAY));
        search.setTooltip(Tooltip.create(Component.translatable("horonet.me.term.search_help")));
        addRenderableWidget(search);
        int bx = leftPos + 8 + searchW + 4;
        jobsButton = addRenderableWidget(Button.builder(Component.literal("⚒"),
                        b -> io.github.horonet.client.me.craft.CraftClient.openJobs(this, menu))
                .bounds(bx, topPos + 17, 16, 14)
                .tooltip(Tooltip.create(Component.translatable("horonet.me.term.jobs"))).build());
        bx += 18;
        sortButton = addRenderableWidget(Button.builder(Component.literal(sortLabel()), b -> {
            sortMode = (sortMode + 1) % 3;
            b.setMessage(Component.literal(sortLabel()));
            b.setTooltip(Tooltip.create(sortTip()));
        }).bounds(bx, topPos + 17, 16, 14).tooltip(Tooltip.create(sortTip())).build());
        dirButton = addRenderableWidget(Button.builder(Component.literal(descending ? "↓" : "↑"), b -> {
            descending = !descending;
            b.setMessage(Component.literal(descending ? "↓" : "↑"));
        }).bounds(bx + 18, topPos + 17, 16, 14)
                .tooltip(Tooltip.create(Component.translatable("horonet.me.term.direction"))).build());
        syncButton = addRenderableWidget(Button.builder(Component.literal(syncLabel()), b -> {
            sync = !sync;
            b.setMessage(Component.literal(syncLabel()));
            lastPushed = null;
        }).bounds(bx + 36, topPos + 17, 16, 14)
                .tooltip(Tooltip.create(Component.translatable("horonet.me.term.sync"))).build());
        settingsButton = addRenderableWidget(Button.builder(Component.literal("≡"),
                        b -> clickButton(MeTerminalMenu.BUTTON_SETTINGS))
                .bounds(bx + 54, topPos + 17, 16, 14)
                .tooltip(Tooltip.create(Component.translatable("horonet.me.term.settings"))).build());
        settingsButton.visible = settingsShown();
        clearButton = null;
        modeButton = encodeButton = wipeButton = typeButton = substButton = null;
        if (patterns == null) {
            patterns = new PatternPanel(menu);
        }
        if (menu.crafting) {
            int gb = topPos + gridBottom();
            clearButton = addRenderableWidget(Button.builder(Component.literal("×"), b -> {
                        if (menu.patternMode) {
                            menu.draft.clear();
                        } else {
                            clickButton(MeTerminalMenu.BUTTON_CLEAR_GRID);
                        }
                    })
                    .bounds(leftPos + 8, gb + 6, 12, 12).build());
            typeButton = addRenderableWidget(Button.builder(Component.empty(), b -> {
                menu.draft.processing = !menu.draft.processing;
                if (!menu.draft.processing) {
                    for (int i = 0; i < 9; i++) {
                        if (!menu.draft.inputs[i].isEmpty()) {
                            menu.draft.inputs[i] = menu.draft.inputs[i].copyWithCount(1);
                        }
                    }
                }
            }).bounds(leftPos + 8, gb + 22, 12, 12).build());
            substButton = addRenderableWidget(Button.builder(Component.empty(),
                    b -> menu.draft.substitutes = !menu.draft.substitutes).bounds(leftPos + 8, gb + 38, 12, 12).build());
            modeButton = addRenderableWidget(Button.builder(Component.literal("✎"), b -> {
                menu.patternMode = !menu.patternMode;
                clickButton(menu.patternMode ? MeTerminalMenu.BUTTON_MODE_PATTERN : MeTerminalMenu.BUTTON_MODE_CRAFT);
                refreshPatternButtons();
            }).bounds(leftPos + 172, gb + 5, 14, 14).build());
            encodeButton = addRenderableWidget(Button.builder(Component.literal("▼"), b -> patterns.encode())
                    .bounds(leftPos + 151, gb + 24, 16, 14)
                    .tooltip(Tooltip.create(Component.translatable("horonet.me.term.encode"))).build());
            wipeButton = addRenderableWidget(Button.builder(Component.literal("↺"),
                            b -> clickButton(MeTerminalMenu.BUTTON_CLEAR_PATTERN))
                    .bounds(leftPos + 172, gb + 42, 14, 14)
                    .tooltip(Tooltip.create(Component.translatable("horonet.me.term.wipe_pattern"))).build());
            refreshPatternButtons();
        }
    }

    /** Labels / visibility of the crafting-area buttons for the current mode. */
    private void refreshPatternButtons() {
        if (!menu.crafting || clearButton == null) {
            return;
        }
        boolean pm = menu.patternMode;
        clearButton.setTooltip(Tooltip.create(Component.translatable(pm ? "horonet.me.term.clear_draft"
                : "horonet.me.term.clear_grid")));
        typeButton.visible = pm;
        typeButton.setMessage(Component.literal(menu.draft.processing ? "P" : "C"));
        typeButton.setTooltip(Tooltip.create(Component.translatable(menu.draft.processing
                ? "horonet.me.term.type_processing" : "horonet.me.term.type_crafting")));
        substButton.visible = pm && !menu.draft.processing;
        substButton.setMessage(Component.literal("S").withStyle(menu.draft.substitutes
                ? ChatFormatting.GREEN : ChatFormatting.DARK_GRAY));
        substButton.setTooltip(Tooltip.create(Component.translatable(menu.draft.substitutes
                ? "horonet.me.term.subst_on" : "horonet.me.term.subst_off")));
        encodeButton.visible = pm;
        wipeButton.visible = pm;
        modeButton.setTooltip(Tooltip.create(Component.translatable(pm ? "horonet.me.term.mode_craft"
                : "horonet.me.term.mode_pattern")));
    }


    private boolean settingsShown() {
        return menu.info.getBoolean("settings");
    }

    private void clickButton(int id) {
        if (minecraft != null && minecraft.gameMode != null) {
            minecraft.gameMode.handleInventoryButtonClick(menu.containerId, id);
        }
    }

    private static String sortLabel() {
        return switch (sortMode) {
            case 1 -> "#";
            case 2 -> "@";
            default -> "A";
        };
    }

    private static Component sortTip() {
        return Component.translatable("horonet.me.term.sort." + (sortMode == 1 ? "count" : sortMode == 2 ? "mod" : "name"));
    }

    private static String syncLabel() {
        return sync ? "J✓" : "J";
    }

    /** Moves the real slots (player inventory, crafting grid, result) to where this layout puts them. */
    private void placeSlots() {
        int invY = invY();
        for (int i = 0; i < menu.slots.size(); i++) {
            Slot s = menu.slots.get(i);
            int x;
            int y;
            if (i < 27) {
                x = 8 + (i % 9) * 18;
                y = invY + (i / 9) * 18;
            } else if (i < 36) {
                x = 8 + (i - 27) * 18;
                y = invY + 58;
            } else if (i < MeTerminalMenu.RESULT) {
                int g = i - MeTerminalMenu.GRID_START;
                x = 30 + (g % 3) * 18;
                y = gridBottom() + 5 + (g / 3) * 18;
            } else if (i == MeTerminalMenu.RESULT) {
                x = 124;
                y = gridBottom() + 23;
            } else {
                x = 150;
                y = gridBottom() + (i == MeTerminalMenu.PATTERN_IN ? 5 : 41);
            }
            ((SlotAccessor) s).horonet$setX(x + 1);
            ((SlotAccessor) s).horonet$setY(y + 1);
        }
    }

    // ------------------------------------------------------------------ list view

    private List<MeClientList.Item> view() {
        String q = search == null ? "" : search.getValue().trim().toLowerCase(Locale.ROOT);
        if (viewVersion != menu.list.version() || !q.equals(viewQuery) || viewSort != sortMode || viewDesc != descending) {
            viewVersion = menu.list.version();
            viewQuery = q;
            viewSort = sortMode;
            viewDesc = descending;
            List<MeClientList.Item> out = new ArrayList<>();
            String[] terms = q.isEmpty() ? new String[0] : q.split(" +");
            for (MeClientList.Item it : menu.list.items()) {
                if (matches(it, terms)) {
                    out.add(it);
                }
            }
            Comparator<MeClientList.Item> byName = Comparator.comparing(it -> it.key().view().getHoverName().getString(),
                    String.CASE_INSENSITIVE_ORDER);
            Comparator<MeClientList.Item> c = switch (sortMode) {
                case 1 -> Comparator.<MeClientList.Item>comparingLong(MeClientList.Item::count).thenComparing(byName);
                case 2 -> Comparator.<MeClientList.Item, String>comparing(it -> ns(it.key().itemId()))
                        .thenComparing(byName);
                default -> byName;
            };
            // count sorts big-first by default; the arrow flips every mode
            boolean rev = sortMode == 1 ? !descending : descending;
            out.sort(rev ? c.reversed() : c);
            view = out;
        }
        return view;
    }

    private static String ns(String id) {
        int i = id.indexOf(':');
        return i < 0 ? "minecraft" : id.substring(0, i);
    }

    private static boolean matches(MeClientList.Item it, String[] terms) {
        for (String t : terms) {
            if (t.startsWith("@")) {
                String mod = t.substring(1);
                if (!ns(it.key().itemId()).contains(mod)) {
                    return false;
                }
            } else if (t.startsWith("#")) {
                String tag = t.substring(1);
                if (it.key().view().getTags().noneMatch(k -> k.location().toString().contains(tag))) {
                    return false;
                }
            } else if (!it.key().view().getHoverName().getString().toLowerCase(Locale.ROOT).contains(t)
                    && !it.key().itemId().contains(t)) {
                return false;
            }
        }
        return true;
    }

    private int maxScroll() {
        int total = (view().size() + COLS - 1) / COLS;
        return Math.max(0, total - rows);
    }

    @Nullable
    private MeClientList.Item entryAt(double mx, double my) {
        int x = (int) mx - leftPos - GRID_X;
        int y = (int) my - topPos - GRID_Y;
        if (x < 0 || y < 0 || x >= COLS * 18 || y >= rows * 18) {
            return null;
        }
        int idx = (scroll + y / 18) * COLS + x / 18;
        List<MeClientList.Item> v = view();
        return idx >= 0 && idx < v.size() ? v.get(idx) : null;
    }

    private boolean overGrid(double mx, double my) {
        double x = mx - leftPos - GRID_X;
        double y = my - topPos - GRID_Y;
        return x >= 0 && y >= 0 && x < COLS * 18 && y < rows * 18;
    }

    private boolean overBar(double mx, double my) {
        double x = mx - leftPos - BAR_X;
        double y = my - topPos - GRID_Y;
        return x >= 0 && x < 12 && y >= 0 && y < rows * 18;
    }

    // ------------------------------------------------------------------ rendering

    @Override
    public void containerTick() {
        super.containerTick();
        if (settingsButton != null) {
            settingsButton.visible = settingsShown();
        }
        if (jobsButton != null) {
            jobsButton.active = menu.info.getBoolean("online");
        }
        refreshPatternButtons();
        if (sync && search != null && !search.getValue().equals(lastPushed)) {
            lastPushed = search.getValue();
            MeClient.pushSearch(lastPushed);
        }
        scroll = Mth.clamp(scroll, 0, maxScroll());
    }

    @Override
    protected void renderBg(GuiGraphics g, float partial, int mx, int my) {
        int x0 = leftPos;
        int y0 = topPos;
        panel(g, x0, y0, imageWidth, imageHeight);
        // storage grid
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < COLS; c++) {
                slotBg(g, x0 + GRID_X + c * 18, y0 + GRID_Y + r * 18);
            }
        }
        // scroll bar
        int barH = rows * 18;
        g.fill(x0 + BAR_X, y0 + GRID_Y, x0 + BAR_X + 12, y0 + GRID_Y + barH, 0xFF8B8B8B);
        int max = maxScroll();
        int thumbH = 15;
        int ty = max == 0 ? 0 : (barH - thumbH) * scroll / max;
        int thumb = max == 0 ? 0xFFA8A8A8 : 0xFFE0E0E0;
        g.fill(x0 + BAR_X + 1, y0 + GRID_Y + ty + 1, x0 + BAR_X + 11, y0 + GRID_Y + ty + thumbH - 1, thumb);
        // real slots (player inventory, crafting)
        for (Slot s : menu.slots) {
            if (s.isActive()) {
                slotBg(g, x0 + s.x - 1, y0 + s.y - 1);
            }
        }
        if (menu.crafting && menu.patternMode) {
            patterns.render(g, font, x0, y0 + gridBottom());
        } else if (menu.crafting) {
            int ay = y0 + gridBottom() + 5 + 18;
            g.drawString(font, "→", x0 + 92 + 4, ay + 5, 0xFF404040, false);
        }
        // entries
        List<MeClientList.Item> v = view();
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < COLS; c++) {
                int idx = (scroll + r) * COLS + c;
                if (idx >= v.size()) {
                    break;
                }
                MeClientList.Item it = v.get(idx);
                int ix = x0 + GRID_X + c * 18 + 1;
                int iy = y0 + GRID_Y + r * 18 + 1;
                g.renderItem(it.key().view(), ix, iy);
                String n = it.count() > 0 ? MeClient.shortCount(it.count()) : "+";
                smallText(g, n, ix + 16, iy + 12, it.count() > 0 ? 0xFFFFFFFF : 0xFF9FE6FF);
                if (it.craftable() && it.count() > 0) {
                    // craftable marker: a small "+" in the top-left corner
                    smallText(g, "+", ix + 4, iy - 1, 0xFF9FE6FF);
                }
            }
        }
        // hover highlight over the virtual grid
        if (overGrid(mx, my)) {
            int cx = (mx - x0 - GRID_X) / 18;
            int cy = (my - y0 - GRID_Y) / 18;
            int hx = x0 + GRID_X + cx * 18 + 1;
            int hy = y0 + GRID_Y + cy * 18 + 1;
            g.fill(hx, hy, hx + 16, hy + 16, 0x80FFFFFF);
        }
        if (!menu.info.getBoolean("online") && !menu.info.isEmpty()) {
            Component why = MeText.reason(menu.info.getString("reason"), menu.info.getString("detail"));
            List<FormattedCharSequence> lines = font.split(Component.translatable("horonet.me.term.offline", why),
                    COLS * 18 - 8);
            int ly = y0 + GRID_Y + 4;
            for (int i = 0; i < lines.size() && ly + 9 <= y0 + gridBottom(); i++, ly += 10) {
                g.drawString(font, lines.get(i), x0 + GRID_X + 4, ly, 0xFFFF5555, true);
            }
        }
    }

    private void smallText(GuiGraphics g, String text, int right, int bottom, int color) {
        g.pose().pushPose();
        g.pose().translate(0, 0, 200);
        g.pose().scale(0.5f, 0.5f, 1f);
        int w = font.width(text);
        g.drawString(font, text, right * 2 - w, bottom * 2, color, true);
        g.pose().popPose();
    }

    public static void panel(GuiGraphics g, int x, int y, int w, int h) {
        g.fill(x, y, x + w, y + h, 0xFF000000);
        g.fill(x + 1, y + 1, x + w - 1, y + h - 1, 0xFFC6C6C6);
        g.fill(x + 1, y + 1, x + w - 2, y + 2, 0xFFFFFFFF);
        g.fill(x + 1, y + 1, x + 2, y + h - 2, 0xFFFFFFFF);
        g.fill(x + 2, y + h - 2, x + w - 1, y + h - 1, 0xFF555555);
        g.fill(x + w - 2, y + 2, x + w - 1, y + h - 1, 0xFF555555);
    }

    public static void slotBg(GuiGraphics g, int x, int y) {
        g.fill(x, y, x + 18, y + 18, 0xFF8B8B8B);
        g.fill(x, y, x + 17, y + 1, 0xFF373737);
        g.fill(x, y, x + 1, y + 17, 0xFF373737);
        g.fill(x + 1, y + 17, x + 18, y + 18, 0xFFFFFFFF);
        g.fill(x + 17, y + 1, x + 18, y + 18, 0xFFFFFFFF);
    }

    @Override
    protected void renderLabels(GuiGraphics g, int mx, int my) {
        g.drawString(font, ellipsize(title.getString(), imageWidth - 16), 8, 6, 0xFF404040, false);
        g.drawString(font, ellipsize(playerInventoryTitle.getString(), imageWidth - 16), 8, inventoryLabelY, 0xFF404040, false);
        if (menu.info.getBoolean("online")) {
            String s = Component.translatable("horonet.me.term.status", menu.info.getLong("used"),
                    menu.info.getLong("total"), menu.info.getInt("types")).getString();
            g.drawString(font, ellipsize(s, imageWidth - 16), 8, statusY(), 0xFF404040, false);
        }
    }

    private String ellipsize(String s, int width) {
        if (font.width(s) <= width) {
            return s;
        }
        return font.plainSubstrByWidth(s, width - font.width("...")) + "...";
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float partial) {
        super.render(g, mx, my, partial);
        MeClientList.Item it = entryAt(mx, my);
        if (it != null && menu.getCarried().isEmpty()) {
            List<Component> lines = new ArrayList<>(getTooltipFromItem(minecraft, it.key().view()));
            lines.add(Component.translatable("horonet.me.term.stored", String.format(Locale.ROOT, "%,d", it.count()))
                    .withStyle(ChatFormatting.GRAY));
            if (it.craftable()) {
                lines.add(Component.translatable("horonet.me.term.craftable").withStyle(ChatFormatting.AQUA));
            }
            g.renderTooltip(font, lines, Optional.empty(), it.key().view(), mx, my);
        } else if (menu.crafting && menu.patternMode && menu.getCarried().isEmpty()
                && patterns.hovered(mx - leftPos, my - topPos - gridBottom()) != null) {
            g.renderTooltip(font, patterns.hovered(mx - leftPos, my - topPos - gridBottom()), mx, my);
        } else {
            renderTooltip(g, mx, my);
            if (!menu.info.getBoolean("online") || menu.info.isEmpty()) {
                return;
            }
            int sy = topPos + statusY();
            if (my >= sy && my < sy + 9 && mx >= leftPos + 8 && mx < leftPos + imageWidth - 8) {
                g.renderTooltip(font, Component.translatable("horonet.me.term.status_full",
                        menu.info.getLong("used"), menu.info.getLong("total"), menu.info.getInt("types"),
                        menu.info.getString("controller")), mx, my);
            }
        }
    }

    // ------------------------------------------------------------------ input

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (search != null && search.isMouseOver(mx, my) && button == 1) {
            search.setValue("");
            setFocused(search);
            search.setFocused(true);
            return true;
        }
        if (menu.crafting && menu.patternMode) {
            int cell = patterns.cellAt(mx - leftPos, my - topPos - gridBottom());
            if (cell >= 0 && (button == 0 || button == 1)) {
                patterns.click(cell, button, menu.getCarried());
                swallowRelease = true;
                return true;
            }
        }
        if (overBar(mx, my) && button == 0) {
            draggingBar = true;
            dragBar(my);
            return true;
        }
        if (overGrid(mx, my)) {
            if (search != null) {
                search.setFocused(false);
            }
            MeClientList.Item it = entryAt(mx, my);
            int action;
            if (button == 0) {
                action = hasShiftDown() ? MeTerminalMenu.CLICK_SHIFT : MeTerminalMenu.CLICK_LEFT;
            } else if (button == 1) {
                action = MeTerminalMenu.CLICK_RIGHT;
            } else if (button == 2) {
                action = MeTerminalMenu.CLICK_MIDDLE;
            } else {
                return true;
            }
            if (action == MeTerminalMenu.CLICK_SHIFT && !menu.getCarried().isEmpty()) {
                action = MeTerminalMenu.CLICK_LEFT;
            }
            if (it != null && it.craftable() && it.count() <= 0 && menu.getCarried().isEmpty()
                    && (action == MeTerminalMenu.CLICK_LEFT || action == MeTerminalMenu.CLICK_SHIFT)) {
                action = MeTerminalMenu.CLICK_MIDDLE; // nothing stored: a click on a craftable entry orders it
            }
            if (it == null && (menu.getCarried().isEmpty() || action == MeTerminalMenu.CLICK_MIDDLE)) {
                return true;
            }
            ItemStack key = it == null ? ItemStack.EMPTY : it.key().stack(1);
            PacketDistributor.sendToServer(new MePayloads.Click(menu.containerId, key, action));
            predict(it, action);
            swallowRelease = true;
            return true;
        }
        if (search != null && !search.isMouseOver(mx, my)) {
            search.setFocused(false);
        }
        return super.mouseClicked(mx, my, button);
    }

    /**
     * Shows the result of a left / right click before the server answers (mirrors MeTerminalMenu.handleClick).
     * Shift and middle clicks are left to the server. The server always sends the real cursor and counts back.
     */
    private void predict(MeClientList.Item it, int action) {
        ItemStack carried = menu.getCarried().copy();
        MeKey key = it == null ? null : it.key();
        long stored = key == null ? 0 : menu.list.count(key);
        if (action == MeTerminalMenu.CLICK_LEFT) {
            if (!carried.isEmpty()) {
                menu.list.predict(MeKey.of(carried), carried.getCount());
                menu.setCarried(ItemStack.EMPTY);
            } else if (key != null && stored > 0) {
                take(key, (int) Math.min(stored, key.maxStackSize()));
            }
        } else if (action == MeTerminalMenu.CLICK_RIGHT) {
            if (carried.isEmpty()) {
                if (key != null && stored > 0) {
                    take(key, (int) ((Math.min(stored, key.maxStackSize()) + 1) / 2));
                }
            } else if (key != null && key.matches(carried) && carried.getCount() < carried.getMaxStackSize()) {
                if (stored > 0) {
                    carried.grow(1);
                    menu.setCarried(carried);
                    menu.list.predict(key, -1);
                }
            } else {
                menu.list.predict(MeKey.of(carried), 1);
                carried.shrink(1);
                menu.setCarried(carried);
            }
        }
    }

    private void take(MeKey key, int amount) {
        menu.setCarried(key.stack(amount));
        menu.list.predict(key, -amount);
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        draggingBar = false;
        if (swallowRelease) {
            swallowRelease = false;
            return true;
        }
        return super.mouseReleased(mx, my, button);
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (draggingBar) {
            dragBar(my);
            return true;
        }
        if (swallowRelease) {
            return true;
        }
        return super.mouseDragged(mx, my, button, dx, dy);
    }

    private void dragBar(double my) {
        int max = maxScroll();
        double f = (my - topPos - GRID_Y - 7) / (rows * 18 - 15.0);
        scroll = Mth.clamp((int) Math.round(f * max), 0, max);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        if (overGrid(mx, my) || overBar(mx, my)) {
            scroll = Mth.clamp(scroll - (int) Math.signum(sy), 0, maxScroll());
            return true;
        }
        if (menu.crafting && menu.patternMode) {
            int cell = patterns.cellAt(mx - leftPos, my - topPos - gridBottom());
            if (cell >= 0) {
                patterns.scroll(cell, sy);
                return true;
            }
        }
        return super.mouseScrolled(mx, my, sx, sy);
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if (search != null && search.isFocused()) {
            if (key == GLFW.GLFW_KEY_ESCAPE) {
                return super.keyPressed(key, scan, mods);
            }
            if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER || key == GLFW.GLFW_KEY_TAB) {
                search.setFocused(false);
                return true;
            }
            search.keyPressed(key, scan, mods);
            return true; // typing never triggers the inventory key, hotbar keys or other bindings
        }
        return super.keyPressed(key, scan, mods);
    }

    @Override
    public boolean charTyped(char c, int mods) {
        if (search != null && search.isFocused()) {
            boolean r = search.charTyped(c, mods);
            scroll = 0;
            return r;
        }
        return super.charTyped(c, mods);
    }

    /** Item id under the cursor (for JEI / EMI "show recipe" keys over the virtual grid). */
    @Nullable
    public ItemStack hoveredEntry(double mx, double my) {
        MeClientList.Item it = entryAt(mx, my);
        return it == null ? null : it.key().view();
    }
}
