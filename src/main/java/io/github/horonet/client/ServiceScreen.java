package io.github.horonet.client;

import io.github.horonet.network.Ip;
import io.github.horonet.network.ServiceActionPayload;
import io.github.horonet.network.ServiceSyncPayload;
import java.util.List;
import javax.annotation.Nullable;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * A DHCP or DNS server, set up like in Cisco Packet Tracer: its own static address, the service switch, and either
 * the DHCP pool (default gateway, DNS server, start IP address, maximum number of users) or the DNS records.
 * Changes are made in the fields and saved with one button.
 */
public class ServiceScreen extends Screen {
    private static final int W = 300;
    private static final int H = 236;
    private static final int TEXT = 0xFF404040;
    private static final int GREY = 0xFF707070;
    private static final int OK = 0xFF2E7D32;
    private static final int BAD = 0xFF8B3030;
    private static final int FX = 130; // x of the fields

    private ServiceSyncPayload data;
    private int left;
    private int top;
    private int height2;
    private int scroll;
    private boolean on;
    private final long openedAt = System.currentTimeMillis();
    @Nullable private Component error;

    private EditBox ipBox;
    @Nullable private EditBox gwBox;
    @Nullable private EditBox dnsBox;
    @Nullable private EditBox startBox;
    @Nullable private EditBox maxBox;
    @Nullable private EditBox nameBox;
    @Nullable private EditBox recIpBox;

    public ServiceScreen(ServiceSyncPayload data) {
        super(Component.translatable(data.kind() == ServiceSyncPayload.DHCP ? "block.horonet.dhcp_server" : "block.horonet.dns_server"));
        this.data = data;
        this.on = data.enabled();
    }

    BlockPos pos() {
        return data.pos();
    }

    private boolean dhcp() {
        return data.kind() == ServiceSyncPayload.DHCP;
    }

    void update(ServiceSyncPayload fresh) {
        String[] keep = {val(ipBox), val(gwBox), val(dnsBox), val(startBox), val(maxBox), val(nameBox), val(recIpBox)};
        boolean subnetChanged = !fresh.subnet().equals(data.subnet());
        this.data = fresh;
        this.on = fresh.enabled();
        rebuild();
        if (!subnetChanged) {
            set(ipBox, keep[0]);
            set(gwBox, keep[1]);
            set(dnsBox, keep[2]);
            set(startBox, keep[3]);
            set(maxBox, keep[4]);
        }
        set(nameBox, keep[5]);
        set(recIpBox, keep[6]);
        scroll = Math.max(0, Math.min(scroll, Math.max(0, rowsAll() - rows())));
    }

    private static String val(@Nullable EditBox b) {
        return b == null ? null : b.getValue();
    }

    private static void set(@Nullable EditBox b, @Nullable String v) {
        if (b != null && v != null) {
            b.setValue(v);
        }
    }

    @Override
    protected void init() {
        height2 = Math.min(H, height - 4);
        left = (width - W) / 2;
        top = Math.max(2, (height - height2) / 2);
        rebuild();
    }

    private EditBox address(int y, int value, String hint) {
        EditBox b = new EditBox(font, left + FX, y, 110, 16, Component.empty());
        b.setMaxLength(15);
        b.setFilter(s -> s.matches("[0-9.]*"));
        b.setValue(data.full(value));
        b.setHint(Component.literal(hint).withStyle(ChatFormatting.DARK_GRAY));
        b.setEditable(data.owner());
        return addRenderableWidget(b);
    }

    private String sample(int last) {
        return (data.subnet().isEmpty() ? "192.168.1" : data.subnet()) + "." + last;
    }

    private void rebuild() {
        clearWidgets();
        setFocused(null);
        gwBox = dnsBox = startBox = maxBox = nameBox = recIpBox = null;
        boolean owner = data.owner();
        addRenderableWidget(Button.builder(Component.literal("?"),
                        b -> io.github.horonet.client.manual.ManualOpener.open(dhcp() ? "addresses" : "names"))
                .bounds(left + W - 22, top + 3, 16, 14).build());
        ipBox = address(top + 40, data.ip(), sample(dhcp() ? 2 : 3));
        Button sw = addRenderableWidget(Button.builder(Component.translatable(on ? "horonet.service.on" : "horonet.service.off"), b -> {
            on = !on;
            b.setMessage(Component.translatable(on ? "horonet.service.on" : "horonet.service.off"));
        }).bounds(left + FX, top + 58, 110, 16).build());
        sw.active = owner;
        if (dhcp()) {
            gwBox = address(top + 80, data.poolGateway(), sample(1));
            dnsBox = address(top + 98, data.poolDns(), sample(3));
            startBox = address(top + 116, data.poolStart(), sample(100));
            maxBox = new EditBox(font, left + FX, top + 134, 40, 16, Component.empty());
            maxBox.setMaxLength(3);
            maxBox.setFilter(s -> s.matches("[0-9]{0,3}"));
            maxBox.setValue(String.valueOf(data.poolMax()));
            maxBox.setEditable(owner);
            addRenderableWidget(maxBox);
        } else {
            nameBox = new EditBox(font, left + 10, top + 98, 100, 16, Component.empty());
            nameBox.setMaxLength(24);
            nameBox.setFilter(s -> s.matches("[a-zA-Z0-9-]*"));
            nameBox.setHint(Component.translatable("horonet.service.name_hint").withStyle(ChatFormatting.DARK_GRAY));
            nameBox.setEditable(owner);
            addRenderableWidget(nameBox);
            recIpBox = new EditBox(font, left + 128, top + 98, 104, 16, Component.empty());
            recIpBox.setMaxLength(15);
            recIpBox.setFilter(s -> s.matches("[0-9.]*"));
            recIpBox.setHint(Component.literal(sample(10)).withStyle(ChatFormatting.DARK_GRAY));
            recIpBox.setEditable(owner);
            addRenderableWidget(recIpBox);
            Button add = addRenderableWidget(Button.builder(Component.translatable("horonet.service.add"), b -> addRecord())
                    .bounds(left + W - 62, top + 98, 54, 16).build());
            add.active = owner;
        }
        Button save = addRenderableWidget(Button.builder(Component.translatable("horonet.router.save"), b -> save())
                .bounds(left + W - 62, top + (dhcp() ? 134 : 58), 54, 16).build());
        save.active = owner;
    }

    /** Last part of a typed address, or null after showing what is wrong with it. */
    @Nullable
    private Integer parse(@Nullable EditBox b, String field) {
        if (b == null) {
            return 0;
        }
        if (data.subnet().isEmpty()) {
            error = Component.translatable("horonet.net.router_unconfigured");
            return null;
        }
        int v = Ip.octet(b.getValue(), data.subnet());
        Component f = Component.translatable(field);
        error = switch (v) {
            case -1 -> Component.translatable("horonet.ip.err.format", f);
            case -2 -> Component.translatable("horonet.ip.err.subnet", f, data.subnet() + ".x");
            case -3 -> Component.translatable("horonet.ip.err.host", f);
            default -> null;
        };
        return error == null ? v : null;
    }

    private void save() {
        Integer ip = parse(ipBox, "horonet.service.own_ip");
        if (ip == null) {
            return;
        }
        if (!dhcp()) {
            send(ServiceActionPayload.SET_DNS, Ip.pack(ip, on ? 1 : 0, 0, 0), 0, "");
            return;
        }
        Integer gw = parse(gwBox, "horonet.ip.field.gateway");
        Integer dns = gw == null ? null : parse(dnsBox, "horonet.ip.field.dns");
        Integer start = dns == null ? null : parse(startBox, "horonet.service.start");
        if (start == null) {
            return;
        }
        int max;
        try {
            max = Math.max(1, Math.min(254, Integer.parseInt(maxBox.getValue())));
        } catch (NumberFormatException e) {
            max = 50;
        }
        send(ServiceActionPayload.SET_DHCP, Ip.pack(ip, on ? 1 : 0, 0, 0), Ip.pack(start, max, gw, dns), "");
    }

    private void addRecord() {
        if (nameBox == null || nameBox.getValue().isBlank()) {
            return;
        }
        Integer ip = parse(recIpBox, "horonet.ip.field.ip");
        if (ip == null || ip == 0) {
            return;
        }
        send(ServiceActionPayload.DNS_ADD, ip, 0, nameBox.getValue().strip());
        nameBox.setValue("");
        recIpBox.setValue("");
    }

    private void send(int action, int a, int b, String text) {
        if (minecraft != null && minecraft.getConnection() != null) {
            PacketDistributor.sendToServer(new ServiceActionPayload(data.pos(), action, a, b, 0L, text));
            minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1f));
        }
    }

    // ------------------------------------------------------------------ drawing

    @Override
    public void renderBackground(GuiGraphics g, int mx, int my, float partial) {
        super.renderBackground(g, mx, my, partial);
        g.pose().pushPose();
        g.pose().translate(left, top, 0f);
        PanelPainter.drawWindow(g, W, height2);
        g.pose().popPose();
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
        Component status;
        int color = BAD;
        if (data.subnet().isEmpty()) {
            status = Component.translatable("horonet.net.router_unconfigured");
        } else if (data.ip() <= 0) {
            status = Component.translatable("horonet.service.no_ip");
        } else if (!data.enabled()) {
            status = Component.translatable("horonet.service.disabled");
            color = 0xFFB08000;
        } else if (!data.online()) {
            status = Component.translatable("horonet.service.conflict");
        } else {
            status = Component.translatable("horonet.service.linked", data.ssid());
            color = OK;
        }
        g.drawString(font, font.plainSubstrByWidth(status.getString(), W - 16), left + 8, top + 22, color, false);
        label(g, "horonet.service.own_ip", top + 44);
        label(g, "horonet.service.service", top + 62);
        if (dhcp()) {
            g.drawString(font, Component.translatable("horonet.service.pool"), left + 8, top + 72, 0xFF3F6FB5, false);
            label(g, "horonet.ip.field.gateway", top + 84);
            label(g, "horonet.ip.field.dns", top + 102);
            label(g, "horonet.service.start", top + 120);
            label(g, "horonet.service.max", top + 138);
            g.drawString(font, Component.translatable("horonet.service.leases"), left + 10, top + 160, GREY, false);
        } else {
            g.drawString(font, Component.translatable("horonet.service.records"), left + 10, top + 84, 0xFF3F6FB5, false);
            g.drawString(font, "→", left + 115, top + 102, TEXT, false);
        }
        if (error != null) {
            g.drawString(font, font.plainSubstrByWidth(error.getString(), W - 16), left + 8, top + height2 - 12, BAD, false);
        }
        drawRows(g, mx, my);
        g.pose().popPose();
    }

    private void label(GuiGraphics g, String key, int y) {
        g.drawString(font, Component.translatable(key), left + 10, y, GREY, false);
    }

    private int rowsTop() {
        return top + (dhcp() ? 172 : 120);
    }

    private int rows() {
        return Math.max(1, (top + height2 - 16 - rowsTop()) / 12);
    }

    private int rowsAll() {
        return data.entries().size() + (dhcp() ? 0 : data.suggestions().size());
    }

    private void drawRows(GuiGraphics g, int mx, int my) {
        List<ServiceSyncPayload.Row> e = data.entries();
        int y = rowsTop();
        int shown = 0;
        for (int i = scroll; i < rowsAll() && shown < rows(); i++, shown++) {
            boolean suggestion = i >= e.size();
            ServiceSyncPayload.Row r = suggestion ? data.suggestions().get(i - e.size()) : e.get(i);
            String addr = data.full(r.ip());
            if (dhcp()) {
                g.drawString(font, addr, left + 12, y, OK, false);
                g.drawString(font, font.plainSubstrByWidth(r.text(), 150), left + 120, y, TEXT, false);
            } else if (!suggestion) {
                g.drawString(font, font.plainSubstrByWidth(r.text(), 110), left + 12, y, TEXT, false);
                g.drawString(font, "→ " + addr, left + 128, y, OK, false);
                if (data.owner()) {
                    boolean hover = mx >= left + W - 22 && mx < left + W - 10 && my >= y - 1 && my < y + 10;
                    g.drawString(font, "x", left + W - 18, y, hover ? 0xFFAA0000 : GREY, false);
                }
            } else {
                boolean hover = data.owner() && mx >= left + 10 && mx < left + W - 10 && my >= y - 1 && my < y + 10;
                g.drawString(font, Component.translatable("horonet.service.suggest", r.text(), addr),
                        left + 12, y, hover ? 0xFF3F6FB5 : 0xFF909090, false);
            }
            y += 12;
        }
        if (rowsAll() == 0) {
            g.drawString(font, Component.translatable(dhcp() ? "horonet.service.no_leases" : "horonet.service.no_records"),
                    left + 12, y, GREY, false);
        }
    }

    // ------------------------------------------------------------------ input

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (button == 0 && data.owner() && !dhcp()) {
            List<ServiceSyncPayload.Row> e = data.entries();
            int y = rowsTop();
            int shown = 0;
            for (int i = scroll; i < rowsAll() && shown < rows(); i++, shown++) {
                boolean suggestion = i >= e.size();
                if (my >= y - 1 && my < y + 10) {
                    if (!suggestion && mx >= left + W - 22 && mx < left + W - 10) {
                        send(ServiceActionPayload.DNS_REMOVE, e.get(i).ip(), 0, "");
                        return true;
                    }
                    if (suggestion && nameBox != null) {
                        ServiceSyncPayload.Row r = data.suggestions().get(i - e.size());
                        nameBox.setValue(r.text());
                        recIpBox.setValue(data.full(r.ip()));
                        return true;
                    }
                }
                y += 12;
            }
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double dx, double dy) {
        scroll = Math.max(0, Math.min(Math.max(0, rowsAll() - rows()), scroll - (int) Math.signum(dy)));
        return true;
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
