package io.github.horonet.me;

import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

/** The drive's 10 cell slots + the player's inventory. Button 1 opens the drive's network settings. */
public class MeDriveMenu extends AbstractContainerMenu {
    public static final int BUTTON_SETTINGS = 1;
    private final Container drive;
    @Nullable private final MeDriveBlockEntity be;
    public final BlockPos pos;

    public MeDriveMenu(int id, Inventory inv, RegistryFriendlyByteBuf buf) {
        this(id, inv, new SimpleContainer(MeDriveBlockEntity.SLOTS), null, buf.readBlockPos());
    }

    public MeDriveMenu(int id, Inventory inv, Container drive, @Nullable MeDriveBlockEntity be, BlockPos pos) {
        super(MeRegistry.DRIVE_MENU.get(), id);
        this.drive = drive;
        this.be = be;
        this.pos = pos;
        for (int i = 0; i < MeDriveBlockEntity.SLOTS; i++) {
            addSlot(new Slot(drive, i, 44 + (i % 5) * 18, 20 + (i / 5) * 18) {
                @Override
                public boolean mayPlace(ItemStack stack) {
                    return stack.getItem() instanceof MeCellItem;
                }

                @Override
                public int getMaxStackSize() {
                    return 1;
                }
            });
        }
        for (int r = 0; r < 3; r++) {
            for (int c = 0; c < 9; c++) {
                addSlot(new Slot(inv, 9 + r * 9 + c, 8 + c * 18, 70 + r * 18));
            }
        }
        for (int c = 0; c < 9; c++) {
            addSlot(new Slot(inv, c, 8 + c * 18, 128));
        }
    }

    @Override
    public void removed(Player player) {
        super.removed(player);
        if (player instanceof ServerPlayer sp) {
            io.github.horonet.net.Lids.close(sp, pos);
        }
    }

    @Override
    public boolean stillValid(Player player) {
        return drive.stillValid(player);
    }

    @Override
    public boolean clickMenuButton(Player player, int id) {
        if (id == BUTTON_SETTINGS && be != null && player instanceof ServerPlayer sp && be.canConfigure(sp)) {
            io.github.horonet.net.DeviceUi.open(sp, be);
            return true;
        }
        return false;
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        Slot slot = slots.get(index);
        if (!slot.hasItem()) {
            return ItemStack.EMPTY;
        }
        ItemStack stack = slot.getItem();
        ItemStack copy = stack.copy();
        int n = MeDriveBlockEntity.SLOTS;
        if (index < n) {
            if (!moveItemStackTo(stack, n, n + 36, true)) {
                return ItemStack.EMPTY;
            }
        } else if (!(stack.getItem() instanceof MeCellItem) || !moveItemStackTo(stack, 0, n, false)) {
            return ItemStack.EMPTY;
        }
        if (stack.isEmpty()) {
            slot.setByPlayer(ItemStack.EMPTY);
        } else {
            slot.setChanged();
        }
        return stack.getCount() == copy.getCount() ? ItemStack.EMPTY : copy;
    }
}
