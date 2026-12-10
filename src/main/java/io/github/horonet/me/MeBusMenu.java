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
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

/**
 * Filter window of an import / export bus: 9 ghost slots (click with an item = remember a copy, click empty-handed
 * = clear; nothing is ever taken from you) + mode / speed / craft buttons + the player's inventory.
 */
public class MeBusMenu extends AbstractContainerMenu {
    public static final int BUTTON_SETTINGS = 1;
    public static final int BUTTON_MODE = 10;
    public static final int BUTTON_SLOWER = 11;
    public static final int BUTTON_FASTER = 12;
    public static final int BUTTON_CRAFT = 13;
    private static final int[] SPEEDS = {1, 2, 4, 8, 16, 32, 64};

    /** data: 0 blacklist, 1 speed, 2 craft if missing, 3 export */
    public final ContainerData data;
    private final Container ghosts;
    @Nullable private final MeBusBlockEntity be;
    public final BlockPos pos;

    public MeBusMenu(int id, Inventory inv, RegistryFriendlyByteBuf buf) {
        this(id, inv, null, buf.readBlockPos());
    }

    public MeBusMenu(int id, Inventory inv, @Nullable MeBusBlockEntity be, BlockPos pos) {
        super(MeRegistry.BUS_MENU.get(), id);
        this.be = be;
        this.pos = pos;
        this.ghosts = be == null ? new SimpleContainer(MeBusBlockEntity.FILTER_SLOTS) : new FilterView(be);
        this.data = be == null ? new SimpleContainerData(4) : new ContainerData() {
            @Override
            public int get(int i) {
                return switch (i) {
                    case 0 -> be.blacklist() ? 1 : 0;
                    case 1 -> be.speed();
                    case 2 -> be.craftMissing() ? 1 : 0;
                    case 3 -> be.isExport() ? 1 : 0;
                    default -> 0;
                };
            }

            @Override
            public void set(int i, int v) {
            }

            @Override
            public int getCount() {
                return 4;
            }
        };
        for (int i = 0; i < MeBusBlockEntity.FILTER_SLOTS; i++) {
            addSlot(new Slot(ghosts, i, 62 + (i % 3) * 18, 20 + (i / 3) * 18) {
                @Override
                public boolean mayPlace(ItemStack stack) {
                    return false;
                }

                @Override
                public boolean mayPickup(Player player) {
                    return false;
                }
            });
        }
        for (int r = 0; r < 3; r++) {
            for (int c = 0; c < 9; c++) {
                addSlot(new Slot(inv, 9 + r * 9 + c, 8 + c * 18, 84 + r * 18));
            }
        }
        for (int c = 0; c < 9; c++) {
            addSlot(new Slot(inv, c, 8 + c * 18, 142));
        }
        addDataSlots(data);
    }

    /** The bus filter as a container (reads / writes go straight to the bus). */
    private static final class FilterView extends SimpleContainer {
        private final MeBusBlockEntity be;

        FilterView(MeBusBlockEntity be) {
            super(MeBusBlockEntity.FILTER_SLOTS);
            this.be = be;
        }

        @Override
        public ItemStack getItem(int i) {
            return be.filter(i);
        }

        @Override
        public void setItem(int i, ItemStack stack) {
            be.setFilter(i, stack);
        }

        @Override
        public ItemStack removeItem(int i, int n) {
            return ItemStack.EMPTY; // ghosts never give items
        }

        @Override
        public ItemStack removeItemNoUpdate(int i) {
            return ItemStack.EMPTY;
        }
    }

    @Override
    public boolean stillValid(Player player) {
        return be == null || !be.isRemoved() && player.distanceToSqr(Vec3.atCenterOf(pos)) <= 64;
    }

    @Override
    public void clicked(int index, int button, ClickType type, Player player) {
        if (index >= 0 && index < MeBusBlockEntity.FILTER_SLOTS) {
            if (type == ClickType.PICKUP || type == ClickType.QUICK_MOVE || type == ClickType.PICKUP_ALL) {
                ItemStack carried = getCarried();
                ghosts.setItem(index, carried.isEmpty() ? ItemStack.EMPTY : carried.copyWithCount(1));
            }
            return; // never let vanilla move items into or out of a ghost slot
        }
        super.clicked(index, button, type, player);
    }

    @Override
    public boolean canDragTo(Slot slot) {
        return slot.index >= MeBusBlockEntity.FILTER_SLOTS;
    }

    @Override
    public boolean canTakeItemForPickAll(ItemStack stack, Slot slot) {
        return slot.index >= MeBusBlockEntity.FILTER_SLOTS;
    }

    @Override
    public boolean clickMenuButton(Player player, int id) {
        if (be == null || !(player instanceof ServerPlayer sp) || !stillValid(player)) {
            return false;
        }
        switch (id) {
            case BUTTON_SETTINGS -> {
                if (be.canConfigure(sp)) {
                    io.github.horonet.net.DeviceUi.open(sp, be);
                }
            }
            case BUTTON_MODE -> be.setBlacklist(!be.blacklist());
            case BUTTON_SLOWER, BUTTON_FASTER -> be.setSpeed(step(be.speed(), id == BUTTON_FASTER));
            case BUTTON_CRAFT -> be.setCraftMissing(!be.craftMissing());
            default -> {
                return false;
            }
        }
        return true;
    }

    private static int step(int now, boolean up) {
        if (up) {
            for (int s : SPEEDS) {
                if (s > now) {
                    return s;
                }
            }
            return SPEEDS[SPEEDS.length - 1];
        }
        for (int i = SPEEDS.length - 1; i >= 0; i--) {
            if (SPEEDS[i] < now) {
                return SPEEDS[i];
            }
        }
        return SPEEDS[0];
    }

    /** Shift-click from the inventory: remember the item in the first free ghost slot. */
    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        if (index >= MeBusBlockEntity.FILTER_SLOTS && index < slots.size()) {
            ItemStack s = slots.get(index).getItem();
            if (!s.isEmpty()) {
                for (int i = 0; i < MeBusBlockEntity.FILTER_SLOTS; i++) {
                    if (ItemStack.isSameItemSameComponents(ghosts.getItem(i), s)) {
                        return ItemStack.EMPTY;
                    }
                }
                for (int i = 0; i < MeBusBlockEntity.FILTER_SLOTS; i++) {
                    if (ghosts.getItem(i).isEmpty()) {
                        ghosts.setItem(i, s.copyWithCount(1));
                        break;
                    }
                }
            }
        }
        return ItemStack.EMPTY;
    }
}
