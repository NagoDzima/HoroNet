package io.github.horonet.net.wire;

import java.util.Arrays;
import java.util.UUID;
import javax.annotation.Nullable;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.phys.Vec3;

/**
 * A free wire: {@code {uuid, owner, colour, paid, end A, end B, points}}. The points are integers in 1/16 block units
 * (absolute world coordinates) and include both plug points, so there are 2..18 of them; integers compare exactly
 * after any NBT round trip. Both end block entities store the same record.
 */
public final class Wire {
    public static final int MAX_POINTS = 18;
    public static final int MAX_WAYPOINTS = MAX_POINTS - 2;

    public final UUID id;
    @Nullable public final UUID owner;
    public final DyeColor color;
    /** Items paid for it (refunded exactly on removal); 0 when built in creative mode. */
    public final int paid;
    public final WireEnd a;
    public final WireEnd b;
    /** x, y, z of every point, in 1/16 block. */
    private final int[] pts;

    public Wire(UUID id, @Nullable UUID owner, DyeColor color, int paid, WireEnd a, WireEnd b, int[] pts) {
        this.id = id;
        this.owner = owner;
        this.color = color;
        this.paid = Math.max(0, paid);
        this.a = a;
        this.b = b;
        this.pts = pts.clone();
    }

    public int count() {
        return pts.length / 3;
    }

    public int[] points() {
        return pts.clone();
    }

    public Vec3 point(int i) {
        return new Vec3(pts[i * 3] / 16.0, pts[i * 3 + 1] / 16.0, pts[i * 3 + 2] / 16.0);
    }

    public int segments() {
        return count() - 1;
    }

    public double length() {
        return WireGeo.length(pts);
    }

    /** What the engine and the price count: whole blocks, at least one. */
    public int cost() {
        return WireGeo.cost(length());
    }

    public boolean hasEnd(WireEnd e) {
        return a.equals(e) || b.equals(e);
    }

    /** Do two stored copies describe the same wire (what the two ends must agree on)? */
    public boolean sameAs(Wire o) {
        return id.equals(o.id) && a.equals(o.a) && b.equals(o.b) && Arrays.equals(pts, o.pts);
    }

    public CompoundTag save() {
        CompoundTag t = new CompoundTag();
        t.putUUID("id", id);
        if (owner != null) {
            t.putUUID("owner", owner);
        }
        t.putString("color", color.getName());
        t.putInt("paid", paid);
        t.put("a", a.save());
        t.put("b", b.save());
        t.putIntArray("pts", pts);
        return t;
    }

    /** Null for a record that is malformed (the caller drops it). */
    @Nullable
    public static Wire load(CompoundTag t) {
        if (!t.hasUUID("id") || !t.contains("a", Tag.TAG_COMPOUND) || !t.contains("b", Tag.TAG_COMPOUND)) {
            return null;
        }
        int[] p = t.getIntArray("pts");
        if (p.length % 3 != 0 || p.length < 6 || p.length > MAX_POINTS * 3) {
            return null;
        }
        DyeColor c = DyeColor.byName(t.getString("color"), null);
        if (c == null) {
            return null;
        }
        return new Wire(t.getUUID("id"), t.hasUUID("owner") ? t.getUUID("owner") : null, c, t.getInt("paid"),
                WireEnd.load(t.getCompound("a")), WireEnd.load(t.getCompound("b")), p);
    }

    public static ListTag saveAll(Iterable<Wire> wires) {
        ListTag list = new ListTag();
        for (Wire w : wires) {
            list.add(w.save());
        }
        return list;
    }
}
