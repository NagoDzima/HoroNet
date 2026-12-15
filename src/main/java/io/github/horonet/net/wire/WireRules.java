package io.github.horonet.net.wire;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Geometry validity of a wire segment. The server decides; the client uses the same function only to colour the
 * preview. Every block the segment passes through is looked at (only loaded ones) and its collision shape is clipped by
 * the segment line, so a wire 1/16 off a wall passes and one through a solid block does not.
 */
public final class WireRules {
    public enum Check {
        OK, BLOCKED, UNLOADED
    }

    private WireRules() {}

    public static Check segment(Level level, Vec3 from, Vec3 to) {
        return BlockGetter.traverseBlocks(from, to, level, (l, pos) -> {
            if (!l.isLoaded(pos)) {
                return Check.UNLOADED;
            }
            BlockState s = l.getBlockState(pos);
            VoxelShape shape = s.getCollisionShape(l, pos);
            if (!shape.isEmpty() && shape.clip(from, to, pos) != null) {
                return Check.BLOCKED;
            }
            return null;
        }, l -> Check.OK);
    }

    /** First problem along a polyline of 1/16 points, or OK. */
    public static Check polyline(Level level, int[] pts) {
        for (int i = 0; i + 5 < pts.length; i += 3) {
            Check c = segment(level, WireGeo.vec(new int[] {pts[i], pts[i + 1], pts[i + 2]}),
                    WireGeo.vec(new int[] {pts[i + 3], pts[i + 4], pts[i + 5]}));
            if (c != Check.OK) {
                return c;
            }
        }
        return Check.OK;
    }

    public static BlockPos cellOf(int[] p) {
        return new BlockPos(Math.floorDiv(p[0], 16), Math.floorDiv(p[1], 16), Math.floorDiv(p[2], 16));
    }
}
