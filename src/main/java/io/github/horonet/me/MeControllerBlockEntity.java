package io.github.horonet.me;

import io.github.horonet.net.Ip;
import io.github.horonet.net.Proto;
import io.github.horonet.net.config.Text;
import io.github.horonet.net.device.Remote;
import io.github.horonet.net.device.StorageInterfaceBlockEntity;
import io.github.horonet.net.engine.NetEngine;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The ME controller: the "storage server" of one grid. Config: who may join ({@code me public on|off},
 * {@code me allow|deny PLAYER}) and the external storages ({@code me storage add IP|NAME [priority N]}). Owns the
 * {@link MeGrid} (server only, rebuilt from scratch after a restart: everything durable lives in the cells'
 * SavedData and in the external inventories).
 */
public class MeControllerBlockEntity extends MeDeviceBlockEntity {
    public static final int MAX_EXTERNAL = 16;
    public static final int MAX_ALLOWED = 16;

    /** An external storage entry: a storage interface by IP / DNS name, with a priority. */
    public static final class External {
        public final String target;
        public int priority;
        // runtime
        @Nullable private StorageInterfaceBlockEntity resolved;
        private String reason = "";
        private String detail = "";

        External(String target, int priority) {
            this.target = target;
            this.priority = priority;
        }

        @Nullable
        public StorageInterfaceBlockEntity resolved() {
            return resolved != null && !resolved.isRemoved() ? resolved : null;
        }

        public String reason() {
            return reason;
        }

        public String detail() {
            return detail;
        }
    }

    private boolean publicGrid;
    private final List<String> allowed = new ArrayList<>();
    private final List<External> externals = new ArrayList<>();
    @Nullable private MeGrid grid;
    private long lastResolve = Long.MIN_VALUE / 2;
    private boolean externalsDirty = true;

    public MeControllerBlockEntity(BlockPos pos, BlockState state) {
        super(MeRegistry.CONTROLLER_BE.get(), pos, state);
    }

    // ------------------------------------------------------------------ grid

    @Override
    public MeGrid grid() {
        if (grid == null) {
            grid = new MeGrid(this);
        }
        return grid;
    }

    @Override
    public boolean online() {
        return !isRemoved();
    }

    @Override
    public String meReason() {
        return "";
    }

    @Override
    public MeControllerBlockEntity controller() {
        return this;
    }

    @Override
    public void serverTick() {
        super.serverTick();
        if (!(level instanceof ServerLevel sl)) {
            return;
        }
        long now = sl.getGameTime();
        if (externalsDirty || now - lastResolve >= MeWorld.INTERVAL) {
            resolveExternals(sl);
            lastResolve = now;
        }
        grid().tick(now);
    }

    private void resolveExternals(ServerLevel sl) {
        boolean changed = externalsDirty;
        externalsDirty = false;
        for (External e : externals) {
            StorageInterfaceBlockEntity before = e.resolved();
            Remote.Found f = NetEngine.quietly(sl, () -> Remote.find(sl, this, e.target, Proto.STORAGE));
            StorageInterfaceBlockEntity si = null;
            if (!f.ok()) {
                e.reason = f.reason();
                e.detail = f.detail();
            } else if (!(f.host().device() instanceof StorageInterfaceBlockEntity s)) {
                e.reason = "horonet.me.why.not_storage";
                e.detail = f.host().hostname();
            } else if (!s.usableBy(owner())) {
                e.reason = "horonet.me.why.not_shared";
                e.detail = s.hostname();
            } else {
                si = s;
                e.reason = "";
                e.detail = "";
            }
            e.resolved = si;
            changed |= before != si;
        }
        if (changed) {
            grid().markSourcesDirty();
        }
    }

    @Override
    public void setRemoved() {
        super.setRemoved();
        if (grid != null) {
            grid.close();
            grid = null;
        }
    }

    // ------------------------------------------------------------------ access rule

    /** May a device / player of this owner join the grid (or use its terminals)? */
    public boolean admits(@Nullable UUID who, @Nullable String name) {
        if (owner() == null || publicGrid) {
            return true;
        }
        if (who != null && who.equals(owner())) {
            return true;
        }
        return name != null && !name.isEmpty() && allowed.contains(name.toLowerCase(Locale.ROOT));
    }

    public boolean admits(ServerPlayer player) {
        return admits(player.getUUID(), player.getGameProfile().getName());
    }

    public boolean isPublic() {
        return publicGrid;
    }

    public void setPublic(boolean on) {
        publicGrid = on;
        setChanged();
        if (level != null) {
            MeWorld.markDirty(level);
        }
    }

    public List<String> allowed() {
        return List.copyOf(allowed);
    }

    /** Adds / removes a player name; false when the list is full (add) or the name is not there (remove). */
    public boolean allow(String name, boolean add) {
        String n = name.toLowerCase(Locale.ROOT);
        boolean ok;
        if (add) {
            ok = allowed.contains(n) || allowed.size() < MAX_ALLOWED && allowed.add(n);
        } else {
            ok = allowed.remove(n);
        }
        if (ok) {
            setChanged();
            if (level != null) {
                MeWorld.markDirty(level);
            }
        }
        return ok;
    }

    // ------------------------------------------------------------------ external storages

    public List<External> externals() {
        return List.copyOf(externals);
    }

    /** "me storage add": adds or re-prioritises; null = ok, else an error line. */
    @Nullable
    public String addExternal(String target, int priority) {
        String t = target.trim().toLowerCase(Locale.ROOT);
        if (Ip.parse(t).isEmpty() && !Text.DNS_NAME.matcher(t).matches()) {
            return "% Invalid address or name: " + target;
        }
        int p = Text.clamp(priority, -100, 100);
        for (External e : externals) {
            if (e.target.equals(t)) {
                e.priority = p;
                externalsDirty = true;
                setChanged();
                return null;
            }
        }
        if (externals.size() >= MAX_EXTERNAL) {
            return "% Too many external storages (" + MAX_EXTERNAL + ")";
        }
        externals.add(new External(t, p));
        externalsDirty = true;
        setChanged();
        return null;
    }

    public boolean removeExternal(String target) {
        String t = target.trim().toLowerCase(Locale.ROOT);
        boolean ok = externals.removeIf(e -> e.target.equals(t));
        if (ok) {
            externalsDirty = true;
            setChanged();
        }
        return ok;
    }

    // ------------------------------------------------------------------ telemetry

    /** 0..15 like a comparator: how full the cells are. */
    public int fillLevel() {
        MeGrid g = grid();
        if (g.totalBytes() <= 0) {
            return 0;
        }
        return g.usedBytes() <= 0 ? 0 : 1 + (int) Math.min(14, g.usedBytes() * 14 / g.totalBytes());
    }

    /** Stock of an item (any components), or everything with item = null. */
    public long stock(@Nullable Item item) {
        return grid().countItem(item);
    }

    // ------------------------------------------------------------------ saving / sync / CLI

    @Override
    protected void saveMe(CompoundTag tag, HolderLookup.Provider registries) {
        tag.putBoolean("public", publicGrid);
        ListTag a = new ListTag();
        for (String s : allowed) {
            a.add(StringTag.valueOf(s));
        }
        tag.put("allowed", a);
        ListTag x = new ListTag();
        for (External e : externals) {
            CompoundTag t = new CompoundTag();
            t.putString("target", e.target);
            t.putInt("priority", e.priority);
            x.add(t);
        }
        tag.put("external", x);
    }

    @Override
    protected void loadMe(CompoundTag tag, HolderLookup.Provider registries) {
        publicGrid = tag.getBoolean("public");
        allowed.clear();
        ListTag a = tag.getList("allowed", Tag.TAG_STRING);
        for (int i = 0; i < a.size() && allowed.size() < MAX_ALLOWED; i++) {
            String n = a.getString(i).toLowerCase(Locale.ROOT);
            if (n.matches("[a-z0-9_]{1,16}") && !allowed.contains(n)) {
                allowed.add(n);
            }
        }
        externals.clear();
        ListTag x = tag.getList("external", Tag.TAG_COMPOUND);
        for (int i = 0; i < x.size() && externals.size() < MAX_EXTERNAL; i++) {
            CompoundTag t = x.getCompound(i);
            String target = Text.clean(t.getString("target"), MAX_TARGET).toLowerCase(Locale.ROOT);
            if (Ip.parse(target).isPresent() || Text.DNS_NAME.matcher(target).matches()) {
                externals.add(new External(target, Text.clamp(t.getInt("priority"), -100, 100)));
            }
        }
        externalsDirty = true;
    }

    @Override
    protected void writeMeSync(CompoundTag me, ServerPlayer viewer) {
        MeGrid g = grid();
        me.putBoolean("public", publicGrid);
        ListTag a = new ListTag();
        for (String s : allowed) {
            a.add(StringTag.valueOf(s));
        }
        me.put("allowed", a);
        ListTag x = new ListTag();
        for (External e : externals) {
            CompoundTag t = new CompoundTag();
            t.putString("target", e.target);
            t.putInt("priority", e.priority);
            StorageInterfaceBlockEntity si = e.resolved();
            t.putBoolean("ok", si != null);
            t.putString("reason", e.reason);
            t.putString("detail", e.detail);
            t.putString("host", si == null ? "" : si.hostname());
            x.add(t);
        }
        me.put("external", x);
        me.putLong("bytesUsed", g.usedBytes());
        me.putLong("bytesTotal", g.totalBytes());
        me.putInt("types", g.types());
        me.putLong("items", g.countItem(null));
        me.putInt("cells", g.cells());
        me.putInt("drives", g.members(io.github.horonet.net.Kind.ME_DRIVE).size());
        me.putInt("members", g.members(null).size());
        io.github.horonet.me.craft.CraftService.writeController(this, me);
    }

    /** "show me status" (English, CLI). */
    public List<String> statusLines() {
        MeGrid g = grid();
        List<String> out = new ArrayList<>();
        out.add("ME controller " + hostname() + (publicGrid ? " (public)" : ""));
        out.add("Devices .......... " + g.members(null).size() + " (drives " + g.members(io.github.horonet.net.Kind.ME_DRIVE).size()
                + ", terminals " + (g.members(io.github.horonet.net.Kind.ME_TERMINAL).size()
                + g.members(io.github.horonet.net.Kind.ME_CRAFTING_TERMINAL).size()) + ", buses "
                + (g.members(io.github.horonet.net.Kind.ME_IMPORT_BUS).size() + g.members(io.github.horonet.net.Kind.ME_EXPORT_BUS).size())
                + ")");
        out.add("Cells ............ " + g.cells() + ", bytes " + g.usedBytes() + " / " + g.totalBytes());
        out.add("Stored ........... " + g.types() + " types, " + g.countItem(null) + " items");
        out.add("Access ........... owner " + (ownerName().isEmpty() ? "-" : ownerName())
                + (allowed.isEmpty() ? "" : ", allowed: " + String.join(", ", allowed)));
        out.add("CPUs / jobs ...... " + io.github.horonet.me.craft.CraftService.cpuSummary(g));
        out.add("External storages (" + externals.size() + "):");
        for (External e : externals) {
            StorageInterfaceBlockEntity si = e.resolved();
            out.add("  " + e.target + "  priority " + e.priority + "  "
                    + (si != null ? "ok (" + si.hostname() + ")" : "unavailable: " + MeWorld.shortReason(e.reason, e.detail)));
        }
        return out;
    }
}
