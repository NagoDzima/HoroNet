package io.github.horonet.net.engine;

import io.github.horonet.HoroNet;
import io.github.horonet.net.Kind;
import io.github.horonet.net.Mac;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;

/**
 * Where the loaded network devices of each dimension are (server only). Filled by block entities in onLoad and
 * emptied in setRemoved (which also runs when their chunk unloads), so the engine never scans the world.
 */
@EventBusSubscriber(modid = HoroNet.MODID)
public final class DeviceIndex {
    private static final Map<ResourceKey<Level>, Map<BlockPos, Kind>> MAP = new HashMap<>();

    /** Loaded server cabinets; their devices live on the shelves, not in {@link #MAP}. */
    private static final Map<ResourceKey<Level>, Set<BlockPos>> CABINETS = new HashMap<>();

    /** MAC addresses of loaded devices, both ways; the keys are "dimension@netKey". */
    private static final Map<String, Long> MAC_OF = new HashMap<>();
    private static final Set<Long> MACS = new HashSet<>();

    private DeviceIndex() {}

    /** Registers the device's MAC and returns it, or a fresh one if another loaded device uses it. */
    public static long claimMac(Level level, String netKey, long mac) {
        releaseMac(level, netKey); // the same device registering again keeps its address
        while (!MACS.add(mac)) {
            mac = Mac.generate();
        }
        MAC_OF.put(level.dimension().location() + "@" + netKey, mac);
        return mac;
    }

    public static void releaseMac(Level level, String netKey) {
        Long mac = MAC_OF.remove(level.dimension().location() + "@" + netKey);
        if (mac != null) {
            MACS.remove(mac);
        }
    }

    public static void addCabinet(Level level, BlockPos pos) {
        if (!level.isClientSide) {
            CABINETS.computeIfAbsent(level.dimension(), k -> new LinkedHashSet<>()).add(pos.immutable());
        }
    }

    public static void removeCabinet(Level level, BlockPos pos) {
        Set<BlockPos> s = CABINETS.get(level.dimension());
        if (!level.isClientSide && s != null) {
            s.remove(pos);
        }
    }

    public static List<BlockPos> cabinets(Level level) {
        Set<BlockPos> s = CABINETS.get(level.dimension());
        return s == null ? List.of() : List.copyOf(s);
    }

    public static void add(Level level, BlockPos pos, Kind kind) {
        if (!level.isClientSide) {
            MAP.computeIfAbsent(level.dimension(), k -> new LinkedHashMap<>()).put(pos.immutable(), kind);
        }
    }

    public static void remove(Level level, BlockPos pos) {
        if (!level.isClientSide) {
            Map<BlockPos, Kind> m = MAP.get(level.dimension());
            if (m != null) {
                m.remove(pos);
            }
        }
    }

    /** A copy of all device positions of this level. */
    public static Map<BlockPos, Kind> snapshot(Level level) {
        Map<BlockPos, Kind> m = MAP.get(level.dimension());
        return m == null ? Map.of() : new LinkedHashMap<>(m);
    }

    public static int count(Level level) {
        Map<BlockPos, Kind> m = MAP.get(level.dimension());
        return (m == null ? 0 : m.size()) + cabinets(level).size();
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        MAP.clear();
        CABINETS.clear();
        MAC_OF.clear();
        MACS.clear();
    }
}
