package io.github.horonet.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.ArrayList;
import java.util.List;
import javax.annotation.Nullable;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * The mesh of one wire: a 2x2 px square tube through the points, mitred at the corners, with a small dark plug at an
 * end that sits on a port. Built once per wire (coordinates relative to {@link #origin}); each frame only the light is
 * refreshed (twice a second) and the visible segments are emitted. No sag: the wire is taut.
 */
public final class WireMesh {
    private static final double PX = 1 / 16.0;
    /** Half width of the tube: 1 px, so it is 2x2 px. */
    private static final double HALF = PX;
    private double half = HALF;
    private static final int PLUG = 0x2E3238;

    /** Where the mesh's coordinates start (a block corner near the first point). */
    public final Vec3 origin;
    private final List<float[]> quads = new ArrayList<>(); // 4 x (x, y, z, nx, ny, nz, sample)
    private final List<Integer> colors = new ArrayList<>();
    private final List<Integer> group = new ArrayList<>();
    private final List<Vec3> samples = new ArrayList<>();
    private final List<AABB> bounds = new ArrayList<>();
    private int[] light;
    private long lightTime = Long.MIN_VALUE;

    private WireMesh(Vec3 origin) {
        this.origin = origin;
    }

    /**
     * @param pts   x, y, z of every point in 1/16 block
     * @param rgb   tube colour
     * @param outA  direction the plug at the first point points out of its port (null: no plug)
     * @param outB  the same for the last point
     */
    public static WireMesh build(int[] pts, int rgb, @Nullable Direction outA, @Nullable Direction outB) {
        return build(pts, rgb, outA, outB, HALF);
    }

    /** As above with another half width (blocks), e.g. for the highlight sleeve. */
    public static WireMesh build(int[] pts, int rgb, @Nullable Direction outA, @Nullable Direction outB, double half) {
        int n = pts.length / 3;
        Vec3 origin = new Vec3(Math.floorDiv(pts[0], 16), Math.floorDiv(pts[1], 16), Math.floorDiv(pts[2], 16));
        WireMesh m = new WireMesh(origin);
        Vec3[] p = new Vec3[n];
        for (int i = 0; i < n; i++) {
            p[i] = new Vec3(pts[i * 3] / 16.0, pts[i * 3 + 1] / 16.0, pts[i * 3 + 2] / 16.0).subtract(origin);
        }
        int segs = n - 1;
        Vec3[] d = new Vec3[segs];
        for (int i = 0; i < segs; i++) {
            Vec3 v = p[i + 1].subtract(p[i]);
            d[i] = v.lengthSqr() < 1e-12 ? new Vec3(1, 0, 0) : v.normalize();
        }
        Vec3 ref = Math.abs(d[0].y) > 0.95 ? new Vec3(1, 0, 0) : new Vec3(0, 1, 0);
        Vec3 u = d[0].cross(ref).normalize();
        Vec3 v = d[0].cross(u).normalize();
        double[][] corner = {{-1, -1}, {1, -1}, {1, 1}, {-1, 1}};
        Vec3[] off = new Vec3[4];
        for (int k = 0; k < 4; k++) {
            off[k] = u.scale(corner[k][0] * half).add(v.scale(corner[k][1] * half));
        }
        Vec3[][] start = new Vec3[segs][4];
        Vec3[][] end = new Vec3[segs][4];
        for (int k = 0; k < 4; k++) {
            start[0][k] = p[0].add(off[k]);
        }
        for (int i = 0; i < segs; i++) {
            if (i == segs - 1) {
                for (int k = 0; k < 4; k++) {
                    end[i][k] = p[i + 1].add(off[k]);
                }
                break;
            }
            Vec3 mv = d[i].add(d[i + 1]);
            Vec3[] next = new Vec3[4];
            if (mv.length() < 0.8) { // a sharp turn: butt joint instead of a long spike
                Vec3 axis = d[i].cross(d[i + 1]);
                for (int k = 0; k < 4; k++) {
                    end[i][k] = p[i + 1].add(off[k]);
                    next[k] = axis.lengthSqr() < 1e-9 ? off[k] : rotate(off[k], axis.normalize(),
                            Math.acos(Math.max(-1, Math.min(1, d[i].dot(d[i + 1])))));
                    start[i + 1][k] = p[i + 1].add(next[k]);
                }
            } else {
                Vec3 mh = mv.normalize();
                double dm = d[i].dot(mh);
                for (int k = 0; k < 4; k++) {
                    double t = off[k].dot(mh) / dm;
                    Vec3 r = p[i + 1].add(off[k]).subtract(d[i].scale(t));
                    end[i][k] = r;
                    start[i + 1][k] = r;
                    next[k] = off[k].subtract(mh.scale(2 * off[k].dot(mh)));
                }
            }
            off = next;
        }
        for (int i = 0; i < segs; i++) {
            m.group.add(m.quads.size());
            Vec3 mid = p[i].add(p[i + 1]).scale(0.5);
            int sample = m.sample(mid);
            AABB box = null;
            for (int k = 0; k < 4; k++) {
                int k2 = (k + 1) % 4;
                Vec3 centre = start[i][k].add(start[i][k2]).scale(0.5);
                Vec3 axis = p[i].add(d[i].scale(centre.subtract(p[i]).dot(d[i])));
                m.quad(new Vec3[] {start[i][k], start[i][k2], end[i][k2], end[i][k]}, centre.subtract(axis), sample, rgb);
                for (Vec3 q : new Vec3[] {start[i][k], end[i][k]}) {
                    box = box == null ? new AABB(q, q) : box.minmax(new AABB(q, q));
                }
            }
            m.bounds.add(box.inflate(0.02));
        }
        if (outA != null) {
            m.plug(p[0], outA);
        }
        if (outB != null) {
            m.plug(p[n - 1], outB);
        }
        return m;
    }

    private static Vec3 rotate(Vec3 v, Vec3 axis, double angle) {
        double c = Math.cos(angle);
        double s = Math.sin(angle);
        return v.scale(c).add(axis.cross(v).scale(s)).add(axis.scale(axis.dot(v) * (1 - c)));
    }

    private int sample(Vec3 p) {
        samples.add(p);
        return samples.size() - 1;
    }

    /** A dark plug between the port face and the point e (1 px long, 2.4 px wide), pointing out along n. */
    private void plug(Vec3 e, Direction n) {
        group.add(quads.size());
        int sample = sample(e);
        double w = 1.2 * PX;
        double[] lo = {e.x - w, e.y - w, e.z - w};
        double[] hi = {e.x + w, e.y + w, e.z + w};
        int ax = n.getAxis().ordinal();
        if (n.getAxisDirection() == Direction.AxisDirection.POSITIVE) {
            lo[ax] = e.get(n.getAxis()) - PX;
            hi[ax] = e.get(n.getAxis());
        } else {
            lo[ax] = e.get(n.getAxis());
            hi[ax] = e.get(n.getAxis()) + PX;
        }
        Vec3[] c = new Vec3[8];
        for (int i = 0; i < 8; i++) {
            c[i] = new Vec3((i & 1) == 0 ? lo[0] : hi[0], (i & 2) == 0 ? lo[1] : hi[1], (i & 4) == 0 ? lo[2] : hi[2]);
        }
        int[][] f = {{0, 4, 6, 2}, {1, 3, 7, 5}, {0, 1, 5, 4}, {2, 6, 7, 3}, {0, 2, 3, 1}, {4, 5, 7, 6}};
        Vec3[] out = {new Vec3(-1, 0, 0), new Vec3(1, 0, 0), new Vec3(0, -1, 0), new Vec3(0, 1, 0), new Vec3(0, 0, -1),
                new Vec3(0, 0, 1)};
        for (int i = 0; i < 6; i++) {
            quad(new Vec3[] {c[f[i][0]], c[f[i][1]], c[f[i][2]], c[f[i][3]]}, out[i], sample, PLUG);
        }
        bounds.add(new AABB(lo[0], lo[1], lo[2], hi[0], hi[1], hi[2]).inflate(0.02));
    }

    /** Adds a quad whose winding faces {@code outward}. */
    private void quad(Vec3[] v, Vec3 outward, int sample, int color) {
        Vec3 facing = v[1].subtract(v[0]).cross(v[3].subtract(v[0]));
        boolean flip = facing.dot(outward) < 0;
        Vec3 nrm = (flip ? facing.scale(-1) : facing).normalize();
        float[] q = new float[28];
        for (int i = 0; i < 4; i++) {
            Vec3 s = v[flip ? 3 - i : i];
            q[i * 7] = (float) s.x;
            q[i * 7 + 1] = (float) s.y;
            q[i * 7 + 2] = (float) s.z;
            q[i * 7 + 3] = (float) nrm.x;
            q[i * 7 + 4] = (float) nrm.y;
            q[i * 7 + 5] = (float) nrm.z;
            q[i * 7 + 6] = sample;
        }
        quads.add(q);
        colors.add(color);
    }

    /** Number of draw groups (segments, then plugs). */
    public int groups() {
        return bounds.size();
    }

    /** The mesh as quads in absolute coordinates, for tools and tests: each is 4 x (x, y, z). */
    public List<float[]> rawQuads() {
        return quads;
    }

    /** Emits the groups that are inside the frustum; the pose is translated to {@link #origin} minus the camera. */
    public void draw(VertexConsumer out, PoseStack.Pose pose, BlockAndTintGetter level, long time, @Nullable Frustum frustum) {
        if (light == null || time - lightTime >= 10 || time < lightTime) {
            if (light == null) {
                light = new int[samples.size()];
            }
            for (int i = 0; i < light.length; i++) {
                light[i] = lightAt(level, samples.get(i).add(origin));
            }
            lightTime = time;
        }
        for (int g = 0; g < bounds.size(); g++) {
            if (frustum != null && !frustum.isVisible(bounds.get(g).move(origin))) {
                continue;
            }
            int from = group.get(g);
            int to = g + 1 < group.size() ? group.get(g + 1) : quads.size();
            for (int qi = from; qi < to; qi++) {
                float[] q = quads.get(qi);
                int c = colors.get(qi);
                for (int i = 0; i < 4; i++) {
                    out.addVertex(pose, q[i * 7], q[i * 7 + 1], q[i * 7 + 2]).setColor(c >> 16 & 255, c >> 8 & 255, c & 255, 255)
                            .setUv(0.5f, 0.5f).setOverlay(OverlayTexture.NO_OVERLAY).setLight(light[(int) q[i * 7 + 6]])
                            .setNormal(pose, q[i * 7 + 3], q[i * 7 + 4], q[i * 7 + 5]);
                }
            }
        }
    }

    /** The best light around a point (a wire along a wall may sit in a cell with no light of its own). */
    private static int lightAt(BlockAndTintGetter level, Vec3 p) {
        BlockPos pos = BlockPos.containing(p);
        int base = LevelRenderer.getLightColor(level, pos);
        int block = LightTexture.block(base);
        int sky = LightTexture.sky(base);
        if (block == 0 && sky == 0) {
            for (Direction d : Direction.values()) {
                int l = LevelRenderer.getLightColor(level, pos.relative(d));
                block = Math.max(block, LightTexture.block(l));
                sky = Math.max(sky, LightTexture.sky(l));
            }
        }
        return LightTexture.pack(block, sky);
    }
}
