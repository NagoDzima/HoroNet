package io.github.horonet.net;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * The cuboids of a cable block, shared by the baked model, the hit box and strand picking. Units are pixels of the
 * cable block; arms towards a device may leave the block (0..16) to reach the device model.
 *
 * <p>A lone strand is the thick 4x4 cable. In a bundle every colour has its own 1 px slot, chosen so that no two
 * colours ever share an arm position along any axis (a Latin square), and a slightly different thickness so crossing
 * strands never z-fight.
 */
public final class CableGeometry {
    private CableGeometry() {
    }

    /** One cuboid of a strand; {@code metal} marks the contact tip of a plug. */
    public record Part(DyeColor color, AABB box, boolean metal) {
    }

    /** Device states next to the cable (index = direction ordinal) for the sides some strand connects to. */
    public static BlockState[] devices(BlockGetter level, BlockPos pos, Map<DyeColor, Integer> strands) {
        int any = 0;
        for (int mask : strands.values()) {
            any |= mask;
        }
        BlockState[] out = new BlockState[6];
        for (Direction d : Direction.values()) {
            if ((any & 1 << d.ordinal()) == 0) {
                continue;
            }
            BlockPos n = pos.relative(d);
            if (level instanceof Level l && !l.isLoaded(n)) {
                continue;
            }
            BlockState s = level.getBlockState(n);
            if (s.getBlock() instanceof NetDeviceBlock) {
                out[d.ordinal()] = s;
            }
        }
        return out;
    }

    public static List<Part> build(Map<DyeColor, Integer> strands, BlockState[] devices) {
        List<Part> out = new ArrayList<>();
        boolean single = strands.size() == 1;
        strands.forEach((color, mask) -> {
            double[] p = {8, 8, 8};
            double h = 2;
            if (!single) {
                int i = color.ordinal() / 4;
                int j = color.ordinal() % 4;
                p = new double[] {6.5 + (i + j) % 4, 6.5 + i, 6.5 + j};
                h = 0.42 + color.ordinal() * 0.005;
            }
            add(out, color, p[0] - h, p[1] - h, p[2] - h, p[0] + h, p[1] + h, p[2] + h, false);
            for (Direction d : Direction.values()) {
                if ((mask & 1 << d.ordinal()) == 0) {
                    continue;
                }
                BlockState device = devices[d.ordinal()];
                if (device == null) {
                    int a = d.getAxis().ordinal();
                    boolean positive = d.getAxisDirection() == Direction.AxisDirection.POSITIVE;
                    run(out, color, p, h, a, positive ? p[a] + h : 0, positive ? 16 : p[a] - h, false);
                } else {
                    plug(out, color, p, h, d, (NetDeviceBlock) device.getBlock(), device, single);
                }
            }
        });
        return out;
    }

    /** Arm from a strand to the surface of the device model on side d, bending if the model is off-centre. */
    private static void plug(List<Part> out, DyeColor color, double[] p, double h, Direction d, NetDeviceBlock block,
                             BlockState device, boolean single) {
        int a = d.getAxis().ordinal();
        int u = (a + 1) % 3;
        int v = (a + 2) % 3;
        int s = d.getAxisDirection().getStep();
        double plugHalf = single ? 2.5 : 0.85;
        double plugLen = single ? 2 : 1.25;
        double depth = 0;
        double tu = p[u];
        double tv = p[v];
        double best = Double.MAX_VALUE;
        for (AABB b : block.look().shape(device).toAabbs()) {
            double[] min = {b.minX * 16, b.minY * 16, b.minZ * 16};
            double[] max = {b.maxX * 16, b.maxY * 16, b.maxZ * 16};
            double boxDepth = s > 0 ? min[a] : 16 - max[a];
            double bu = into(p[u], min[u], max[u], plugHalf);
            double bv = into(p[v], min[v], max[v], plugHalf);
            double score = 3 * (Math.abs(bu - p[u]) + Math.abs(bv - p[v])) + boxDepth;
            if (score < best) {
                best = score;
                depth = boxDepth;
                tu = bu;
                tv = bv;
            }
        }
        // distances along d, measured from the centre of the cable block
        double start = (p[a] - 8) * s + h;
        double surface = 8 + depth;
        double end = surface - plugLen;
        double[] target = p.clone();
        target[u] = tu;
        target[v] = tv;
        if (Math.abs(tu - p[u]) < 1e-3 && Math.abs(tv - p[v]) < 1e-3) {
            along(out, color, target, h, a, s, start, end, false);
        } else {
            double bend = Math.max(start, end - h);
            along(out, color, p, h, a, s, start, bend + h, false);
            double[] c = p.clone();
            c[a] = 8 + s * bend;
            lateral(out, color, c, h, u, tu);
            c[u] = tu;
            lateral(out, color, c, h, v, tv);
            along(out, color, target, h, a, s, bend + h, end, false);
        }
        double boot = end + plugLen * 0.6;
        along(out, color, target, plugHalf, a, s, end, boot, false);
        along(out, color, target, plugHalf * 0.75, a, s, boot, surface + 0.05, true);
    }

    private static double into(double value, double min, double max, double half) {
        double m = Math.min(half, (max - min) / 2);
        return Math.max(min + m, Math.min(max - m, value));
    }

    private static void along(List<Part> out, DyeColor color, double[] c, double h, int axis, int sign, double from,
                              double to, boolean metal) {
        if (to - from > 1e-3) {
            double x = 8 + sign * from;
            double y = 8 + sign * to;
            run(out, color, c, h, axis, Math.min(x, y), Math.max(x, y), metal);
        }
    }

    private static void lateral(List<Part> out, DyeColor color, double[] c, double h, int axis, double to) {
        if (Math.abs(to - c[axis]) > 1e-3) {
            run(out, color, c, h, axis, Math.min(c[axis], to) - h, Math.max(c[axis], to) + h, false);
        }
    }

    /** A box of half thickness h around c, spanning from..to on one axis. */
    private static void run(List<Part> out, DyeColor color, double[] c, double h, int axis, double from, double to,
                            boolean metal) {
        double[] min = {c[0] - h, c[1] - h, c[2] - h};
        double[] max = {c[0] + h, c[1] + h, c[2] + h};
        min[axis] = from;
        max[axis] = to;
        add(out, color, min[0], min[1], min[2], max[0], max[1], max[2], metal);
    }

    private static void add(List<Part> out, DyeColor color, double x0, double y0, double z0, double x1, double y1,
                            double z1, boolean metal) {
        if (x1 > x0 && y1 > y0 && z1 > z0) {
            out.add(new Part(color, new AABB(x0, y0, z0, x1, y1, z1), metal));
        }
    }

    /** The strand whose cuboids are nearest to a point (pixels, block-local). */
    @Nullable
    public static DyeColor strandAt(List<Part> parts, Vec3 point) {
        DyeColor best = null;
        double bestDistance = Double.MAX_VALUE;
        for (Part part : parts) {
            double d = part.box().distanceToSqr(point);
            if (d < bestDistance) {
                bestDistance = d;
                best = part.color();
            }
        }
        return best;
    }
}
