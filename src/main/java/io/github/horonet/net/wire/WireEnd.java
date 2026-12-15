package io.github.horonet.net.wire;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;

/**
 * One end of a free wire: a port of a standalone device (its block position, the face the wire plugs into, the port
 * number that face means) or of a cabinet shelf (the cabinet position and the cabinet port id, see
 * {@code CabinetLayout}). {@code face} is the direction the plug points out of the port (for a cabinet: out of the
 * back). Hosts have one network card, so every face of a host is port 0.
 */
public record WireEnd(BlockPos pos, boolean cabinet, int port, int face) {
    public Direction direction() {
        return Direction.values()[Math.floorMod(face, 6)];
    }

    /** The same port (a host's face does not matter: it has one card). */
    public boolean samePort(WireEnd o) {
        return pos.equals(o.pos) && cabinet == o.cabinet && port == o.port;
    }

    public CompoundTag save() {
        CompoundTag t = new CompoundTag();
        t.putInt("x", pos.getX());
        t.putInt("y", pos.getY());
        t.putInt("z", pos.getZ());
        t.putBoolean("cab", cabinet);
        t.putInt("port", port);
        t.putInt("face", face);
        return t;
    }

    public static WireEnd load(CompoundTag t) {
        return new WireEnd(new BlockPos(t.getInt("x"), t.getInt("y"), t.getInt("z")), t.getBoolean("cab"),
                t.getInt("port"), Math.floorMod(t.getInt("face"), 6));
    }
}
