package io.github.horonet.net.cabinet;

import javax.annotation.Nullable;
import net.minecraft.core.Direction;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Where things are on a server cabinet: port ids and the geometry shared by the server (which shelf / port was
 * clicked) and the client (highlight, jacks, cords). Coordinates are model pixels in the north frame (front at z = 0,
 * back at z = 16); the numbers come from tools/textures/models16.py ({@link CabinetLayoutData}).
 *
 * <p>Port ids: {@code slot * 8 + port} for the device on a shelf, {@code 32 + colour id} for the uplink of a cable
 * colour. An uplink is identified by its colour, so it keeps its patch cord when other strands change.
 */
public final class CabinetLayout {
    public static final int SLOTS = 4;
    public static final int MAX_UPLINKS = 4;
    private static final int UPLINK_BASE = 32;

    private CabinetLayout() {}

    public static int shelfPort(int slot, int port) {
        return slot * 8 + port;
    }

    public static int uplinkPort(DyeColor color) {
        return UPLINK_BASE + color.getId();
    }

    public static boolean isUplink(int id) {
        return id >= UPLINK_BASE;
    }

    public static DyeColor uplinkColor(int id) {
        return DyeColor.byId(id - UPLINK_BASE);
    }

    public static int slotOf(int id) {
        return id / 8;
    }

    public static int devicePort(int id) {
        return id % 8;
    }

    /** An id that can be saved / synced. */
    public static boolean validId(int id) {
        return id >= 0 && id < UPLINK_BASE + DyeColor.values().length;
    }

    /** Centre {x, y} of a shelf port on the back face; port 0 is on the left for someone standing behind. */
    public static double[] shelfPortCentre(int slot, int port) {
        return new double[] {CabinetLayoutData.PORT_X0 + CabinetLayoutData.PORT_DX * port,
                CabinetLayoutData.SHELF_Y0 - CabinetLayoutData.SHELF_DY * slot};
    }

    /** Centre {x, y} of the n-th uplink (colour order) on the back face. */
    public static double[] uplinkCentre(int index) {
        return new double[] {CabinetLayoutData.UPLINK_X0 + CabinetLayoutData.UPLINK_DX * index,
                CabinetLayoutData.UPLINK_Y};
    }

    /** Is a clicked point (pixels) on the port with this centre? The click area is a bit larger than the jack. */
    public static boolean onPort(double[] centre, Vec3 p) {
        return Math.abs(p.x - centre[0]) <= CabinetLayoutData.HIT_W && Math.abs(p.y - centre[1]) <= CabinetLayoutData.HIT_H;
    }

    /** The shelf at this height on the front, or -1. */
    @Nullable
    public static Integer shelfAt(double y) {
        double top = CabinetLayoutData.SHELF_Y0 + CabinetLayoutData.SHELF_DY / 2;
        int slot = (int) Math.floor((top - y) / CabinetLayoutData.SHELF_DY);
        return slot >= 0 && slot < SLOTS ? slot : null;
    }

    /** A point relative to the block corner (0..1, world axes) as north-frame pixels. */
    public static Vec3 toLocal(Direction facing, Vec3 p) {
        double x = p.x * 16;
        double y = p.y * 16;
        double z = p.z * 16;
        return switch (facing) {
            case EAST -> new Vec3(z, y, 16 - x);
            case SOUTH -> new Vec3(16 - x, y, 16 - z);
            case WEST -> new Vec3(16 - z, y, x);
            default -> new Vec3(x, y, z);
        };
    }

    /** North-frame pixels as a point relative to the block corner (0..1, world axes). */
    public static Vec3 toWorld(Direction facing, double x, double y, double z) {
        Vec3 v = switch (facing) {
            case EAST -> new Vec3(16 - z, y, x);
            case SOUTH -> new Vec3(16 - x, y, 16 - z);
            case WEST -> new Vec3(z, y, 16 - x);
            default -> new Vec3(x, y, z);
        };
        return v.scale(1 / 16.0);
    }

    /** A north-frame pixel box as a box relative to the block corner. */
    public static AABB box(Direction facing, double x0, double y0, double z0, double x1, double y1, double z1) {
        return new AABB(toWorld(facing, x0, y0, z0), toWorld(facing, x1, y1, z1));
    }
}
