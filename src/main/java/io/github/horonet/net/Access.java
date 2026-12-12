package io.github.horonet.net;

import io.github.horonet.HoroNet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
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

    private static String key(Level level, String netKey) {
        return level.dimension().location() + "@" + netKey;
    }

    public static boolean unlocked(UUID player, Level level, String netKey) {
        Set<String> s = UNLOCKED.get(player);
        return s != null && s.contains(key(level, netKey));
    }

    public static void unlock(UUID player, Level level, String netKey) {
        Set<String> s = UNLOCKED.computeIfAbsent(player, k -> new HashSet<>());
        if (s.size() < 1024) {
            s.add(key(level, netKey));
        }
    }

    /** Forgets every unlock of this device (password changed, block or cabinet shelf emptied). */
    public static void forget(Level level, String netKey) {
        String k = key(level, netKey);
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
