package io.github.horonet.net.engine;

import io.github.horonet.net.CableBlock;
import io.github.horonet.net.NetDeviceBlock;
import io.github.horonet.net.cabinet.CabinetBlock;
import io.github.horonet.net.cabinet.CabinetBlockEntity;
import io.github.horonet.net.cabinet.CabinetLayout;
import io.github.horonet.net.wire.Ports;
import io.github.horonet.net.wire.Wire;
import io.github.horonet.net.wire.WireEnd;
import io.github.horonet.net.wire.WireHolder;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Physical layer: walks cable segments (one strand colour) from the device faces they are plugged into (never into
 * unloaded chunks) and turns them into links between ports. 2 ends = link, 1 = unplugged, 3+ = invalid, longer than the limit = too long,
 * reaching an unloaded chunk = unloaded.
 */
final class CableScan {
    /** Safety cap on cable blocks visited per scan. */
    private static final int MAX_VISITS = 50_000;

    final Map<PortRef, PortRef> peer = new HashMap<>();
    final Map<PortRef, PortState> state = new HashMap<>();
    final Map<PortRef, Integer> length = new HashMap<>();
    /** Face used by the NIC of single-port devices (wired). */
    final Map<String, Direction> nicFace = new HashMap<>();
    /** (dev key, message) lines to log. */
    final List<String[]> logs = new ArrayList<>();

    /** A device end of a segment: port is the device port it lands on, -1 for an unused face of a single-NIC host. */
    private record End(Dev dev, int port, String id) {
    }

    private sealed interface Node {
    }

    /** One strand of one cable block. */
    private record Strand(BlockPos pos, DyeColor color) implements Node {
    }

    /** A port on the back of a cabinet (see {@link CabinetLayout}); patch cords and uplinks join them. */
    private record Jack(BlockPos pos, int port) implements Node {
    }

    /** One shelf of one cabinet. */
    private record Shelf(BlockPos pos, int slot) {
    }

    static CableScan scan(ServerLevel level, Map<String, Dev> devs, int maxLen) {
        CableScan s = new CableScan();
        Map<BlockPos, Dev> byPos = new HashMap<>();
        Map<Shelf, Dev> byShelf = new HashMap<>();
        for (Dev d : devs.values()) {
            if (d.blockPos != null) {
                byPos.put(d.blockPos, d);
            } else if (d.cabinetPos != null) {
                byShelf.put(new Shelf(d.cabinetPos, d.slot), d);
            }
        }
        Map<String, List<Direction>> cabled = new HashMap<>();
        for (Dev d : byPos.values()) {
            if (!level.isLoaded(d.blockPos)) {
                continue;
            }
            BlockState ds = level.getBlockState(d.blockPos);
            if (!(ds.getBlock() instanceof NetDeviceBlock nb)) {
                continue;
            }
            List<Direction> faces = new ArrayList<>();
            for (Direction face : Direction.values()) {
                BlockPos np = d.blockPos.relative(face);
                if (nb.isPort(ds, face) && level.isLoaded(np)
                        && !Ports.wiredFace(level, d.blockPos, face) // a wire holds that port (the host's one card)
                        && CableBlock.plug(level, np, face.getOpposite()) != null) {
                    faces.add(face);
                }
            }
            cabled.put(d.key, faces);
            // independent of the NIC mode (wired / wireless is config): Topology ignores the port of wireless hosts
            if (d.kind.ports() == 1 && !faces.isEmpty()) {
                s.nicFace.put(d.key, faces.get(0));
            }
        }
        Set<Node> visited = new HashSet<>();
        int visits = 0;
        for (Dev d : byPos.values()) {
            for (Direction face : cabled.getOrDefault(d.key, List.of())) {
                BlockPos at = d.blockPos.relative(face);
                Strand start = new Strand(at, CableBlock.plug(level, at, face.getOpposite()));
                if (visited.contains(start) || visits > MAX_VISITS) {
                    continue;
                }
                visits += s.segment(level, start, byPos, byShelf, visited, maxLen);
            }
        }
        // a segment may consist of patch cords only (two shelf ports patched together)
        for (Dev d : devs.values()) {
            if (d.cabinetPos == null || !(level.getBlockEntity(d.cabinetPos) instanceof CabinetBlockEntity c)) {
                continue;
            }
            for (int port = 0; port < d.kind.ports(); port++) {
                Jack start = new Jack(d.cabinetPos, CabinetLayout.shelfPort(d.slot, port));
                if (c.cord(start.port()) != null && !visited.contains(start) && visits <= MAX_VISITS) {
                    visits += s.segment(level, start, byPos, byShelf, visited, maxLen);
                }
            }
        }
        s.wires(level, byPos, byShelf, maxLen);
        return s;
    }

    /** Every free wire is a two-ended edge between its port refs; its length (whole blocks) counts as the limit. */
    private void wires(ServerLevel level, Map<BlockPos, Dev> byPos, Map<Shelf, Dev> byShelf, int maxLen) {
        List<WireHolder> holders = new ArrayList<>();
        Set<BlockPos> cabinets = new HashSet<>();
        for (Dev d : byPos.values()) {
            if (d.be != null && !d.be.wireStore().isEmpty()) {
                holders.add(d.be);
            }
        }
        for (Shelf sh : byShelf.keySet()) {
            if (cabinets.add(sh.pos()) && level.getBlockEntity(sh.pos()) instanceof CabinetBlockEntity c
                    && !c.wireStore().isEmpty()) {
                holders.add(c);
            }
        }
        Set<java.util.UUID> done = new HashSet<>();
        for (WireHolder h : holders) {
            for (Wire w : h.wireStore().all()) {
                if (!done.add(w.id)) {
                    continue;
                }
                PortRef a = resolve(level, w.a, byPos, byShelf);
                PortRef b = resolve(level, w.b, byPos, byShelf);
                int len = w.cost();
                for (PortRef p : new PortRef[] {a, b}) {
                    if (p != null) {
                        length.put(p, len);
                    }
                }
                WireEnd[] ends = {w.a, w.b};
                PortRef[] refs = {a, b};
                if (a != null && b != null && len <= maxLen) {
                    peer.put(a, b);
                    peer.put(b, a);
                    state.put(a, PortState.UP);
                    state.put(b, PortState.UP);
                } else if (len > maxLen) {
                    for (PortRef p : new PortRef[] {a, b}) {
                        if (p != null) {
                            state.put(p, PortState.TOO_LONG);
                        }
                    }
                } else {
                    // one end is not in the engine: unloaded chunk, or a device that is no longer there
                    for (int i = 0; i < 2; i++) {
                        PortRef mine = refs[i];
                        WireEnd other = ends[1 - i];
                        if (mine != null) {
                            state.put(mine, level.isLoaded(other.pos()) ? PortState.UNPLUGGED : PortState.UNLOADED);
                        }
                    }
                }
                // a host's one card counts as wired
                for (WireEnd e : ends) {
                    Dev d = e.cabinet() ? null : byPos.get(e.pos());
                    if (d != null && d.kind.ports() == 1) {
                        nicFace.put(d.key, e.direction());
                    }
                }
            }
        }
    }

    @Nullable
    private PortRef resolve(ServerLevel level, WireEnd e, Map<BlockPos, Dev> byPos, Map<Shelf, Dev> byShelf) {
        if (e.cabinet()) {
            Dev d = byShelf.get(new Shelf(e.pos(), CabinetLayout.slotOf(e.port())));
            return d == null ? null : new PortRef(d.key, CabinetLayout.devicePort(e.port()));
        }
        Dev d = byPos.get(e.pos());
        return d == null ? null : new PortRef(d.key, e.port());
    }

    private End faceEnd(Dev dev, Direction face) {
        int port = dev.kind.ports() > 1 ? face.ordinal() : face == nicFace.get(dev.key) ? 0 : -1;
        return new End(dev, port, dev.key + "/" + face.ordinal());
    }

    /** Walks one segment from start; returns the number of nodes visited. */
    private int segment(ServerLevel level, Node start, Map<BlockPos, Dev> byPos, Map<Shelf, Dev> byShelf,
                        Set<Node> visited, int maxLen) {
        Set<Node> seg = new HashSet<>();
        ArrayDeque<Node> queue = new ArrayDeque<>();
        List<End> ends = new ArrayList<>();
        Set<String> endKeys = new HashSet<>();
        boolean unloaded = false;
        boolean tooLong = false;
        int size = start instanceof Strand ? 1 : 0; // cable blocks + patch cords
        seg.add(start);
        queue.add(start);
        while (!queue.isEmpty()) {
            Node node = queue.poll();
            if (node instanceof Jack j) {
                if (!level.isLoaded(j.pos()) || !(level.getBlockEntity(j.pos()) instanceof CabinetBlockEntity cab)) {
                    continue;
                }
                CabinetBlockEntity.Cord cord = cab.cord(j.port());
                if (cord != null) {
                    BlockPos far = cord.peer(j.pos());
                    if (!level.isLoaded(far)) {
                        unloaded = true;
                    } else if (cab.cordHolds(level, j.port())) {
                        Jack other = new Jack(far, cord.port());
                        if (seg.add(other)) {
                            if (++size > maxLen) {
                                tooLong = true;
                            } else {
                                queue.add(other);
                            }
                        }
                    }
                }
                if (CabinetLayout.isUplink(j.port())) {
                    DyeColor color = CabinetLayout.uplinkColor(j.port());
                    BlockPos back = cab.cablePos();
                    if (!level.isLoaded(back)) {
                        unloaded = true;
                    } else if (CableBlock.strands(level, back).containsKey(color)) {
                        Strand strand = new Strand(back, color);
                        if (seg.add(strand)) {
                            if (++size > maxLen) {
                                tooLong = true;
                            } else {
                                queue.add(strand);
                            }
                        }
                    }
                } else {
                    Dev d = byShelf.get(new Shelf(j.pos(), CabinetLayout.slotOf(j.port())));
                    int port = CabinetLayout.devicePort(j.port());
                    if (d != null && endKeys.add(d.key + "/" + port)) {
                        ends.add(new End(d, port, d.key + "/" + port));
                    }
                }
                continue;
            }
            Strand c = (Strand) node;
            DyeColor color = c.color();
            int mask = CableBlock.strands(level, c.pos()).getOrDefault(color, 0);
            for (Direction dir : Direction.values()) {
                BlockPos n = c.pos().relative(dir);
                if (!level.isLoaded(n)) {
                    if ((mask & 1 << dir.ordinal()) != 0) {
                        unloaded = true;
                    }
                    continue;
                }
                BlockState ns = level.getBlockState(n);
                Node next = null;
                if (ns.getBlock() instanceof CableBlock) {
                    if (CableBlock.strands(level, n).containsKey(color)) {
                        next = new Strand(n, color);
                    }
                } else if (ns.getBlock() instanceof CabinetBlock) {
                    // the cabinet's back face: the strand's uplink, a way on only when something is patched into it
                    int uplink = CabinetLayout.uplinkPort(color);
                    if (CabinetBlock.facing(ns) == dir && level.getBlockEntity(n) instanceof CabinetBlockEntity cab
                            && cab.cord(uplink) != null) {
                        next = new Jack(n, uplink);
                    }
                } else {
                    Dev d = byPos.get(n);
                    if (d != null && ns.getBlock() instanceof NetDeviceBlock nb && nb.isPort(ns, dir.getOpposite())
                            && CableBlock.plug(level, c.pos(), dir) == color) {
                        End end = faceEnd(d, dir.getOpposite());
                        if (endKeys.add(end.id())) {
                            ends.add(end);
                        }
                    }
                }
                if (next != null && seg.add(next)) {
                    if (next instanceof Strand && ++size > maxLen) {
                        tooLong = true;
                    } else {
                        queue.add(next);
                    }
                }
            }
        }
        visited.addAll(seg);
        List<PortRef> ports = new ArrayList<>();
        for (End e : ends) {
            if (e.port >= 0) {
                PortRef p = new PortRef(e.dev.key, e.port);
                ports.add(p);
                length.put(p, size);
            }
        }
        PortState bad = tooLong ? PortState.TOO_LONG : unloaded ? PortState.UNLOADED
                : ends.size() >= 3 ? PortState.INVALID : null;
        if (bad == PortState.INVALID) {
            for (End e : ends) {
                logs.add(new String[] {e.dev.key, "%LINK-3-CABLE: cable on " + e.dev.portName(Math.max(0, e.port))
                        + " has more than two ends - use a switch"});
            }
        } else if (bad == PortState.TOO_LONG) {
            for (End e : ends) {
                logs.add(new String[] {e.dev.key, "%LINK-3-CABLE: cable longer than " + maxLen + " blocks"});
            }
        }
        if (bad != null) {
            for (PortRef p : ports) {
                state.put(p, bad);
            }
        } else if (ends.size() == 2 && ports.size() == 2) {
            peer.put(ports.get(0), ports.get(1));
            peer.put(ports.get(1), ports.get(0));
            state.put(ports.get(0), PortState.UP);
            state.put(ports.get(1), PortState.UP);
        } else {
            for (PortRef p : ports) {
                state.put(p, PortState.UNPLUGGED);
            }
        }
        return seg.size();
    }
}
