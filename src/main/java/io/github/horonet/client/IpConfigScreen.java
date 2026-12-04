package io.github.horonet.client;

import io.github.horonet.network.Ip;
import io.github.horonet.network.RouterActionPayload;
import io.github.horonet.network.RouterSyncPayload;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

/**
 * "IP Configuration" of one device, like the Desktop tab of a Packet Tracer PC: DHCP or Static, and for static the
 * IPv4 address, subnet mask (always /24 here), default gateway and DNS server.
 */
public class IpConfigScreen extends Screen {
    private static final int W = 250;
    private static final int H = 168;
    private static final int TEXT = 0xFF404040;
    private static final int GREY = 0xFF707070;
    private static final int OK = 0xFF2E7D32;
    private static final int BAD = 0xFF8B3030;

    private final RouterScreen parent;
    private final RouterSyncPayload data;
    private final RouterSyncPayload.Entry entry;
    private boolean dhcp;
    private int left;
    private int top;
    private EditBox ipBox;
    private EditBox gwBox;
    private EditBox dnsBox;
    private Component error;

    public IpConfigScreen(RouterScreen parent, RouterSyncPayload data, RouterSyncPayload.Entry entry) {
        super(Component.translatable("horonet.ip.title"));
        this.parent = parent;
        this.data = data;
        this.entry = entry;
        this.dhcp = entry.dhcp();
    }

    RouterScreen parent() {
        return parent;
    }

    /** Why a device is not online (a translation key), or null when it is. */
    public static String reason(RouterSyncPayload data, RouterSyncPayload.Entry e) {
        if (e.online()) {
            return null;
        }
        if (!data.configured()) {
            return "horonet.ip.reason.router";
        }
        if (!e.include()) {
            return "horonet.ip.reason.excluded";
        }
        if (e.ip() <= 0) {
            return e.dhcp() ? "horonet.ip.reason.dhcp" : "horonet.ip.reason.none";
        }
        if (e.gateway() != data.routerIp()) {
            return "horonet.ip.reason.gateway";
        }
        return "horonet.ip.reason.conflict";
    }

    @Override
    protected void init() {
        left = (width - W) / 2;
        top = (height - H) / 2;
        String ip = ipBox != null ? ipBox.getValue() : data.full(entry.ip());
        String gw = gwBox != null ? gwBox.getValue() : data.full(entry.gateway());
        String dns = dnsBox != null ? dnsBox.getValue() : data.full(entry.dns());
        Button d = addRenderableWidget(Button.builder(Component.literal("DHCP"), b -> {
            dhcp = true;
            rebuildKeep();
        }).bounds(left + 10, top + 40, 70, 16).build());
        d.active = !dhcp;
        Button s = addRenderableWidget(Button.builder(Component.translatable("horonet.ip.static"), b -> {
            dhcp = false;
            rebuildKeep();
        }).bounds(left + 84, top + 40, 70, 16).build());
        s.active = dhcp;
        String hintIp = data.configured() ? data.subnet() + ".10" : "192.168.1.10";
        String hintGw = data.configured() ? data.full(data.routerIp()) : "192.168.1.1";
        ipBox = field(top + 64, ip, hintIp);
        gwBox = field(top + 100, gw, hintGw);
        dnsBox = field(top + 118, dns, data.configured() ? data.subnet() + ".3" : "192.168.1.3");
        addRenderableWidget(Button.builder(Component.translatable("horonet.router.save"), b -> save())
                .bounds(left + W - 88, top + H - 22, 80, 16).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.back"), b -> onClose())
                .bounds(left + 8, top + H - 22, 80, 16).build());
    }

    private EditBox field(int y, String value, String hint) {
        EditBox b = new EditBox(font, left + 120, y, 120, 16, Component.empty());
        b.setMaxLength(15);
        b.setFilter(v -> v.matches("[0-9.]*"));
        b.setValue(value);
        b.setHint(Component.literal(hint).withStyle(ChatFormatting.DARK_GRAY));
        b.setEditable(!dhcp && data.owner());
        return addRenderableWidget(b);
    }

    private void rebuildKeep() {
        clearWidgets();
        init();
    }

    private void save() {
        if (!data.owner()) {
            return;
        }
        if (dhcp) {
            parent.send(RouterActionPayload.SET_IP, entry.pos().asLong(), Ip.pack(0, 0, 0, 1), "");
            onClose();
            return;
        }
        if (!data.configured()) {
            error = Component.translatable("horonet.net.router_unconfigured");
            return;
        }
        int ip = Ip.octet(ipBox.getValue(), data.subnet());
        int gw = Ip.octet(gwBox.getValue(), data.subnet());
        int dns = Ip.octet(dnsBox.getValue(), data.subnet());
        error = check(ip, "horonet.ip.field.ip");
        if (error == null) {
            error = check(gw, "horonet.ip.field.gateway");
        }
        if (error == null) {
            error = check(dns, "horonet.ip.field.dns");
        }
        if (error == null) {
            parent.send(RouterActionPayload.SET_IP, entry.pos().asLong(), Ip.pack(ip, gw, dns, 0), "");
            onClose();
        }
    }

    private Component check(int v, String field) {
        return switch (v) {
            case -1 -> Component.translatable("horonet.ip.err.format", Component.translatable(field));
            case -2 -> Component.translatable("horonet.ip.err.subnet", Component.translatable(field), data.subnet() + ".x");
            case -3 -> Component.translatable("horonet.ip.err.host", Component.translatable(field));
            default -> null;
        };
    }

    @Override
    public void renderBackground(GuiGraphics g, int mx, int my, float partial) {
        super.renderBackground(g, mx, my, partial);
        g.pose().pushPose();
        g.pose().translate(left, top, 0f);
        PanelPainter.drawWindow(g, W, H);
        g.pose().popPose();
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float partial) {
        super.render(g, mx, my, partial);
        ItemStack icon = new ItemStack(BuiltInRegistries.BLOCK.get(entry.block()).asItem());
        g.renderItem(icon, left + 8, top + 4);
        Component name = BuiltInRegistries.BLOCK.get(entry.block()).getName();
        g.drawString(font, font.plainSubstrByWidth(name.getString(), W - 40), left + 28, top + 6, TEXT, false);
        g.drawString(font, entry.pos().toShortString(), left + 28, top + 16, GREY, false);
        String r = reason(data, entry);
        Component status = r == null ? Component.translatable("horonet.ip.online") : Component.translatable(r);
        g.drawString(font, font.plainSubstrByWidth(status.getString(), W - 16), left + 8, top + 28, r == null ? OK : BAD, false);
        int lx = left + 10;
        g.drawString(font, Component.translatable("horonet.ip.field.ip"), lx, top + 68, GREY, false);
        g.drawString(font, Component.translatable("horonet.ip.field.mask"), lx, top + 86, GREY, false);
        g.drawString(font, Ip.MASK, left + 124, top + 86, TEXT, false);
        g.drawString(font, Component.translatable("horonet.ip.field.gateway"), lx, top + 104, GREY, false);
        g.drawString(font, Component.translatable("horonet.ip.field.dns"), lx, top + 122, GREY, false);
        if (error != null) {
            g.drawString(font, font.plainSubstrByWidth(error.getString(), W - 16), left + 8, top + 136, BAD, false);
        } else if (dhcp) {
            g.drawString(font, Component.translatable("horonet.ip.dhcp_hint"), left + 8, top + 136, GREY, false);
        }
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if (key == org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER) {
            save();
            return true;
        }
        return super.keyPressed(key, scan, mods);
    }

    @Override
    public void onClose() {
        if (minecraft != null) {
            minecraft.setScreen(parent);
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
