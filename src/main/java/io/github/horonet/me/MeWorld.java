package io.github.horonet.me;

import io.github.horonet.HoroNet;
import io.github.horonet.net.Kind;
import io.github.horonet.net.NetHost;
import io.github.horonet.net.Proto;
import io.github.horonet.net.device.Remote;
import io.github.horonet.net.engine.DeviceIndex;
import io.github.horonet.net.engine.NetEngine;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

/**
 * Grid membership of one dimension: which ME device belongs to which controller. One pass over the ME devices of
 * the level (from {@link DeviceIndex}, never a world scan) every {@link #INTERVAL} ticks or when something
 * changed (an ME block loaded / removed, a {@code me server} line, controller sharing rules). Each device resolves
 * its target through its own DNS and needs {@link Proto#ME} both ways (background check: no ACL hit counting).
 */
@EventBusSubscriber(modid = HoroNet.MODID)
public final class MeWorld {
    public static final int INTERVAL = 40;
    public static final String PREFIX = "horonet.me.why.";
    public static final String NO_SERVER = PREFIX + "no_server";
    public static final String NOT_CONTROLLER = PREFIX + "not_controller";
    public static final String DENIED = PREFIX + "denied";
    public static final String NOT_LOADED = PREFIX + "not_loaded";
    /** At most this many ME devices per dimension take part (a cap on the work of one pass). */
    public static final int MAX_DEVICES = 2048;

    private static final Map<ServerLevel, MeWorld> WORLDS = new HashMap<>();

    private final ServerLevel level;
    private boolean dirty = true;
    private long lastPass = Long.MIN_VALUE / 2;

    private MeWorld(ServerLevel level) {
        this.level = level;
    }

    public static void markDirty(Level level) {
        if (level instanceof ServerLevel sl) {
            MeWorld w = WORLDS.get(sl);
            if (w != null) {
                w.dirty = true;
            } else {
                WORLDS.put(sl, new MeWorld(sl));
            }
        }
    }

    /** A link from a host to a controller, or why there is none. */
    public record Link(@Nullable MeControllerBlockEntity controller, String reason, String detail) {
        public boolean ok() {
            return controller != null;
        }
    }

    /**
     * Resolves {@code target} from {@code from} (DNS through from's server), checks ME reach both ways and the
     * controller's owner rule. Background check (no ACL hits) unless {@code explicit}.
     */
    public static Link link(ServerLevel level, NetHost from, String target, boolean explicit) {
        if (target == null || target.isBlank()) {
            return new Link(null, NO_SERVER, "");
        }
        Remote.Found f = explicit ? Remote.find(level, from, target, Proto.ME)
                : NetEngine.quietly(level, () -> Remote.find(level, from, target, Proto.ME));
        if (!f.ok()) {
            return new Link(null, f.reason(), f.detail());
        }
        if (!(f.host().device() instanceof MeControllerBlockEntity c) || c.isRemoved()) {
            return new Link(null, NOT_CONTROLLER, f.host().hostname());
        }
        UUID owner = from.ownerId();
        String name = from.device() != null ? from.device().ownerName()
                : from instanceof io.github.horonet.net.TabletHost t ? t.player().getGameProfile().getName() : "";
        if (!c.admits(owner, name)) {
            return new Link(null, DENIED, c.hostname());
        }
        return new Link(c, "", "");
    }

    /** "acl_denied (R1)" from a reason key and its detail (CLI). */
    public static String shortReason(String reason, String detail) {
        return Remote.shortReason(reason == null || reason.isEmpty() ? NO_SERVER : reason, detail);
    }

    // ------------------------------------------------------------------ ticking

    private void tick() {
        long now = level.getGameTime();
        if (!dirty && now - lastPass < INTERVAL) {
            return;
        }
        dirty = false;
        lastPass = now;
        pass();
    }

    private void pass() {
        List<MeControllerBlockEntity> controllers = new ArrayList<>();
        List<MeDeviceBlockEntity> devices = new ArrayList<>();
        for (Map.Entry<BlockPos, Kind> e : DeviceIndex.snapshot(level).entrySet()) {
            if (!e.getValue().isMe() || !level.isLoaded(e.getKey())) {
                continue;
            }
            if (!(level.getBlockEntity(e.getKey()) instanceof MeDeviceBlockEntity be) || be.isRemoved()) {
                continue;
            }
            if (be instanceof MeControllerBlockEntity c) {
                controllers.add(c);
            } else if (devices.size() < MAX_DEVICES) {
                devices.add(be);
            }
        }
        Map<BlockPos, List<MeDeviceBlockEntity>> members = new HashMap<>();
        for (MeControllerBlockEntity c : controllers) {
            members.put(c.getBlockPos(), new ArrayList<>());
        }
        for (MeDeviceBlockEntity d : devices) {
            Link l = link(level, d, d.meServer(), false);
            if (l.ok() && members.containsKey(l.controller().getBlockPos())) {
                d.setLink(l.controller().getBlockPos(), "", "");
                members.get(l.controller().getBlockPos()).add(d);
            } else {
                d.setLink(null, l.ok() ? NOT_LOADED : l.reason(), l.detail());
            }
        }
        for (MeControllerBlockEntity c : controllers) {
            c.setLink(c.getBlockPos(), "", "");
            c.grid().setMembers(members.get(c.getBlockPos()));
        }
    }

    @SubscribeEvent
    public static void onLevelTick(LevelTickEvent.Post event) {
        if (event.getLevel() instanceof ServerLevel sl) {
            MeWorld w = WORLDS.get(sl);
            if (w != null) {
                w.tick();
            }
        }
    }

    @SubscribeEvent
    public static void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel sl) {
            WORLDS.remove(sl);
        }
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        WORLDS.clear();
    }
}
