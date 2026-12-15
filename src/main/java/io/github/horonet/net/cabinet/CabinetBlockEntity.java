package io.github.horonet.net.cabinet;

import io.github.horonet.net.Access;
import io.github.horonet.net.CableBlock;
import io.github.horonet.net.DoorAnim;
import io.github.horonet.net.Kind;
import io.github.horonet.net.NetDeviceBlock;
import io.github.horonet.net.NetDeviceBlockEntity;
import io.github.horonet.net.config.Text;
import io.github.horonet.net.engine.DeviceIndex;
import io.github.horonet.net.engine.NetEngine;
import io.github.horonet.net.wire.Ports;
import io.github.horonet.net.wire.WireEnd;
import io.github.horonet.net.wire.WireHolder;
import io.github.horonet.net.wire.WireIndex;
import io.github.horonet.net.wire.WireStore;
import io.github.horonet.net.wire.Wires;
import io.github.horonet.terminal.HoroRegistry;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Clearable;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/**
 * A server cabinet: up to four network devices on its shelves and the patch cords plugged into its back.
 *
 * <p>A shelf device is a real {@link NetDeviceBlockEntity} that is held here instead of being placed in the world
 * (same position as the cabinet, identity {@code b<pos>:<slot>}), so the engine, the CLI and the screens treat it
 * like a placed one. A patch cord is stored by both its ends (relative position, so moved structures keep them);
 * each end also knows the random id of the partner cabinet, and an end whose loaded partner does not agree is dropped.
 *
 * <p>Clients only get the device kinds and the cords: no configs, no passwords.
 */
public class CabinetBlockEntity extends BlockEntity implements Clearable, WireHolder {
    /** Longest patch cord between two cabinets. */
    public static final double MAX_CORD = 8.0;

    /** One end of a patch cord: the partner cabinet (relative and its id), its port and the shared id of the cord. */
    public record Cord(BlockPos offset, int port, long id, UUID cabinet) {
        public BlockPos peer(BlockPos self) {
            return self.offset(offset);
        }
    }

    /** Identity of this cabinet: a patch cord holds only while the cabinet with this id is at its other end. */
    private UUID uid = UUID.randomUUID();
    @Nullable private UUID owner;
    private String ownerName = "";
    private final NetDeviceBlockEntity[] slots = new NetDeviceBlockEntity[CabinetLayout.SLOTS];
    private final Map<Integer, Cord> cords = new TreeMap<>();
    /** The free wires that end on a shelf port of this cabinet. */
    private final WireStore wireStore = new WireStore();
    /** Client only: the device kind of every shelf (null = empty). */
    private final Kind[] shown = new Kind[CabinetLayout.SLOTS];
    /** Client only: front door animation. */
    public final DoorAnim door = new DoorAnim();

    public CabinetBlockEntity(BlockPos pos, BlockState state) {
        super(HoroRegistry.CABINET_BE.get(), pos, state);
    }

    // ------------------------------------------------------------------ owner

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

    /** May this player put devices in, take them out and patch? The owner (an ownerless cabinet is claimed). */
    public boolean claim(Player p) {
        if (owner == null) {
            setOwner(p);
        }
        return owner.equals(p.getUUID());
    }

    /**
     * The device's own access rule on top of {@link #claim}: may this player unplug or patch this port? A shelf port
     * needs the right to configure its device (its owner, or the console password was entered); uplinks do not.
     */
    public boolean mayManage(Player p, int port) {
        NetDeviceBlockEntity d = CabinetLayout.isUplink(port) ? null : device(CabinetLayout.slotOf(port));
        return d == null || d.canConfigure(p);
    }

    /** Who {@link #mayManage} is protecting on this port. */
    public String managerName(int port) {
        NetDeviceBlockEntity d = CabinetLayout.isUplink(port) ? null : device(CabinetLayout.slotOf(port));
        return d == null ? ownerName : d.ownerName();
    }

    // ------------------------------------------------------------------ shelves

    /** The device on a shelf (server side), or null. */
    @Nullable
    public NetDeviceBlockEntity device(int slot) {
        return slot >= 0 && slot < slots.length ? slots[slot] : null;
    }

    /** What is on a shelf, on both sides. */
    @Nullable
    public Kind kind(int slot) {
        if (level != null && level.isClientSide) {
            return shown[slot];
        }
        return slots[slot] == null ? null : slots[slot].kind();
    }

    /** Is this an item a shelf takes (router, switch, DHCP server, DNS server)? */
    public static boolean accepts(ItemStack stack) {
        return stack.getItem() instanceof BlockItem i && i.getBlock() instanceof NetDeviceBlock b
                && NetDeviceBlockEntity.portable(b.kind());
    }

    /** Puts the device item on an empty shelf, with the data it carries. */
    public void install(int slot, ItemStack stack, Player player) {
        if (level == null || slots[slot] != null || !accepts(stack)) {
            return;
        }
        NetDeviceBlockEntity d = create(((BlockItem) stack.getItem()).getBlock(), slot);
        if (d == null) {
            return;
        }
        CustomData data = stack.get(HoroRegistry.DEVICE_DATA.get());
        if (data != null) {
            d.restoreFromItem(data);
        }
        d.claimMac();
        if (d.owner() == null) {
            d.setOwner(player);
        }
        slots[slot] = d;
        d.logEvent("%SYS-5-CONFIG_I: Device installed in a cabinet by " + player.getGameProfile().getName());
        changed();
    }

    /** Takes a device out; the returned item carries its data. Its patch cords are unplugged. */
    public ItemStack remove(int slot) {
        NetDeviceBlockEntity d = device(slot);
        if (d == null || !(level instanceof ServerLevel server)) {
            return ItemStack.EMPTY;
        }
        for (int port = 0; port < d.kind().ports(); port++) {
            disconnect(CabinetLayout.shelfPort(slot, port));
        }
        Wires.breakWires(this, e -> e.cabinet() && !CabinetLayout.isUplink(e.port()) && CabinetLayout.slotOf(e.port()) == slot);
        ItemStack stack = new ItemStack(d.getBlockState().getBlock());
        stack.set(HoroRegistry.DEVICE_DATA.get(), d.toItemData(server));
        d.setRemoved();
        Access.forget(level, d.netKey());
        slots[slot] = null;
        changed();
        return stack;
    }

    @Nullable
    private NetDeviceBlockEntity create(Block block, int slot) {
        if (!(block instanceof EntityBlock e) || !(block instanceof NetDeviceBlock b)
                || !NetDeviceBlockEntity.portable(b.kind())
                || !(e.newBlockEntity(worldPosition, block.defaultBlockState()) instanceof NetDeviceBlockEntity d)) {
            return null;
        }
        d.mount(this, slot);
        if (level != null) {
            d.setLevel(level);
        }
        return d;
    }

    // ------------------------------------------------------------------ patch cords

    /** Where the cable for the uplinks is: behind the cabinet. */
    public BlockPos cablePos() {
        return worldPosition.relative(CabinetBlock.facing(getBlockState()).getOpposite());
    }

    /**
     * The colours that have an uplink port, in colour order: those with a cord first, then those of the cable behind,
     * at most {@link CabinetLayout#MAX_UPLINKS}.
     */
    public List<DyeColor> uplinks() {
        if (level == null) {
            return List.of();
        }
        List<DyeColor> out = new ArrayList<>();
        for (int id : cords.keySet()) {
            if (CabinetLayout.isUplink(id)) {
                out.add(CabinetLayout.uplinkColor(id));
            }
        }
        if (level.isLoaded(cablePos())) {
            for (DyeColor c : CableBlock.strands(level, cablePos()).keySet()) {
                if (out.size() >= CabinetLayout.MAX_UPLINKS) {
                    break;
                }
                if (!out.contains(c)) {
                    out.add(c);
                }
            }
        }
        Collections.sort(out);
        return out;
    }

    /** Every port that exists now: id and centre {x, y} on the back face. */
    public Map<Integer, double[]> ports() {
        Map<Integer, double[]> out = new TreeMap<>();
        for (int slot = 0; slot < CabinetLayout.SLOTS; slot++) {
            Kind k = kind(slot);
            for (int port = 0; k != null && port < k.ports(); port++) {
                out.put(CabinetLayout.shelfPort(slot, port), CabinetLayout.shelfPortCentre(slot, port));
            }
        }
        List<DyeColor> up = uplinks();
        for (int i = 0; i < up.size(); i++) {
            out.put(CabinetLayout.uplinkPort(up.get(i)), CabinetLayout.uplinkCentre(i));
        }
        return out;
    }

    /** "Router-ab12 Gi0/1" or "uplink (red)". */
    public Component portName(int id) {
        if (CabinetLayout.isUplink(id)) {
            return Component.translatable("horonet.cabinet.uplink", CableBlock.colorName(CabinetLayout.uplinkColor(id)));
        }
        NetDeviceBlockEntity d = device(CabinetLayout.slotOf(id));
        return d == null ? Component.literal("?")
                : Component.literal(d.hostname() + " " + d.kind().portName(CabinetLayout.devicePort(id), false));
    }

    public Map<Integer, Cord> cords() {
        return Collections.unmodifiableMap(cords);
    }

    @Nullable
    public Cord cord(int port) {
        return cords.get(port);
    }

    /** Does the partner of the cord on this port (loaded) have the other end? */
    public boolean cordHolds(Level level, int port) {
        Cord c = cords.get(port);
        if (c == null || !level.isLoaded(c.peer(worldPosition))
                || !(level.getBlockEntity(c.peer(worldPosition)) instanceof CabinetBlockEntity other)
                || !other.uid.equals(c.cabinet())) {
            return false;
        }
        Cord back = other.cord(c.port());
        return back != null && back.id() == c.id() && back.port() == port
                && back.peer(other.getBlockPos()).equals(worldPosition);
    }

    /** Plugs a cord between a port of this cabinet and one of {@code other} (which may be this one). */
    public void connect(int port, CabinetBlockEntity other, int otherPort) {
        long id = level == null ? 0 : level.random.nextLong();
        cords.put(port, new Cord(other.worldPosition.subtract(worldPosition), otherPort, id, other.uid));
        other.cords.put(otherPort, new Cord(worldPosition.subtract(other.worldPosition), port, id, uid));
        changed();
        other.changed();
    }

    /** Unplugs the cord on a port (both ends). */
    public void disconnect(int port) {
        Cord c = cords.get(port);
        if (c == null || level == null) {
            return;
        }
        boolean both = cordHolds(level, port);
        cords.remove(port);
        if (both && level.getBlockEntity(c.peer(worldPosition)) instanceof CabinetBlockEntity other) {
            other.cords.remove(c.port());
            other.changed();
        }
        changed();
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
        return end.cabinet() && end.pos().equals(worldPosition);
    }

    @Nullable
    @Override
    public NetDeviceBlockEntity deviceAt(WireEnd end) {
        return ownsEnd(end) && !CabinetLayout.isUplink(end.port()) ? device(CabinetLayout.slotOf(end.port())) : null;
    }

    @Override
    public boolean portExists(WireEnd end) {
        NetDeviceBlockEntity d = deviceAt(end);
        return d != null && CabinetLayout.devicePort(end.port()) < d.kind().ports();
    }

    /** The wire on a cabinet port (both sides). */
    @Nullable
    public io.github.horonet.net.wire.Wire wireAt(int port) {
        return wireOn(port);
    }

    @Override
    public void wiresChanged() {
        changed();
        WireIndex.update(this);
    }

    // ------------------------------------------------------------------ world

    /**
     * Whoever replaces the block on purpose without drops (/clone move, structure placement) has the data already:
     * forget the devices, or breaking would drop a second copy of each.
     */
    @Override
    public void clearContent() {
        for (int slot = 0; slot < slots.length; slot++) {
            if (slots[slot] != null) {
                slots[slot].setRemoved();
                slots[slot] = null;
            }
        }
        cords.clear();
        wireStore.clear();
        WireIndex.drop(this);
    }

    /** Cabinet broken: unplug everything and drop the devices with their data. */
    void breakApart() {
        for (int port : List.copyOf(cords.keySet())) {
            disconnect(port);
        }
        Wires.breakWires(this, e -> true);
        for (int slot = 0; slot < slots.length; slot++) {
            ItemStack stack = remove(slot);
            if (!stack.isEmpty() && level != null) {
                Block.popResource(level, worldPosition, stack);
            }
        }
    }

    void serverTick() {
        for (NetDeviceBlockEntity d : slots) {
            if (d != null) {
                d.serverTick();
            }
        }
        if (level == null || level.getGameTime() % 20 != 0 || cords.isEmpty()) {
            return;
        }
        // drop ends whose partner is loaded and does not agree (broken while unloaded, copied structure, ...)
        boolean dropped = cords.entrySet().removeIf(e -> {
            int id = e.getKey();
            boolean gone = !CabinetLayout.isUplink(id) && (device(CabinetLayout.slotOf(id)) == null
                    || CabinetLayout.devicePort(id) >= device(CabinetLayout.slotOf(id)).kind().ports());
            return gone || level.isLoaded(e.getValue().peer(worldPosition)) && !cordHolds(level, id);
        });
        if (dropped) {
            changed();
        }
    }

    private void changed() {
        setChanged();
        if (level != null && !level.isClientSide) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
            NetEngine.markDirty(level);
        }
    }

    @Override
    public void setLevel(Level level) {
        super.setLevel(level);
        for (NetDeviceBlockEntity d : slots) {
            if (d != null) {
                d.setLevel(level);
            }
        }
    }

    @Override
    public void onLoad() {
        super.onLoad();
        if (level != null && !level.isClientSide) {
            DeviceIndex.addCabinet(level, worldPosition);
            for (NetDeviceBlockEntity d : slots) {
                if (d != null) {
                    d.claimMac();
                }
            }
            WireIndex.update(this);
            NetEngine.markDirty(level);
        } else if (level != null) {
            io.github.horonet.client.WireCache.update(worldPosition, wireStore.all());
        }
    }

    @Override
    public void setRemoved() {
        super.setRemoved();
        if (level != null && !level.isClientSide) {
            DeviceIndex.removeCabinet(level, worldPosition);
            WireIndex.drop(this);
            NetEngine.markDirty(level);
        } else if (level != null) {
            io.github.horonet.client.WireCache.drop(worldPosition);
        }
        for (NetDeviceBlockEntity d : slots) {
            if (d != null) {
                d.setRemoved();
            }
        }
    }

    @Override
    public void clearRemoved() {
        super.clearRemoved();
        for (NetDeviceBlockEntity d : slots) {
            if (d != null) {
                d.clearRemoved();
            }
        }
    }

    // ------------------------------------------------------------------ data

    private ListTag saveCords() {
        ListTag list = new ListTag();
        cords.forEach((port, c) -> {
            CompoundTag t = new CompoundTag();
            t.putInt("port", port);
            t.putInt("x", c.offset().getX());
            t.putInt("y", c.offset().getY());
            t.putInt("z", c.offset().getZ());
            t.putInt("to", c.port());
            t.putLong("id", c.id());
            t.putUUID("cabinet", c.cabinet());
            list.add(t);
        });
        return list;
    }

    private void loadCords(ListTag list) {
        cords.clear();
        for (int i = 0; i < list.size() && i < 64; i++) {
            CompoundTag t = list.getCompound(i);
            int port = t.getInt("port");
            int to = t.getInt("to");
            BlockPos off = new BlockPos(t.getInt("x"), t.getInt("y"), t.getInt("z"));
            if (CabinetLayout.validId(port) && CabinetLayout.validId(to) && t.hasUUID("cabinet")
                    && off.distSqr(BlockPos.ZERO) <= MAX_CORD * MAX_CORD) {
                cords.put(port, new Cord(off, to, t.getLong("id"), t.getUUID("cabinet")));
            }
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        tag.putUUID("uid", uid);
        if (owner != null) {
            tag.putUUID("owner", owner);
        }
        tag.putString("ownerName", ownerName);
        ListTag list = new ListTag();
        for (int slot = 0; slot < slots.length; slot++) {
            NetDeviceBlockEntity d = slots[slot];
            if (d != null) {
                CompoundTag t = d.saveWithoutMetadata(registries);
                t.putInt("slot", slot);
                t.putString("block", BuiltInRegistries.BLOCK.getKey(d.getBlockState().getBlock()).toString());
                list.add(t);
            }
        }
        tag.put("shelves", list);
        tag.put("cords", saveCords());
        wireStore.save(tag);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        loadCords(tag.getList("cords", Tag.TAG_COMPOUND));
        wireStore.load(tag);
        if (level != null && level.isClientSide) {
            io.github.horonet.client.WireCache.update(worldPosition, wireStore.all());
        }
        if (tag.contains("view", Tag.TAG_COMPOUND)) { // client update
            CompoundTag view = tag.getCompound("view");
            for (int slot = 0; slot < shown.length; slot++) {
                shown[slot] = Kind.byId(view.getString("s" + slot));
            }
            return;
        }
        if (tag.hasUUID("uid")) {
            uid = tag.getUUID("uid");
        }
        owner = tag.hasUUID("owner") ? tag.getUUID("owner") : null;
        ownerName = Text.clean(tag.getString("ownerName"), 16);
        ListTag list = tag.getList("shelves", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag t = list.getCompound(i);
            int slot = t.getInt("slot");
            ResourceLocation id = ResourceLocation.tryParse(t.getString("block"));
            if (slot < 0 || slot >= slots.length || id == null) {
                continue;
            }
            NetDeviceBlockEntity d = create(BuiltInRegistries.BLOCK.get(id), slot);
            if (d != null) {
                d.loadCustomOnly(t, registries);
                slots[slot] = d;
            }
        }
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        CompoundTag view = new CompoundTag();
        for (int slot = 0; slot < slots.length; slot++) {
            if (slots[slot] != null) {
                view.putString("s" + slot, slots[slot].kind().id());
            }
        }
        CompoundTag t = new CompoundTag();
        t.put("view", view);
        t.put("cords", saveCords());
        wireStore.save(t);
        return t;
    }

    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
