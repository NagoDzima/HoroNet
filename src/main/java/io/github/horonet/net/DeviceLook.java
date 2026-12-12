package io.github.horonet.net;

import javax.annotation.Nullable;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * How a device block is shaped and placed: its mount (which orientation properties it has), whether it has a front lid
 * ({@link BlockStateProperties#OPEN}) and its hit box. The boxes and mounts are generated together with the block
 * models by {@code tools/textures/gen_assets.py} ({@link DeviceLookData}), so the hit box always matches the model.
 *
 * <p>Rotations match the generated blockstates exactly (models16.orientations()): a model is drawn facing north (front
 * at z = 0), and {@link Mount#ATTACH} / {@link Mount#FACE} models stand on the floor. A block may have its own wall or
 * ceiling model; that one is only turned around Y.
 */
public final class DeviceLook {
    public enum Mount {
        /** No facing property (round / symmetric machines). */
        NONE,
        /** {@code HORIZONTAL_FACING}: the front looks at the player who placed it. */
        HORIZONTAL,
        /** {@code FACING} (6 ways), the clicked face: sensors on floors, walls and ceilings. */
        ATTACH,
        /**
         * {@code ATTACH_FACE} + {@code HORIZONTAL_FACING}, like a lever: flat network gear on floors, walls and
         * ceilings. On a wall the facing points away from it; elsewhere the front looks at the player.
         */
        FACE,
        /** {@code FACING} (6 ways) added by {@link DirectionalDeviceBlock}: the front touches its target. */
        FACING
    }

    private final Mount mount;
    private final boolean lid;
    private final VoxelShape[] shapes = new VoxelShape[AttachFace.values().length * Direction.values().length];

    DeviceLook(Mount mount, boolean lid, double[][] boxes) {
        this(mount, lid, boxes, null, null);
    }

    /** {@code wall} / {@code ceiling}: boxes of the block's own model there, or null to rotate the floor boxes. */
    DeviceLook(Mount mount, boolean lid, double[][] boxes, @Nullable double[][] wall, @Nullable double[][] ceiling) {
        this.mount = mount;
        this.lid = lid;
        for (AttachFace face : AttachFace.values()) {
            double[][] own = face == AttachFace.WALL ? wall : face == AttachFace.CEILING ? ceiling : null;
            for (Direction d : Direction.values()) {
                if (mount == Mount.FACE && d.getAxis() == Direction.Axis.Y) {
                    continue;
                }
                int[] r = own != null ? new int[] {0, yaw(d)} : rotation(mount, face, d);
                VoxelShape s = Shapes.empty();
                for (double[] b : own != null ? own : boxes) {
                    s = Shapes.or(s, Shapes.create(rotate(new AABB(b[0] / 16, b[1] / 16, b[2] / 16, b[3] / 16,
                            b[4] / 16, b[5] / 16), r[0], r[1])));
                }
                shapes[index(face, d)] = s.optimize();
            }
        }
    }

    private static int index(AttachFace face, Direction d) {
        return face.ordinal() * Direction.values().length + d.ordinal();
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
            case HORIZONTAL, FACE -> state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)
                    ? state.getValue(BlockStateProperties.HORIZONTAL_FACING) : Direction.NORTH;
            case ATTACH -> state.hasProperty(BlockStateProperties.FACING)
                    ? state.getValue(BlockStateProperties.FACING) : Direction.UP;
            case FACING -> state.hasProperty(BlockStateProperties.FACING)
                    ? state.getValue(BlockStateProperties.FACING) : Direction.NORTH;
            case NONE -> Direction.NORTH;
        };
    }

    /** The surface the device sits on (FLOOR for mounts that only stand). */
    private AttachFace face(BlockState state) {
        if (mount == Mount.FACE && state.hasProperty(BlockStateProperties.ATTACH_FACE)) {
            return state.getValue(BlockStateProperties.ATTACH_FACE);
        }
        if (mount == Mount.ATTACH) {
            return switch (direction(state)) {
                case UP -> AttachFace.FLOOR;
                case DOWN -> AttachFace.CEILING;
                default -> AttachFace.WALL;
            };
        }
        return AttachFace.FLOOR;
    }

    public VoxelShape shape(BlockState state) {
        return shapes[index(face(state), direction(state))];
    }

    /** Yaw of a model drawn facing north that is turned to d (0 for up / down). */
    private static int yaw(Direction d) {
        return switch (d) {
            case EAST -> 90;
            case SOUTH -> 180;
            case WEST -> 270;
            default -> 0;
        };
    }

    /**
     * Blockstate rotation {x, y} (degrees) of the floor model, as in the generated blockstates. {@code face} only
     * matters for {@link Mount#FACE}; {@link Mount#ATTACH} derives it from d.
     */
    private static int[] rotation(Mount mount, AttachFace face, Direction d) {
        return switch (mount) {
            case NONE -> new int[] {0, 0};
            case HORIZONTAL -> new int[] {0, yaw(d)};
            case FACING -> new int[] {d == Direction.UP ? 270 : d == Direction.DOWN ? 90 : 0, yaw(d)};
            case ATTACH -> new int[] {d == Direction.UP ? 0 : d == Direction.DOWN ? 180 : 90, yaw(d)};
            case FACE -> switch (face) {
                case FLOOR -> new int[] {0, yaw(d)};
                case WALL -> new int[] {90, yaw(d)};
                // x 180 also turns the front around: turn it back to the player
                case CEILING -> new int[] {180, (yaw(d) + 180) % 360};
            };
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
