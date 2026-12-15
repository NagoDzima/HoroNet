package io.github.horonet.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import io.github.horonet.net.Kind;
import io.github.horonet.net.cabinet.CabinetBlock;
import io.github.horonet.net.cabinet.CabinetBlockEntity;
import io.github.horonet.net.cabinet.CabinetLayout;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.Sheets;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.event.RenderHighlightEvent;
import net.neoforged.neoforge.client.model.data.ModelData;

/**
 * Server cabinet: the swinging door, a rack unit per installed device, the jacks on the back and the patch cords;
 * and the port highlight when aiming at the back (green = free, yellow = occupied).
 */
public class CabinetRenderer implements BlockEntityRenderer<CabinetBlockEntity> {
    private static final ResourceLocation WHITE = ResourceLocation.withDefaultNamespace("textures/misc/white.png");

    public CabinetRenderer(BlockEntityRendererProvider.Context ctx) {
    }

    public static void registerModels(ModelEvent.RegisterAdditional event) {
        for (Kind k : new Kind[] {Kind.ROUTER, Kind.SWITCH, Kind.DHCP_SERVER, Kind.DNS_SERVER}) {
            event.register(DoorRenderer.partModel("cabinet_unit_" + k.id()));
        }
        event.register(DoorRenderer.partModel("cabinet_jack"));
        for (DyeColor c : DyeColor.values()) {
            event.register(DoorRenderer.partModel("cabinet_uplink_" + c.getName()));
        }
    }

    @Override
    public void render(CabinetBlockEntity be, float partial, PoseStack pose, MultiBufferSource buffers, int light,
                       int overlay) {
        DoorRenderer.draw(be, be.door, partial, pose, buffers, light, overlay);
        BlockState st = be.getBlockState();
        for (int slot = 0; slot < CabinetLayout.SLOTS; slot++) {
            Kind k = be.kind(slot);
            if (k != null) {
                double[] c = CabinetLayout.shelfPortCentre(slot, 0);
                double[] top = CabinetLayout.shelfPortCentre(0, 0);
                model("cabinet_unit_" + k.id(), st, pose, buffers, 0, c[1] - top[1], light, overlay);
            }
        }
        for (Map.Entry<Integer, double[]> port : be.ports().entrySet()) {
            int id = port.getKey();
            String name = CabinetLayout.isUplink(id)
                    ? "cabinet_uplink_" + CabinetLayout.uplinkColor(id).getName() : "cabinet_jack";
            // jack models are modelled around x = 8, y = 8
            model(name, st, pose, buffers, port.getValue()[0] - 8, port.getValue()[1] - 8, light, overlay);
        }
        cords(be, pose, buffers);
    }

    /** Draws a standalone model of the north frame, turned like the cabinet and moved by (dx, dy) pixels. */
    private static void model(String name, BlockState st, PoseStack pose, MultiBufferSource buffers, double dx,
                              double dy, int light, int overlay) {
        BakedModel model = Minecraft.getInstance().getModelManager().getModel(DoorRenderer.partModel(name));
        pose.pushPose();
        DoorRenderer.orient(pose, st);
        pose.translate(dx / 16, dy / 16, 0);
        Minecraft.getInstance().getBlockRenderer().getModelRenderer().renderModel(pose.last(),
                buffers.getBuffer(Sheets.cutoutBlockSheet()), st, model, 1f, 1f, 1f, light, overlay, ModelData.EMPTY,
                RenderType.cutout());
        pose.popPose();
    }

    // ------------------------------------------------------------------ cords

    /** Cord meshes by what they depend on; drawn on the render thread only. */
    private static final Map<PatchCord.Key, PatchCord> MESHES = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<PatchCord.Key, PatchCord> eldest) {
            return size() > 256;
        }
    };
    /** A cord without a colour of its own (between two shelf ports). */
    private static final int NEUTRAL_CORD = 0x4B5058;

    private static void cords(CabinetBlockEntity be, PoseStack pose, MultiBufferSource buffers) {
        if (be.cords().isEmpty() || be.getLevel() == null) {
            return;
        }
        BlockPos pos = be.getBlockPos();
        VertexConsumer out = buffers.getBuffer(RenderType.entitySolid(WHITE));
        Map<Integer, double[]> ports = be.ports();
        for (Map.Entry<Integer, CabinetBlockEntity.Cord> e : be.cords().entrySet()) {
            CabinetBlockEntity.Cord cord = e.getValue();
            int id = e.getKey();
            BlockPos far = cord.peer(pos);
            // both ends know the cord: the lower one draws it
            int order = Long.compare(pos.asLong(), far.asLong());
            if (order > 0 || order == 0 && id > cord.port()) {
                continue;
            }
            if (!(be.getLevel().getBlockEntity(far) instanceof CabinetBlockEntity other)) {
                continue;
            }
            double[] a = ports.get(id);
            double[] b = other.ports().get(cord.port());
            if (a == null || b == null) {
                continue;
            }
            Direction fa = CabinetBlock.facing(be.getBlockState());
            Direction fb = CabinetBlock.facing(other.getBlockState());
            int color = CabinetLayout.isUplink(id) ? CabinetLayout.uplinkColor(id).getTextureDiffuseColor() & 0xFFFFFF
                    : CabinetLayout.isUplink(cord.port())
                    ? CabinetLayout.uplinkColor(cord.port()).getTextureDiffuseColor() & 0xFFFFFF : NEUTRAL_CORD;
            color = muted(color);
            PatchCord.Key key = new PatchCord.Key(pos, far, id, cord.port(), fa, fb, a[0], a[1], b[0], b[1], color);
            PatchCord mesh = MESHES.get(key);
            if (mesh == null) {
                Vec3 shift = Vec3.atLowerCornerOf(far.subtract(pos));
                Vec3 p0 = CabinetLayout.toWorld(fa, a[0], a[1], 16.2);
                Vec3 p1 = CabinetLayout.toWorld(fb, b[0], b[1], 16.2).add(shift);
                AABB cell = new AABB(0, 0, 0, 1, 1, 1);
                mesh = PatchCord.build(p0, Vec3.atLowerCornerOf(fa.getOpposite().getNormal()), p1,
                        Vec3.atLowerCornerOf(fb.getOpposite().getNormal()), cell, cell.move(shift), color);
                MESHES.put(key, mesh);
            }
            mesh.draw(out, pose.last(), be.getLevel(), pos, be.getLevel().getGameTime());
        }
    }

    /** Mixes a strand colour towards the dark neutral so the thin cord does not shout. */
    private static int muted(int c) {
        int r = (int) ((c >> 16 & 255) * 0.6 + 0x4B * 0.4);
        int g = (int) ((c >> 8 & 255) * 0.6 + 0x50 * 0.4);
        int b = (int) ((c & 255) * 0.6 + 0x58 * 0.4);
        return r << 16 | g << 8 | b;
    }

    @Override
    public boolean shouldRenderOffScreen(CabinetBlockEntity be) {
        return true; // a cord may be in view while its cabinet is not
    }

    @Override
    public AABB getRenderBoundingBox(CabinetBlockEntity be) {
        AABB box = new AABB(be.getBlockPos());
        for (CabinetBlockEntity.Cord c : be.cords().values()) {
            box = box.minmax(new AABB(c.peer(be.getBlockPos())));
        }
        return box.inflate(1.2); // the cord sags below and leaves the back face
    }

    // ------------------------------------------------------------------ highlight

    /** Replaces the block outline by a thick frame around the port aimed at. */
    public static void highlight(RenderHighlightEvent.Block event) {
        Minecraft mc = Minecraft.getInstance();
        BlockHitResult hit = event.getTarget();
        BlockPos pos = hit.getBlockPos();
        if (mc.level == null || !(mc.level.getBlockEntity(pos) instanceof CabinetBlockEntity be)) {
            return;
        }
        Direction facing = CabinetBlock.facing(be.getBlockState());
        if (hit.getDirection() != facing.getOpposite()) {
            return;
        }
        Vec3 p = CabinetLayout.toLocal(facing, hit.getLocation().subtract(Vec3.atLowerCornerOf(pos)));
        for (Map.Entry<Integer, double[]> port : be.ports().entrySet()) {
            double[] c = port.getValue();
            if (!CabinetLayout.onPort(c, p)) {
                continue;
            }
            boolean busy = be.cord(port.getKey()) != null || be.wireAt(port.getKey()) != null;
            float red = busy ? 1f : 0.2f;
            float green = busy ? 0.85f : 1f;
            float blue = busy ? 0.1f : 0.2f;
            Vec3 camera = event.getCamera().getPosition();
            VertexConsumer out = event.getMultiBufferSource().getBuffer(RenderType.debugFilledBox());
            double w = 1.05;
            double h = 1.3;
            double t = 0.35;
            List<double[]> bars = List.of(
                    new double[] {c[0] - w, c[1] - h, c[0] + w, c[1] - h + t},
                    new double[] {c[0] - w, c[1] + h - t, c[0] + w, c[1] + h},
                    new double[] {c[0] - w, c[1] - h + t, c[0] - w + t, c[1] + h - t},
                    new double[] {c[0] + w - t, c[1] - h + t, c[0] + w, c[1] + h - t});
            for (double[] bar : bars) {
                AABB box = CabinetLayout.box(facing, bar[0], bar[1], 16.05, bar[2], bar[3], 16.5)
                        .move(pos).move(-camera.x, -camera.y, -camera.z);
                LevelRenderer.addChainedFilledBoxVertices(event.getPoseStack(), out, box.minX, box.minY, box.minZ,
                        box.maxX, box.maxY, box.maxZ, red, green, blue, 1f);
            }
            event.setCanceled(true);
            return;
        }
    }

    public static void registerHighlight() {
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(CabinetRenderer::highlight);
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(CabinetRenderer::tooltip);
    }

    /** Gear taken out of a cabinet (or broken) carries its settings: say whose they are. */
    private static void tooltip(net.neoforged.neoforge.event.entity.player.ItemTooltipEvent event) {
        var data = event.getItemStack().get(io.github.horonet.terminal.HoroRegistry.DEVICE_DATA.get());
        if (data != null) {
            String name = data.copyTag().getString("hostname");
            event.getToolTip().add(net.minecraft.network.chat.Component.translatable("horonet.cabinet.tooltip", name)
                    .withStyle(net.minecraft.ChatFormatting.GRAY));
        }
    }
}
