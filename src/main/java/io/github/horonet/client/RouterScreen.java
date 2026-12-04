package io.github.horonet.client;

import io.github.horonet.network.RouterActionPayload;
import io.github.horonet.network.RouterSyncPayload;
import java.util.List;
import javax.annotation.Nullable;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

/**
 * Router settings, in three tabs: the devices of the network (number, name, shown in the terminal, part of the
 * network), who may use the network, and the network itself (name, coverage, services). Written for players
 * who have never heard of IP / DHCP / DNS: plain column titles, a one-line explanation, editable cells framed.
 */
public class RouterScreen extends Screen {
    private static final int W = 300;
    private static final int H = 214;
    private static final int ROW = 20;
    private static final int TEXT = 0xFF404040;
    private static final int GREY = 0xFF707070;
    // columns of the device list
    private static final int COL_IP = 30;
    private static final int COL_NAME = 118;
    private static final int COL_TERM = W - 74;
    private static final int COL_INCL = W - 32;

    private enum Tab { DEVICES, ACCESS, NETWORK }

    private RouterSyncPayload data;
    @Nullable private final Screen parent;
    private Tab tab = Tab.DEVICES;
    private int scroll;
    private int accessScroll;
    private int left;
    private int top;
    private int height2; // the panel height that fits the screen

    // one editor, reused for the number or name of the device being edited
    @Nullable private EditBox editor;
    private int editKind; // 1 number, 2 name
    private long editPos;
    private String editStart = "";

    private long openedAt = System.currentTimeMillis();
    /** Animated fill of each toggle box (0 off .. 1 on). */
    private final java.util.Map<Long, Float> boxAnim = new java.util.HashMap<>();

    @Nullable private EditBox ssidBox;
    @Nullable private EditBox ifaceBox;

    private static int num(@Nullable EditBox b) {
        try {
            return b == null || b.getValue().isEmpty() ? 0 : Integer.parseInt(b.getValue());
        } catch (NumberFormatException e) {
            return 0;
        }
    }
    @Nullable private EditBox nameBox;

    public RouterScreen(RouterSyncPayload data, @Nullable Screen parent) {
        super(Component.translatable("block.horonet.router"));
        this.data = data;
        this.parent = parent;
    }

    BlockPos router() {
        return data.router();
    }

    /** Fresh data from the server (after a change, or a rescan): keeps whatever is being typed. */
    void update(RouterSyncPayload fresh) {
        this.data = fresh;
        scroll = Math.max(0, Math.min(scroll, Math.max(0, data.devices().size() - rows())));
        accessScroll = Math.max(0, Math.min(accessScroll, Math.max(0, data.allowed().size() - accessRows())));
        String ssid = ssidBox != null ? ssidBox.getValue() : null;
        String name = nameBox != null ? nameBox.getValue() : null;
        EditBox keep = editor != null && hasDevice(editPos) ? editor : null;
        rebuild();
        if (ssid != null && ssidBox != null) {
            ssidBox.setValue(ssid);
        }
        if (name != null && nameBox != null) {
            nameBox.setValue(name);
        }
        if (keep != null) {
            editor = keep;
            setFocused(keep);
        }
    }

    private boolean hasDevice(long pos) {
        for (RouterSyncPayload.Entry e : data.devices()) {
            if (e.pos().asLong() == pos) {
                return true;
            }
        }
        return false;
    }

    @Override
    protected void init() {
        height2 = Math.min(H, height - 4);
        left = (width - W) / 2;
        top = Math.max(2, (height - height2) / 2);
        rebuild();
    }

    private void rebuild() {
        clearWidgets();
        setFocused(null);
        editor = null;
        ssidBox = null;
        nameBox = null;
        ifaceBox = null;
        int x = left + 8;
        for (Tab t : Tab.values()) {
            Button b = Button.builder(Component.translatable("horonet.router.tab." + t.name().toLowerCase()), btn -> {
                commitEdit();
                tab = t;
                scroll = 0;
                rebuild();
            }).bounds(x, top + 20, 92, 16).build();
            b.active = t != tab;
            addRenderableWidget(b);
            x += 95;
        }
        addRenderableWidget(Button.builder(Component.literal("?"),
                        b -> io.github.horonet.client.manual.ManualOpener.open("router"))
                .bounds(left + W - 22, top + 3, 16, 14)
                .tooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable("horonet.router.manual")))
                .build());
        boolean owner = data.owner();
        if (tab == Tab.ACCESS) {
            Button mode = Button.builder(Component.translatable(data.open() ? "horonet.router.mode.public"
                    : "horonet.router.mode.private"), b -> send(RouterActionPayload.SET_OPEN, 0, data.open() ? 0 : 1, ""))
                    .bounds(left + W - 98, top + 42, 90, 16).build();
            mode.active = owner;
            addRenderableWidget(mode);
            nameBox = new EditBox(font, left + 10, top + 64, 170, 16, Component.translatable("horonet.router.player"));
            nameBox.setMaxLength(16);
            nameBox.setFilter(s -> s.matches("[A-Za-z0-9_]*"));
            nameBox.setHint(Component.translatable("horonet.router.player").withStyle(ChatFormatting.DARK_GRAY));
            nameBox.setEditable(owner);
            addRenderableWidget(nameBox);
            Button add = Button.builder(Component.translatable("horonet.router.add"), b -> {
                if (nameBox != null && !nameBox.getValue().isBlank()) {
                    send(RouterActionPayload.ADD_PLAYER, 0, 0, nameBox.getValue().strip());
                    nameBox.setValue("");
                }
            }).bounds(left + 186, top + 64, 104, 16).build();
            add.active = owner;
            addRenderableWidget(add);
        } else if (tab == Tab.NETWORK) {
            // the interface, like "interface Gig0/0 / ip address 192.168.1.1 255.255.255.0"
            ifaceBox = new EditBox(font, left + 130, top + 80, 100, 16, Component.empty());
            ifaceBox.setMaxLength(15);
            ifaceBox.setFilter(v -> v.matches("[0-9.]*"));
            ifaceBox.setValue(data.full(data.routerIp()));
            ifaceBox.setHint(Component.literal("192.168.1.1").withStyle(ChatFormatting.DARK_GRAY));
            ifaceBox.setEditable(owner);
            addRenderableWidget(ifaceBox);
            Button apply = Button.builder(Component.translatable("horonet.router.apply"), b -> {
                if (ifaceBox != null && !ifaceBox.getValue().isBlank()) {
                    send(RouterActionPayload.SET_INTERFACE, 0, 0, ifaceBox.getValue().strip());
                }
            }).bounds(left + 236, top + 80, 54, 16).build();
            apply.active = owner;
            addRenderableWidget(apply);
            Button all = Button.builder(Component.translatable("horonet.router.all_dhcp"),
                    b -> send(RouterActionPayload.ALL_DHCP, 0, 0, "")).bounds(left + 10, top + 120, 180, 16).build();
            all.active = owner && data.configured();
            addRenderableWidget(all);
            ssidBox = new EditBox(font, left + 10, top + 58, 180, 16, Component.translatable("horonet.router.ssid"));
            ssidBox.setMaxLength(24);
            ssidBox.setValue(data.ssid());
            ssidBox.setEditable(owner);
            addRenderableWidget(ssidBox);
            Button save = Button.builder(Component.translatable("horonet.router.save"), b -> {
                if (ssidBox != null && !ssidBox.getValue().isBlank()) {
                    send(RouterActionPayload.SET_SSID, 0, 0, ssidBox.getValue().strip());
                }
            }).bounds(left + 196, top + 58, 94, 16).build();
            save.active = owner;
            addRenderableWidget(save);
        }
    }

    void send(int action, long target, int value, String text) {
        if (minecraft != null && minecraft.getConnection() != null) {
            PacketDistributor.sendToServer(new RouterActionPayload(data.router(), action, target, value, text));
            minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1f));
        }
    }

    // ------------------------------------------------------------------ drawing

    @Override
    public void render(GuiGraphics g, int mx, int my, float partial) {
        // the window grows in a little when it opens
        float t = Math.min(1f, (System.currentTimeMillis() - openedAt) / 160f);
        float e = 1f - (1f - t) * (1f - t);
        float s = 0.95f + 0.05f * e;
        g.pose().pushPose();
        g.pose().translate(width / 2f, height / 2f, 0);
        g.pose().scale(s, s, 1f);
        g.pose().translate(-width / 2f, -height / 2f, 0);
        renderScaled(g, mx, my, partial);
        g.pose().popPose();
    }

    private void renderScaled(GuiGraphics g, int mx, int my, float partial) {
        super.render(g, mx, my, partial);
        g.drawString(font, font.plainSubstrByWidth(data.ssid(), W - 16), left + 8, top + 6, TEXT, false);
        switch (tab) {
            case DEVICES -> renderDevices(g, mx, my);
            case ACCESS -> renderAccess(g, mx, my);
            case NETWORK -> renderNetwork(g);
        }
        if (editor != null) {
            editor.render(g, mx, my, partial);
        }
    }

    @Override
    public void renderBackground(GuiGraphics g, int mx, int my, float partial) {
        super.renderBackground(g, mx, my, partial);
        g.pose().pushPose();
        g.pose().translate(left, top, 0f);
        PanelPainter.drawWindow(g, W, height2);
        g.pose().popPose();
    }

    private int rows() {
        return Math.max(1, (height2 - 74) / ROW);
    }

    private int accessRows() {
        return Math.max(1, (height2 - 118) / 16);
    }

    private int rowY(int i) {
        return top + 54 + i * ROW;
    }

    private void renderDevices(GuiGraphics g, int mx, int my) {
        List<RouterSyncPayload.Entry> list = data.devices();
        int hy = top + 42;
        g.drawString(font, Component.translatable("horonet.router.col.address"), left + COL_IP, hy, GREY, false);
        g.drawString(font, Component.translatable(data.dnsServers() > 0 ? "horonet.router.col.name" : "horonet.router.col.name_off"),
                left + COL_NAME, hy, GREY, false);
        centred(g, Component.translatable("horonet.router.col.terminal"), left + COL_TERM + 6, hy);
        centred(g, Component.translatable("horonet.router.col.include"), left + COL_INCL + 6, hy);
        // one line that explains the whole tab
        Component help = Component.translatable(!data.owner() ? "horonet.router.owner_only"
                : !data.configured() ? "horonet.net.router_unconfigured" : "horonet.router.help.ipconfig");
        g.drawString(font, font.plainSubstrByWidth(help.getString(), W - 16), left + 8, top + height2 - 14, GREY, false);
        if (list.isEmpty()) {
            g.drawString(font, Component.translatable("horonet.router.no_devices"), left + 10, rowY(0) + 4, 0xFF8B3030, false);
            return;
        }
        Component tip = null;
        for (int i = 0; i < rows() && scroll + i < list.size(); i++) {
            RouterSyncPayload.Entry e = list.get(scroll + i);
            int y = rowY(i);
            if ((i & 1) == 0) {
                g.fill(left + 6, y - 2, left + W - 8, y + ROW - 2, 0x18000000);
            }
            ItemStack icon = new ItemStack(BuiltInRegistries.BLOCK.get(e.block()).asItem());
            g.renderItem(icon.isEmpty() ? new ItemStack(Items.CHEST) : icon, left + 8, y);
            boolean editingIp = editor != null && editKind == 1 && editPos == e.pos().asLong();
            boolean editingName = editor != null && editKind == 2 && editPos == e.pos().asLong();
            boolean overIp = data.owner() && !editingIp && in(mx, my, left + COL_IP - 2, y, COL_NAME - COL_IP - 4, 16);
            boolean overName = false && !editingName && in(mx, my, left + COL_NAME - 2, y, COL_TERM - COL_NAME - 6, 16);
            if (overIp) {
                g.renderOutline(left + COL_IP - 2, y, COL_NAME - COL_IP - 4, 16, 0xFFFFFFFF);
            }
            if (overName) {
                g.renderOutline(left + COL_NAME - 2, y, COL_TERM - COL_NAME - 6, 16, 0xFFFFFFFF);
            }
            if (!editingIp) {
                String ip = e.ip() > 0 ? data.full(e.ip()) : Component.translatable(e.dhcp()
                        ? "horonet.router.dhcp_wait" : "horonet.router.no_address").getString();
                int color = !e.include() ? 0xFF909090 : e.online() ? 0xFF2E7D32 : e.ip() > 0 ? 0xFF8B3030 : 0xFFB08000;
                g.drawString(font, font.plainSubstrByWidth(ip, COL_NAME - COL_IP - 18), left + COL_IP, y + 5, color, false);
                g.drawString(font, e.dhcp() ? "D" : "S", left + COL_NAME - 14, y + 5, e.dhcp() ? 0xFF3F6FB5 : GREY, false);
            }
            if (data.dnsServers() > 0) {
                String nm = e.host().isEmpty() ? "—" : e.host();
                g.drawString(font, font.plainSubstrByWidth(nm, COL_TERM - COL_NAME - 10), left + COL_NAME, y + 5,
                        e.host().isEmpty() ? GREY : TEXT, false);
            }
            if (!e.client()) {
                box(g, left + COL_TERM, y + 2, anim(e.pos().asLong() * 2, e.terminal()), 0xFF3F6FB5);
            }
            box(g, left + COL_INCL, y + 2, anim(e.pos().asLong() * 2 + 1, e.include()), 0xFF2E7D32);
            if (in(mx, my, left + 6, y, 20, 16)) {
                tip = BuiltInRegistries.BLOCK.get(e.block()).getName().copy()
                        .append(Component.literal("  " + e.pos().toShortString()).withStyle(ChatFormatting.GRAY));
            } else if (overIp || in(mx, my, left + COL_IP - 2, y, COL_NAME - COL_IP - 4, 16)) {
                String why = IpConfigScreen.reason(data, e);
                tip = Component.translatable(why == null ? "horonet.ip.online" : why).copy()
                        .append(Component.literal(" · ").append(Component.translatable("horonet.router.tip.ipconfig")
                                .withStyle(ChatFormatting.GRAY)));
            } else if (overName) {
                tip = Component.translatable("horonet.router.tip.name");
            } else if (!e.client() && in(mx, my, left + COL_TERM, y, 12, 16)) {
                tip = Component.translatable("horonet.router.tip.terminal");
            } else if (in(mx, my, left + COL_INCL, y, 12, 16)) {
                tip = Component.translatable("horonet.router.tip.include");
            }
        }
        if (list.size() > rows()) {
            int bar = rows() * ROW;
            int h = Math.max(10, bar * rows() / list.size());
            int y = rowY(0) + (bar - h) * scroll / Math.max(1, list.size() - rows());
            g.fill(left + W - 6, y, left + W - 4, y + h, 0xFF8B8B8B);
        }
        if (tip != null) {
            g.renderTooltip(font, tip, mx, my);
        }
    }

    private void centred(GuiGraphics g, Component c, int cx, int y) {
        g.drawString(font, c, cx - font.width(c) / 2, y, GREY, false);
    }

    private static boolean in(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && my >= y && mx < x + w && my < y + h;
    }

    /** Eases a toggle's fill towards its state, frame by frame. */
    private float anim(long key, boolean on) {
        float target = on ? 1f : 0f;
        float v = boxAnim.getOrDefault(key, target);
        v += (target - v) * 0.25f;
        if (Math.abs(target - v) < 0.02f) {
            v = target;
        }
        boxAnim.put(key, v);
        return v;
    }

    private void box(GuiGraphics g, int x, int y, float on, int color) {
        g.fill(x, y, x + 12, y + 12, 0xFF373737);
        g.fill(x + 1, y + 1, x + 11, y + 11, 0xFF8B8B8B);
        if (on > 0f) {
            int a = (int) (on * 255) << 24;
            g.fill(x + 1, y + 1, x + 11, y + 11, a | (color & 0xFFFFFF));
            int r = Math.round(3 * on);
            g.fill(x + 6 - r, y + 6 - r, x + 6 + r, y + 6 + r, a | 0xFFFFFF);
        }
    }

    private void renderAccess(GuiGraphics g, int mx, int my) {
        g.drawString(font, font.plainSubstrByWidth(Component.translatable("horonet.router.owner", data.ownerName())
                .getString(), W - 112), left + 10, top + 46, TEXT, false);
        Component hint = Component.translatable(data.open() ? "horonet.router.mode.public_hint" : "horonet.router.mode.private_hint");
        g.drawString(font, font.plainSubstrByWidth(hint.getString(), W - 20), left + 10, top + 86, GREY, false);
        List<String> names = data.allowed();
        for (int i = 0; i < accessRows() && accessScroll + i < names.size(); i++) {
            int y = top + 102 + i * 16;
            g.drawString(font, names.get(accessScroll + i), left + 14, y, TEXT, false);
            if (data.owner()) {
                boolean hover = in(mx, my, left + W - 30, y - 2, 14, 12);
                g.drawString(font, "x", left + W - 26, y, hover ? 0xFFAA0000 : GREY, false);
            }
        }
        if (names.size() > accessRows()) {
            g.drawString(font, Component.translatable("horonet.router.more", names.size() - accessRows()),
                    left + 14, top + 102 + accessRows() * 16, GREY, false);
        }
        if (!data.owner()) {
            g.drawString(font, Component.translatable("horonet.router.owner_only"), left + 10, top + height2 - 14, 0xFF8B3030, false);
        }
    }

    private void renderNetwork(GuiGraphics g) {
        g.drawString(font, Component.translatable("horonet.router.ssid"), left + 10, top + 46, GREY, false);
        g.drawString(font, Component.translatable("horonet.router.iface"), left + 10, top + 84, GREY, false);
        g.drawString(font, Component.translatable("horonet.ip.field.mask"), left + 10, top + 104, GREY, false);
        g.drawString(font, io.github.horonet.network.Ip.MASK + "  (/24)", left + 132, top + 104, TEXT, false);
        int y = top + 144;
        int online = 0;
        for (RouterSyncPayload.Entry e : data.devices()) {
            if (e.online()) {
                online++;
            }
        }
        line(g, y, Component.translatable(data.configured() ? "horonet.router.info.iface_up" : "horonet.router.info.iface_down",
                data.full(data.routerIp())), data.configured() ? 0xFF2E7D32 : 0xFF8B3030);
        line(g, y + 12, Component.translatable("horonet.router.info.servers", data.dhcpServers(), data.dnsServers()), TEXT);
        line(g, y + 24, Component.translatable("horonet.router.info.coverage", data.coverage(), data.repeaters()), TEXT);
        line(g, y + 36, Component.translatable("horonet.router.info.devices", data.devices().size(), online), TEXT);
    }

    private void line(GuiGraphics g, int y, Component c, int color) {
        if (y < top + height2 - 10) {
            g.drawString(font, font.plainSubstrByWidth(c.getString(), W - 20), left + 10, y, color, false);
        }
    }

    // ------------------------------------------------------------------ input

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (editor != null) {
            if (editor.isMouseOver(mx, my)) {
                return editor.mouseClicked(mx, my, button); // moving the cursor inside the field
            }
            commitEdit();
        }
        if (tab == Tab.DEVICES && button == 0 && data.owner()) {
            List<RouterSyncPayload.Entry> list = data.devices();
            for (int i = 0; i < rows() && scroll + i < list.size(); i++) {
                RouterSyncPayload.Entry e = list.get(scroll + i);
                int y = rowY(i);
                if (my < y || my >= y + 16) {
                    continue;
                }
                long pos = e.pos().asLong();
                if (in(mx, my, left + COL_TERM, y, 12, 16)) {
                    send(RouterActionPayload.TOGGLE_TERMINAL, pos, 0, "");
                    return true;
                }
                if (in(mx, my, left + COL_INCL, y, 12, 16)) {
                    send(RouterActionPayload.TOGGLE_INCLUDE, pos, 0, "");
                    return true;
                }
                if (in(mx, my, left + COL_IP - 2, y, COL_NAME - COL_IP - 4, 16)) {
                    minecraft.setScreen(new IpConfigScreen(this, data, e));
                    return true;
                }

            }
        }
        if (tab == Tab.ACCESS && button == 0 && data.owner()) {
            List<String> names = data.allowed();
            for (int i = 0; i < accessRows() && accessScroll + i < names.size(); i++) {
                int y = top + 102 + i * 16;
                if (in(mx, my, left + W - 30, y - 2, 14, 12)) {
                    send(RouterActionPayload.REMOVE_PLAYER, 0, 0, names.get(accessScroll + i));
                    return true;
                }
            }
        }
        return super.mouseClicked(mx, my, button);
    }

    private void startEdit(int kind, long pos, int x, int y, int w, String value) {
        commitEdit();
        editKind = kind;
        editPos = pos;
        editStart = value;
        editor = new EditBox(font, x, y, w, 14, Component.empty());
        if (kind == 1) {
            editor.setMaxLength(3);
            editor.setFilter(s -> s.matches("\\d{0,3}"));
            editor.setHint(Component.literal("10-254").withStyle(ChatFormatting.DARK_GRAY));
            editor.setResponder(s -> editor.setTextColor(s.isEmpty() || validIp(s) ? 0xE0E0E0 : 0xFF5555));
        } else {
            editor.setMaxLength(24);
            editor.setFilter(s -> s.matches("[a-zA-Z0-9-]*"));
        }
        editor.setValue(value);
        editor.setFocused(true);
        setFocused(editor);
    }

    private static boolean validIp(String s) {
        try {
            int v = Integer.parseInt(s);
            return v >= 10 && v <= 254;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    /** Sends the edit if it changed something valid; an empty number removes the address. */
    private void commitEdit() {
        if (editor == null) {
            return;
        }
        String v = editor.getValue().strip();
        if (!v.equals(editStart)) {
            // (cell editing is no longer used: addresses are set in the IP configuration dialog)
        }
        editor = null;
        editKind = 0;
        setFocused(null);
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if (editor != null) {
            if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER || key == GLFW.GLFW_KEY_TAB) {
                commitEdit();
                return true;
            }
            if (key == GLFW.GLFW_KEY_ESCAPE) {
                editor = null;
                setFocused(null);
                return true;
            }
            editor.keyPressed(key, scan, mods);
            return true;
        }
        boolean typing = getFocused() instanceof EditBox;
        if (!typing && minecraft != null && minecraft.options.keyInventory.matches(key, scan)) {
            onClose(); // E: back, like any other window
            return true;
        }
        return super.keyPressed(key, scan, mods);
    }

    @Override
    public boolean charTyped(char c, int mods) {
        if (editor != null) {
            return editor.charTyped(c, mods);
        }
        return super.charTyped(c, mods);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double dx, double dy) {
        if (tab == Tab.DEVICES) {
            commitEdit();
            int max = Math.max(0, data.devices().size() - rows());
            scroll = Math.max(0, Math.min(max, scroll - (int) Math.signum(dy)));
            return true;
        }
        if (tab == Tab.ACCESS) {
            int max = Math.max(0, data.allowed().size() - accessRows());
            accessScroll = Math.max(0, Math.min(max, accessScroll - (int) Math.signum(dy)));
            return true;
        }
        return super.mouseScrolled(mx, my, dx, dy);
    }

    @Override
    public void onClose() {
        commitEdit();
        if (minecraft == null) {
            return;
        }
        // back to the terminal it was opened from, if that window is still open on the server
        boolean back = parent instanceof AbstractContainerScreen<?> s && minecraft.player != null
                && minecraft.player.containerMenu == s.getMenu();
        minecraft.setScreen(back ? parent : null);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
