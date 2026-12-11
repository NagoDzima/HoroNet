package io.github.horonet.me;

import io.github.horonet.Config;
import io.github.horonet.net.DirectionalDeviceBlock;
import io.github.horonet.net.Kind;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.NonNullList;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Containers;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.IItemHandler;

/**
 * Import / export bus. FACING points at an inventory (like a storage interface). Every {@code me.busInterval}
 * ticks it moves up to {@code speed} items: import = from the inventory into the grid, export = from the grid
 * into the inventory. Filter: 9 ghost entries, whitelist (empty = everything for import, nothing for export) or
 * blacklist. Every move is simulate -> commit with the commit's real result; anything that could not go where
 * it was meant to goes back to where it came from (and, if even that fails, into the grid or dropped, never lost).
 */
public class MeBusBlockEntity extends MeDeviceBlockEntity implements MeUsable {
    public static final int FILTER_SLOTS = 9;
    public static final int MAX_SPEED = 64;
    /** At most this many slots of the faced inventory are looked at per operation. */
    public static final int MAX_SLOTS = 256;

    /** Right-click: the filter window (the device window is behind the menu's "settings" button). */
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
                        (id, inv, p) -> new MeBusMenu(id, inv, this, worldPosition),
                        net.minecraft.network.chat.Component.literal(hostname())),
                buf -> buf.writeBlockPos(worldPosition));
    }

    private final NonNullList<ItemStack> filter = NonNullList.withSize(FILTER_SLOTS, ItemStack.EMPTY);
    private boolean blacklist;
    private int speed = -1;
    private boolean craftMissing;
    private String lastResult = "";
    /** Round-robin start for export over the grid's keys / filter entries. */
    private int cursor;

    public MeBusBlockEntity(BlockPos pos, BlockState state) {
        super(MeRegistry.BUS_BE.get(), pos, state);
    }

    public boolean isExport() {
        return kind == Kind.ME_EXPORT_BUS;
    }

    public Direction facing() {
        BlockState s = getBlockState();
        return s.hasProperty(DirectionalDeviceBlock.FACING) ? s.getValue(DirectionalDeviceBlock.FACING) : Direction.NORTH;
    }

    public BlockPos targetPos() {
        return worldPosition.relative(facing());
    }

    @Nullable
    private IItemHandler target() {
        if (level == null || level.isClientSide || !level.isLoaded(targetPos())) {
            return null;
        }
        return level.getCapability(Capabilities.ItemHandler.BLOCK, targetPos(), facing().getOpposite());
    }

    // ------------------------------------------------------------------ config

    public ItemStack filter(int i) {
        return i >= 0 && i < FILTER_SLOTS ? filter.get(i) : ItemStack.EMPTY;
    }

    /** Sets a ghost entry (a copy of one item, components included; empty clears). */
    public void setFilter(int i, ItemStack stack) {
        if (i < 0 || i >= FILTER_SLOTS) {
            return;
        }
        filter.set(i, stack.isEmpty() ? ItemStack.EMPTY : stack.copyWithCount(1));
        setChanged();
    }

    /** Adds to the first free entry; false when full or already there. */
    public boolean addFilter(ItemStack stack) {
        for (ItemStack f : filter) {
            if (ItemStack.isSameItemSameComponents(f, stack)) {
                return false;
            }
        }
        for (int i = 0; i < FILTER_SLOTS; i++) {
            if (filter.get(i).isEmpty()) {
                setFilter(i, stack);
                return true;
            }
        }
        return false;
    }

    /** Removes every entry of this item id; false if none. */
    public boolean removeFilter(net.minecraft.world.item.Item item) {
        boolean any = false;
        for (int i = 0; i < FILTER_SLOTS; i++) {
            if (filter.get(i).is(item)) {
                filter.set(i, ItemStack.EMPTY);
                any = true;
            }
        }
        if (any) {
            setChanged();
        }
        return any;
    }

    public void clearFilter() {
        for (int i = 0; i < FILTER_SLOTS; i++) {
            filter.set(i, ItemStack.EMPTY);
        }
        setChanged();
    }

    public boolean blacklist() {
        return blacklist;
    }

    public void setBlacklist(boolean on) {
        blacklist = on;
        setChanged();
    }

    /** Items per operation (default from the server config). */
    public int speed() {
        return speed > 0 ? speed : Config.SERVER.meBusItems.get();
    }

    public void setSpeed(int n) {
        speed = Math.max(1, Math.min(MAX_SPEED, n));
        setChanged();
    }

    public boolean craftMissing() {
        return craftMissing;
    }

    public void setCraftMissing(boolean on) {
        craftMissing = on;
        setChanged();
    }

    private boolean filterEmpty() {
        for (ItemStack f : filter) {
            if (!f.isEmpty()) {
                return false;
            }
        }
        return true;
    }

    /** Does the filter let this stack through? */
    public boolean passes(ItemStack stack) {
        boolean listed = false;
        for (ItemStack f : filter) {
            if (!f.isEmpty() && ItemStack.isSameItemSameComponents(f, stack)) {
                listed = true;
                break;
            }
        }
        if (blacklist) {
            return !listed;
        }
        return listed || (!isExport() && filterEmpty());
    }

    // ------------------------------------------------------------------ work

    @Override
    public void serverTick() {
        super.serverTick();
        if (!(level instanceof ServerLevel sl)) {
            return;
        }
        int interval = Config.SERVER.meBusInterval.get();
        if ((sl.getGameTime() + Math.floorMod(worldPosition.hashCode(), interval)) % interval != 0) {
            return;
        }
        MeGrid grid = grid();
        if (grid == null) {
            lastResult = "offline";
            return;
        }
        IItemHandler h = target();
        if (h == null) {
            lastResult = "no inventory in front";
            return;
        }
        long moved = isExport() ? export(sl, grid, h) : importItems(grid, h);
        lastResult = moved > 0 ? "moved " + moved : "idle";
    }

    private long importItems(MeGrid grid, IItemHandler h) {
        int budget = speed();
        long moved = 0;
        int slots = Math.min(h.getSlots(), MAX_SLOTS);
        for (int i = 0; i < slots && budget > 0; i++) {
            ItemStack in = h.getStackInSlot(i);
            if (in.isEmpty() || !passes(in)) {
                continue;
            }
            ItemStack can = h.extractItem(i, Math.min(budget, in.getCount()), true);
            if (can.isEmpty()) {
                continue;
            }
            int fits = can.getCount() - grid.insert(can, true).getCount();
            if (fits <= 0) {
                continue;
            }
            ItemStack got = h.extractItem(i, fits, false);
            if (got.isEmpty()) {
                continue;
            }
            ItemStack rest = grid.insert(got, false);
            int stored = got.getCount() - rest.getCount();
            grid.noteImported(MeKey.of(got), stored);
            moved += stored;
            budget -= stored;
            if (!rest.isEmpty()) {
                giveBack(h, i, rest, grid);
                break; // the grid is full after all
            }
        }
        return moved;
    }

    private long export(ServerLevel sl, MeGrid grid, IItemHandler h) {
        List<MeKey> candidates = new ArrayList<>();
        if (!blacklist) {
            for (ItemStack f : filter) {
                MeKey k = MeKey.of(f);
                if (k != null) {
                    candidates.add(k);
                }
            }
        } else {
            int n = 0;
            for (Map.Entry<MeKey, Long> e : grid.entries().entrySet()) {
                if (passes(e.getKey().view()) && n++ < 256) {
                    candidates.add(e.getKey());
                }
            }
        }
        if (candidates.isEmpty()) {
            return 0;
        }
        int budget = speed();
        long moved = 0;
        boolean craftAsked = false;
        int start = Math.floorMod(cursor++, candidates.size());
        for (int c = 0; c < candidates.size() && budget > 0; c++) {
            MeKey key = candidates.get((start + c) % candidates.size());
            int want = Math.min(budget, key.maxStackSize());
            long avail = grid.extract(key, want, true);
            if (avail <= 0) {
                if (craftMissing && !craftAsked) {
                    craftAsked = MeHooks.crafting().requestCraft(grid, key, want, worldPosition);
                }
                continue;
            }
            int fits = (int) avail - insertInto(h, key.stack((int) avail), true).getCount();
            if (fits <= 0) {
                continue;
            }
            long got = grid.extract(key, fits, false);
            if (got <= 0) {
                continue;
            }
            ItemStack rest = insertInto(h, key.stack((int) got), false);
            moved += got - rest.getCount();
            budget -= (int) (got - rest.getCount());
            if (!rest.isEmpty()) {
                grid.spill(rest); // back into storage (dropped only if storage is full too)
            }
        }
        return moved;
    }

    private static ItemStack insertInto(IItemHandler h, ItemStack stack, boolean simulate) {
        ItemStack rest = stack;
        int slots = Math.min(h.getSlots(), MAX_SLOTS);
        for (int i = 0; i < slots && !rest.isEmpty(); i++) {
            rest = h.insertItem(i, rest, simulate);
        }
        return rest;
    }

    /** Items taken from the inventory that the grid did not take after all: put them back (never lose them). */
    private void giveBack(IItemHandler h, int slot, ItemStack stack, MeGrid grid) {
        ItemStack rest = h.insertItem(slot, stack, false);
        rest = insertInto(h, rest, false);
        if (!rest.isEmpty()) {
            rest = grid.insert(rest, false);
        }
        if (!rest.isEmpty() && level != null) {
            BlockPos p = worldPosition;
            Containers.dropItemStack(level, p.getX() + 0.5, p.getY() + 0.5, p.getZ() + 0.5, rest);
        }
    }

    // ------------------------------------------------------------------ saving / sync

    @Override
    protected void saveMe(CompoundTag tag, HolderLookup.Provider registries) {
        ListTag l = new ListTag();
        for (int i = 0; i < FILTER_SLOTS; i++) {
            if (!filter.get(i).isEmpty()) {
                CompoundTag t = new CompoundTag();
                t.putInt("slot", i);
                t.put("item", filter.get(i).save(registries));
                l.add(t);
            }
        }
        tag.put("filter", l);
        tag.putBoolean("blacklist", blacklist);
        tag.putInt("speed", speed);
        tag.putBoolean("craft", craftMissing);
    }

    @Override
    protected void loadMe(CompoundTag tag, HolderLookup.Provider registries) {
        for (int i = 0; i < FILTER_SLOTS; i++) {
            filter.set(i, ItemStack.EMPTY);
        }
        ListTag l = tag.getList("filter", Tag.TAG_COMPOUND);
        for (int i = 0; i < l.size(); i++) {
            CompoundTag t = l.getCompound(i);
            int slot = t.getInt("slot");
            if (slot >= 0 && slot < FILTER_SLOTS) {
                filter.set(slot, ItemStack.parse(registries, t.getCompound("item")).map(s -> s.copyWithCount(1))
                        .orElse(ItemStack.EMPTY));
            }
        }
        blacklist = tag.getBoolean("blacklist");
        int sp = tag.contains("speed") ? tag.getInt("speed") : -1;
        speed = sp <= 0 ? -1 : Math.min(MAX_SPEED, sp);
        craftMissing = tag.getBoolean("craft");
    }

    @Override
    protected void writeMeSync(CompoundTag me, ServerPlayer viewer) {
        ListTag l = new ListTag();
        for (ItemStack f : filter) {
            l.add(net.minecraft.nbt.StringTag.valueOf(f.isEmpty() ? "" : BuiltInRegistries.ITEM.getKey(f.getItem()).toString()));
        }
        me.put("filter", l);
        me.putBoolean("blacklist", blacklist);
        me.putInt("speed", speed());
        me.putBoolean("craft", craftMissing);
        me.putBoolean("export", isExport());
        me.putString("last", lastResult);
        me.putBoolean("inventory", target() != null);
    }

    @Override
    public List<String> showMeLines() {
        List<String> out = super.showMeLines();
        out.add("Direction ........ " + (isExport() ? "export (grid -> " : "import (") + facing().getName()
                + (isExport() ? ")" : " -> grid)") + (target() == null ? ", no inventory in front" : ""));
        out.add("Mode ............. " + (blacklist ? "blacklist" : "whitelist") + ", speed " + speed() + " items / "
                + Config.SERVER.meBusInterval.get() + " ticks" + (isExport() ? ", craft if missing " + (craftMissing ? "on" : "off") : ""));
        StringBuilder b = new StringBuilder();
        for (ItemStack f : filter) {
            if (!f.isEmpty()) {
                b.append(b.isEmpty() ? "" : ", ").append(BuiltInRegistries.ITEM.getKey(f.getItem()));
            }
        }
        out.add("Filter ........... " + (b.isEmpty() ? (isExport() && !blacklist ? "(empty: exports nothing)" : "(empty: everything)") : b));
        out.add("Last operation ... " + (lastResult.isEmpty() ? "-" : lastResult));
        return out;
    }
}
