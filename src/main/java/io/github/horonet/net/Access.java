package io.github.horonet.net;

import io.github.horonet.HoroNet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;

/**
 * Devices a player unlocked with their console password: remembered for the session (until logout / restart).
 */
@EventBusSubscriber(modid = HoroNet.MODID)
public final class Access {
    private static final Map<UUID, Set<String>> UNLOCKED = new HashMap<>();

    private Access() {}

    private static String key(Level level, BlockPos pos) {
        return level.dimension().location() + "@" + pos.asLong();
    }

    public static boolean unlocked(UUID player, Level level, BlockPos pos) {
        Set<String> s = UNLOCKED.get(player);
        return s != null && s.contains(key(level, pos));
    }

    public static void unlock(UUID player, Level level, BlockPos pos) {
        Set<String> s = UNLOCKED.computeIfAbsent(player, k -> new HashSet<>());
        if (s.size() < 1024) {
            s.add(key(level, pos));
        }
    }

    /** Forgets every unlock of this device (password changed or block removed). */
    public static void forget(Level level, BlockPos pos) {
        String k = key(level, pos);
        for (Set<String> s : UNLOCKED.values()) {
            s.remove(k);
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        UNLOCKED.remove(event.getEntity().getUUID());
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        UNLOCKED.clear();
    }
}
