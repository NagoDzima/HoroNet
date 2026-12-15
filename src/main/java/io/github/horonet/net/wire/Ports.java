package io.github.horonet.net.wire;

import io.github.horonet.net.CableBlock;
import io.github.horonet.net.NetDeviceBlock;
import io.github.horonet.net.cabinet.CabinetBlockEntity;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The one place that says whether a port is taken. A port is a port <i>number</i>, not a face: a host has one card,
 * so a cable on its north face and a wire on its east face would give one card two links. Cables, patch cords and wires
 * all count; every way of connecting something goes through {@link #occupied}.
 */
public final class Ports {
    private Ports() {}

    /** The port of a standalone device that this face is, or null when the block is no device / the face is no port. */
    @Nullable
    public static WireEnd deviceEnd(BlockGetter level, BlockPos pos, Direction face) {
        BlockState s = level.getBlockState(pos);
        if (!(s.getBlock() instanceof NetDeviceBlock nb) || !nb.isPort(s, face)) {
            return null;
        }
        return new WireEnd(pos.immutable(), false, portOf(nb.kind().ports(), face), face.ordinal());
    }

    /** Port number of a face: routers and switches have one port per face, everything else its single card. */
    public static int portOf(int portCount, Direction face) {
        return portCount > 1 ? face.ordinal() : 0;
    }

    /** Is something plugged into this port: a cable (or patch cord) or a wire? */
    public static boolean occupied(Level level, WireEnd end) {
        return cabled(level, end) || wired(level, end);
    }

    /** A cable block next to the port (any face of a host), or a patch cord on the cabinet port. */
    public static boolean cabled(Level level, WireEnd end) {
        if (end.cabinet()) {
            return level.isLoaded(end.pos()) && level.getBlockEntity(end.pos()) instanceof CabinetBlockEntity c
                    && c.cord(end.port()) != null;
        }
        BlockState s = level.getBlockState(end.pos());
        if (!(s.getBlock() instanceof NetDeviceBlock nb)) {
            return false;
        }
        for (Direction d : Direction.values()) {
            if (portOf(nb.kind().ports(), d) != end.port() || !nb.isPort(s, d)) {
                continue;
            }
            BlockPos n = end.pos().relative(d);
            if (level.isLoaded(n) && level.getBlockState(n).getBlock() instanceof CableBlock) {
                return true;
            }
        }
        return false;
    }

    /** A wire ends on this port. */
    public static boolean wired(BlockGetter level, WireEnd end) {
        BlockEntity be = level.getBlockEntity(end.pos());
        return be instanceof WireHolder h && h.ownsEnd(end) && h.wireOn(end.port()) != null;
    }

    /** A wire holds the port that this face of the device block means (cables must not plug into it). */
    public static boolean wiredFace(BlockGetter level, BlockPos device, Direction face) {
        BlockState s = level.getBlockState(device);
        if (!(s.getBlock() instanceof NetDeviceBlock nb) || !nb.isPort(s, face)
                || !(level.getBlockEntity(device) instanceof WireHolder h)) {
            return false;
        }
        return !h.wireStore().isEmpty() && h.wireOn(portOf(nb.kind().ports(), face)) != null;
    }
}
