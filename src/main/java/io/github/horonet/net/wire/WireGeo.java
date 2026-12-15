package io.github.horonet.net.wire;

import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;

/** Small shared geometry helpers: the 1/16 block grid, lengths and the price. */
public final class WireGeo {
    private WireGeo() {}

    /** Length in blocks of a polyline of 1/16 integer points. */
    public static double length(int[] pts) {
        double sum = 0;
        for (int i = 3; i + 2 < pts.length; i += 3) {
            sum += segment(pts, i / 3 - 1);
        }
        return sum;
    }

    public static double segment(int[] pts, int i) {
        double dx = pts[i * 3 + 3] - pts[i * 3];
        double dy = pts[i * 3 + 4] - pts[i * 3 + 1];
        double dz = pts[i * 3 + 5] - pts[i * 3 + 2];
        return Math.sqrt(dx * dx + dy * dy + dz * dz) / 16.0;
    }

    public static int cost(double length) {
        return Math.max(1, (int) Math.ceil(length - 1e-9));
    }

    /** The grid point for a clicked point on a surface: snapped to 1/16 and pushed 1/16 out along the face normal. */
    public static int[] snap(Vec3 hit, Direction face) {
        return new int[] {(int) Math.round(hit.x * 16) + face.getStepX(), (int) Math.round(hit.y * 16) + face.getStepY(),
                (int) Math.round(hit.z * 16) + face.getStepZ()};
    }

    public static Vec3 vec(int[] p) {
        return new Vec3(p[0] / 16.0, p[1] / 16.0, p[2] / 16.0);
    }
}
