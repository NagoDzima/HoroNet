package io.github.horonet.client.me;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import io.github.horonet.me.MeDriveBlockEntity;
import io.github.horonet.net.DirectionalDeviceBlock;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.core.Direction;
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
        Direction f = st.getValue(DirectionalDeviceBlock.FACING);
        if (f.getAxis().isVertical()) {
            return;
        }
        pose.pushPose();
        pose.translate(0.5, 0.5, 0.5);
        pose.mulPose(com.mojang.math.Axis.YP.rotationDegrees(-f.toYRot()));
        // now +Z is the front; the bays sit 1 px behind the door (model: body from z = 1), draw just in front of them
        pose.translate(-0.5, -0.5, 0.5 - 1f / 16f + 0.002);
        VertexConsumer vc = buffers.getBuffer(RenderType.debugQuads());
        Matrix4f m = pose.last().pose();
        for (int i = 0; i < MeDriveBlockEntity.SLOTS; i++) {
            int led = be.led(i);
            int col = !be.ledOnline() || led == MeDriveBlockEntity.LED_NONE ? 0xFF202020
                    : led == MeDriveBlockEntity.LED_FULL ? 0xFFFF3030
                    : led == MeDriveBlockEntity.LED_FULL_SOON ? 0xFFFFA020 : 0xFF30FF50;
            int c = i % 2;
            int r = i / 2;
            // bays (texture me_drive_bays): u 2..7 and 9..14, rows v = 1 + 3r (2 px); LED at u 6 / 13 on the top row
            float x0 = (c == 0 ? 6f : 13f) / 16f;
            float y1 = 1f - (1f + r * 3f) / 16f;
            float x1 = x0 + 1f / 16f;
            float y0 = y1 - 1f / 16f;
            quad(vc, m, x0, y0, x1, y1, col);
        }
        pose.popPose();
    }

    private static void quad(VertexConsumer vc, Matrix4f m, float x0, float y0, float x1, float y1, int argb) {
        vc.addVertex(m, x0, y0, 0).setColor(argb);
        vc.addVertex(m, x1, y0, 0).setColor(argb);
        vc.addVertex(m, x1, y1, 0).setColor(argb);
        vc.addVertex(m, x0, y1, 0).setColor(argb);
    }
}
