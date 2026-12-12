package io.github.horonet.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import io.github.horonet.net.Kind;
import io.github.horonet.net.cabinet.CabinetBlock;
import io.github.horonet.net.cabinet.CabinetBlockEntity;
import io.github.horonet.net.cabinet.CabinetLayout;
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
    private static final int SEGMENTS = 16;
    private static final double CORD_HALF = 0.55 / 16;
    /** Cords between two device ports, by the port they start at. */
    private static final DyeColor[] CORD_COLORS = {DyeColor.LIGHT_BLUE, DyeColor.ORANGE, DyeColor.LIME,
            DyeColor.MAGENTA, DyeColor.WHITE, DyeColor.RED};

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
        cords(be, pose, buffers, light);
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

    private static void cords(CabinetBlockEntity be, PoseStack pose, MultiBufferSource buffers, int light) {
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
            Vec3 shift = Vec3.atLowerCornerOf(far.subtract(pos));
            Vec3 p0 = CabinetLayout.toWorld(fa, a[0], a[1], 16.3);
            Vec3 p3 = CabinetLayout.toWorld(fb, b[0], b[1], 16.3).add(shift);
            double sag = 0.1 + 0.05 * p0.distanceTo(p3) + 0.015 * (id % 7);
            Vec3 p1 = p0.add(Vec3.atLowerCornerOf(fa.getOpposite().getNormal()).scale(0.3)).add(0, -sag, 0);
            Vec3 p2 = p3.add(Vec3.atLowerCornerOf(fb.getOpposite().getNormal()).scale(0.3)).add(0, -sag, 0);
            DyeColor color = CabinetLayout.isUplink(id) ? CabinetLayout.uplinkColor(id)
                    : CabinetLayout.isUplink(cord.port()) ? CabinetLayout.uplinkColor(cord.port())
                    : CORD_COLORS[id % CORD_COLORS.length];
            Vec3 last = p0;
            for (int i = 1; i <= SEGMENTS; i++) {
                double t = i / (double) SEGMENTS;
                double u = 1 - t;
                Vec3 next = p0.scale(u * u * u).add(p1.scale(3 * u * u * t)).add(p2.scale(3 * u * t * t))
                        .add(p3.scale(t * t * t));
                prism(out, pose.last(), last, next, color.getTextureDiffuseColor(), light);
                last = next;
            }
        }
    }

    /** A square rod from a to b. */
    private static void prism(VertexConsumer out, PoseStack.Pose pose, Vec3 a, Vec3 b, int color, int light) {
        Vec3 along = b.subtract(a).normalize();
        Vec3 side = along.cross(Math.abs(along.y) > 0.99 ? new Vec3(1, 0, 0) : new Vec3(0, 1, 0)).normalize();
        Vec3 up = side.cross(along).normalize();
        Vec3[] offsets = {side.add(up), up.subtract(side), side.add(up).scale(-1), side.subtract(up)};
        for (int i = 0; i < 4; i++) {
            Vec3 o0 = offsets[i].scale(CORD_HALF);
            Vec3 o1 = offsets[(i + 1) % 4].scale(CORD_HALF);
            Vec3 n = offsets[i].add(offsets[(i + 1) % 4]).normalize();
            Vec3[] quad = {a.add(o0), a.add(o1), b.add(o1), b.add(o0)};
            // both windings: the rod must show from any side
            for (int v = 0; v < 8; v++) {
                Vec3 p = quad[v < 4 ? v : 7 - v];
                out.addVertex(pose, (float) p.x, (float) p.y, (float) p.z).setColor(0xFF000000 | color)
                        .setUv(0.5f, 0.5f).setOverlay(net.minecraft.client.renderer.texture.OverlayTexture.NO_OVERLAY)
                        .setLight(light).setNormal(pose, (float) n.x, (float) n.y, (float) n.z);
            }
        }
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
        return box.inflate(1.0);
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
            boolean busy = be.cord(port.getKey()) != null;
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
            var tag = data.copyTag();
            String name = tag.getString("hostname");
            if (name.isEmpty()) {
                name = io.github.horonet.net.Mac.shortId(tag.getLong("mac"));
            }
            event.getToolTip().add(net.minecraft.network.chat.Component.translatable("horonet.cabinet.tooltip", name)
                    .withStyle(net.minecraft.ChatFormatting.GRAY));
        }
    }
}
