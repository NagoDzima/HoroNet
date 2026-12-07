package io.github.horonet.net;

import io.github.horonet.net.config.HostConfig;
import io.github.horonet.net.config.Text;
import io.github.horonet.net.engine.NetEngine;
import io.github.horonet.terminal.HoroRegistry;
import javax.annotation.Nullable;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

/**
 * A player's Network Tablet as a network host: wireless only, travels with the player. Exists only while the
 * player carries a tablet item ({@link #find}). Wrappers are cheap; the engine identifies them by {@link #netKey()}.
 */
public final class TabletHost implements NetHost {
    private final ServerPlayer player;
    private final TabletData data;
    private final TabletData.Entry entry;

    private TabletHost(ServerPlayer player, TabletData data, TabletData.Entry entry) {
        this.player = player;
        this.data = data;
        this.entry = entry;
    }

    /** Does the player carry a tablet anywhere in the inventory (offhand included)? */
    public static boolean carries(ServerPlayer player) {
        return player.getInventory().hasAnyMatching(s -> s.is(HoroRegistry.TABLET.get()));
    }

    /** The player's tablet host, or null if they carry no tablet. */
    @Nullable
    public static TabletHost find(ServerPlayer player) {
        return carries(player) ? of(player) : null;
    }

    /** The player's tablet host regardless of the item (for showing its settings). */
    public static TabletHost of(ServerPlayer player) {
        TabletData d = TabletData.get(player.server);
        return new TabletHost(player, d, d.entry(player.getUUID()));
    }

    public ServerPlayer player() {
        return player;
    }

    @Override
    public java.util.UUID ownerId() {
        return player.getUUID();
    }

    @Override
    public String netKey() {
        return "t" + player.getUUID();
    }

    @Override
    public Kind kind() {
        return Kind.TABLET;
    }

    @Override
    public long mac() {
        return entry.mac;
    }

    @Override
    public String hostname() {
        return entry.hostname.isEmpty() ? "Tablet-" + Text.clean(player.getGameProfile().getName(), 16) : entry.hostname;
    }

    public boolean setHostname(String name) {
        if (!name.isEmpty() && !Text.HOSTNAME.matcher(name).matches()) {
            return false;
        }
        entry.hostname = name;
        configChanged();
        return true;
    }

    @Override
    public Vec3 netPosition() {
        return player.getEyePosition();
    }

    @Override
    public HostConfig hostConfig() {
        return entry.config;
    }

    @Override
    public EventLog log() {
        return entry.log;
    }

    @Override
    public void configChanged() {
        entry.config.wireless = true;
        data.setDirty();
        NetEngine.markConfigDirty(player.level());
    }

    @Override
    public void dataChanged() {
        data.setDirty();
    }

    /** Sync tag for the Desktop screen (same layout as a PC, see docs/sync-0.14.md). */
    public CompoundTag toSync() {
        CompoundTag t = new CompoundTag();
        t.putString("kind", Kind.TABLET.id());
        t.putLong("pos", 0);
        t.putString("hostname", hostname());
        t.putString("mac", Mac.cisco(entry.mac));
        t.putString("owner", player.getGameProfile().getName());
        t.putBoolean("isOwner", true);
        t.putBoolean("locked", false);
        t.putLong("time", player.level().getGameTime());
        CompoundTag cfg = new CompoundTag();
        cfg.put("host", entry.config.save(true));
        t.put("cfg", cfg);
        t.put("secrets", new CompoundTag());
        t.put("log", entry.log.save());
        t.putBoolean("carried", carries(player));
        if (player.level() instanceof ServerLevel sl) {
            t.put("st", NetEngine.of(sl).statusTag(this));
        }
        return t;
    }
}
