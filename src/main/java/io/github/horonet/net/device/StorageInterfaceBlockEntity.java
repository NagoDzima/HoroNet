package io.github.horonet.net.device;

import io.github.horonet.net.DirectionalDeviceBlock;
import io.github.horonet.net.NetDeviceBlockEntity;
import io.github.horonet.net.Proto;
import io.github.horonet.terminal.HoroRegistry;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.IItemHandler;

/**
 * Storage interface: the only way an inventory joins a network. FACING points at the inventory; its item
 * handler is offered as STORAGE and its fill level as TELEMETRY / comparator output.
 */
public class StorageInterfaceBlockEntity extends NetDeviceBlockEntity {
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

    @Override
    protected void writeSync(CompoundTag tag, ServerPlayer viewer) {
        CompoundTag s = new CompoundTag();
        IItemHandler h = inventory();
        s.putBoolean("present", h != null);
        s.putString("block", level == null || !level.isLoaded(inventoryPos()) ? ""
                : BuiltInRegistries.BLOCK.getKey(level.getBlockState(inventoryPos()).getBlock()).toString());
        s.putInt("slots", h == null ? 0 : h.getSlots());
        s.putInt("fill", comparator());
        tag.put("storage", s);
    }
}
