package io.github.horonet.net.wire;

import io.github.horonet.HoroNet;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

/**
 * Where the loaded wire holders are (server only), like {@code DeviceIndex}: wire uuid -> the holder positions that
 * store it. Filled by block entities on load and change, emptied when they are removed or their chunk unloads, so a
 * client can name a wire by uuid without any world scan. Also runs the periodic two-sided validation.
 */
@EventBusSubscriber(modid = HoroNet.MODID)
public final class WireIndex {
    private static final Map<UUID, Set<GlobalPos>> BY_ID = new HashMap<>();
    private static final Map<GlobalPos, Set<UUID>> HELD = new HashMap<>();

    private WireIndex() {}

    private static GlobalPos key(WireHolder h) {
        BlockEntity be = h.wireEntity();
        return GlobalPos.of(be.getLevel().dimension(), be.getBlockPos().immutable());
    }

    /** Re-reads what the holder stores (call after every change and on load). */
    public static void update(WireHolder h) {
        BlockEntity be = h.wireEntity();
        if (be.getLevel() == null || be.getLevel().isClientSide) {
            return;
        }
        GlobalPos k = key(h);
        remove(k);
        if (h.wireStore().isEmpty() || be.isRemoved()) {
            return;
        }
        Set<UUID> ids = new HashSet<>();
        for (Wire w : h.wireStore().all()) {
            ids.add(w.id);
            BY_ID.computeIfAbsent(w.id, i -> new HashSet<>()).add(k);
        }
        HELD.put(k, ids);
    }

    public static void drop(WireHolder h) {
        BlockEntity be = h.wireEntity();
        if (be.getLevel() != null && !be.getLevel().isClientSide) {
            remove(key(h));
        }
    }

    private static void remove(GlobalPos k) {
        Set<UUID> old = HELD.remove(k);
        if (old != null) {
            for (UUID id : old) {
                Set<GlobalPos> s = BY_ID.get(id);
                if (s != null) {
                    s.remove(k);
                    if (s.isEmpty()) {
                        BY_ID.remove(id);
                    }
                }
            }
        }
    }

    /** The loaded holders that store this wire. */
    public static List<WireHolder> holders(MinecraftServer server, UUID id) {
        List<WireHolder> out = new ArrayList<>();
        Set<GlobalPos> s = BY_ID.get(id);
        if (s == null) {
            return out;
        }
        for (GlobalPos g : List.copyOf(s)) {
            ServerLevel l = server.getLevel(g.dimension());
            if (l != null && l.isLoaded(g.pos()) && l.getBlockEntity(g.pos()) instanceof WireHolder h && !h.wireEntity().isRemoved()) {
                out.add(h);
            }
        }
        return out;
    }

    /** The holder that owns this end, if its chunk is loaded. */
    @Nullable
    public static WireHolder holderAt(ServerLevel level, WireEnd end) {
        if (!level.isLoaded(end.pos())) {
            return null;
        }
        return level.getBlockEntity(end.pos()) instanceof WireHolder h && h.ownsEnd(end) && !h.wireEntity().isRemoved()
                ? h : null;
    }

    /**
     * Drops the wires this holder stores that its partners do not agree with: no end of ours, a port that is gone, or
     * a loaded partner without an identical record (broken while unloaded, copied by /clone or a pick-block). Nothing
     * is refunded here: whoever broke the other side did that. Returns true when something was dropped.
     */
    public static boolean validate(WireHolder h) {
        if (!(h.wireEntity().getLevel() instanceof ServerLevel level)) {
            return false;
        }
        boolean dropped = false;
        for (Wire w : h.wireStore().all()) {
            boolean ok = h.ownsEnd(w.a) || h.ownsEnd(w.b);
            for (WireEnd e : new WireEnd[] {w.a, w.b}) {
                if (!ok) {
                    break;
                }
                if (h.ownsEnd(e)) {
                    ok = h.portExists(e);
                } else if (level.isLoaded(e.pos())) {
                    WireHolder p = holderAt(level, e);
                    Wire theirs = p == null ? null : p.wireStore().get(w.id);
                    ok = theirs != null && theirs.sameAs(w);
                }
            }
            if (!ok) {
                h.wireStore().remove(w.id);
                dropped = true;
            }
        }
        if (dropped) {
            h.wiresChanged();
        }
        return dropped;
    }

    @SubscribeEvent
    public static void onLevelTick(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel level) || level.getGameTime() % 40 != 7 || HELD.isEmpty()) {
            return;
        }
        for (GlobalPos g : List.copyOf(HELD.keySet())) {
            BlockPos p = g.pos();
            if (g.dimension() == level.dimension() && level.isLoaded(p) && level.getBlockEntity(p) instanceof WireHolder h) {
                validate(h);
            }
        }
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        BY_ID.clear();
        HELD.clear();
    }
}
