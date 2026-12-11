package io.github.horonet.net;

import java.util.EnumMap;
import java.util.Map;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * How a device block is shaped and placed: its mount (which facing property it has), whether it has a front lid
 * ({@link BlockStateProperties#OPEN}) and its hit box. The boxes and mounts are generated together with the block
 * models by {@code tools/textures/gen_assets.py} ({@link DeviceLookData}), so the hit box always matches the model.
 *
 * <p>Rotations match the generated blockstates exactly: a model is drawn facing north (front at z = 0) for
 * {@link Mount#HORIZONTAL} and {@link Mount#FACING}, and standing on the floor (pointing up) for {@link Mount#ATTACH}.
 */
public final class DeviceLook {
    public enum Mount {
        /** No facing property (round / symmetric machines). */
        NONE,
        /** {@code HORIZONTAL_FACING}: the front looks at the player who placed it. */
        HORIZONTAL,
        /** {@code FACING} (6 ways), the clicked face: sensors on floors, walls and ceilings. */
        ATTACH,
        /** {@code FACING} (6 ways) added by {@link DirectionalDeviceBlock}: the front touches its target. */
        FACING
    }

    private final Mount mount;
    private final boolean lid;
    private final Map<Direction, VoxelShape> shapes = new EnumMap<>(Direction.class);

    DeviceLook(Mount mount, boolean lid, double[][] boxes) {
        this.mount = mount;
        this.lid = lid;
        for (Direction d : Direction.values()) {
            int[] r = rotation(mount, d);
            VoxelShape s = Shapes.empty();
            for (double[] b : boxes) {
                s = Shapes.or(s, Shapes.create(rotate(new AABB(b[0] / 16, b[1] / 16, b[2] / 16, b[3] / 16, b[4] / 16,
                        b[5] / 16), r[0], r[1])));
            }
            shapes.put(d, s.optimize());
        }
    }

    public Mount mount() {
        return mount;
    }

    public boolean lid() {
        return lid;
    }

    public static DeviceLook of(Kind kind) {
        return DeviceLookData.LOOKS.getOrDefault(kind, DeviceLookData.FULL);
    }

    /** The direction the model is turned to in this state (NORTH when the block has no facing). */
    public Direction direction(BlockState state) {
        return switch (mount) {
            case HORIZONTAL -> state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)
                    ? state.getValue(BlockStateProperties.HORIZONTAL_FACING) : Direction.NORTH;
            case ATTACH -> state.hasProperty(BlockStateProperties.FACING)
                    ? state.getValue(BlockStateProperties.FACING) : Direction.UP;
            case FACING -> state.hasProperty(BlockStateProperties.FACING)
                    ? state.getValue(BlockStateProperties.FACING) : Direction.NORTH;
            case NONE -> Direction.NORTH;
        };
    }

    public VoxelShape shape(BlockState state) {
        return shapes.get(direction(state));
    }

    /** Blockstate rotation {x, y} (degrees) of the model for this direction, as in the generated blockstates. */
    public static int[] rotation(Mount mount, Direction d) {
        if (mount == Mount.ATTACH) {
            return switch (d) {
                case UP -> new int[] {0, 0};
                case DOWN -> new int[] {180, 0};
                case NORTH -> new int[] {90, 0};
                case EAST -> new int[] {90, 90};
                case SOUTH -> new int[] {90, 180};
                case WEST -> new int[] {90, 270};
            };
        }
        if (mount == Mount.NONE) {
            return new int[] {0, 0};
        }
        return switch (d) {
            case NORTH -> new int[] {0, 0};
            case EAST -> new int[] {0, 90};
            case SOUTH -> new int[] {0, 180};
            case WEST -> new int[] {0, 270};
            case UP -> new int[] {270, 0};
            case DOWN -> new int[] {90, 0};
        };
    }

    /** Rotates a box inside the unit block like a blockstate does: first around X, then around Y (clockwise from above). */
    public static AABB rotate(AABB box, int xRot, int yRot) {
        double[] a = {box.minX - 0.5, box.minY - 0.5, box.minZ - 0.5};
        double[] b = {box.maxX - 0.5, box.maxY - 0.5, box.maxZ - 0.5};
        for (int i = 0; i < (xRot / 90) % 4; i++) {
            a = rotX(a);
            b = rotX(b);
        }
        for (int i = 0; i < (yRot / 90) % 4; i++) {
            a = rotY(a);
            b = rotY(b);
        }
        return new AABB(a[0] + 0.5, a[1] + 0.5, a[2] + 0.5, b[0] + 0.5, b[1] + 0.5, b[2] + 0.5);
    }

    /** x 90: up -> north, north -> down. */
    private static double[] rotX(double[] p) {
        return new double[] {p[0], p[2], -p[1]};
    }

    /** y 90: north -> east, east -> south. */
    private static double[] rotY(double[] p) {
        return new double[] {-p[2], p[1], p[0]};
    }
}
