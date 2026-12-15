package io.github.horonet.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * The mesh of one patch cord: an RJ45 style plug at each end sitting in its port, and between them a round-ish cable
 * (an octagon of 2 px across, smooth normals) swept along a smooth curve. The cord leaves each plug straight out of
 * the back face and then sags like a hanging cable (more for a longer cord). The mesh is built once per cord
 * (see {@link Key}); each frame only the light is refreshed (every half second) and the cached vertices are emitted.
 *
 * <p>All coordinates are blocks relative to the cabinet that draws the cord. Winding is checked against the outward
 * normal while building, so every face is single sided.
 */
final class PatchCord {
    private static final double PX = 1 / 16.0;
    private static final int RINGS = 28;
    private static final int SIDES = 8;
    /** Half thickness (apothem) of the cable: 2 px across. */
    private static final double CABLE = 1.0 * PX;
    private static final double RADIUS = CABLE / Math.cos(Math.PI / SIDES);

    private static final int PLASTIC = 0xD9DEE3;
    private static final int LATCH = 0xB3BAC2;
    private static final int GOLD = 0xCDAA4E;

    /** Identity of a cord's geometry: when any of it changes the mesh is rebuilt. */
    record Key(BlockPos self, BlockPos far, int port, int farPort, Direction facingA, Direction facingB, double ax,
               double ay, double bx, double by, int color) {
    }

    private final List<float[]> quads = new ArrayList<>(); // 4 x (x, y, z, nx, ny, nz, ring)
    private final List<Integer> colors = new ArrayList<>();
    private final List<Vec3> samples = new ArrayList<>();
    private int[] light;
    private long lightTime = Long.MIN_VALUE;

    private PatchCord() {
    }

    /**
     * Builds the cord between two ports.
     *
     * @param a      port centre on the back of the drawing cabinet (blocks, relative to it)
     * @param outA   unit vector out of that back face
     * @param b      the other port centre (relative to the drawing cabinet)
     * @param outB   unit vector out of the other back face
     * @param bodyA  the drawing cabinet's cell; the cord is kept out of it
     * @param bodyB  the other cabinet's cell
     */
    static PatchCord build(Vec3 a, Vec3 outA, Vec3 b, Vec3 outB, AABB bodyA, AABB bodyB, int color) {
        PatchCord m = new PatchCord();
        int boot = darker(color, 0.85);
        Vec3 startA = m.plug(a, outA, boot);
        Vec3 startB = m.plug(b, outB, boot);
        m.cable(startA, outA, startB, outB, bodyA, bodyB, color);
        return m;
    }

    // ------------------------------------------------------------------ plug

    /** An RJ45 plug whose tip is in the port at p, pointing out along n; returns where the cable leaves it. */
    private Vec3 plug(Vec3 p, Vec3 n, int bootColor) {
        Vec3 up = new Vec3(0, 1, 0);
        Vec3 side = n.cross(up).normalize();
        int ring = sample(p.add(n.scale(2 * PX)));
        // along n, across (side), up: [from, to] in px
        // never wider than 2 px: the ports of a shelf are 2.2 px apart
        box(p, n, side, up, -0.3, 0.6, 1.5, 1.3, GOLD, ring);          // contacts, pushed into the jack
        box(p, n, side, up, 0.6, 3.2, 2.0, 2.0, PLASTIC, ring);        // body
        box(p, n, side, up, 1.0, 3.0, 0.8, 2.0, LATCH, ring, 1.0, 1.55); // the latch on top (extra height range)
        box(p, n, side, up, 3.2, 4.8, 2.0, 2.0, bootColor, ring);      // strain relief
        return p.add(n.scale(4.8 * PX));
    }

    private void box(Vec3 p, Vec3 n, Vec3 s, Vec3 u, double n0, double n1, double width, double height, int color,
                     int ring) {
        box(p, n, s, u, n0, n1, width, height, color, ring, -height / 2, height / 2);
    }

    private void box(Vec3 p, Vec3 n, Vec3 s, Vec3 u, double n0, double n1, double width, double height, int color,
                     int ring, double u0, double u1) {
        double w = width / 2;
        Vec3[] c = new Vec3[8];
        for (int i = 0; i < 8; i++) {
            double dn = (i & 1) == 0 ? n0 : n1;
            double ds = (i & 2) == 0 ? -w : w;
            double du = (i & 4) == 0 ? u0 : u1;
            c[i] = p.add(n.scale(dn * PX)).add(s.scale(ds * PX)).add(u.scale(du * PX));
        }
        // faces as corner indices, plus the outward direction of each
        int[][] f = {{0, 2, 6, 4}, {1, 3, 7, 5}, {0, 1, 3, 2}, {4, 5, 7, 6}, {0, 1, 5, 4}, {2, 3, 7, 6}};
        Vec3[] out = {n.scale(-1), n, u.scale(-1), u, s.scale(-1), s};
        for (int i = 0; i < 6; i++) {
            Vec3[] v = {c[f[i][0]], c[f[i][1]], c[f[i][2]], c[f[i][3]]};
            Vec3[] nn = {out[i], out[i], out[i], out[i]};
            quad(v, nn, new int[] {ring, ring, ring, ring}, color);
        }
    }

    // ------------------------------------------------------------------ cable

    private void cable(Vec3 p0, Vec3 n0, Vec3 p3, Vec3 n3, AABB bodyA, AABB bodyB, int color) {
        double length = p0.distanceTo(p3);
        double lead = Math.max(0.14, Math.min(0.8, 0.28 * length));
        Vec3 p1 = p0.add(n0.scale(lead));
        Vec3 p2 = p3.add(n3.scale(lead));
        double sag = Math.min(1.3, 0.1 + 0.09 * length);
        Vec3[] pts = new Vec3[RINGS + 1];
        double floor = Math.min(bodyA.minY, bodyB.minY) + RADIUS;
        for (int k = 0; k <= RINGS; k++) {
            double t = k / (double) RINGS;
            double u = 1 - t;
            Vec3 q = p0.scale(u * u * u).add(p1.scale(3 * u * u * t)).add(p2.scale(3 * u * t * t))
                    .add(p3.scale(t * t * t));
            double s = Math.sin(Math.PI * t);
            Vec3 hung = keepOut(keepOut(q.add(0, -sag * s * s, 0), bodyA, n0), bodyB, n3);
            // a cord is never lower than the cabinets stand: it lies on the floor instead of sinking into it
            pts[k] = hung.y < floor ? new Vec3(hung.x, floor, hung.z) : hung;
        }
        // parallel transported frame: no twist along the cable
        Vec3[][] ring = new Vec3[RINGS + 1][SIDES];
        Vec3[][] normal = new Vec3[RINGS + 1][SIDES];
        Vec3 nrm = null;
        for (int k = 0; k <= RINGS; k++) {
            Vec3 t = (pts[Math.min(k + 1, RINGS)].subtract(pts[Math.max(k - 1, 0)])).normalize();
            if (nrm == null) {
                nrm = new Vec3(0, 1, 0).subtract(t.scale(t.y)).normalize();
            } else {
                nrm = nrm.subtract(t.scale(nrm.dot(t))).normalize();
            }
            Vec3 bin = t.cross(nrm).normalize();
            for (int j = 0; j < SIDES; j++) {
                double phi = (j + 0.5) * 2 * Math.PI / SIDES;
                Vec3 radial = nrm.scale(Math.cos(phi)).add(bin.scale(Math.sin(phi)));
                ring[k][j] = pts[k].add(radial.scale(RADIUS));
                normal[k][j] = radial;
            }
        }
        int[] sampleOf = new int[RINGS + 1];
        for (int k = 0; k <= RINGS; k++) {
            sampleOf[k] = sample(pts[k]);
        }
        for (int k = 0; k < RINGS; k++) {
            for (int j = 0; j < SIDES; j++) {
                int j2 = (j + 1) % SIDES;
                quad(new Vec3[] {ring[k][j], ring[k][j2], ring[k + 1][j2], ring[k + 1][j]},
                        new Vec3[] {normal[k][j], normal[k][j2], normal[k + 1][j2], normal[k + 1][j]},
                        new int[] {sampleOf[k], sampleOf[k], sampleOf[k + 1], sampleOf[k + 1]}, color);
            }
        }
    }

    /** Pushes a point that is inside a cabinet out of its back face (back: the unit vector away from it). */
    private static Vec3 keepOut(Vec3 p, AABB body, Vec3 back) {
        if (!body.deflate(0.01).contains(p)) {
            return p;
        }
        if (Math.abs(back.x) > 0.5) {
            return new Vec3(back.x > 0 ? body.maxX + RADIUS : body.minX - RADIUS, p.y, p.z);
        }
        if (Math.abs(back.z) > 0.5) {
            return new Vec3(p.x, p.y, back.z > 0 ? body.maxZ + RADIUS : body.minZ - RADIUS);
        }
        return new Vec3(p.x, back.y > 0 ? body.maxY + RADIUS : body.minY - RADIUS, p.z);
    }

    // ------------------------------------------------------------------ mesh

    private int sample(Vec3 p) {
        samples.add(p);
        return samples.size() - 1;
    }

    /** Adds a quad with the winding that faces the average of the given normals. */
    private void quad(Vec3[] v, Vec3[] n, int[] ring, int color) {
        Vec3 facing = v[1].subtract(v[0]).cross(v[3].subtract(v[0]));
        Vec3 wanted = n[0].add(n[1]).add(n[2]).add(n[3]);
        boolean flip = facing.dot(wanted) < 0;
        float[] q = new float[28];
        for (int i = 0; i < 4; i++) {
            int src = flip ? 3 - i : i;
            q[i * 7] = (float) v[src].x;
            q[i * 7 + 1] = (float) v[src].y;
            q[i * 7 + 2] = (float) v[src].z;
            q[i * 7 + 3] = (float) n[src].x;
            q[i * 7 + 4] = (float) n[src].y;
            q[i * 7 + 5] = (float) n[src].z;
            q[i * 7 + 6] = ring[src];
        }
        quads.add(q);
        colors.add(color);
    }

    /** Where the mesh reaches (blocks relative to the drawing cabinet). */
    AABB bounds() {
        double x0 = Double.MAX_VALUE, y0 = x0, z0 = x0, x1 = -x0, y1 = x1, z1 = x1;
        for (float[] q : quads) {
            for (int i = 0; i < 4; i++) {
                x0 = Math.min(x0, q[i * 7]);
                y0 = Math.min(y0, q[i * 7 + 1]);
                z0 = Math.min(z0, q[i * 7 + 2]);
                x1 = Math.max(x1, q[i * 7]);
                y1 = Math.max(y1, q[i * 7 + 1]);
                z1 = Math.max(z1, q[i * 7 + 2]);
            }
        }
        return new AABB(x0, y0, z0, x1, y1, z1);
    }

    /** Draws the cord; origin is the block position the pose is translated to. */
    void draw(VertexConsumer out, PoseStack.Pose pose, BlockAndTintGetter level, BlockPos origin, long time) {
        if (light == null || time - lightTime >= 10 || time < lightTime) {
            if (light == null) {
                light = new int[samples.size()];
            }
            for (int i = 0; i < light.length; i++) {
                light[i] = lightAt(level, samples.get(i).add(origin.getX(), origin.getY(), origin.getZ()));
            }
            lightTime = time;
        }
        for (int qi = 0; qi < quads.size(); qi++) {
            float[] q = quads.get(qi);
            int c = colors.get(qi);
            int r = c >> 16 & 255;
            int g = c >> 8 & 255;
            int b = c & 255;
            for (int i = 0; i < 4; i++) {
                out.addVertex(pose, q[i * 7], q[i * 7 + 1], q[i * 7 + 2]).setColor(r, g, b, 255).setUv(0.5f, 0.5f)
                        .setOverlay(OverlayTexture.NO_OVERLAY).setLight(light[(int) q[i * 7 + 6]])
                        .setNormal(pose, q[i * 7 + 3], q[i * 7 + 4], q[i * 7 + 5]);
            }
        }
    }

    /** The best light around a point (a cord next to a wall may sit inside a block that has no light of its own). */
    private static int lightAt(BlockAndTintGetter level, Vec3 p) {
        BlockPos pos = BlockPos.containing(p);
        int block = 0;
        int sky = 0;
        int base = LevelRenderer.getLightColor(level, pos);
        block = LightTexture.block(base);
        sky = LightTexture.sky(base);
        if (block == 0 && sky == 0) {
            for (Direction d : Direction.values()) {
                int l = LevelRenderer.getLightColor(level, pos.relative(d));
                block = Math.max(block, LightTexture.block(l));
                sky = Math.max(sky, LightTexture.sky(l));
            }
        }
        return LightTexture.pack(block, sky);
    }

    private static int darker(int color, double k) {
        int r = (int) ((color >> 16 & 255) * k);
        int g = (int) ((color >> 8 & 255) * k);
        int b = (int) ((color & 255) * k);
        return r << 16 | g << 8 | b;
    }
}
