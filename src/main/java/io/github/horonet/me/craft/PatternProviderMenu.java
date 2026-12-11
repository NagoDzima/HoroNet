package io.github.horonet.me.craft;

import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

/** The provider's 9 pattern slots + the player's inventory; buttons: settings, blocking mode. */
public class PatternProviderMenu extends AbstractContainerMenu {
    public static final int BUTTON_SETTINGS = 1;
    public static final int BUTTON_BLOCKING = 10;
    private final Container patterns;
    @Nullable private final PatternProviderBlockEntity be;
    public final BlockPos pos;
    /** data: 0 blocking */
    public final ContainerData data;

    public PatternProviderMenu(int id, Inventory inv, RegistryFriendlyByteBuf buf) {
        this(id, inv, new SimpleContainer(PatternProviderBlockEntity.SLOTS), null, buf.readBlockPos());
    }

    public PatternProviderMenu(int id, Inventory inv, Container patterns, @Nullable PatternProviderBlockEntity be, BlockPos pos) {
        super(CraftRegistry.PROVIDER_MENU.get(), id);
        this.patterns = patterns;
        this.be = be;
        this.pos = pos;
        this.data = be == null ? new SimpleContainerData(1) : new ContainerData() {
            @Override
            public int get(int i) {
                return i == 0 && be.blocking() ? 1 : 0;
            }

            @Override
            public void set(int i, int v) {
            }

            @Override
            public int getCount() {
                return 1;
            }
        };
        for (int i = 0; i < PatternProviderBlockEntity.SLOTS; i++) {
            addSlot(new Slot(patterns, i, 8 + i * 18, 20) {
                @Override
                public boolean mayPlace(ItemStack stack) {
                    return stack.getItem() instanceof PatternItem;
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
        addDataSlots(data);
    }

    @Override
    public boolean stillValid(Player player) {
        return patterns.stillValid(player);
    }

    @Override
    public boolean clickMenuButton(Player player, int id) {
        if (be == null || !(player instanceof ServerPlayer sp) || !stillValid(player) || !be.canConfigure(sp)) {
            return false;
        }
        if (id == BUTTON_SETTINGS) {
            io.github.horonet.net.DeviceUi.open(sp, be);
            return true;
        }
        if (id == BUTTON_BLOCKING) {
            be.setBlocking(!be.blocking());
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
        int n = PatternProviderBlockEntity.SLOTS;
        if (index < n) {
            if (!moveItemStackTo(stack, n, n + 36, true)) {
                return ItemStack.EMPTY;
            }
        } else if (!(stack.getItem() instanceof PatternItem) || !moveItemStackTo(stack, 0, n, false)) {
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
