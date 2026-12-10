package io.github.horonet.me;

import io.github.horonet.net.NetHost;
import io.github.horonet.net.TabletHost;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

/**
 * The {@code me server} target of PCs and tablets ("which controller does my Storage app use"). They are not ME
 * devices, so the target lives here (overworld data, key = tablet netKey, or dimension|netKey for a PC).
 */
public final class MeHostLinks extends SavedData {
    private static final String NAME = "horonet_me_hosts";
    private static final int MAX = 4096;
    private final Map<String, String> targets = new HashMap<>();

    public static MeHostLinks get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(MeHostLinks::new, MeHostLinks::load, null), NAME);
    }

    private static String key(ServerLevel level, NetHost host) {
        return host instanceof TabletHost ? host.netKey() : level.dimension().location() + "|" + host.netKey();
    }

    public static String target(ServerLevel level, NetHost host) {
        return get(level.getServer()).targets.getOrDefault(key(level, host), "");
    }

    /** Sets ("" clears); false when the table is full. */
    public static boolean set(ServerLevel level, NetHost host, String target) {
        MeHostLinks d = get(level.getServer());
        String k = key(level, host);
        if (target.isEmpty()) {
            d.targets.remove(k);
        } else {
            if (!d.targets.containsKey(k) && d.targets.size() >= MAX) {
                return false;
            }
            d.targets.put(k, target);
        }
        d.setDirty();
        return true;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        CompoundTag t = new CompoundTag();
        targets.forEach(t::putString);
        tag.put("targets", t);
        return tag;
    }

    private static MeHostLinks load(CompoundTag tag, HolderLookup.Provider registries) {
        MeHostLinks d = new MeHostLinks();
        CompoundTag t = tag.getCompound("targets");
        for (String k : t.getAllKeys()) {
            if (d.targets.size() < MAX) {
                d.targets.put(k, t.getString(k));
            }
        }
        return d;
    }
}
