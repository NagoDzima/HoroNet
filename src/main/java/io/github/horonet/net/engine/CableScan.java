package io.github.horonet.net.engine;

import io.github.horonet.net.CableBlock;
import io.github.horonet.net.NetDeviceBlock;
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
 * Physical layer: walks cable segments from device faces (never into unloaded chunks) and turns them into
 * links between ports. 2 ends = link, 1 = unplugged, 3+ = invalid, longer than the limit = too long,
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

    private record End(Dev dev, Direction face) {
    }

    static CableScan scan(ServerLevel level, Map<String, Dev> devs, int maxLen) {
        CableScan s = new CableScan();
        Map<BlockPos, Dev> byPos = new HashMap<>();
        for (Dev d : devs.values()) {
            if (d.blockPos != null) {
                byPos.put(d.blockPos, d);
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
                        && level.getBlockState(np).getBlock() instanceof CableBlock) {
                    faces.add(face);
                }
            }
            cabled.put(d.key, faces);
            // independent of the NIC mode (wired / wireless is config): Topology ignores the port of wireless hosts
            if (d.kind.ports() == 1 && !faces.isEmpty()) {
                s.nicFace.put(d.key, faces.get(0));
            }
        }
        Set<BlockPos> visited = new HashSet<>();
        int visits = 0;
        for (Dev d : byPos.values()) {
            for (Direction face : cabled.getOrDefault(d.key, List.of())) {
                BlockPos start = d.blockPos.relative(face);
                if (visited.contains(start) || visits > MAX_VISITS) {
                    continue;
                }
                visits += s.segment(level, start, byPos, visited, maxLen);
            }
        }
        return s;
    }

    @Nullable
    private PortRef portOf(End e) {
        if (e.dev.kind.ports() > 1) {
            return new PortRef(e.dev.key, e.face.ordinal());
        }
        return e.face == nicFace.get(e.dev.key) ? new PortRef(e.dev.key, 0) : null;
    }

    private int segment(ServerLevel level, BlockPos start, Map<BlockPos, Dev> byPos, Set<BlockPos> visited, int maxLen) {
        BlockState first = level.getBlockState(start);
        if (!(first.getBlock() instanceof CableBlock)) {
            return 0;
        }
        DyeColor color = first.getValue(CableBlock.COLOR);
        Set<BlockPos> seg = new HashSet<>();
        ArrayDeque<BlockPos> queue = new ArrayDeque<>();
        List<End> ends = new ArrayList<>();
        Set<String> endKeys = new HashSet<>();
        boolean unloaded = false;
        boolean tooLong = false;
        seg.add(start);
        queue.add(start);
        while (!queue.isEmpty()) {
            BlockPos c = queue.poll();
            BlockState cs = level.getBlockState(c);
            for (Direction dir : Direction.values()) {
                BlockPos n = c.relative(dir);
                if (!level.isLoaded(n)) {
                    if (cs.getBlock() instanceof CableBlock && cs.getValue(CableBlock.SIDES.get(dir))) {
                        unloaded = true;
                    }
                    continue;
                }
                BlockState ns = level.getBlockState(n);
                if (ns.getBlock() instanceof CableBlock) {
                    if (ns.getValue(CableBlock.COLOR) == color && !seg.contains(n)) {
                        seg.add(n);
                        if (seg.size() > maxLen) {
                            tooLong = true;
                        } else {
                            queue.add(n);
                        }
                    }
                    continue;
                }
                Dev d = byPos.get(n);
                if (d != null && ns.getBlock() instanceof NetDeviceBlock nb && nb.isPort(ns, dir.getOpposite())
                        && endKeys.add(d.key + "/" + dir.getOpposite().ordinal())) {
                    ends.add(new End(d, dir.getOpposite()));
                }
            }
        }
        visited.addAll(seg);
        List<PortRef> ports = new ArrayList<>();
        for (End e : ends) {
            PortRef p = portOf(e);
            if (p != null) {
                ports.add(p);
                length.put(p, seg.size());
            }
        }
        PortState bad = tooLong ? PortState.TOO_LONG : unloaded ? PortState.UNLOADED
                : ends.size() >= 3 ? PortState.INVALID : null;
        if (bad == PortState.INVALID) {
            for (End e : ends) {
                logs.add(new String[] {e.dev.key, "%LINK-3-CABLE: cable on " + e.dev.portName(
                        e.dev.kind.ports() > 1 ? e.face.ordinal() : 0) + " has more than two ends - use a switch"});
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
