package io.github.horonet.client.device;

import io.github.horonet.client.ScreenKeys;
import io.github.horonet.client.TextFit;
import io.github.horonet.net.Ip;
import io.github.horonet.net.Kind;
import io.github.horonet.network.CliOutputPayload;
import io.github.horonet.network.DeviceSyncPayload;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import javax.annotation.Nullable;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;

/**
 * The config window of one network device: tabs (Physical, Config, kind-specific tabs, CLI, Log),
 * drawn in a fixed 416x232 virtual window that is scaled down to fit small screens; the tab content scrolls.
 * Everything shown comes from the last {@link DeviceSyncPayload}; every change is sent as command lines
 * (docs/commands-0.14.md) through a {@link Commander}.
 */
public final class DeviceScreen extends Screen implements Commander.Listener {
    static final int W = 416;
    static final int H = 232;
    /** Content area (tab pages), in window coordinates. */
    static final int CX = 8;
    static final int CY = 38;
    static final int CW = W - 16;
    static final int CH = H - CY - 24;
    private static final int TAB_Y = 18;
    private static final int TAB_H = 16;
    private static final Pattern SECRET = Pattern.compile("(?i)^(\\s*(?:enable\\s+secret|password)\\s+)\\S.*$");

    record Tab(String key, Consumer<Ui.Page> build) {
    }

    private final BlockPos pos;
    /** Cabinet shelf of the device, or -1 for a device block. */
    private final int slot;
    private Kind kind;
    private CompoundTag data;
    private final Commander cmd;
    final DeviceScreens.ConsoleState console;
    private final List<Tab> tabs = new ArrayList<>();
    private int[] tabX = new int[0];
    private int[] tabW = new int[0];
    private int tab;
    private final Map<String, Ui.Field> fields = new HashMap<>();
    @Nullable
    private Ui.Field focused;
    private Ui.Page page;
    private int scroll;
    private final Map<String, Integer> selection = new HashMap<>();
    private final Map<String, String> drafts = new HashMap<>();
    private final List<Component> errors = new ArrayList<>();
    private float scale = 1f;
    private float ox;
    private float oy;
    private final long openedAt = System.currentTimeMillis();
    private int lastMx;
    private int lastMy;

    DeviceScreen(DeviceSyncPayload p) {
        super(Component.translatable("horonet.kind." + p.kindEnum().id()));
        this.pos = p.pos().immutable();
        this.slot = p.slot();
        this.kind = p.kindEnum();
        this.data = p.data();
        this.console = DeviceScreens.console(pos, slot);
        this.cmd = new Commander(pos, slot, kind.isRouter() || kind.isSwitch(), this);
        this.page = new Ui.Page(this);
        buildTabs();
        if (!locked()) {
            cmd.submit(Commander.Mode.RAW, List.of(""), false); // learn the prompt
        }
    }

    // ------------------------------------------------------------------ data access (for the pages)

    BlockPos pos() {
        return pos;
    }

    int slot() {
        return slot;
    }

    Kind kind() {
        return kind;
    }

    CompoundTag data() {
        return data;
    }

    CompoundTag cfg(String section) {
        return data.getCompound("cfg").getCompound(section);
    }

    CompoundTag st() {
        return data.getCompound("st");
    }

    static ListTag list(CompoundTag t, String key) {
        return t.getList(key, Tag.TAG_COMPOUND);
    }

    boolean locked() {
        return data.getBoolean("locked");
    }

    boolean canEdit() {
        return !locked();
    }

    boolean ios() {
        return kind.isRouter() || kind.isSwitch();
    }

    Font font() {
        return font;
    }

    static MutableComponent tr(String key, Object... args) {
        return Component.translatable("horonet.dev." + key, args);
    }

    static String ip(int v) {
        return v == 0 ? "" : Ip.format(v);
    }

    static String mask(int prefix) {
        return prefix <= 0 ? "" : Ip.format(Ip.mask(prefix));
    }

    ItemStack blockIcon() {
        if (minecraft == null || minecraft.level == null) {
            return ItemStack.EMPTY;
        }
        if (slot >= 0) { // the block at pos is the cabinet: show the item of the device kind
            return new ItemStack(net.minecraft.core.registries.BuiltInRegistries.ITEM.get(
                    net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(io.github.horonet.HoroNet.MODID, kind.id())));
        }
        return new ItemStack(minecraft.level.getBlockState(pos).getBlock().asItem());
    }

    // ------------------------------------------------------------------ local UI state

    int sel(String key, int def) {
        return selection.getOrDefault(key, def);
    }

    void select(String key, int value) {
        selection.put(key, value);
        rebuild();
    }

    String draft(String key, String def) {
        return drafts.getOrDefault(key, def);
    }

    void setDraft(String key, String value) {
        drafts.put(key, value);
        rebuild();
    }

    void clearDraft(String key) {
        drafts.remove(key);
    }

    /** Field kept across rebuilds under its id (include the selected row in the id when it edits one row). */
    Ui.Field field(String id, String value, Predicate<String> filter, int max) {
        Ui.Field f = fields.get(id);
        if (f == null) {
            f = new Ui.Field(font, id);
            fields.put(id, f);
            f.box.setMaxLength(max);
            f.force(value);
        } else {
            f.box.setMaxLength(max);
            f.offer(value);
        }
        f.box.setFilter(filter);
        return f;
    }

    /** After a form was applied: its fields show server values again. */
    void applied(Ui.Field... done) {
        for (Ui.Field f : done) {
            if (f != null) {
                f.dirty = false;
            }
        }
        focus(null);
    }

    // ------------------------------------------------------------------ input helpers for forms

    static final Predicate<String> IP_CHARS = s -> s.matches("[0-9.]{0,15}");
    static final Predicate<String> DIGITS = s -> s.matches("[0-9]{0,5}");
    static final Predicate<String> NO_SPACE = s -> !s.contains(" ");
    static final Predicate<String> ANY = s -> true;

    /** Parses an IP field; reports and returns empty when the text is not a valid address. */
    OptionalInt parseIp(Ui.Field f, String what) {
        OptionalInt v = Ip.parse(f.value());
        if (v.isEmpty()) {
            error(tr("err.ip", tr(what), f.value()));
        }
        return v;
    }

    /** Parses a dotted netmask into a prefix; -1 (and an error) when invalid. */
    int parseMask(Ui.Field f) {
        OptionalInt v = Ip.parse(f.value());
        int prefix = v.isPresent() ? Ip.prefixOf(v.getAsInt()) : -1;
        if (prefix < 0) {
            error(tr("err.mask", f.value()));
        }
        return prefix;
    }

    int parseInt(Ui.Field f, int min, int max, String what) {
        try {
            int v = Integer.parseInt(f.value());
            if (v >= min && v <= max) {
                return v;
            }
        } catch (NumberFormatException ignored) {
        }
        error(tr("err.range", tr(what), min, max));
        return Integer.MIN_VALUE;
    }

    void error(Component c) {
        errors.add(c);
        while (errors.size() > 2) {
            errors.remove(0);
        }
    }

    // ------------------------------------------------------------------ sending

    /** Config-mode lines (IOS: walks to (config)#, ends with "end"; other devices: plain lines). */
    void config(List<String> lines) {
        submit(Commander.Mode.CONFIG, lines);
    }

    void config(String... lines) {
        config(Arrays.asList(lines));
    }

    /** Privileged exec lines (show / clear). */
    void exec(String... lines) {
        submit(Commander.Mode.EXEC, Arrays.asList(lines));
    }

    private void submit(Commander.Mode mode, List<String> lines) {
        if (!canEdit() || lines.isEmpty()) {
            return;
        }
        errors.clear();
        cmd.submit(mode, lines, true);
    }

    /** A console line typed by the player (CLI tab). */
    void typed(String line) {
        console.remember(line);
        cmd.submit(Commander.Mode.RAW, List.of(line), false);
    }

    /** The password prompt of a locked device. */
    void password(String line) {
        errors.clear();
        cmd.submit(Commander.Mode.RAW, List.of(line), true);
    }

    String prompt() {
        return cmd.prompt;
    }

    @Override
    public void sent(String prompt, String line, boolean gui) {
        if (line.isEmpty()) {
            return;
        }
        String shown = locked() ? "********" : SECRET.matcher(line).replaceAll("$1********");
        console.add(prompt + shown, gui ? 0xFF8FB0D8 : 0xFFE8E8E8);
    }

    @Override
    public void output(@Nullable String line, boolean gui, CliOutputPayload p) {
        for (String l : p.lines()) {
            boolean err = l.startsWith("%");
            console.add(l, err ? 0xFFFF7070 : 0xFFC8C8C8);
            if (gui && err) {
                String cmdText = line == null || locked() ? "" : SECRET.matcher(line).replaceAll("$1********") + ": ";
                error(Component.literal(cmdText + l));
            }
        }
    }

    @Override
    public void aborted(String key) {
        error(tr(key));
    }

    // ------------------------------------------------------------------ updates from the server

    void update(DeviceSyncPayload p) {
        boolean wasLocked = locked();
        Kind before = kind;
        data = p.data();
        kind = p.kindEnum();
        if (wasLocked != locked() || before != kind) {
            buildTabs();
            if (!locked()) {
                cmd.prompt = "";
                cmd.submit(Commander.Mode.RAW, List.of(""), false);
            }
        }
        rebuild();
    }

    void onOutput(CliOutputPayload p) {
        cmd.onOutput(p);
    }

    // ------------------------------------------------------------------ tabs and pages

    private void buildTabs() {
        String key = tab < tabs.size() ? tabs.get(tab).key() : "";
        tabs.clear();
        if (!locked()) {
            Pages.tabs(this, tabs);
        }
        tab = 0;
        for (int i = 0; i < tabs.size(); i++) {
            if (tabs.get(i).key().equals(key)) {
                tab = i;
            }
        }
        layoutTabs();
    }

    private void layoutTabs() {
        if (font == null) {
            return;
        }
        int n = tabs.size();
        tabX = new int[n];
        tabW = new int[n];
        int total = 0;
        for (int i = 0; i < n; i++) {
            tabW[i] = font.width(tr("tab." + tabs.get(i).key())) + 12;
            total += tabW[i] + 2;
        }
        int avail = W - 12;
        if (total > avail && n > 0) {
            int each = avail / n - 2;
            for (int i = 0; i < n; i++) {
                tabW[i] = Math.min(tabW[i], each);
            }
        }
        int x = 6;
        for (int i = 0; i < n; i++) {
            tabX[i] = x;
            x += tabW[i] + 2;
        }
    }

    String tabKey() {
        return tab < tabs.size() ? tabs.get(tab).key() : "";
    }

    void switchTab(int i) {
        if (i == tab) {
            return;
        }
        tab = i;
        scroll = 0;
        focus(null);
        rebuild();
        if (tabKey().equals("log")) {
            scroll = Math.max(0, page.height - CH);
        }
        if (tabKey().equals("cli")) {
            Ui.Field f = fields.get("cli");
            if (f != null) {
                focus(f);
            }
        }
    }

    void rebuild() {
        if (font == null) {
            return;
        }
        page = new Ui.Page(this);
        if (locked()) {
            Pages.locked(page);
        } else if (tab < tabs.size()) {
            tabs.get(tab).build().accept(page);
        }
        page.fit();
        if (focused != null && !page.ws.contains(focused)) {
            focus(null);
        }
        fields.values().removeIf(f -> !f.dirty && !page.ws.contains(f));
        scroll = Mth.clamp(scroll, 0, Math.max(0, page.height - CH));
    }

    // ------------------------------------------------------------------ screen

    @Override
    protected void init() {
        scale = Math.min(1f, Math.min((width - 4) / (float) W, (height - 4) / (float) H));
        ox = (width - W * scale) / 2f;
        oy = (height - H * scale) / 2f;
        layoutTabs();
        rebuild();
    }

    @Override
    public void tick() {
        cmd.tick();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private double ux(double mx) {
        return (mx - ox) / scale;
    }

    private double uy(double my) {
        return (my - oy) / scale;
    }

    private static boolean inContent(double u, double v) {
        return u >= CX - 2 && u < CX + CW + 2 && v >= CY && v < CY + CH;
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float partial) {
        renderBackground(g, mx, my, partial);
        double u = ux(mx);
        double v = uy(my);
        lastMx = mx;
        lastMy = my;
        float t = Math.min(1f, (System.currentTimeMillis() - openedAt) / 140f);
        float pop = 0.96f + 0.04f * (1f - (1f - t) * (1f - t));
        g.pose().pushPose();
        g.pose().translate(width / 2f, height / 2f, 0);
        g.pose().scale(pop, pop, 1f);
        g.pose().translate(-width / 2f, -height / 2f, 0);

        g.pose().pushPose();
        g.pose().translate(ox, oy, 0);
        g.pose().scale(scale, scale, 1f);
        drawWindow(g, W, H);
        drawHeader(g, (int) u, (int) v);
        g.fill(CX - 3, CY - 2, CX + CW + 3, CY + CH + 1, 0x14000000);
        drawFooter(g);
        int max = page.height - CH;
        if (max > 0) {
            int barH = Math.max(10, CH * CH / page.height);
            int barY = CY + (CH - barH) * scroll / max;
            g.fill(W - 5, CY, W - 3, CY + CH, 0x22000000);
            g.fill(W - 5, barY, W - 3, barY + barH, 0xFF808080);
        }
        g.pose().popPose();

        // content, clipped (scissor works in screen coordinates)
        float sx = ox + (CX - 3) * scale;
        float sy = oy + (CY - 1) * scale;
        float ex = ox + (CX + CW + 3) * scale;
        float ey = oy + (CY + CH) * scale;
        float cxs = width / 2f + (sx - width / 2f) * pop;
        float cys = height / 2f + (sy - height / 2f) * pop;
        float cxe = width / 2f + (ex - width / 2f) * pop;
        float cye = height / 2f + (ey - height / 2f) * pop;
        g.enableScissor((int) cxs, (int) cys, (int) Math.ceil(cxe), (int) Math.ceil(cye));
        g.pose().pushPose();
        g.pose().translate(ox, oy, 0);
        g.pose().scale(scale, scale, 1f);
        g.pose().translate(CX, CY - scroll, 0);
        int cmx = inContent(u, v) ? (int) Math.floor(u - CX) : -10000;
        int cmy = inContent(u, v) ? (int) Math.floor(v - CY + scroll) : -10000;
        for (Ui.W w : page.ws) {
            w.render(g, font, cmx, cmy);
        }
        g.pose().popPose();
        g.disableScissor();
        g.pose().popPose();
    }

    private void drawHeader(GuiGraphics g, int u, int v) {
        String host = data.getString("hostname");
        Component head = Component.literal(host.isEmpty() ? "?" : host).append(" - ").append(title);
        Component right;
        int color = Ui.GREY;
        if (cmd.busy() && cmd.pendingJobs() > 0) {
            right = tr("applying");
            color = Ui.WARN;
        } else if (data.getString("owner").isEmpty()) {
            right = Component.empty();
        } else {
            right = tr("owner", data.getString("owner"));
        }
        int rw = Math.min(font.width(right), W / 2 - 12);
        TextFit.draw(g, font, right, W - 8 - rw, 6, rw, color, false, u, v);
        TextFit.draw(g, font, head, 8, 6, W - 16 - rw - (rw > 0 ? 8 : 0), Ui.TEXT, false, u, v);
        for (int i = 0; i < tabs.size(); i++) {
            int x = tabX[i];
            int w = tabW[i];
            boolean sel = i == tab;
            boolean hover = u >= x && u < x + w && v >= TAB_Y && v < TAB_Y + TAB_H;
            int y0 = sel ? TAB_Y : TAB_Y + 2;
            g.fill(x, y0, x + w, CY - 2, 0xFF000000);
            g.fill(x + 1, y0 + 1, x + w - 1, CY - 2, sel ? 0xFFC6C6C6 : hover ? 0xFFB4B4B4 : 0xFFA0A0A0);
            g.fill(x + 1, y0 + 1, x + w - 1, y0 + 2, 0xFFFFFFFF);
            if (sel) {
                g.fill(x + 1, CY - 2, x + w - 1, CY, 0xFFC6C6C6);
            }
            TextFit.drawCentered(g, font, tr("tab." + tabs.get(i).key()), x + 3, y0 + 4, w - 6,
                    sel ? Ui.TEXT : 0xFF303030, false, u, v);
        }
    }

    private void drawFooter(GuiGraphics g) {
        int y = H - 21;
        if (!errors.isEmpty()) {
            for (Component e : errors) {
                TextFit.draw(g, font, e, 8, y, W - 16, Ui.BAD, false, (int) ux(lastMx), (int) uy(lastMy));
                y += 9;
            }
        } else if (locked()) {
            TextFit.draw(g, font, tr("locked.footer"), 8, y, W - 16, Ui.GREY, false);
        }
    }

    /** Vanilla window frame (same look as the other HoroNet windows). */
    private static void drawWindow(GuiGraphics g, int w, int h) {
        final int black = 0xFF000000;
        final int white = 0xFFFFFFFF;
        final int bg = 0xFFC6C6C6;
        final int shadow = 0xFF555555;
        g.fill(3, 0, w - 3, 1, black);
        g.fill(3, h - 1, w - 3, h, black);
        g.fill(0, 3, 1, h - 3, black);
        g.fill(w - 1, 3, w, h - 3, black);
        g.fill(1, 1, 3, 2, black);
        g.fill(1, 1, 2, 3, black);
        g.fill(w - 3, 1, w - 1, 2, black);
        g.fill(w - 2, 1, w - 1, 3, black);
        g.fill(1, h - 2, 3, h - 1, black);
        g.fill(1, h - 3, 2, h - 1, black);
        g.fill(w - 3, h - 2, w - 1, h - 1, black);
        g.fill(w - 2, h - 3, w - 1, h - 1, black);
        g.fill(2, 2, w - 2, h - 2, bg);
        g.fill(3, 1, w - 3, h - 1, bg);
        g.fill(1, 3, w - 1, h - 3, bg);
        g.fill(3, 1, w - 4, 3, white);
        g.fill(1, 3, 3, h - 4, white);
        g.fill(3, 3, 4, 4, white);
        g.fill(4, h - 3, w - 3, h - 1, shadow);
        g.fill(w - 3, 4, w - 1, h - 3, shadow);
        g.fill(w - 4, h - 4, w - 3, h - 3, shadow);
    }

    // ------------------------------------------------------------------ input

    void focus(@Nullable Ui.Field f) {
        if (focused != null && focused != f) {
            focused.box.setFocused(false);
        }
        focused = f;
        if (f != null) {
            f.box.setFocused(true);
        }
    }

    @Nullable
    Ui.Field focused() {
        return focused;
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        double u = ux(mx);
        double v = uy(my);
        for (int i = 0; i < tabs.size(); i++) {
            if (u >= tabX[i] && u < tabX[i] + tabW[i] && v >= TAB_Y && v < CY) {
                if (i != tab) {
                    Ui.sound();
                    switchTab(i);
                }
                return true;
            }
        }
        if (inContent(u, v)) {
            double cx = u - CX;
            double cy = v - CY + scroll;
            for (int i = page.ws.size() - 1; i >= 0; i--) {
                Ui.W w = page.ws.get(i);
                if (w.over(cx, cy)) {
                    if (w instanceof Ui.Console && fields.get("cli") != null) {
                        focus(fields.get("cli"));
                        return true;
                    }
                    if (w instanceof Ui.Field f) {
                        focus(f);
                        f.click(cx, cy, button);
                        return true;
                    }
                    focus(null);
                    if (w.click(cx, cy, button)) {
                        return true;
                    }
                }
            }
        }
        focus(null);
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        double u = ux(mx);
        double v = uy(my);
        if (inContent(u, v)) {
            double cx = u - CX;
            double cy = v - CY + scroll;
            for (Ui.W w : page.ws) {
                if (w.over(cx, cy) && w.scroll(cx, cy, sy)) {
                    return true;
                }
            }
            int max = Math.max(0, page.height - CH);
            scroll = Mth.clamp(scroll - (int) Math.signum(sy) * 20, 0, max);
            return true;
        }
        return super.mouseScrolled(mx, my, sx, sy);
    }

    @Override
    public void removed() {
        super.removed();
        if (!pos.equals(io.github.horonet.network.DeviceSyncPayload.TABLET_POS) && minecraft != null
                && minecraft.getConnection() != null) {
            net.neoforged.neoforge.network.PacketDistributor.sendToServer(new io.github.horonet.network.DeviceClosePayload(pos));
        }
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if (focused != null) {
            switch (key) {
                case 256 -> onClose();
                case 257, 335 -> {
                    if (focused.onEnter != null) {
                        focused.onEnter.run();
                    }
                }
                case 258 -> focusNext(hasShiftDown());
                case 265, 264 -> {
                    if (focused.id.equals("cli")) {
                        history(key == 265);
                    } else {
                        focused.box.keyPressed(key, scan, mods);
                    }
                }
                default -> focused.box.keyPressed(key, scan, mods);
            }
            return true; // typing never reaches keybinds
        }
        if (key == 258) {
            focusNext(hasShiftDown());
            return true;
        }
        if (ScreenKeys.closeOnInventoryKey(this, key, scan, false)) {
            return true;
        }
        return super.keyPressed(key, scan, mods);
    }

    @Override
    public boolean charTyped(char c, int mods) {
        if (focused != null) {
            focused.box.charTyped(c, mods);
            return true;
        }
        return super.charTyped(c, mods);
    }

    private void focusNext(boolean back) {
        List<Ui.Field> list = new ArrayList<>();
        for (Ui.W w : page.ws) {
            if (w instanceof Ui.Field f) {
                list.add(f);
            }
        }
        if (list.isEmpty()) {
            return;
        }
        int i = focused == null ? -1 : list.indexOf(focused);
        int n = Math.floorMod(i + (back ? -1 : 1), list.size());
        focus(list.get(n));
        // keep the focused field visible
        Ui.Field f = list.get(n);
        if (f.y < scroll) {
            scroll = Math.max(0, f.y - 4);
        } else if (f.y + f.h > scroll + CH) {
            scroll = Math.min(Math.max(0, page.height - CH), f.y + f.h - CH + 4);
        }
    }

    private void history(boolean up) {
        List<String> h = console.history;
        if (h.isEmpty() || focused == null) {
            return;
        }
        int idx = console.historyIndex;
        if (up) {
            idx = idx < 0 ? h.size() - 1 : Math.max(0, idx - 1);
        } else {
            idx = idx < 0 ? -1 : idx + 1;
            if (idx >= h.size()) {
                idx = -1;
            }
        }
        console.historyIndex = idx;
        focused.force(idx < 0 ? "" : h.get(idx));
        focused.box.setFilter(ANY);
        focused.box.moveCursorToEnd(false);
    }
}
