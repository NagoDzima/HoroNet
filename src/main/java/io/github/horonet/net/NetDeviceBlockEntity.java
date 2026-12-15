package io.github.horonet.net;

import io.github.horonet.net.config.ActuatorConfig;
import io.github.horonet.net.config.DhcpConfig;
import io.github.horonet.net.config.DnsConfig;
import io.github.horonet.net.config.HostConfig;
import io.github.horonet.net.config.RouterConfig;
import io.github.horonet.net.config.SensorConfig;
import io.github.horonet.net.config.SwitchConfig;
import io.github.horonet.net.config.TerminalConfig;
import io.github.horonet.net.config.Text;
import io.github.horonet.net.config.WifiConfig;
import io.github.horonet.net.engine.DeviceIndex;
import io.github.horonet.net.engine.NetEngine;
import io.github.horonet.net.wire.WireEnd;
import io.github.horonet.net.wire.WireHolder;
import io.github.horonet.net.wire.WireIndex;
import io.github.horonet.net.wire.WireStore;
import io.github.horonet.net.wire.Wires;
import io.github.horonet.terminal.HoroRegistry;
import java.util.UUID;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/**
 * Base block entity of every network device. Holds identity (kind, MAC, hostname, owner), the console password,
 * the config sections that apply to its kind and its event log. Everything lives under the NBT key "hn", so
 * block-entity data of HoroNet 0.13 and older is simply ignored (devices start unconfigured).
 *
 * <p>Subclasses (sensors, actuators, storage interface, terminal, scenario controller) add behaviour through
 * {@link #serverTick()}, {@link #power()}, {@link #comparator()}, {@link #saveExtra}, {@link #loadExtra} and
 * {@link #writeSync}.
 */
public class NetDeviceBlockEntity extends BlockEntity implements NetHost, WireHolder {
    public static final int DATA_VERSION = 14;

    protected final Kind kind;
    private long mac = Mac.generate();
    @Nullable private UUID owner;
    private String ownerName = "";
    private String hostname = "";
    private String consolePassword = "";
    private final EventLog log = new EventLog();
    /** Redstone output 0..15 (sensors / actuators / scenario). */
    protected int redstone;
    /** Client-only animation state of the front lid (see client/DoorRenderer): progress 0..1, -1 = not started. */
    public final DoorAnim door = new DoorAnim();
    /** Set when the device sits in a server cabinet (never in the world itself); slot -1 = a normal block. */
    @Nullable private BlockEntity cabinet;
    private int slot = -1;
    /** The {@link DeviceStore} record this instance writes its item data to (so writing twice makes no second copy). */
    @Nullable private UUID itemRecord;
    /** The free wires that end on a port of this block (never for a cabinet shelf: the cabinet stores those). */
    private final WireStore wireStore = new WireStore();

    @Nullable public HostConfig host;
    @Nullable public RouterConfig router;
    @Nullable public SwitchConfig sw;
    @Nullable public WifiConfig wifi;
    @Nullable public DhcpConfig dhcp;
    @Nullable public DnsConfig dns;
    @Nullable public SensorConfig sensor;
    @Nullable public TerminalConfig terminal;
    @Nullable public ActuatorConfig actuator;

    public NetDeviceBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
        this.kind = state.getBlock() instanceof NetDeviceBlock b ? b.kind() : Kind.PC;
        resetConfig();
    }

    /** Fresh, unconfigured sections for this kind. */
    private void resetConfig() {
        host = kind.isHost() ? new HostConfig() : null;
        router = kind.isRouter() ? new RouterConfig() : null;
        sw = kind.isSwitch() ? new SwitchConfig() : null;
        wifi = kind.isRadio() ? new WifiConfig() : null;
        dhcp = kind == Kind.DHCP_SERVER ? new DhcpConfig() : null;
        dns = kind == Kind.DNS_SERVER ? new DnsConfig() : null;
        sensor = kind.isSensor() ? new SensorConfig() : null;
        terminal = kind == Kind.TERMINAL ? new TerminalConfig() : null;
        actuator = kind.isActuator() ? new ActuatorConfig() : null;
    }

    // ------------------------------------------------------------------ cabinet slot

    /**
     * Turns this (never placed) block entity into the device in shelf {@code slot} of a cabinet. Its position is the
     * cabinet's; identity is {@code b<pos>:<slot>}.
     */
    public void mount(BlockEntity cabinet, int slot) {
        this.cabinet = cabinet;
        this.slot = slot;
    }

    /** Shelf index in a cabinet, or -1 for a normal block. */
    public int slot() {
        return slot;
    }

    @Override
    public void setChanged() {
        if (cabinet != null) {
            cabinet.setChanged();
        } else {
            super.setChanged();
        }
    }

    // ------------------------------------------------------------------ NetHost

    @Override
    public String netKey() {
        String key = "b" + worldPosition.asLong();
        return slot < 0 ? key : key + ":" + slot;
    }

    @Override
    public Kind kind() {
        return kind;
    }

    @Override
    public long mac() {
        return mac;
    }

    @Override
    public String hostname() {
        return hostname.isEmpty() ? kind.defaultName() + "-" + Mac.shortId(mac) : hostname;
    }

    /** Sets the hostname ("" = default); false if invalid. */
    public boolean setHostname(String name) {
        if (!name.isEmpty() && !Text.HOSTNAME.matcher(name).matches()) {
            return false;
        }
        hostname = name;
        configChanged();
        return true;
    }

    @Override
    public Vec3 netPosition() {
        return Vec3.atCenterOf(worldPosition);
    }

    @Nullable
    @Override
    public HostConfig hostConfig() {
        return host;
    }

    @Override
    public EventLog log() {
        return log;
    }

    @Override
    public NetDeviceBlockEntity device() {
        return this;
    }

    @Override
    public boolean serviceUp(Proto proto) {
        if (!kind.accepts(proto)) {
            return false;
        }
        if (proto == Proto.DHCP) {
            return dhcp != null && dhcp.enabled;
        }
        if (proto == Proto.DNS) {
            return dns != null && dns.enabled;
        }
        return true;
    }

    @Override
    public void configChanged() {
        setChanged();
        if (level != null) {
            NetEngine.markConfigDirty(level);
        }
    }

    @Override
    public void dataChanged() {
        setChanged();
    }

    /** Adds a line to the event log (with the current game time) and saves. */
    public void logEvent(String text) {
        log.add(level != null ? level.getGameTime() : 0, text);
        dataChanged();
    }

    // ------------------------------------------------------------------ owner and access

    @Nullable
    public UUID owner() {
        return owner;
    }

    public String ownerName() {
        return ownerName;
    }

    public void setOwner(Player p) {
        owner = p.getUUID();
        ownerName = p.getGameProfile().getName();
        setChanged();
    }

    public boolean isOwner(Player p) {
        return owner != null && owner.equals(p.getUUID());
    }

    public boolean hasConsolePassword() {
        return !consolePassword.isEmpty();
    }

    /** Sets the console password ("" = none: owner only). Forgets all unlocks. */
    public void setConsolePassword(String password) {
        consolePassword = Text.clean(password, Text.MAX_PASSWORD);
        if (level != null) {
            Access.forget(level, netKey());
        }
        setChanged();
    }

    public boolean checkConsolePassword(String password) {
        return !consolePassword.isEmpty() && consolePassword.equals(password);
    }

    /**
     * May this player open the config / CLI? The owner always; anyone who entered the console password this session.
     * A device without an owner (placed by an older version) is claimed by the first player who opens it.
     */
    public boolean canConfigure(Player p) {
        if (owner == null) {
            return true;
        }
        return isOwner(p) || (level != null && hasConsolePassword() && Access.unlocked(p.getUUID(), level, netKey()));
    }

    /** Tries the console password; on success remembers the unlock for the session. */
    public boolean unlock(Player p, String password) {
        if (level != null && checkConsolePassword(password)) {
            Access.unlock(p.getUUID(), level, netKey());
            return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ behaviour hooks

    /** Called every server tick (the block's ticker). */
    public void serverTick() {
    }

    /** Redstone output 0..15. */
    public int power() {
        return redstone;
    }

    /** Comparator output 0..15. */
    public int comparator() {
        return 0;
    }

    /** Changes the redstone output and updates neighbours. */
    public void setRedstone(int value) {
        int v = Text.clamp(value, 0, 15);
        if (v != redstone) {
            redstone = v;
            setChanged();
            if (level != null && !level.isClientSide) {
                level.updateNeighborsAt(worldPosition, getBlockState().getBlock());
            }
        }
    }

    // ------------------------------------------------------------------ index

    @Override
    public void onLoad() {
        super.onLoad();
        if (level != null && !level.isClientSide && slot < 0) {
            DeviceIndex.add(level, worldPosition, kind);
            claimMac();
            WireIndex.update(this);
            NetEngine.markDirty(level);
        } else if (level != null && level.isClientSide && slot < 0) {
            io.github.horonet.client.WireCache.update(worldPosition, wireStore.all());
        }
    }

    /**
     * Registers the MAC of this loaded device; if another loaded device already has it (creative pick-block, copied
     * block data), this one gets a new address.
     */
    public void claimMac() {
        if (level != null && !level.isClientSide) {
            long free = DeviceIndex.claimMac(level, netKey(), mac);
            if (free != mac) {
                mac = free;
                setChanged();
            }
        }
    }

    @Override
    public void setRemoved() {
        super.setRemoved();
        if (level != null && !level.isClientSide) {
            if (slot < 0) {
                DeviceIndex.remove(level, worldPosition);
            }
            DeviceIndex.releaseMac(level, netKey());
            if (slot < 0) {
                WireIndex.drop(this);
            }
            NetEngine.markDirty(level);
        } else if (level != null && level.isClientSide && slot < 0) {
            io.github.horonet.client.WireCache.drop(worldPosition);
        }
    }

    // ------------------------------------------------------------------ saving

    /** The config sections as NBT. withSecrets = false strips passwords (for clients). */
    public CompoundTag configTag(boolean withSecrets) {
        CompoundTag t = new CompoundTag();
        if (host != null) {
            t.put("host", host.save(withSecrets));
        }
        if (router != null) {
            t.put("router", router.save(withSecrets));
        }
        if (sw != null) {
            t.put("switch", sw.save(withSecrets));
        }
        if (wifi != null) {
            t.put("wifi", wifi.save(withSecrets));
        }
        if (dhcp != null) {
            t.put("dhcp", dhcp.save());
        }
        if (dns != null) {
            t.put("dns", dns.save());
        }
        if (sensor != null) {
            t.put("sensor", sensor.save());
        }
        if (terminal != null) {
            t.put("terminal", terminal.save());
        }
        if (actuator != null) {
            t.put("actuator", actuator.save());
        }
        return t;
    }

    private void loadConfig(CompoundTag t) {
        resetConfig();
        if (host != null && t.contains("host")) {
            host = HostConfig.load(t.getCompound("host"));
        }
        if (router != null && t.contains("router")) {
            router = RouterConfig.load(t.getCompound("router"));
        }
        if (sw != null && t.contains("switch")) {
            sw = SwitchConfig.load(t.getCompound("switch"));
        }
        if (wifi != null && t.contains("wifi")) {
            wifi = WifiConfig.load(t.getCompound("wifi"));
        }
        if (dhcp != null && t.contains("dhcp")) {
            dhcp = DhcpConfig.load(t.getCompound("dhcp"));
        }
        if (dns != null && t.contains("dns")) {
            dns = DnsConfig.load(t.getCompound("dns"));
        }
        if (sensor != null && t.contains("sensor")) {
            sensor = SensorConfig.load(t.getCompound("sensor"));
        }
        if (terminal != null && t.contains("terminal")) {
            terminal = TerminalConfig.load(t.getCompound("terminal"));
        }
        if (actuator != null && t.contains("actuator")) {
            actuator = ActuatorConfig.load(t.getCompound("actuator"));
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        tag.put("hn", writeData(registries));
        if (slot < 0) {
            wireStore.save(tag);
        }
    }

    private CompoundTag writeData(HolderLookup.Provider registries) {
        CompoundTag hn = new CompoundTag();
        hn.putInt("v", DATA_VERSION);
        hn.putLong("mac", mac);
        if (owner != null) {
            hn.putUUID("owner", owner);
        }
        hn.putString("ownerName", ownerName);
        hn.putString("hostname", hostname);
        hn.putString("console", consolePassword);
        hn.putInt("redstone", redstone);
        hn.put("cfg", configTag(true));
        hn.put("log", log.save());
        CompoundTag extra = new CompoundTag();
        saveExtra(extra, registries);
        hn.put("extra", extra);
        return hn;
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        if (tag.contains("hn", Tag.TAG_COMPOUND)) { // else older HoroNet data: start unconfigured
            readData(tag.getCompound("hn"), registries);
        }
        if (slot < 0) {
            wireStore.load(tag);
            if (level != null && level.isClientSide) {
                io.github.horonet.client.WireCache.update(worldPosition, wireStore.all());
            }
        }
    }

    private void readData(CompoundTag hn, HolderLookup.Provider registries) {
        long m = hn.getLong("mac");
        if (m != 0) {
            mac = m & 0xFFFF_FFFF_FFFFL;
        }
        owner = hn.hasUUID("owner") ? hn.getUUID("owner") : null;
        ownerName = Text.clean(hn.getString("ownerName"), 16);
        String h = hn.getString("hostname");
        hostname = Text.HOSTNAME.matcher(h).matches() ? h : "";
        consolePassword = Text.clean(hn.getString("console"), Text.MAX_PASSWORD);
        redstone = Text.clamp(hn.getInt("redstone"), 0, 15);
        loadConfig(hn.getCompound("cfg"));
        log.load(hn.getList("log", Tag.TAG_COMPOUND));
        loadExtra(hn.getCompound("extra"), registries);
    }

    // ------------------------------------------------------------------ free wires

    @Override
    public WireStore wireStore() {
        return wireStore;
    }

    @Override
    public BlockEntity wireEntity() {
        return this;
    }

    @Override
    public boolean ownsEnd(WireEnd end) {
        return slot < 0 && !end.cabinet() && end.pos().equals(worldPosition);
    }

    @Nullable
    @Override
    public NetDeviceBlockEntity deviceAt(WireEnd end) {
        return ownsEnd(end) ? this : null;
    }

    @Override
    public boolean portExists(WireEnd end) {
        BlockState s = getBlockState();
        return ownsEnd(end) && s.getBlock() instanceof NetDeviceBlock nb && nb.isPort(s, end.direction())
                && end.port() == io.github.horonet.net.wire.Ports.portOf(kind.ports(), end.direction());
    }

    @Override
    public void wiresChanged() {
        if (slot >= 0) {
            return;
        }
        setChanged();
        if (level != null && !level.isClientSide) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 2);
            WireIndex.update(this);
            Wires.engineDirty(level);
        }
    }

    /** This block is being broken: its wires go, with the items paid for them. */
    public void breakWires() {
        if (slot < 0) {
            Wires.breakWires(this, e -> true);
        }
    }

    /** Wires travel in the update tag (positions only, nothing secret); never the device data. */
    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        CompoundTag t = new CompoundTag();
        t.putByte("wv", (byte) 1); // never empty: an empty data packet is ignored, and the last wire must be able to go
        if (slot < 0) {
            wireStore.save(t);
        }
        return t;
    }

    @Nullable
    @Override
    public net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket getUpdatePacket() {
        return slot < 0 ? net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket.create(this) : null;
    }

    // ------------------------------------------------------------------ data that travels with the item

    /** Network gear keeps its identity and config in the item (breaking, cabinet removal). */
    public static boolean portable(Kind kind) {
        return kind == Kind.ROUTER || kind == Kind.SWITCH || kind == Kind.DHCP_SERVER || kind == Kind.DNS_SERVER;
    }

    /**
     * The {@code horonet:device} component of the item this device becomes (server only). Everything saved for the
     * device, without the event log, goes to {@link DeviceStore}; the item gets the record id, kind and hostname.
     */
    public CustomData toItemData(ServerLevel level) {
        if (itemRecord == null) {
            itemRecord = UUID.randomUUID();
        }
        CompoundTag hn = writeData(level.registryAccess());
        hn.remove("log");
        DeviceStore.get(level.getServer()).put(itemRecord, kind, hn);
        CompoundTag summary = new CompoundTag();
        summary.putUUID("id", itemRecord);
        summary.putString("kind", kind.id());
        summary.putString("hostname", hostname());
        return CustomData.of(summary);
    }

    /** Takes over the stored data of an item (MAC, hostname, config, password, owner), if it is still there. */
    public void restoreFromItem(CustomData item) {
        CompoundTag summary = item.copyTag();
        if (!(level instanceof ServerLevel sl) || !portable(kind) || !summary.hasUUID("id")) {
            return;
        }
        CompoundTag hn = DeviceStore.get(sl.getServer()).take(summary.getUUID("id"), kind);
        if (hn != null) {
            readData(hn, sl.registryAccess());
            claimMac();
            configChanged();
        }
    }

    /** Used by the loot tables (copy_components). Client pick-block gets nothing: only the server has the data. */
    @Override
    protected void collectImplicitComponents(DataComponentMap.Builder components) {
        super.collectImplicitComponents(components);
        if (level instanceof ServerLevel sl && portable(kind)) {
            components.set(HoroRegistry.DEVICE_DATA.get(), toItemData(sl));
        }
    }

    /** Called by the block item on placement, before setPlacedBy. */
    @Override
    protected void applyImplicitComponents(BlockEntity.DataComponentInput input) {
        super.applyImplicitComponents(input);
        CustomData data = input.get(HoroRegistry.DEVICE_DATA.get());
        if (data != null) {
            restoreFromItem(data);
        }
    }

    @SuppressWarnings("deprecation")
    @Override
    public void removeComponentsFromTag(CompoundTag tag) {
        if (portable(kind)) {
            tag.remove("hn");
        }
    }

    /** Subclass data (saved under "hn.extra"). */
    protected void saveExtra(CompoundTag tag, HolderLookup.Provider registries) {
    }

    protected void loadExtra(CompoundTag tag, HolderLookup.Provider registries) {
    }

    // ------------------------------------------------------------------ client sync

    /**
     * What a client screen gets (see docs/sync-0.14.md): identity, config without secrets, log and live status.
     * A player who may not configure the device gets only identity + {@code locked=true}.
     */
    public CompoundTag toSync(ServerPlayer viewer) {
        CompoundTag t = new CompoundTag();
        t.putString("kind", kind.id());
        t.putLong("pos", worldPosition.asLong());
        t.putInt("slot", slot);
        t.putString("hostname", hostname());
        t.putString("mac", Mac.cisco(mac));
        t.putString("owner", ownerName);
        t.putBoolean("isOwner", isOwner(viewer));
        t.putLong("time", level != null ? level.getGameTime() : 0);
        boolean locked = !canConfigure(viewer);
        t.putBoolean("locked", locked);
        if (locked) {
            return t;
        }
        t.put("cfg", configTag(false));
        CompoundTag secrets = new CompoundTag();
        secrets.putBoolean("console", hasConsolePassword());
        if (router != null) {
            secrets.putBoolean("enable", !router.enableSecret.isEmpty());
            secrets.putBoolean("vty", !router.vtyPassword.isEmpty());
        }
        if (sw != null) {
            secrets.putBoolean("enable", !sw.enableSecret.isEmpty());
            secrets.putBoolean("vty", !sw.vtyPassword.isEmpty());
        }
        t.put("secrets", secrets);
        if (wifi != null) {
            // the owner configured it; real gear shows the key too
            t.getCompound("cfg").getCompound("wifi").putString("psk", wifi.psk);
        }
        if (host != null) {
            t.getCompound("cfg").getCompound("host").putString("psk", host.psk);
        }
        t.put("log", log.save());
        t.putInt("power", power());
        if (level instanceof ServerLevel sl) {
            t.put("st", NetEngine.of(sl).statusTag(this));
        }
        writeSync(t, viewer);
        return t;
    }

    /** Subclass status for the client (e.g. sensor value). Write into the given top-level tag. */
    protected void writeSync(CompoundTag tag, ServerPlayer viewer) {
    }
}
