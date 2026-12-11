package io.github.horonet.client.me;

import com.mojang.blaze3d.vertex.PoseStack;
import io.github.horonet.client.DoorRenderer;
import io.github.horonet.me.craft.AssemblerBlockEntity;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.Sheets;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.client.model.data.ModelData;

/** The assembler arm slides back and forth along its rail while a craft is running, and glides back to the middle. */
public class AssemblerRenderer implements BlockEntityRenderer<AssemblerBlockEntity> {
    private static final ModelResourceLocation ARM = DoorRenderer.partModel("me_assembler_arm");
    private static final float TRAVEL = 4.5f / 16f;

    public AssemblerRenderer(BlockEntityRendererProvider.Context ctx) {
    }

    @Override
    public void render(AssemblerBlockEntity be, float partial, PoseStack pose, MultiBufferSource buffers, int light, int overlay) {
        if (be.getLevel() == null) {
            return;
        }
        float now = be.getLevel().getGameTime() + partial;
        float dt = Float.isNaN(be.armClock) ? 0f : Math.max(0f, Math.min(4f, now - be.armClock));
        be.armClock = now;
        if (be.working()) {
            be.armPhase += dt * 0.16f;
            be.armAmp = Math.min(1f, be.armAmp + dt / 10f);
        } else {
            be.armAmp = Math.max(0f, be.armAmp - dt / 10f);
        }
        float a = be.armAmp * be.armAmp * (3f - 2f * be.armAmp);
        float off = (float) Math.sin(be.armPhase) * a * TRAVEL;
        BakedModel model = Minecraft.getInstance().getModelManager().getModel(ARM);
        pose.pushPose();
        pose.translate(off, 0, 0);
        Minecraft.getInstance().getBlockRenderer().getModelRenderer().renderModel(pose.last(),
                buffers.getBuffer(Sheets.cutoutBlockSheet()), be.getBlockState(), model, 1f, 1f, 1f, light, overlay,
                ModelData.EMPTY, RenderType.cutout());
        pose.popPose();
    }

    @Override
    public AABB getRenderBoundingBox(AssemblerBlockEntity be) {
        return new AABB(be.getBlockPos()).inflate(1.0);
    }
}
