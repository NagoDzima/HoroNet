package io.github.horonet.client;

import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexSorting;
import io.github.horonet.network.MenuSnapshot;
import io.github.horonet.network.SlotView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.FogRenderer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import org.joml.Matrix4f;
import org.joml.Matrix4fStack;
import org.lwjgl.opengl.GL11;

/**
 * Paints a panel into its own off-screen framebuffer with the normal GUI pipeline,
 * exactly like a real screen would look (backgrounds, item icons, counts, durability bars).
 * Only happens when the contents change, not every frame.
 */
final class PanelPainter {
    /** Supersampling: the framebuffer has 2x the GUI resolution for crisper items. */
    static final int SCALE = 2;

    private static final int TEXT = 0x404040;

    private PanelPainter() {}

    static void paint(Sheet sheet) {
        Minecraft mc = Minecraft.getInstance();
        Layout l = sheet.layout;
        if (l == null || sheet.snapshot == null) {
            return;
        }
        int tw = l.width * SCALE;
        int th = l.height * SCALE;

        if (sheet.target == null || sheet.target.width != tw || sheet.target.height != th) {
            if (sheet.target != null) {
                sheet.target.destroyBuffers();
            }
            sheet.target = new TextureTarget(tw, th, true, Minecraft.ON_OSX);
            sheet.target.setFilterMode(GL11.GL_NEAREST);
            if (sheet.texture == null) {
                sheet.texture = new PanelTexture();
                sheet.texture.setTarget(sheet.target);
                mc.getTextureManager().register(sheet.textureId, sheet.texture);
            } else {
                sheet.texture.setTarget(sheet.target);
            }
        }

        TextureTarget target = sheet.target;
        target.setClearColor(0f, 0f, 0f, 0f);
        target.clear(Minecraft.ON_OSX);
        target.bindWrite(true);

        Matrix4f oldProjection = new Matrix4f(RenderSystem.getProjectionMatrix());
        VertexSorting oldSorting = RenderSystem.getVertexSorting();
        Matrix4fStack modelView = RenderSystem.getModelViewStack();
        modelView.pushMatrix();
        try {
            RenderSystem.setProjectionMatrix(
                    new Matrix4f().setOrtho(0f, l.width, l.height, 0f, 1000f, 21000f),
                    VertexSorting.ORTHOGRAPHIC_Z);
            modelView.translation(0f, 0f, -11000f);
            RenderSystem.applyModelViewMatrix();
            FogRenderer.setupNoFog();
            Lighting.setupFor3DItems();

            GuiGraphics g = new GuiGraphics(mc, mc.renderBuffers().bufferSource());
            draw(g, l, sheet.snapshot, mc.font);
            // a faint ear of wheat in the title bar corner of every hologram, barely there
            HarvestArt.wheat(g, l.width - HarvestArt.WHEAT_W - 4, 3, 0.35f);
            g.flush();
        } finally {
            modelView.popMatrix();
            RenderSystem.applyModelViewMatrix();
            RenderSystem.setProjectionMatrix(oldProjection, oldSorting);
            mc.getMainRenderTarget().bindWrite(true);
        }
        sheet.dirty = false;
    }

    /**
     * Draws a whole window at (0, 0) in the current pose: background, labels, furnace progress, items.
     * Used both for holograms (into a framebuffer) and for pinned windows (directly on screen).
     */
    static void draw(GuiGraphics g, Layout l, MenuSnapshot snap, Font font) {
        // background
        switch (l.kind) {
            case CHEST -> {
                int top = l.rows * 18 + 17;
                g.blit(Layout.GENERIC_54, 0, 0, 0, 0, 176, top);
                g.blit(Layout.GENERIC_54, 0, top, 0, 126, 176, 96);
            }
            case TEXTURE, INVENTORY -> {
                if (l.texture != null) {
                    g.blit(l.texture, 0, 0, 0, 0, l.width, l.height);
                }
            }
            case PROCEDURAL -> {
                drawWindow(g, l.width, l.height);
                for (SlotView s : snap.slots()) {
                    drawSlot(g, s.x(), s.y());
                }
            }
        }

        // furnace flame and arrow, same sprites and maths as AbstractFurnaceScreen
        if (l.furnaceSprites != null && snap.burn() >= 0f) {
            if (snap.lit() >= 0f) {
                int k = Mth.ceil(snap.lit() * 13f) + 1;
                g.blitSprite(ResourceLocation.withDefaultNamespace(l.furnaceSprites + "/lit_progress"),
                        14, 14, 0, 14 - k, 56, 36 + 14 - k, 14, k);
            }
            int b = Mth.ceil(snap.burn() * 24f);
            if (b > 0) {
                g.blitSprite(ResourceLocation.withDefaultNamespace(l.furnaceSprites + "/burn_progress"),
                        24, 16, 0, 0, 79, 34, b, 16);
            }
        }

        // labels, same positions and colour as vanilla screens
        Component title = snap.title();
        if (l.kind == Layout.Kind.INVENTORY) {
            g.drawString(font, Component.translatable("container.crafting"), 97, 8, TEXT, false);
        } else if (l.titleAlign != Layout.TitleAlign.NONE && !title.getString().isEmpty()) {
            Component shown = l.titleAlign == Layout.TitleAlign.CENTER ? TextFit.clip(font, title, l.width - 16)
                    : TextFit.clip(font, title, l.width - l.titleX - 8);
            int x = l.titleAlign == Layout.TitleAlign.CENTER ? (l.width - font.width(shown)) / 2 : l.titleX;
            g.drawString(font, shown, x, l.titleY, TEXT, false);
        }
        if (l.inventoryLabel && hasPlayerInventory(snap)) {
            g.drawString(font, Component.translatable("container.inventory"), 8, l.inventoryLabelY, TEXT, false);
        }

        // items
        for (SlotView s : snap.slots()) {
            if (!s.stack().isEmpty()) {
                g.renderItem(s.stack(), s.x(), s.y());
                g.renderItemDecorations(font, s.stack(), s.x(), s.y());
            }
        }
    }

    private static boolean hasPlayerInventory(MenuSnapshot snap) {
        for (SlotView s : snap.slots()) {
            if (s.playerInv()) {
                return true;
            }
        }
        return false;
    }

    /** Vanilla window frame: black outline, white top-left bevel, dark bottom-right bevel. */
    static void drawWindow(GuiGraphics g, int w, int h) {
        final int black = 0xFF000000;
        final int white = 0xFFFFFFFF;
        final int bg = 0xFFC6C6C6;
        final int shadow = 0xFF555555;

        // outline with cut corners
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

        // body
        g.fill(2, 2, w - 2, h - 2, bg);
        g.fill(3, 1, w - 3, h - 1, bg);
        g.fill(1, 3, w - 1, h - 3, bg);

        // bevels
        g.fill(3, 1, w - 4, 3, white);
        g.fill(1, 3, 3, h - 4, white);
        g.fill(3, 3, 4, 4, white);
        g.fill(4, h - 3, w - 3, h - 1, shadow);
        g.fill(w - 3, 4, w - 1, h - 3, shadow);
        g.fill(w - 4, h - 4, w - 3, h - 3, shadow);
    }

    /** Vanilla slot: dark top-left edge, white bottom-right edge, grey inside. */
    static void drawSlot(GuiGraphics g, int x, int y) {
        g.fill(x - 1, y - 1, x + 17, y + 17, 0xFFFFFFFF);
        g.fill(x - 1, y - 1, x + 16, y + 16, 0xFF373737);
        g.fill(x, y, x + 16, y + 16, 0xFF8B8B8B);
    }
}
