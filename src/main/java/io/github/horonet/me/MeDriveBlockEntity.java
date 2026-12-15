package io.github.horonet.me;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.NonNullList;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/**
 * ME drive: 10 storage cell slots. A real {@link Container} (hoppers and pipes may insert / take cells; only cells
 * fit, one per slot). Cell contents live in {@link MeCells}; the drive only holds the cell items. Every change of
 * the slots makes the grid rebuild its source list, and every grid operation re-checks that the cell is still in
 * the slot it was found in, so pulling a cell out mid-operation can neither dupe nor lose items.
 *
 * <p>The front shows one LED per slot (client sync: {@code leds}, see the block entity renderer).
 */
public class MeDriveBlockEntity extends MeDeviceBlockEntity implements Container, MeUsable {
    public static final int SLOTS = 10;

    /** Right-click: the cell slots (the device window is behind the menu's "settings" button). */
    @Override
    public void use(ServerPlayer player) {
        if (owner() == null) {
            setOwner(player);
        }
        if (!canConfigure(player)) {
            player.displayClientMessage(net.minecraft.network.chat.Component.translatable("horonet.device.owner_only",
                    ownerName()), true);
            return;
        }
        player.openMenu(new net.minecraft.world.SimpleMenuProvider(
                        (id, inv, p) -> new MeDriveMenu(id, inv, this, this, worldPosition),
                        net.minecraft.network.chat.Component.literal(hostname())),
                buf -> buf.writeBlockPos(worldPosition));
        io.github.horonet.net.Lids.open(player, worldPosition);
    }
    /** LED states sent to clients. */
    public static final int LED_NONE = 0;
    public static final int LED_OK = 1;
    public static final int LED_FULL_SOON = 2;
    public static final int LED_FULL = 3;

    private final NonNullList<ItemStack> items = NonNullList.withSize(SLOTS, ItemStack.EMPTY);
    private int priority;
    // client: LEDs and online state from the update tag; server: what was sent last
    private final int[] leds = new int[SLOTS];
    private boolean ledOnline;

    public MeDriveBlockEntity(BlockPos pos, BlockState state) {
        super(MeRegistry.DRIVE_BE.get(), pos, state);
    }

    // ------------------------------------------------------------------ cells

    /** The id of the cell in this slot, or null (empty, not a cell, or a cell without an id yet). */
    @Nullable
    public UUID cellId(int slot) {
        if (slot < 0 || slot >= SLOTS) {
            return null;
        }
        ItemStack s = items.get(slot);
        return s.getItem() instanceof MeCellItem ? s.get(MeRegistry.CELL_ID.get()) : null;
    }

    /** Capacity (bytes) of the cell in this slot, 0 for none. */
    public long cellCapacity(int slot) {
        ItemStack s = slot < 0 || slot >= SLOTS ? ItemStack.EMPTY : items.get(slot);
        return s.getItem() instanceof MeCellItem c ? c.bytes() : 0;
    }

    public int priority() {
        return priority;
    }

    public void setPriority(int p) {
        priority = Math.max(-100, Math.min(100, p));
        setChanged();
        cellsChanged();
    }

    private void cellsChanged() {
        setChanged();
        if (level instanceof ServerLevel) {
            MeGrid g = grid();
            if (g != null) {
                g.markSourcesDirty();
            }
        }
    }

    /** A cell entering the drive gets its id (and data) if it has none yet. */
    private void ensureId(ItemStack s) {
        if (s.getItem() instanceof MeCellItem && !s.has(MeRegistry.CELL_ID.get()) && level != null && !level.isClientSide) {
            s.set(MeRegistry.CELL_ID.get(), UUID.randomUUID());
        }
    }

    @Override
    public void serverTick() {
        super.serverTick();
        if (!(level instanceof ServerLevel sl) || sl.getGameTime() % 10 != Math.floorMod(worldPosition.hashCode(), 10)) {
            return;
        }
        MeCells data = MeCells.get(sl.getServer());
        boolean ledsChanged = ledOnline != online();
        ledOnline = online();
        for (int i = 0; i < SLOTS; i++) {
            ItemStack s = items.get(i);
            int led = LED_NONE;
            if (s.getItem() instanceof MeCellItem c) {
                UUID id = s.get(MeRegistry.CELL_ID.get());
                MeCells.Cell cell = id == null ? null : data.peek(id);
                long used = cell == null ? 0 : cell.usedBytes();
                int types = cell == null ? 0 : cell.types();
                led = used >= c.bytes() - MeCells.BYTES_PER_TYPE || types >= MeCells.MAX_TYPES ? LED_FULL
                        : used * 4 >= c.bytes() * 3 ? LED_FULL_SOON : LED_OK;
                MeCellItem.Summary sum = s.get(MeRegistry.CELL_SUMMARY.get());
                if (sum == null || sum.bytes() != used || sum.types() != types) {
                    s.set(MeRegistry.CELL_SUMMARY.get(), new MeCellItem.Summary(used, types));
                    setChanged();
                }
            }
            if (leds[i] != led) {
                leds[i] = led;
                ledsChanged = true;
            }
        }
        if (ledsChanged) {
            sl.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
        }
    }

    // ------------------------------------------------------------------ client LEDs

    public int led(int slot) {
        return leds[slot];
    }

    public boolean ledOnline() {
        return ledOnline;
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        CompoundTag t = super.getUpdateTag(registries);
        t.putIntArray("leds", leds.clone());
        t.putBoolean("online", ledOnline);
        return t;
    }

    @Override
    public ClientboundBlockEntityDataPacket getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override
    public void handleUpdateTag(CompoundTag tag, HolderLookup.Provider registries) {
        readLeds(tag);
        super.handleUpdateTag(tag, registries);
    }

    @Override
    public void onDataPacket(Connection net, ClientboundBlockEntityDataPacket pkt, HolderLookup.Provider registries) {
        handleUpdateTag(pkt.getTag(), registries);
    }

    private void readLeds(CompoundTag tag) {
        int[] l = tag.getIntArray("leds");
        for (int i = 0; i < SLOTS; i++) {
            leds[i] = i < l.length ? Math.max(0, Math.min(3, l[i])) : 0;
        }
        ledOnline = tag.getBoolean("online");
    }

    // ------------------------------------------------------------------ Container

    @Override
    public int getContainerSize() {
        return SLOTS;
    }

    @Override
    public boolean isEmpty() {
        for (ItemStack s : items) {
            if (!s.isEmpty()) {
                return false;
            }
        }
        return true;
    }

    @Override
    public ItemStack getItem(int slot) {
        return slot >= 0 && slot < SLOTS ? items.get(slot) : ItemStack.EMPTY;
    }

    @Override
    public ItemStack removeItem(int slot, int amount) {
        ItemStack out = ContainerHelper.removeItem(items, slot, amount);
        if (!out.isEmpty()) {
            cellsChanged();
        }
        return out;
    }

    @Override
    public ItemStack removeItemNoUpdate(int slot) {
        ItemStack out = ContainerHelper.takeItem(items, slot);
        if (!out.isEmpty()) {
            cellsChanged();
        }
        return out;
    }

    @Override
    public void setItem(int slot, ItemStack stack) {
        if (slot < 0 || slot >= SLOTS) {
            return;
        }
        ensureId(stack);
        items.set(slot, stack);
        cellsChanged();
    }

    @Override
    public int getMaxStackSize() {
        return 1;
    }

    @Override
    public boolean canPlaceItem(int slot, ItemStack stack) {
        return stack.getItem() instanceof MeCellItem && items.get(slot).isEmpty();
    }

    @Override
    public boolean stillValid(Player player) {
        return !isRemoved() && Container.stillValidBlockEntity(this, player);
    }

    @Override
    public void clearContent() {
        items.clear();
        cellsChanged();
    }

    /** The cell items (for dropping when the block breaks). */
    public List<ItemStack> drops() {
        List<ItemStack> out = new ArrayList<>();
        for (ItemStack s : items) {
            if (!s.isEmpty()) {
                out.add(s.copy());
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ saving / sync

    @Override
    protected void saveMe(CompoundTag tag, HolderLookup.Provider registries) {
        ContainerHelper.saveAllItems(tag, items, registries);
        tag.putInt("priority", priority);
    }

    @Override
    protected void loadMe(CompoundTag tag, HolderLookup.Provider registries) {
        items.clear();
        ContainerHelper.loadAllItems(tag, items, registries);
        priority = Math.max(-100, Math.min(100, tag.getInt("priority")));
    }

    @Override
    protected void writeMeSync(CompoundTag me, ServerPlayer viewer) {
        me.putInt("priority", priority);
        net.minecraft.nbt.ListTag cells = new net.minecraft.nbt.ListTag();
        MeCells data = level instanceof ServerLevel sl ? MeCells.get(sl.getServer()) : null;
        for (int i = 0; i < SLOTS; i++) {
            CompoundTag c = new CompoundTag();
            ItemStack s = items.get(i);
            c.putInt("slot", i);
            if (s.getItem() instanceof MeCellItem cell) {
                UUID id = s.get(MeRegistry.CELL_ID.get());
                MeCells.Cell d = id == null || data == null ? null : data.peek(id);
                c.putString("item", net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(s.getItem()).toString());
                c.putLong("used", d == null ? 0 : d.usedBytes());
                c.putLong("total", cell.bytes());
                c.putInt("types", d == null ? 0 : d.types());
            }
            cells.add(c);
        }
        me.put("cells", cells);
    }

    @Override
    public List<String> showMeLines() {
        List<String> out = super.showMeLines();
        out.add("Priority ......... " + priority);
        MeCells data = level instanceof ServerLevel sl ? MeCells.get(sl.getServer()) : null;
        for (int i = 0; i < SLOTS; i++) {
            ItemStack s = items.get(i);
            if (s.getItem() instanceof MeCellItem cell) {
                UUID id = s.get(MeRegistry.CELL_ID.get());
                MeCells.Cell d = id == null || data == null ? null : data.peek(id);
                out.add(String.format(java.util.Locale.ROOT, "  slot %2d  %-5s  %6d / %6d bytes  %2d types", i + 1,
                        cell.tierName(), d == null ? 0 : d.usedBytes(), cell.bytes(), d == null ? 0 : d.types()));
            }
        }
        return out;
    }

    /** Is the player close enough to use the drive's slots? */
    public boolean near(Player player) {
        return player.distanceToSqr(Vec3.atCenterOf(worldPosition)) <= 64;
    }
}
