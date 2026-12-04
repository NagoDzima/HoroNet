package io.github.horonet.terminal;

import java.util.ArrayList;
import java.util.List;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;

/**
 * A plain vanilla slot on a device's real {@link Container} (chests, barrels, shulker boxes, Iron Chests...), so
 * the terminal looks to other mods (sorting, Mouse Tweaks, per-slot filters) like chest menus stitched together.
 * Vanilla's own click handling is used for these slots.
 *
 * <p>Server side the slot watches the block entities behind it ({@link Live}): once one is removed (broken,
 * replaced, unloaded) the slot goes inert for good: it reads empty and takes / gives nothing, so the removed
 * container (whose items were already dropped or saved) is never read or written again.
 * Client side it sits on a plain {@code SimpleContainer} of its own per device, kept in sync by the server.
 */
public class DeviceSlot extends Slot implements TerminalSlot {
    private final int link;
    @Nullable private final Live live;
    private final boolean shulker;
    private boolean shown = true;

    public DeviceSlot(Container container, int index, int link, @Nullable Live live) {
        super(container, index, 0, 0);
        this.link = link;
        this.live = live;
        this.shulker = container instanceof ShulkerBoxBlockEntity;
    }

    @Override
    public int link() {
        return link;
    }

    @Override
    public boolean shown() {
        return shown;
    }

    @Override
    public void setShown(boolean shown) {
        this.shown = shown;
    }

    /** Is the storage behind this slot still there (always true on the client)? */
    public boolean alive() {
        return live == null || live.alive();
    }

    @Override
    public ItemStack getItem() {
        return alive() ? super.getItem() : ItemStack.EMPTY;
    }

    @Override
    public boolean hasItem() {
        return !getItem().isEmpty();
    }

    @Override
    public void set(ItemStack stack) {
        if (alive()) {
            super.set(stack);
        } else if (!stack.isEmpty()) {
            // unreachable through clicks (mayPlace is false); never write into a removed container
            com.mojang.logging.LogUtils.getLogger().warn("HoroNet: refused a write of {} into a removed device", stack);
        }
    }

    @Override
    public void setChanged() {
        if (alive()) {
            super.setChanged();
        }
    }

    @Override
    public ItemStack remove(int amount) {
        return alive() ? super.remove(amount) : ItemStack.EMPTY;
    }

    @Override
    public boolean mayPlace(ItemStack stack) {
        return alive() && super.mayPlace(stack) && container.canPlaceItem(getContainerSlot(), stack)
                && (!shulker || stack.getItem().canFitInsideContainerItems());
    }

    @Override
    public boolean mayPickup(Player player) {
        return alive() && super.mayPickup(player);
    }

    @Override
    public boolean isActive() {
        return shown;
    }

    // ------------------------------------------------------------------ server: the real container

    /** The block entities a device's container depends on (one, or both halves of a double chest). */
    public static final class Live {
        static final Live DEAD = new Live(List.of());
        private final BlockEntity[] parts;
        private boolean dead;

        Live(List<BlockEntity> parts) {
            this.parts = parts.toArray(new BlockEntity[0]);
            this.dead = parts.isEmpty();
        }

        public boolean alive() {
            if (dead) {
                return false;
            }
            for (BlockEntity be : parts) {
                if (be.isRemoved()) {
                    dead = true; // latched: a re-placed block never revives this menu's slots
                    return false;
                }
            }
            return true;
        }
    }

    /** A device's real container and what keeps it valid. */
    record Resolved(Container container, Live live) {
    }

    /**
     * The vanilla container of the block at pos (server), or null when it should use the item-handler fallback.
     * Only {@link RandomizableContainerBlockEntity} counts (chests, barrels, shulkers, hoppers, dispensers,
     * Iron Chests...): plain storage with no special slots. A double chest gives both halves (54 slots).
     */
    @Nullable
    static Resolved resolve(ServerLevel level, BlockPos pos) {
        if (!level.isLoaded(pos)) {
            return null;
        }
        BlockEntity be = level.getBlockEntity(pos);
        if (!(be instanceof RandomizableContainerBlockEntity rc) || be.isRemoved()) {
            return null;
        }
        Container container = rc;
        List<BlockEntity> parts = new ArrayList<>();
        parts.add(be);
        BlockState state = be.getBlockState();
        if (state.getBlock() instanceof ChestBlock chest && state.hasProperty(ChestBlock.TYPE)
                && state.getValue(ChestBlock.TYPE) != ChestType.SINGLE) {
            Container both = ChestBlock.getContainer(chest, state, level, pos, true);
            BlockEntity other = level.getBlockEntity(pos.relative(ChestBlock.getConnectedDirection(state)));
            if (both != null && both != be && other instanceof Container && other != be && !other.isRemoved()) {
                container = both;
                parts.add(other);
            }
        }
        return new Resolved(container, new Live(parts));
    }
}
