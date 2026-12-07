package io.github.horonet.net.device;

import io.github.horonet.net.DirectionalDeviceBlock;
import io.github.horonet.net.NetDeviceBlockEntity;
import io.github.horonet.net.Proto;
import io.github.horonet.terminal.HoroRegistry;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.IItemHandler;

/**
 * Storage interface: the only way an inventory joins a network. FACING points at the inventory; its item
 * handler is offered as STORAGE and its fill level as TELEMETRY / comparator output.
 */
public class StorageInterfaceBlockEntity extends NetDeviceBlockEntity {
    /** May other players' devices (tablets, terminals, scenario controllers) use this storage? Default no. */
    private boolean shared;

    public StorageInterfaceBlockEntity(BlockPos pos, BlockState state) {
        super(HoroRegistry.STORAGE_INTERFACE_BE.get(), pos, state);
    }

    public Direction facing() {
        BlockState s = getBlockState();
        return s.hasProperty(DirectionalDeviceBlock.FACING) ? s.getValue(DirectionalDeviceBlock.FACING) : Direction.NORTH;
    }

    public BlockPos inventoryPos() {
        return worldPosition.relative(facing());
    }

    public boolean shared() {
        return shared;
    }

    public void setShared(boolean on) {
        shared = on;
        setChanged();
    }

    /**
     * May a device / player owned by {@code who} take items from (or see) this storage? The same owner, anyone when
     * the storage is shared, and anyone for an ownerless (pre-0.14) interface.
     */
    public boolean usableBy(@Nullable java.util.UUID who) {
        return shared || owner() == null || owner().equals(who);
    }

    /** The faced block's item handler, or null (nothing there, not loaded, client side). */
    @Nullable
    public IItemHandler inventory() {
        if (level == null || level.isClientSide || !level.isLoaded(inventoryPos())) {
            return null;
        }
        return level.getCapability(Capabilities.ItemHandler.BLOCK, inventoryPos(), null);
    }

    @Override
    public boolean serviceUp(Proto proto) {
        if (proto == Proto.STORAGE || proto == Proto.TELEMETRY) {
            return inventory() != null;
        }
        return super.serviceUp(proto);
    }

    /** Fill level 0..15 like a vanilla comparator. */
    @Override
    public int comparator() {
        IItemHandler h = inventory();
        if (h == null || h.getSlots() == 0) {
            return 0;
        }
        float sum = 0;
        boolean any = false;
        for (int i = 0; i < h.getSlots(); i++) {
            ItemStack s = h.getStackInSlot(i);
            if (!s.isEmpty()) {
                int limit = Math.min(h.getSlotLimit(i), s.getMaxStackSize());
                sum += s.getCount() / (float) Math.max(1, limit);
                any = true;
            }
        }
        return any ? 1 + (int) (sum / h.getSlots() * 14) : 0;
    }

    /** How many of this item the inventory holds (null = all items); -1 when there is no inventory. */
    public long count(@Nullable Item item) {
        IItemHandler h = inventory();
        if (h == null) {
            return -1;
        }
        long n = 0;
        for (int i = 0; i < h.getSlots(); i++) {
            ItemStack s = h.getStackInSlot(i);
            if (!s.isEmpty() && (item == null || s.is(item))) {
                n += s.getCount();
            }
        }
        return n;
    }

    /** Item counts by id, most first, at most max entries (telemetry / "show storage"). */
    public List<Map.Entry<ResourceLocation, Long>> counts(int max) {
        Map<ResourceLocation, Long> m = new HashMap<>();
        IItemHandler h = inventory();
        if (h != null) {
            for (int i = 0; i < h.getSlots(); i++) {
                ItemStack s = h.getStackInSlot(i);
                if (!s.isEmpty()) {
                    m.merge(BuiltInRegistries.ITEM.getKey(s.getItem()), (long) s.getCount(), Long::sum);
                }
            }
        }
        List<Map.Entry<ResourceLocation, Long>> list = new ArrayList<>(m.entrySet());
        list.sort(Map.Entry.<ResourceLocation, Long>comparingByValue().reversed());
        return list.size() > max ? new ArrayList<>(list.subList(0, max)) : list;
    }

    /** Lines for "show storage" (English, CLI). */
    public List<String> showLines() {
        List<String> out = new ArrayList<>();
        IItemHandler h = inventory();
        String block = level == null || !level.isLoaded(inventoryPos()) ? "(not loaded)"
                : BuiltInRegistries.BLOCK.getKey(level.getBlockState(inventoryPos()).getBlock()).toString();
        out.add("Facing " + facing().getName() + ": " + block);
        if (h == null) {
            out.add("No inventory in front - nothing is shared");
            return out;
        }
        out.add("Shared with other players: " + (shared ? "yes" : "no (owner only; shared on)"));
        out.add("Slots " + h.getSlots() + ", items " + count(null) + ", fill " + comparator() + "/15");
        for (Map.Entry<ResourceLocation, Long> e : counts(10)) {
            out.add(String.format("  %6d  %s", e.getValue(), e.getKey()));
        }
        return out;
    }

    @Override
    protected void writeSync(CompoundTag tag, ServerPlayer viewer) {
        CompoundTag s = new CompoundTag();
        IItemHandler h = inventory();
        s.putBoolean("present", h != null);
        s.putBoolean("shared", shared);
        s.putString("block", level == null || !level.isLoaded(inventoryPos()) ? ""
                : BuiltInRegistries.BLOCK.getKey(level.getBlockState(inventoryPos()).getBlock()).toString());
        s.putInt("slots", h == null ? 0 : h.getSlots());
        s.putInt("fill", comparator());
        s.putLong("items", h == null ? 0 : count(null));
        ListTag top = new ListTag();
        for (Map.Entry<ResourceLocation, Long> e : counts(8)) {
            CompoundTag c = new CompoundTag();
            c.putString("id", e.getKey().toString());
            c.putLong("n", e.getValue());
            top.add(c);
        }
        s.put("top", top);
        tag.put("storage", s);
    }

    @Override
    protected void saveExtra(CompoundTag tag, net.minecraft.core.HolderLookup.Provider registries) {
        tag.putBoolean("shared", shared);
    }

    @Override
    protected void loadExtra(CompoundTag tag, net.minecraft.core.HolderLookup.Provider registries) {
        shared = tag.getBoolean("shared");
    }
}
