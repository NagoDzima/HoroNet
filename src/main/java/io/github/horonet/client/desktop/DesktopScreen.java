package io.github.horonet.client.desktop;

import io.github.horonet.client.ScreenKeys;
import io.github.horonet.client.TextFit;
import io.github.horonet.net.EventLog;
import io.github.horonet.network.CliOutputPayload;
import io.github.horonet.network.DeviceCommandPayload;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import javax.annotation.Nullable;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

/**
 * The Desktop of a PC or the Network Tablet: app icons, Command Prompt, IP Configuration,
 * Wi-Fi, Event log and Network map. Every change is sent as a command line; app requests use the CLI's batch
 * form ({@code ::...}) so they never disturb a Command Prompt session (e.g. an open ssh).
 */
public class DesktopScreen extends Screen {
    enum App { HOME, CMD, IP, WIFI, LOG, MAP, STORAGE }

    private static final int TEXT = 0xFF404040;
    private static final int GREY = 0xFF707070;
    private static final int OK = 0xFF2E7D32;
    private static final int BAD = 0xFF8B3030;
    private static final int WHITE = 0xFFFFFFFF;

    private final BlockPos pos;
    private final boolean tablet;
    private CompoundTag data;
    private App app = App.HOME;
    private final Console console;
    /** Who gets the next outputs, in send order (null = the Command Prompt). */
    private final Deque<Consumer<CliOutputPayload>> pending = new ArrayDeque<>();
    private final long openedAt = System.currentTimeMillis();

    private int left;
    private int top;
    private int w;
    private int h;

    // app state
    private String message = "";
    private boolean messageBad;
    private boolean ipDhcp;
    private EditBox ipBox;
    private EditBox maskBox;
    private EditBox gwBox;
    private EditBox dnsBox;
    private EditBox ssidBox;
    private EditBox keyBox;
    private EditBox passBox;
    private EditBox meBox;
    private final List<String[]> networks = new ArrayList<>();
    private boolean networksLoaded;
    private final List<String[]> links = new ArrayList<>();
    private final List<String[]> hosts = new ArrayList<>();
    private String[] self;
    private boolean mapLoaded;
    private int logScroll;

    DesktopScreen(BlockPos pos, boolean tablet, CompoundTag data) {
        super(Component.translatable("horonet.desktop.title"));
        this.pos = pos;
        this.tablet = tablet;
        this.data = data;
        this.console = DesktopScreens.console(DesktopScreens.key(pos, tablet));
    }

    boolean matches(BlockPos p, boolean t) {
        return t ? tablet : !tablet && pos.equals(p);
    }

    private boolean locked() {
        return data.getBoolean("locked");
    }

    void setData(CompoundTag fresh) {
        boolean wasLocked = locked();
        this.data = fresh;
        if (minecraft != null && (wasLocked != locked() || app == App.IP && !editing())) {
            rebuild();
        }
    }

    private boolean editing() {
        return getFocused() instanceof EditBox;
    }

    // ------------------------------------------------------------------ commands

    private void send(String line, @Nullable Consumer<CliOutputPayload> handler) {
        pending.addLast(handler == null ? p -> toConsole(p) : handler);
        PacketDistributor.sendToServer(new DeviceCommandPayload(tablet ? DeviceSyncPayloadPos.TABLET : pos, -1, tablet, line));
    }

    /** Holder for the tablet position constant (kept here so the payload class stays untouched). */
    private static final class DeviceSyncPayloadPos {
        static final BlockPos TABLET = io.github.horonet.network.DeviceSyncPayload.TABLET_POS;
    }

    void output(CliOutputPayload p) {
        Consumer<CliOutputPayload> h = pending.pollFirst();
        if (h == null) {
            toConsole(p);
        } else {
            h.accept(p);
        }
    }

    private void toConsole(CliOutputPayload p) {
        console.waiting = false;
        console.append(p.lines());
        console.prompt = p.prompt();
        if (p.lines().contains("Password OK")) {
            console.prompt = "";
        }
    }

    /** App requests: show the first error line (or a success text) in the app's message line. */
    private Consumer<CliOutputPayload> report(String okKey) {
        return p -> {
            console.prompt = p.prompt().isEmpty() ? console.prompt : p.prompt();
            String err = null;
            for (String l : p.lines()) {
                if (l.startsWith("%") && !l.startsWith("% Note") && !l.startsWith("% Warning")) {
                    err = l.substring(1).trim();
                    break;
                }
            }
            if (err != null) {
                message = err;
                messageBad = true;
            } else {
                String info = p.lines().isEmpty() ? "" : p.lines().get(p.lines().size() - 1).trim();
                message = info.isEmpty() || info.startsWith("%") ? Component.translatable(okKey).getString() : info;
                messageBad = false;
            }
        };
    }

    private void click() {
        if (minecraft != null) {
            minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1f));
        }
    }

    // ------------------------------------------------------------------ layout

    @Override
    protected void init() {
        w = Math.min(width - 12, 460);
        h = Math.min(height - 12, 270);
        left = (width - w) / 2;
        top = (height - h) / 2;
        rebuild();
    }

    private int cx() {
        return left + 8;
    }

    private int cy() {
        return top + 22;
    }

    private int cw() {
        return w - 16;
    }

    private int ch() {
        return h - 30;
    }

    private void open(App a) {
        click();
        app = a;
        message = "";
        logScroll = 0;
        if (a == App.CMD && console.prompt.isEmpty() && !locked()) {
            console.waiting = true;
            send("", null);
        }
        if (a == App.WIFI) {
            refreshNetworks();
        }
        if (a == App.MAP) {
            refreshMap();
        }
        rebuild();
        if (a == App.STORAGE && !locked()) {
            refreshStorage();
        }
    }

    private void rebuild() {
        clearWidgets();
        setFocused(null);
        ipBox = maskBox = gwBox = dnsBox = ssidBox = keyBox = passBox = null;
        meBox = null;
        int right = left + w - 6;
        addRenderableWidget(Button.builder(Component.literal("x"), b -> onClose()).bounds(right - 14, top + 4, 14, 14).build());
        if (app != App.HOME) {
            addRenderableWidget(Button.builder(Component.literal("<"), b -> open(App.HOME))
                    .bounds(right - 30, top + 4, 14, 14).build());
        }
        if (locked()) {
            passBox = new EditBox(font, cx() + 20, cy() + 60, 140, 16, Component.empty());
            passBox.setMaxLength(32);
            passBox.setFormatter((s, i) -> net.minecraft.util.FormattedCharSequence.forward("*".repeat(s.length()),
                    net.minecraft.network.chat.Style.EMPTY));
            addRenderableWidget(passBox);
            addRenderableWidget(Button.builder(Component.translatable("horonet.desktop.unlock"), b -> unlock())
                    .bounds(cx() + 166, cy() + 60, 70, 16).build());
            setInitialFocus(passBox);
            return;
        }
        switch (app) {
            case IP -> buildIp();
            case WIFI -> buildWifi();
            case STORAGE -> buildStorage();
            case MAP -> addRenderableWidget(Button.builder(Component.translatable("horonet.desktop.refresh"),
                    b -> refreshMap()).bounds(cx() + cw() - 70, cy() + ch() - 18, 70, 16).build());
            default -> { }
        }
    }

    private void unlock() {
        if (passBox == null) {
            return;
        }
        String pw = passBox.getValue();
        passBox.setValue("");
        send(pw, p -> {
            message = p.lines().isEmpty() ? "" : p.lines().get(0);
            messageBad = !message.equals("Password OK");
        });
    }

    private CompoundTag host() {
        return data.getCompound("cfg").getCompound("host");
    }

    private CompoundTag st() {
        return data.getCompound("st");
    }

    private static String ip(int v) {
        return v == 0 ? "" : io.github.horonet.net.Ip.format(v);
    }

    private EditBox box(int x, int y, int wd, String value, String filter) {
        EditBox b = new EditBox(font, x, y, wd, 16, Component.empty());
        b.setMaxLength(filter.isEmpty() ? 63 : 15);
        if (!filter.isEmpty()) {
            b.setFilter(s -> s.matches(filter));
        }
        b.setValue(value);
        return addRenderableWidget(b);
    }

    private void buildIp() {
        CompoundTag hc = host();
        ipDhcp = hc.getBoolean("dhcp");
        int x = cx() + 4;
        int y = cy() + 4;
        addRenderableWidget(Button.builder(radio(ipDhcp, "horonet.desktop.ip.dhcp"), b -> {
            ipDhcp = true;
            click();
            send("::ip dhcp", report("horonet.desktop.ip.applied"));
            rebuild();
        }).bounds(x, y, 70, 16).build());
        addRenderableWidget(Button.builder(radio(!ipDhcp, "horonet.desktop.ip.static"), b -> {
            ipDhcp = false;
            rebuild();
        }).bounds(x + 74, y, 70, 16).build());
        int fx = ipFieldX();
        int prefix = hc.getInt("prefix");
        ipBox = box(fx, y + 24, 100, ip(hc.getInt("ip")), "[0-9.]*");
        maskBox = box(fx, y + 44, 100, hc.getInt("ip") == 0 && !ipDhcp ? "255.255.255.0"
                : ip(io.github.horonet.net.Ip.mask(prefix == 0 ? 24 : prefix)), "[0-9.]*");
        gwBox = box(fx, y + 64, 100, ip(hc.getInt("gw")), "[0-9.]*");
        dnsBox = box(fx, y + 84, 100, ip(hc.getInt("dns")), "[0-9.]*");
        for (EditBox b : new EditBox[] {ipBox, maskBox, gwBox, dnsBox}) {
            b.setEditable(!ipDhcp);
        }
        Button apply = addRenderableWidget(Button.builder(Component.translatable("horonet.desktop.ip.apply"),
                b -> applyStatic()).bounds(fx, y + 106, 100, 16).build());
        apply.active = !ipDhcp;
        if (ipDhcp) {
            addRenderableWidget(Button.builder(Component.translatable("horonet.desktop.ip.release"), b -> {
                click();
                send("::ipconfig /release", report("horonet.desktop.ip.released"));
            }).bounds(x, y + 126, 70, 16).build());
            addRenderableWidget(Button.builder(Component.translatable("horonet.desktop.ip.renew"), b -> {
                click();
                send("::ipconfig /renew", report("horonet.desktop.ip.renewed"));
            }).bounds(x + 74, y + 126, 70, 16).build());
        }
        if (!tablet && hc.getBoolean("wireless")) {
            addRenderableWidget(Button.builder(Component.translatable("horonet.desktop.ip.use_wired"), b -> {
                click();
                send("::wired", report("horonet.desktop.ip.applied"));
            }).bounds(x, y + 146, 144, 16).build());
        }
    }

    private static final String[] IP_LABELS = {"horonet.desktop.ip.address", "horonet.desktop.ip.mask",
            "horonet.desktop.ip.gateway", "horonet.desktop.ip.dns"};

    /** Fields of the IP app start after the widest caption (translations differ a lot in length). */
    private int ipFieldX() {
        int lw = 0;
        for (String k : IP_LABELS) {
            lw = Math.max(lw, font.width(Component.translatable(k)));
        }
        return cx() + 4 + Math.min(Math.max(90, lw + 8), 130);
    }

    /** Left edge of the live status column of the IP app. */
    private int ipStatusX() {
        return Math.max(cx() + 210, ipFieldX() + 116);
    }

    private static Component radio(boolean on, String key) {
        return Component.literal(on ? "(\u2022) " : "( ) ").append(Component.translatable(key));
    }

    private void applyStatic() {
        click();
        List<String> cmds = new ArrayList<>();
        String ip = ipBox.getValue().trim();
        String mask = maskBox.getValue().trim();
        cmds.add(ip.isEmpty() ? "no ip address" : "ip address " + ip + " " + (mask.isEmpty() ? "255.255.255.0" : mask));
        String gw = gwBox.getValue().trim();
        cmds.add(gw.isEmpty() ? "no ip default-gateway" : "ip default-gateway " + gw);
        String dns = dnsBox.getValue().trim();
        cmds.add(dns.isEmpty() ? "no ip dns-server" : "ip dns-server " + dns);
        send("::" + String.join("; ", cmds), report("horonet.desktop.ip.applied"));
        setFocused(null);
    }

    private void buildWifi() {
        CompoundTag hc = host();
        int x = cx() + cw() / 2 + 6;
        int y = cy() + 56;
        int bw = cw() / 2 - 10;
        ssidBox = box(x, y, bw, hc.getString("ssid"), "");
        ssidBox.setMaxLength(32);
        keyBox = box(x, y + 30, bw, hc.getString("psk"), "");
        TextFit.hint(keyBox, font, Component.translatable("horonet.desktop.wifi.key_hint").withStyle(ChatFormatting.DARK_GRAY));
        addRenderableWidget(Button.builder(Component.translatable("horonet.desktop.wifi.connect"), b -> {
            click();
            String ssid = ssidBox.getValue().trim();
            String key = keyBox.getValue();
            if (ssid.isEmpty()) {
                message = Component.translatable("horonet.desktop.wifi.need_ssid").getString();
                messageBad = true;
                return;
            }
            send("::netsh wlan connect " + quote(ssid) + (key.isEmpty() ? "" : " " + quote(key)),
                    report("horonet.desktop.wifi.connected"));
        }).bounds(x, y + 52, bw / 2 - 2, 16).build());
        addRenderableWidget(Button.builder(Component.translatable("horonet.desktop.wifi.disconnect"), b -> {
            click();
            send("::netsh wlan disconnect", report("horonet.desktop.wifi.disconnected"));
        }).bounds(x + bw / 2 + 2, y + 52, bw / 2 - 2, 16).build());
        addRenderableWidget(Button.builder(Component.translatable("horonet.desktop.refresh"), b -> refreshNetworks())
                .bounds(cx() + 4, cy() + ch() - 18, 70, 16).build());
        if (!tablet && hc.getBoolean("wireless")) {
            addRenderableWidget(Button.builder(Component.translatable("horonet.desktop.ip.use_wired"), b -> {
                click();
                send("::wired", report("horonet.desktop.ip.applied"));
            }).bounds(x, y + 74, bw, 16).build());
        }
    }

    /**
     * A free-text value as one quoted CLI word: the batch splitter keeps ';' inside quotes, and a backslash escapes
     * quotes / backslashes, so SSIDs and keys arrive unchanged.
     */
    private static String quote(String v) {
        return "\"" + v.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    private void refreshNetworks() {
        networksLoaded = false;
        send("::netsh wlan show networks /raw", p -> {
            networks.clear();
            for (String l : p.lines()) {
                String[] f = l.split("\\|", -1);
                if (f[0].equals("NET") && f.length >= 6) {
                    networks.add(f);
                }
            }
            networksLoaded = true;
        });
    }

    private void refreshMap() {
        mapLoaded = false;
        send("::netmap /raw", p -> {
            links.clear();
            self = null;
            for (String l : p.lines()) {
                String[] f = l.split("\\|", -1);
                if (f[0].equals("LINK") && f.length >= 8) {
                    links.add(f);
                } else if (f[0].equals("SELF") && f.length >= 6) {
                    self = f;
                }
            }
            mapLoaded = true;
        });
        send("::net view /raw", p -> {
            hosts.clear();
            for (String l : p.lines()) {
                String[] f = l.split("\\|", -1);
                if (f[0].equals("HOST") && f.length >= 4) {
                    hosts.add(f);
                }
            }
        });
    }

    // ------------------------------------------------------------------ input

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if (app == App.CMD && !locked()) {
            if (key == GLFW.GLFW_KEY_ESCAPE) {
                return super.keyPressed(key, scan, mods);
            }
            return console.keyPressed(key, line -> {
                if (line.trim().equalsIgnoreCase("cls")) {
                    console.clear();
                    return;
                }
                if (line.trim().equalsIgnoreCase("exit") && console.prompt.startsWith("C:\\")) {
                    open(App.HOME);
                    return;
                }
                console.waiting = true;
                send(line, null);
            });
        }
        if (locked() && passBox != null && (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER)) {
            unlock();
            return true;
        }
        if (ScreenKeys.closeOnInventoryKey(this, key, scan, editing())) {
            return true;
        }
        if (getFocused() instanceof EditBox && key != GLFW.GLFW_KEY_ESCAPE) {
            super.keyPressed(key, scan, mods);
            return true; // typing never triggers key binds
        }
        return super.keyPressed(key, scan, mods);
    }

    @Override
    public boolean charTyped(char ch, int mods) {
        if (app == App.CMD && !locked()) {
            console.type(ch);
            return true;
        }
        return super.charTyped(ch, mods);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        if (app == App.CMD) {
            return console.mouseScrolled(sy);
        }
        if (app == App.LOG) {
            logScroll = Math.max(0, logScroll + (sy > 0 ? 3 : -3));
            return true;
        }
        return super.mouseScrolled(mx, my, sx, sy);
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (super.mouseClicked(mx, my, button)) {
            return true;
        }
        if (locked()) {
            return false;
        }
        if (app == App.HOME && button == 0) {
            App a = iconAt(mx, my);
            if (a != null) {
                open(a);
                return true;
            }
        }
        if (app == App.CMD && button == 1 && console.inside(mx, my)) {
            String l = console.lineAt(mx, my);
            if (l != null && minecraft != null) {
                minecraft.keyboardHandler.setClipboard(l);
                message = Component.translatable("horonet.desktop.copied").getString();
                messageBad = false;
            }
            return true;
        }
        if (app == App.WIFI && button == 0) {
            int y = cy() + 30;
            for (String[] n : networks) {
                if (mx >= cx() + 4 && mx < cx() + cw() / 2 - 4 && my >= y && my < y + 18) {
                    click();
                    ssidBox.setValue(n[1]);
                    if (!"1".equals(n[2])) {
                        keyBox.setValue("");
                    }
                    return true;
                }
                y += 20;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ home icons

    private static final App[] ICONS = {App.CMD, App.IP, App.WIFI, App.LOG, App.MAP, App.STORAGE};

    private int[] iconRect(int i) {
        int size = 40;
        int gap = 18;
        int perRow = Math.max(1, (cw() - 12) / (size + gap));
        int x = cx() + 12 + (i % perRow) * (size + gap);
        int y = cy() + 12 + (i / perRow) * (size + 30); // room for two lines of label
        return new int[] {x, y, size};
    }

    @Nullable
    private App iconAt(double mx, double my) {
        for (int i = 0; i < ICONS.length; i++) {
            int[] r = iconRect(i);
            if (mx >= r[0] - 6 && mx < r[0] + r[2] + 6 && my >= r[1] && my < r[1] + r[2] + 12) {
                return ICONS[i];
            }
        }
        return null;
    }

    private static String appKey(App a) {
        return "horonet.desktop.app." + a.name().toLowerCase(java.util.Locale.ROOT);
    }

    // ------------------------------------------------------------------ drawing

    @Override
    public void renderBackground(GuiGraphics g, int mx, int my, float partial) {
        super.renderBackground(g, mx, my, partial);
        g.pose().pushPose();
        g.pose().translate(left, top, 0f);
        drawWindow(g, w, h);
        g.pose().popPose();
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float partial) {
        mouseX = mx;
        mouseY = my;
        float t = Math.min(1f, (System.currentTimeMillis() - openedAt) / 160f);
        float s = 0.95f + 0.05f * (1f - (1f - t) * (1f - t));
        g.pose().pushPose();
        g.pose().translate(width / 2f, height / 2f, 0);
        g.pose().scale(s, s, 1f);
        g.pose().translate(-width / 2f, -height / 2f, 0);
        super.render(g, mx, my, partial);
        Component head = Component.literal(data.getString("hostname") + "  \u2014  ")
                .append(Component.translatable(app == App.HOME ? "horonet.desktop.title" : appKey(app)));
        int headW = w - 16 - (app != App.HOME ? 34 : 18);
        TextFit.draw(g, font, head, left + 8, top + 7, headW, TEXT, false, mx, my);
        if (locked()) {
            drawLocked(g);
        } else {
            switch (app) {
                case HOME -> drawHome(g, mx, my);
                case CMD -> console.render(g, font, cx() + 2, cy() + 2, cw() - 6, ch() - 14);
                case IP -> drawIp(g);
                case WIFI -> drawWifi(g);
                case LOG -> drawLog(g);
                case MAP -> drawMap(g);
                case STORAGE -> drawStorage(g);
            }
        }
        if (!message.isEmpty()) {
            // WIFI: Refresh sits bottom-left, MAP: bottom-right
            int mx0 = cx() + (app == App.WIFI ? 80 : 2);
            int mw = app == App.MAP ? cw() - 76 : cx() + cw() - mx0 - 2;
            TextFit.draw(g, font, Component.literal(message), mx0, cy() + ch() - 12, mw, messageBad ? BAD : OK, false,
                    mx, my);
        } else if (app == App.CMD) {
            TextFit.draw(g, font, Component.translatable("horonet.desktop.cmd.hint"), cx() + 2, cy() + ch() - 10,
                    cw() - 4, GREY, false, mx, my);
        }
        g.pose().popPose();
    }

    private void drawLocked(GuiGraphics g) {
        g.drawWordWrap(font, Component.translatable("horonet.desktop.locked", data.getString("owner")),
                cx() + 20, cy() + 24, cw() - 40, TEXT);
    }

    private void drawHome(GuiGraphics g, int mx, int my) {
        int x1 = cx();
        int y1 = cy();
        g.fillGradient(x1, y1, x1 + cw(), y1 + ch(), 0xFF1F5FA8, 0xFF0E2F5C);
        for (int i = 0; i < ICONS.length; i++) {
            int[] r = iconRect(i);
            boolean hover = iconAt(mx, my) == ICONS[i];
            drawIcon(g, ICONS[i], r[0], r[1] - (hover ? 1 : 0), r[2], hover);
            // the label wraps under its icon (two lines at most) instead of running into the next one
            Component label = Component.translatable(appKey(ICONS[i]));
            List<String> lines = lines(label, r[2] + 16, 2);
            for (int l = 0; l < lines.size(); l++) {
                int lw = font.width(lines.get(l));
                g.drawString(font, lines.get(l), r[0] + r[2] / 2 - lw / 2, r[1] + r[2] + 3 + l * 10, WHITE, true);
            }
        }
        // task bar
        int by = y1 + ch() - 14;
        g.fill(x1, by, x1 + cw(), y1 + ch(), 0xCC101820);
        CompoundTag st = st();
        boolean link = st.getBoolean("link");
        String ip = st.getString("ip");
        String text = (st.getBoolean("wireless") ? "Wi-Fi " + "\u25AE".repeat(Math.max(0, st.getInt("bars")))
                + "\u25AF".repeat(Math.max(0, 4 - st.getInt("bars"))) + " " : "LAN ")
                + (ip.isEmpty() ? Component.translatable("horonet.desktop.no_address").getString() : ip + "/" + st.getInt("prefix"));
        String clock = EventLog.clock(data.getLong("time"));
        g.drawString(font, clock, x1 + cw() - 4 - font.width(clock), by + 3, WHITE, false);
        TextFit.draw(g, font, Component.literal(text), x1 + 4, by + 3, cw() - 16 - font.width(clock),
                link && st.getBoolean("usable") ? 0xFF9FE09F : 0xFFFF9F9F, false, mx, my);
        if (tablet && !data.getBoolean("carried")) {
            TextFit.draw(g, font, Component.translatable("horonet.desktop.no_tablet"), x1 + 4, by - 12, cw() - 8,
                    0xFFFFD060, true, mx, my);
        }
    }

    private void drawIcon(GuiGraphics g, App a, int x, int y, int s, boolean hover) {
        int color = switch (a) {
            case CMD -> 0xFF1E1E1E;
            case IP -> 0xFF2E7D32;
            case WIFI -> 0xFF1565C0;
            case LOG -> 0xFF8D6E63;
            case MAP -> 0xFF6A1B9A;
            case STORAGE -> 0xFF00838F;
            default -> 0xFF555555;
        };
        g.fill(x - 1, y - 1, x + s + 1, y + s + 1, hover ? 0xFFFFFFFF : 0xFF0A1A30);
        g.fill(x, y, x + s, y + s, color);
        g.fill(x, y, x + s, y + 3, 0x40FFFFFF);
        String glyph = switch (a) {
            case CMD -> ">_";
            case IP -> "IP";
            case WIFI -> "((\u2022))";
            case LOG -> "\u2261";
            case MAP -> "\u25CB-\u25CB";
            case STORAGE -> "\u25A6";
            default -> "?";
        };
        g.pose().pushPose();
        g.pose().translate(x + s / 2f, y + s / 2f - 6, 0);
        g.pose().scale(1.5f, 1.5f, 1f);
        g.drawString(font, glyph, -font.width(glyph) / 2, 0, a == App.CMD ? 0xFFC0C0C0 : WHITE, false);
        g.pose().popPose();
    }

    private void line(GuiGraphics g, Component c, int x, int y, int color) {
        g.drawString(font, c, x, y, color, false);
    }

    private int mouseX;
    private int mouseY;

    /** One line clipped to w ("…", full text as tooltip). */
    private int fitW(Component c, int max) {
        return Math.min(font.width(c), max);
    }

    private void fit(GuiGraphics g, Component c, int x, int y, int w, int color) {
        TextFit.draw(g, font, c, x, y, w, color, false, mouseX, mouseY);
    }

    /** Text wrapped to w, at most max lines; the last kept line ends with "…" when something was cut. */
    private List<String> lines(Component c, int w, int max) {
        List<String> out = new ArrayList<>();
        List<net.minecraft.network.chat.FormattedText> parts = font.getSplitter().splitLines(c, w,
                net.minecraft.network.chat.Style.EMPTY);
        for (int i = 0; i < parts.size() && i < max; i++) {
            String line = parts.get(i).getString();
            if (i == max - 1 && parts.size() > max) {
                line = TextFit.clip(font, line + " " + parts.get(i + 1).getString(), w);
            }
            out.add(line);
        }
        return out;
    }

    /** Wrapped text that stops at maxY (the last line is ellipsized, full text as tooltip); returns the next y. */
    private int wrap(GuiGraphics g, Component c, int x, int y, int w, int maxY, int color) {
        List<String> lines = lines(c, w, Math.max(1, (maxY - y) / 10));
        for (String l : lines) {
            g.drawString(font, l, x, y, color, false);
            y += 10;
        }
        if (mouseX >= x && mouseX < x + w && mouseY >= y - lines.size() * 10 && mouseY < y
                && String.join(" ", lines).length() < c.getString().length()) {
            TextFit.tooltip(c);
        }
        return y + 2;
    }

    private void drawIp(GuiGraphics g) {
        int x = cx() + 4;
        int y = cy() + 4;
        int fx = ipFieldX();
        for (int i = 0; i < IP_LABELS.length; i++) {
            fit(g, Component.translatable(IP_LABELS[i]), x, y + 28 + i * 20, fx - x - 4, TEXT);
        }
        // live status column
        int sx = ipStatusX();
        int sw = cx() + cw() - sx;
        g.fill(sx - 4, y - 2, sx + sw, y + 166, 0x18000000);
        CompoundTag st = st();
        fit(g, Component.translatable("horonet.desktop.ip.status"), sx, y, sw - 4, TEXT);
        boolean link = st.getBoolean("link");
        boolean wireless = st.getBoolean("wireless");
        fit(g, Component.translatable(wireless ? "horonet.desktop.ip.nic_wifi" : "horonet.desktop.ip.nic_wired"), sx,
                y + 14, sw - 4, GREY);
        fit(g, Component.translatable(link ? "horonet.desktop.ip.link_up" : "horonet.desktop.ip.link_down"), sx, y + 26,
                sw - 4, link ? OK : BAD);
        String ip = st.getString("ip");
        String src = st.getString("src");
        fit(g, Component.literal(ip.isEmpty() ? "-" : ip + " / " + st.getString("mask")), sx, y + 40, sw - 4,
                st.getBoolean("usable") ? TEXT : BAD);
        fit(g, Component.translatable("horonet.desktop.ip.source",
                Component.translatable("horonet.desktop.ip.src." + (src.isEmpty() ? "none" : src))), sx, y + 52, sw - 4,
                GREY);
        fit(g, Component.translatable("horonet.desktop.ip.gw_dns", dash(st.getString("gw")), dash(st.getString("dns"))),
                sx, y + 64, sw - 4, GREY);
        int ly = y + 78;
        if (st.contains("lease")) {
            CompoundTag l = st.getCompound("lease");
            long left = l.getLong("left");
            fit(g, Component.translatable("horonet.desktop.ip.lease", (left + 1199) / 1200, l.getString("server")), sx, ly,
                    sw - 4, GREY);
            ly += 12;
        }
        if ("apipa".equals(src)) {
            ly = wrap(g, Component.translatable("horonet.desktop.ip.apipa"), sx, ly, sw - 4, y + 164, BAD);
        }
        String reason = st.getString("reason");
        if (!reason.isEmpty()) {
            wrap(g, Component.translatable(reason), sx, ly, sw - 4, y + 164, BAD);
        }
    }

    private static String dash(String s) {
        return s.isEmpty() ? "-" : s;
    }

    private void drawWifi(GuiGraphics g) {
        int x = cx() + 4;
        int y = cy() + 4;
        CompoundTag st = st();
        boolean wireless = st.getBoolean("wireless");
        String ap = st.getString("ap");
        Component state = !wireless ? Component.translatable("horonet.desktop.wifi.wired_active")
                : ap.isEmpty() ? Component.translatable("horonet.desktop.wifi.not_connected")
                : Component.translatable("horonet.desktop.wifi.current", st.getString("ssid"), ap);
        boolean reason = wireless && ap.isEmpty() && !st.getString("reason").isEmpty();
        int sw = fitW(state, (reason ? cw() / 2 - 6 : cw() - 30));
        fit(g, state, x, y, sw, wireless && !ap.isEmpty() ? OK : TEXT);
        if (wireless && !ap.isEmpty()) {
            drawBars(g, x + Math.min(font.width(state), sw) + 6, y + 7, st.getInt("bars"));
        } else if (reason) {
            fit(g, Component.translatable(st.getString("reason")), x + cw() / 2 + 2, y, cw() / 2 - 8, BAD);
        }
        fit(g, Component.translatable("horonet.desktop.wifi.networks"), x, y + 16, cw() / 2 - 8, TEXT);
        int ly = cy() + 30;
        if (!networksLoaded) {
            line(g, Component.literal("..."), x + 4, ly + 4, GREY);
        } else if (networks.isEmpty()) {
            fit(g, Component.translatable("horonet.desktop.wifi.none"), x + 4, ly + 4, cw() / 2 - 16, GREY);
        }
        for (String[] n : networks) {
            if (ly > cy() + ch() - 40) {
                break;
            }
            g.fill(x, ly, cx() + cw() / 2 - 4, ly + 18, n[1].equals(st.getString("ssid")) ? 0x3A3F6FB5 : 0x18000000);
            int nw = cx() + cw() / 2 - 32 - (x + 4);
            fit(g, Component.literal(n[1]), x + 4, ly + 2, nw, TEXT);
            int sig = parse(n[3]);
            fit(g, Component.literal((("1".equals(n[2])) ? "WPA2" : Component.translatable("horonet.desktop.wifi.open").getString())
                    + "  ch " + n[4] + "  " + n[5]), x + 4, ly + 10, nw, GREY);
            drawBars(g, cx() + cw() / 2 - 26, ly + 12, sig <= 0 ? 0 : Math.min(4, 1 + sig * 4 / 100));
            ly += 20;
        }
        int fx = cx() + cw() / 2 + 6;
        fit(g, Component.translatable("horonet.desktop.wifi.ssid"), fx, cy() + 46, cw() / 2 - 10, TEXT);
        fit(g, Component.translatable("horonet.desktop.wifi.key"), fx, cy() + 76, cw() / 2 - 10, TEXT);
    }

    private static int parse(String s) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static void drawBars(GuiGraphics g, int x, int baseY, int bars) {
        for (int i = 0; i < 4; i++) {
            int bh = 2 + i * 2;
            g.fill(x + i * 4, baseY - bh, x + i * 4 + 3, baseY, i < bars ? 0xFF2E7D32 : 0xFF9A9A9A);
        }
    }

    // ------------------------------------------------------------------ Storage app (ME terminal)

    private void buildStorage() {
        meBox = box(cx() + 110, cy() + 24, 150, "", "[a-z0-9.-]{0,64}");
        meBox.setMaxLength(64);
        addRenderableWidget(Button.builder(Component.translatable("horonet.desktop.storage.set"), b -> {
            String v = meBox == null ? "" : meBox.getValue().trim();
            send(v.isEmpty() ? "::no me server" : "::me server " + v, report("horonet.desktop.storage.saved"));
        }).bounds(cx() + 264, cy() + 24, 70, 16).build());
        addRenderableWidget(Button.builder(Component.translatable("horonet.desktop.storage.open"),
                b -> send("::me terminal", report("horonet.desktop.storage.opened")))
                .bounds(cx() + 110, cy() + 48, 150, 18).build());
    }

    /** Reads "me show" into the field and the message line. */
    private void refreshStorage() {
        send("::me show", p -> {
            for (String l : p.lines()) {
                String t = l.trim();
                if (t.startsWith("ME server") && meBox != null) {
                    String v = t.replaceFirst("^ME server[ .]*", "");
                    meBox.setValue(v.startsWith("(") ? "" : v);
                } else if (t.startsWith("State")) {
                    String v = t.replaceFirst("^State[ .]*", "");
                    message = v;
                    messageBad = !v.startsWith("reachable");
                }
            }
        });
    }

    private void drawStorage(GuiGraphics g) {
        int x = cx() + 4;
        line(g, Component.translatable("horonet.desktop.storage.server"), x, cy() + 28, TEXT);
        g.drawWordWrap(font, Component.translatable("horonet.desktop.storage.hint"), x, cy() + 76, cw() - 12, GREY);
    }

    private void drawLog(GuiGraphics g) {
        ListTag log = data.getList("log", Tag.TAG_COMPOUND);
        int x = cx() + 2;
        int y = cy() + 2;
        g.fill(cx(), cy(), cx() + cw(), cy() + ch() - 14, 0x18000000);
        if (log.isEmpty()) {
            fit(g, Component.translatable("horonet.desktop.log.empty"), x + 4, y + 4, cw() - 12, GREY);
            return;
        }
        int rows = (ch() - 18) / 10;
        logScroll = Math.min(logScroll, Math.max(0, log.size() - rows));
        int from = Math.max(0, log.size() - rows - logScroll);
        for (int i = from, r = 0; i < log.size() && r < rows; i++, r++) {
            CompoundTag e = log.getCompound(i);
            String m = e.getString("m");
            String text = EventLog.clock(e.getLong("t")) + "  " + m;
            int color = m.contains("-3-") || m.contains("-2-") || m.contains("FAIL") ? BAD : m.contains("-4-") ? 0xFF8A6D00 : TEXT;
            fit(g, Component.literal(text), x + 2, y + 2 + r * 10, cw() - 8, color);
        }
    }

    private void drawMap(GuiGraphics g) {
        int mx0 = cx();
        int my0 = cy();
        int mw = cw() * 3 / 5;
        int mh = ch() - 22;
        g.fill(mx0, my0, mx0 + mw, my0 + mh, 0xFF22303C);
        if (!mapLoaded) {
            line(g, Component.literal("..."), mx0 + 6, my0 + 6, WHITE);
        } else {
            drawGraph(g, mx0, my0, mw, mh);
        }
        // segment hosts
        int hx = mx0 + mw + 8;
        int hw = cx() + cw() - hx;
        fit(g, Component.translatable("horonet.desktop.map.hosts"), hx, my0, hw, TEXT);
        int hy = my0 + 12;
        if (hosts.isEmpty()) {
            fit(g, Component.translatable("horonet.desktop.map.no_hosts"), hx, hy, hw, GREY);
        }
        for (String[] hst : hosts) {
            if (hy > my0 + mh - 10) {
                break;
            }
            int aw = font.width(hst[3]);
            fit(g, Component.literal(hst[1]), hx, hy, hw - aw - 6, TEXT);
            line(g, Component.literal(hst[3]), cx() + cw() - aw, hy, GREY);
            hy += 11;
        }
    }

    private void drawGraph(GuiGraphics g, int x0, int y0, int w0, int h0) {
        String me = self != null ? self[1] : data.getString("hostname");
        Map<String, int[]> nodes = new LinkedHashMap<>();
        nodes.put(me, null);
        if (self != null && !self[4].isEmpty()) {
            nodes.put(self[4], null);
        }
        for (String[] l : links) {
            nodes.putIfAbsent(l[1], null);
            nodes.putIfAbsent(l[3], null);
        }
        if (nodes.size() == 1 && links.isEmpty()) {
            fit(g, Component.translatable("horonet.desktop.map.none"), x0 + 6, y0 + 6, w0 - 12, WHITE);
        }
        int n = nodes.size();
        int i = 0;
        double cxm = x0 + w0 / 2.0;
        double cym = y0 + h0 / 2.0;
        double rx = w0 / 2.0 - 34;
        double ry = h0 / 2.0 - 16;
        for (Map.Entry<String, int[]> e : nodes.entrySet()) {
            double a = n == 1 ? 0 : -Math.PI / 2 + 2 * Math.PI * i / n;
            int px = (int) (n == 1 ? cxm : cxm + Math.cos(a) * rx);
            int py = (int) (n == 1 ? cym : cym + Math.sin(a) * ry);
            e.setValue(new int[] {px, py});
            i++;
        }
        for (String[] l : links) {
            int[] a = nodes.get(l[1]);
            int[] b = nodes.get(l[3]);
            boolean up = "up".equals(l[5]) && "up".equals(l[6]);
            drawLine(g, a[0], a[1], b[0], b[1], up ? 0xFF4CAF50 : 0xFFE05050, false);
        }
        if (self != null && !self[4].isEmpty()) {
            int[] a = nodes.get(me);
            int[] b = nodes.get(self[4]);
            drawLine(g, a[0], a[1], b[0], b[1], 0xFF64B5F6, true);
        }
        for (Map.Entry<String, int[]> e : nodes.entrySet()) {
            int[] p = e.getValue();
            boolean isMe = e.getKey().equals(me);
            g.fill(p[0] - 4, p[1] - 4, p[0] + 4, p[1] + 4, isMe ? 0xFFFFD54F : 0xFFB0BEC5);
            String name = TextFit.clip(font, e.getKey(), 70);
            g.drawString(font, name, p[0] - font.width(name) / 2, p[1] + 6, isMe ? 0xFFFFD54F : WHITE, true);
        }
    }

    /** A 1-pixel line from small fills (dashed for Wi-Fi). */
    private static void drawLine(GuiGraphics g, int x1, int y1, int x2, int y2, int color, boolean dashed) {
        int steps = Math.max(Math.abs(x2 - x1), Math.abs(y2 - y1));
        for (int s = 0; s <= steps; s++) {
            if (dashed && s / 3 % 2 == 1) {
                continue;
            }
            int x = x1 + (x2 - x1) * s / Math.max(1, steps);
            int y = y1 + (y2 - y1) * s / Math.max(1, steps);
            g.fill(x, y, x + 1, y + 1, color);
        }
    }

    /** Vanilla window frame (same look as the other HoroNet screens). */
    static void drawWindow(GuiGraphics g, int w, int h) {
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

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
