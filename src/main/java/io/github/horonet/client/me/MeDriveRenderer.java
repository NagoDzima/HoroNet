package io.github.horonet.client.me;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import io.github.horonet.client.DoorRenderer;
import io.github.horonet.me.MeDriveBlockEntity;
import io.github.horonet.net.DirectionalDeviceBlock;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Matrix4f;

/**
 * Drive LEDs: one small light per bay on the front face (2 columns x 5 rows, matching the texture's bays).
 * Green = ok, orange = 75 % full, red = full, dark = no cell / offline.
 */
public class MeDriveRenderer implements BlockEntityRenderer<MeDriveBlockEntity> {
    public MeDriveRenderer(BlockEntityRendererProvider.Context ctx) {
    }

    @Override
    public void render(MeDriveBlockEntity be, float partial, PoseStack pose, MultiBufferSource buffers, int light, int overlay) {
        BlockState st = be.getBlockState();
        if (!st.hasProperty(DirectionalDeviceBlock.FACING)) {
            return;
        }
        DoorRenderer.draw(be, partial, pose, buffers, light, overlay);
        pose.pushPose();
        // same transform as the blockstate: the model faces north (front at z = 0), bays start 1 px behind the door
        DoorRenderer.orient(pose, st);
        VertexConsumer vc = buffers.getBuffer(RenderType.debugQuads());
        Matrix4f m = pose.last().pose();
        float z = 1f / 16f - 0.002f;
        for (int i = 0; i < MeDriveBlockEntity.SLOTS; i++) {
            int led = be.led(i);
            int col = !be.ledOnline() || led == MeDriveBlockEntity.LED_NONE ? 0xFF202020
                    : led == MeDriveBlockEntity.LED_FULL ? 0xFFFF3030
                    : led == MeDriveBlockEntity.LED_FULL_SOON ? 0xFFFFA020 : 0xFF30FF50;
            int c = i % 2;
            int r = i / 2;
            // bays (texture me_drive_bays): LED at texture u 6 / 13, row v = 1 + 3r; the north face mirrors u (x = 16 - u)
            float u = c == 0 ? 6f : 13f;
            float x1 = (16f - u) / 16f;
            float x0 = x1 - 1f / 16f;
            float y1 = 1f - (1f + r * 3f) / 16f;
            float y0 = y1 - 1f / 16f;
            quad(vc, m, x0, y0, x1, y1, z, col);
        }
        pose.popPose();
    }

    @Override
    public net.minecraft.world.phys.AABB getRenderBoundingBox(MeDriveBlockEntity be) {
        return new net.minecraft.world.phys.AABB(be.getBlockPos()).inflate(1.0);
    }

    private static void quad(VertexConsumer vc, Matrix4f m, float x0, float y0, float x1, float y1, float z, int argb) {
        vc.addVertex(m, x0, y0, z).setColor(argb);
        vc.addVertex(m, x1, y0, z).setColor(argb);
        vc.addVertex(m, x1, y1, z).setColor(argb);
        vc.addVertex(m, x0, y1, z).setColor(argb);
    }
}
