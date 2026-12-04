package io.github.horonet.client;

import io.github.horonet.network.ServiceActionPayload;
import io.github.horonet.network.ServiceSyncPayload;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * A repeater: like joining a Wi-Fi network, the owner picks the network to extend from the list of those whose
 * coverage reaches the repeater. Nothing joins by itself.
 */
public class RepeaterScreen extends Screen {
    private static final int W = 260;
    private static final int H = 170;
    private static final int TEXT = 0xFF404040;
    private static final int GREY = 0xFF707070;

    private ServiceSyncPayload data;
    private int left;
    private int top;

    public RepeaterScreen(ServiceSyncPayload data) {
        super(Component.translatable("block.horonet.repeater"));
        this.data = data;
    }

    BlockPos pos() {
        return data.pos();
    }

    void update(ServiceSyncPayload fresh) {
        data = fresh;
        rebuild();
    }

    @Override
    protected void init() {
        left = (width - W) / 2;
        top = (height - H) / 2;
        rebuild();
    }

    private void rebuild() {
        clearWidgets();
        addRenderableWidget(Button.builder(Component.literal("?"),
                        b -> io.github.horonet.client.manual.ManualOpener.open("repeater"))
                .bounds(left + W - 22, top + 3, 16, 14).build());
        int y = top + 54;
        for (ServiceSyncPayload.Row r : data.entries()) {
            if (y > top + H - 40) {
                break;
            }
            boolean linked = (r.ip() & 1) != 0;
            boolean owner = (r.ip() & 2) != 0;
            Button b = Button.builder(Component.translatable(linked ? "horonet.repeater.connected" : "horonet.repeater.connect"),
                    btn -> send(ServiceActionPayload.LINK, r.id())).bounds(left + W - 98, y - 4, 90, 16).build();
            b.active = owner && !linked;
            addRenderableWidget(b);
            y += 20;
        }
        if (!data.ssid().isEmpty()) {
            addRenderableWidget(Button.builder(Component.translatable("horonet.repeater.disconnect"),
                    b -> send(ServiceActionPayload.UNLINK, 0)).bounds(left + 8, top + H - 24, 120, 16).build());
        }
    }

    private void send(int action, long target) {
        if (minecraft != null && minecraft.getConnection() != null) {
            PacketDistributor.sendToServer(new ServiceActionPayload(data.pos(), action, 0, 0, target, ""));
            minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1f));
        }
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
        g.drawString(font, title, left + 8, top + 6, TEXT, false);
        Component status = data.ssid().isEmpty() ? Component.translatable("horonet.repeater.none")
                : data.online() ? Component.translatable("horonet.repeater.active", data.ssid())
                : Component.translatable("horonet.repeater.inactive", data.ssid());
        int color = data.ssid().isEmpty() ? GREY : data.online() ? 0xFF2E7D32 : 0xFF8B3030;
        int y = top + 22;
        for (var line : font.split(status, W - 16)) {
            g.drawString(font, line, left + 8, y, color, false);
            y += 10;
        }
        g.drawString(font, Component.translatable("horonet.repeater.networks"), left + 8, top + 42, 0xFF3F6FB5, false);
        y = top + 54;
        for (ServiceSyncPayload.Row r : data.entries()) {
            if (y > top + H - 40) {
                break;
            }
            g.drawString(font, font.plainSubstrByWidth(r.text(), W - 116), left + 10, y, TEXT, false);
            y += 20;
        }
        if (data.entries().isEmpty()) {
            g.drawString(font, Component.translatable("horonet.repeater.no_networks"), left + 10, y, GREY, false);
        }
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if (minecraft != null && minecraft.options.keyInventory.matches(key, scan)) {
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
