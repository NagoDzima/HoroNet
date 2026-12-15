package io.github.horonet.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import io.github.horonet.Config;
import io.github.horonet.HoroNet;
import io.github.horonet.net.wire.Wire;
import io.github.horonet.net.wire.WireGeo;
import io.github.horonet.net.wire.WireItem;
import io.github.horonet.net.wire.WireRules;
import io.github.horonet.network.WireDraftPayload;
import io.github.horonet.network.WireRemovePayload;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import javax.annotation.Nullable;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * Client side of free wires: draws every wire of {@link WireCache} after the block entities (not in block entity
 * renderers, so a wire is seen from far away and while its blocks are not on screen), the wire in progress with a
 * green / red preview, the outline of the wire aimed at, and sends the removal request (sneak + use, empty hand).
 */
@EventBusSubscriber(modid = HoroNet.MODID, value = Dist.CLIENT)
public final class WireClient {
    private static final ResourceLocation WHITE = ResourceLocation.withDefaultNamespace("textures/misc/white.png");
    private static final double AIM_RADIUS = 0.15;
    private static final double SEE_DISTANCE = 160;

    /** The wire (and segment) the crosshair is on. */
    public record Aim(UUID id, int segment) {
    }

    @Nullable private static List<int[]> draft;
    @Nullable private static WireMesh draftMesh;
    @Nullable private static int[] draftKey;
    @Nullable private static Aim aim;
    private static long lastSend = Long.MIN_VALUE;

    private WireClient() {}

    public static void handleDraft(WireDraftPayload payload) {
        List<int[]> pts = new ArrayList<>();
        List<Integer> c = payload.coords();
        for (int i = 0; i + 2 < c.size() && pts.size() < WireDraftPayload.MAX_POINTS; i += 3) {
            pts.add(new int[] {c.get(i), c.get(i + 1), c.get(i + 2)});
        }
        draft = pts.isEmpty() ? null : pts;
        draftMesh = null;
        draftKey = null;
    }

    @Nullable
    public static Aim aim() {
        return aim;
    }

    // ------------------------------------------------------------------ drawing

    @SubscribeEvent
    public static void onRender(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_BLOCK_ENTITIES) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null || mc.player == null) {
            return;
        }
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        aim = computeAim(mc, partial);
        Camera cam = event.getCamera();
        Vec3 c = cam.getPosition();
        PoseStack ps = event.getPoseStack();
        MultiBufferSource.BufferSource bs = mc.renderBuffers().bufferSource();
        RenderType type = RenderType.entityCutoutNoCull(WHITE);
        boolean any = false;
        VertexConsumer vc = null;
        for (WireCache.Entry e : WireCache.entries()) {
            Wire w = e.wire;
            if (w.point(0).distanceToSqr(c) > SEE_DISTANCE * SEE_DISTANCE
                    && w.point(w.count() - 1).distanceToSqr(c) > SEE_DISTANCE * SEE_DISTANCE) {
                continue;
            }
            if (e.mesh == null) {
                e.mesh = WireMesh.build(w.points(), tint(w.color.getTextureDiffuseColor()), w.a.direction(), w.b.direction());
            }
            if (vc == null) {
                vc = bs.getBuffer(type);
            }
            draw(e.mesh, vc, ps, c, level, event);
            any = true;
        }
        WireMesh pending = draftMesh(mc, level, partial);
        if (pending != null) {
            if (vc == null) {
                vc = bs.getBuffer(type);
            }
            draw(pending, vc, ps, c, level, event);
            any = true;
        }
        if (any) {
            bs.endBatch(type);
        }
        if (aim != null && mc.player.getMainHandItem().isEmpty()) {
            highlight(mc, bs, ps, c);
        }
    }

    private static void draw(WireMesh mesh, VertexConsumer vc, PoseStack ps, Vec3 cam, ClientLevel level,
                             RenderLevelStageEvent event) {
        ps.pushPose();
        ps.translate(mesh.origin.x - cam.x, mesh.origin.y - cam.y, mesh.origin.z - cam.z);
        mesh.draw(vc, ps.last(), level, level.getGameTime(), event.getFrustum());
        ps.popPose();
    }

    private static int tint(int argb) {
        int r = (int) ((argb >> 16 & 255) * 0.9);
        int g = (int) ((argb >> 8 & 255) * 0.9);
        int b = (int) ((argb & 255) * 0.9);
        return r << 16 | g << 8 | b;
    }

    /** The wire in progress plus the point aimed at: green while the next segment is fine, red if it would be refused. */
    @Nullable
    private static WireMesh draftMesh(Minecraft mc, ClientLevel level, float partial) {
        if (draft == null || !holdsWire(mc)) {
            return null;
        }
        List<int[]> pts = new ArrayList<>(draft);
        boolean ok = true;
        if (mc.hitResult instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK
                && mc.hitResult.distanceTo(mc.player) < 8) {
            int[] aimed = WireGeo.snap(hit.getLocation(), hit.getDirection());
            int[] last = pts.get(pts.size() - 1);
            if (!Arrays.equals(aimed, last) && pts.size() < 18) {
                pts.add(aimed);
                ok = WireRules.segment(level, WireGeo.vec(last), WireGeo.vec(aimed)) == WireRules.Check.OK
                        && WireGeo.cost(WireGeo.length(flat(pts))) <= maxLength();
            }
        }
        if (pts.size() < 2) {
            return null; // nothing to draw yet but the start
        }
        int[] flat = flat(pts);
        int[] key = Arrays.copyOf(flat, flat.length + 1);
        key[flat.length] = ok ? 1 : 0;
        if (draftMesh == null || draftKey == null || !Arrays.equals(key, draftKey)) {
            draftMesh = WireMesh.build(flat, ok ? 0x55FF55 : 0xFF5555, null, null);
            draftKey = key;
        }
        return draftMesh;
    }

    private static int maxLength() {
        try {
            return Config.SERVER.maxCableLength.get();
        } catch (RuntimeException e) {
            return 100;
        }
    }

    private static int[] flat(List<int[]> pts) {
        int[] out = new int[pts.size() * 3];
        for (int i = 0; i < pts.size(); i++) {
            System.arraycopy(pts.get(i), 0, out, i * 3, 3);
        }
        return out;
    }

    private static boolean holdsWire(Minecraft mc) {
        return mc.player != null && (mc.player.getMainHandItem().getItem() instanceof WireItem
                || mc.player.getOffhandItem().getItem() instanceof WireItem);
    }

    /** The 12 edges of a box round the aimed segment. */
    private static void highlight(Minecraft mc, MultiBufferSource.BufferSource bs, PoseStack ps, Vec3 cam) {
        WireCache.Entry e = null;
        for (WireCache.Entry x : WireCache.entries()) {
            if (x.wire.id.equals(aim.id())) {
                e = x;
            }
        }
        if (e == null || aim.segment() >= e.wire.segments()) {
            return;
        }
        Vec3 a = e.wire.point(aim.segment());
        Vec3 b = e.wire.point(aim.segment() + 1);
        Vec3 d = b.subtract(a).normalize();
        Vec3 ref = Math.abs(d.y) > 0.95 ? new Vec3(1, 0, 0) : new Vec3(0, 1, 0);
        Vec3 u = d.cross(ref).normalize().scale(0.1);
        Vec3 v = d.cross(u).normalize().scale(0.1);
        VertexConsumer out = bs.getBuffer(RenderType.lines());
        PoseStack.Pose pose = ps.last();
        Vec3[][] ring = new Vec3[2][4];
        Vec3[] ends = {a, b};
        double[][] s = {{-1, -1}, {1, -1}, {1, 1}, {-1, 1}};
        for (int i = 0; i < 2; i++) {
            for (int k = 0; k < 4; k++) {
                ring[i][k] = ends[i].add(u.scale(s[k][0])).add(v.scale(s[k][1])).subtract(cam);
            }
        }
        for (int k = 0; k < 4; k++) {
            line(out, pose, ring[0][k], ring[0][(k + 1) % 4]);
            line(out, pose, ring[1][k], ring[1][(k + 1) % 4]);
            line(out, pose, ring[0][k], ring[1][k]);
        }
        bs.endBatch(RenderType.lines());
    }

    private static void line(VertexConsumer out, PoseStack.Pose pose, Vec3 p, Vec3 q) {
        Vec3 n = q.subtract(p).normalize();
        out.addVertex(pose, (float) p.x, (float) p.y, (float) p.z).setColor(1f, 0.9f, 0.3f, 1f)
                .setNormal(pose, (float) n.x, (float) n.y, (float) n.z);
        out.addVertex(pose, (float) q.x, (float) q.y, (float) q.z).setColor(1f, 0.9f, 0.3f, 1f)
                .setNormal(pose, (float) n.x, (float) n.y, (float) n.z);
    }

    // ------------------------------------------------------------------ aiming

    /** The wire segment the view ray passes closest to (and within reach, and in front of the block aimed at). */
    @Nullable
    public static Aim computeAim(Minecraft mc, float partial) {
        if (mc.player == null || mc.level == null || WireCache.size() == 0) {
            return null;
        }
        Vec3 eye = mc.player.getEyePosition(partial);
        Vec3 dir = mc.player.getViewVector(partial);
        double reach = mc.player.blockInteractionRange();
        double limit = reach;
        if (mc.hitResult instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK) {
            limit = Math.min(reach, eye.distanceTo(hit.getLocation()) + 0.05);
        }
        Aim best = null;
        double bestDist = AIM_RADIUS;
        for (WireCache.Entry e : WireCache.entries()) {
            Wire w = e.wire;
            for (int i = 0; i < w.segments(); i++) {
                double dist = rayToSegment(eye, dir, limit, w.point(i), w.point(i + 1));
                if (dist < bestDist) {
                    bestDist = dist;
                    best = new Aim(w.id, i);
                }
            }
        }
        return best;
    }

    /** Closest distance between the ray (eye, dir, 0..tMax) and the segment a-b. */
    static double rayToSegment(Vec3 eye, Vec3 dir, double tMax, Vec3 a, Vec3 b) {
        Vec3 d2 = b.subtract(a);
        Vec3 r = eye.subtract(a);
        double e = d2.lengthSqr();
        double f = d2.dot(r);
        double c = dir.dot(r);
        double bb = dir.dot(d2);
        double denom = e - bb * bb;
        double s = denom > 1e-9 ? clamp((bb * f - c * e) / denom, 0, tMax) : 0;
        double t = e < 1e-9 ? 0 : clamp((bb * s + f) / e, 0, 1);
        s = clamp(bb * t - c, 0, tMax);
        return eye.add(dir.scale(s)).distanceTo(a.add(d2.scale(t)));
    }

    private static double clamp(double v, double lo, double hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    // ------------------------------------------------------------------ input

    /** Sneak + use with an empty hand on an aimed wire removes it (the server decides). */
    @SubscribeEvent
    public static void onUse(InputEvent.InteractionKeyMappingTriggered event) {
        Minecraft mc = Minecraft.getInstance();
        if (!event.isUseItem() || event.getHand() != InteractionHand.MAIN_HAND || mc.player == null || mc.level == null
                || !mc.player.isShiftKeyDown() || !mc.player.getMainHandItem().isEmpty()
                || !mc.player.getOffhandItem().isEmpty() || mc.screen != null) {
            return;
        }
        Aim a = computeAim(mc, 1.0f);
        if (a == null) {
            return;
        }
        event.setCanceled(true);
        long now = mc.level.getGameTime();
        if (now - lastSend >= 8 || now < lastSend) {
            lastSend = now;
            PacketDistributor.sendToServer(new WireRemovePayload(a.id(), a.segment()));
        }
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        WireCache.clear();
        draft = null;
        draftMesh = null;
        aim = null;
    }
}
