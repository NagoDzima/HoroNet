package io.github.horonet.me.craft;

import io.github.horonet.me.MeDeviceBlockEntity;
import io.github.horonet.me.MeGrid;
import io.github.horonet.me.MeKey;
import io.github.horonet.me.MeUsable;
import io.github.horonet.net.DirectionalDeviceBlock;
import java.util.ArrayList;
import java.util.List;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.NonNullList;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.ItemHandlerHelper;

/**
 * Pattern provider: 9 encoded patterns (a real container: hoppers may insert patterns) offered to its grid.
 * CRAFTING patterns are made by an idle {@link AssemblerBlockEntity} touching the provider; PROCESSING patterns are
 * pushed into the inventory the provider faces (FACING, like a bus). Blocking mode: nothing new is pushed while that
 * inventory still holds any input of the pattern (one batch at a time in a machine).
 */
public class PatternProviderBlockEntity extends MeDeviceBlockEntity implements Container, MeUsable {
    public static final int SLOTS = 9;
    private final NonNullList<ItemStack> items = NonNullList.withSize(SLOTS, ItemStack.EMPTY);
    private boolean blocking;
    private static final String LAST = "horonet.me.provider.last.";
    private String lastPush = "";

    public PatternProviderBlockEntity(BlockPos pos, BlockState state) {
        super(CraftRegistry.PROVIDER_BE.get(), pos, state);
    }

    @Override
    public void use(ServerPlayer player) {
        if (owner() == null) {
            setOwner(player);
        }
        if (!canConfigure(player)) {
            player.displayClientMessage(Component.translatable("horonet.device.owner_only", ownerName()), true);
            return;
        }
        player.openMenu(new SimpleMenuProvider((id, inv, p) -> new PatternProviderMenu(id, inv, this, this, worldPosition),
                Component.literal(hostname())), buf -> buf.writeBlockPos(worldPosition));
    }

    // ------------------------------------------------------------------ config

    public boolean blocking() {
        return blocking;
    }

    public void setBlocking(boolean on) {
        blocking = on;
        setChanged();
    }

    public Direction facing() {
        BlockState s = getBlockState();
        return s.hasProperty(DirectionalDeviceBlock.FACING) ? s.getValue(DirectionalDeviceBlock.FACING) : Direction.NORTH;
    }

    public BlockPos targetPos() {
        return worldPosition.relative(facing());
    }

    @Nullable
    public IItemHandler target() {
        if (level == null || level.isClientSide || !level.isLoaded(targetPos())) {
            return null;
        }
        return level.getCapability(Capabilities.ItemHandler.BLOCK, targetPos(), facing().getOpposite());
    }

    // ------------------------------------------------------------------ patterns

    /** The valid patterns in the slots. */
    public List<PatternData> patterns() {
        List<PatternData> out = new ArrayList<>();
        for (ItemStack s : items) {
            PatternData d = PatternData.of(s);
            if (d != null && d.valid()) {
                out.add(d);
            }
        }
        return out;
    }

    public boolean has(PatternData d) {
        for (ItemStack s : items) {
            if (d.equals(PatternData.of(s))) {
                return true;
            }
        }
        return false;
    }

    /** An assembler touching this provider, online in the same grid and free, or null. */
    @Nullable
    public AssemblerBlockEntity idleAssembler(MeGrid grid) {
        if (!(level instanceof ServerLevel sl)) {
            return null;
        }
        for (Direction d : Direction.values()) {
            BlockPos p = worldPosition.relative(d);
            if (sl.isLoaded(p) && sl.getBlockEntity(p) instanceof AssemblerBlockEntity a && !a.isRemoved()
                    && a.idle() && a.grid() == grid) {
                return a;
            }
        }
        return null;
    }

    /** Is there any assembler touching this provider (for status lines)? */
    public boolean hasAssembler() {
        if (level == null) {
            return false;
        }
        for (Direction d : Direction.values()) {
            BlockPos p = worldPosition.relative(d);
            if (level.isLoaded(p) && level.getBlockEntity(p) instanceof AssemblerBlockEntity) {
                return true;
            }
        }
        return false;
    }

    /**
     * Pushes one processing run into the faced inventory. "" = pushed; otherwise a reason and nothing moved (every
     * stack is checked with simulate first). Whatever the machine still refuses on the real insert is left in
     * {@code run} for the caller to keep (never lost).
     */
    String push(List<ItemStack> run) {
        IItemHandler h = target();
        if (h == null) {
            lastPush = LAST + "no_target";
            return CraftJob.WHY + "no_target";
        }
        if (blocking && holdsAny(h, run)) {
            lastPush = LAST + "blocked";
            return CraftJob.WHY + "busy";
        }
        for (ItemStack s : run) {
            if (!ItemHandlerHelper.insertItemStacked(h, s.copy(), true).isEmpty()) {
                lastPush = LAST + "full";
                return CraftJob.WHY + "busy";
            }
        }
        List<ItemStack> rest = new ArrayList<>();
        for (ItemStack s : run) {
            ItemStack r = ItemHandlerHelper.insertItemStacked(h, s.copy(), false);
            if (!r.isEmpty()) {
                rest.add(r);
            }
        }
        run.clear();
        run.addAll(rest); // the caller takes back what did not fit after all
        lastPush = LAST + "pushed";
        return "";
    }

    private static boolean holdsAny(IItemHandler h, List<ItemStack> run) {
        int slots = Math.min(h.getSlots(), 256);
        for (int i = 0; i < slots; i++) {
            ItemStack in = h.getStackInSlot(i);
            if (in.isEmpty()) {
                continue;
            }
            for (ItemStack s : run) {
                if (ItemStack.isSameItemSameComponents(in, s)) {
                    return true;
                }
            }
        }
        return false;
    }

    private void patternsChanged() {
        setChanged();
        if (level instanceof ServerLevel) {
            MeGrid g = grid();
            if (g != null) {
                CraftService.markDirty(g);
            }
        }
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
    public ItemStack removeItem(int slot, int n) {
        ItemStack r = ContainerHelper.removeItem(items, slot, n);
        if (!r.isEmpty()) {
            patternsChanged();
        }
        return r;
    }

    @Override
    public ItemStack removeItemNoUpdate(int slot) {
        ItemStack r = ContainerHelper.takeItem(items, slot);
        patternsChanged();
        return r;
    }

    @Override
    public void setItem(int slot, ItemStack stack) {
        if (slot < 0 || slot >= SLOTS) {
            return;
        }
        items.set(slot, stack);
        if (stack.getCount() > getMaxStackSize()) {
            stack.setCount(getMaxStackSize());
        }
        patternsChanged();
    }

    @Override
    public int getMaxStackSize() {
        return 1;
    }

    @Override
    public boolean canPlaceItem(int slot, ItemStack stack) {
        return stack.getItem() instanceof PatternItem && items.get(slot).isEmpty();
    }

    @Override
    public boolean stillValid(Player player) {
        return !isRemoved() && player.distanceToSqr(Vec3.atCenterOf(worldPosition)) <= 64;
    }

    @Override
    public void clearContent() {
        items.clear();
        patternsChanged();
    }

    /** Copies of the patterns for dropping when the block breaks. */
    List<ItemStack> drops() {
        List<ItemStack> out = new ArrayList<>();
        for (ItemStack s : items) {
            if (!s.isEmpty()) {
                out.add(s.copy());
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ saving / sync / CLI

    @Override
    protected void saveMe(CompoundTag tag, HolderLookup.Provider registries) {
        ContainerHelper.saveAllItems(tag, items, registries);
        tag.putBoolean("blocking", blocking);
    }

    @Override
    protected void loadMe(CompoundTag tag, HolderLookup.Provider registries) {
        items.clear();
        ContainerHelper.loadAllItems(tag, items, registries);
        blocking = tag.getBoolean("blocking");
    }

    @Override
    protected void writeMeSync(CompoundTag me, ServerPlayer viewer) {
        me.putBoolean("blocking", blocking);
        me.putBoolean("inventory", target() != null);
        me.putBoolean("assembler", hasAssembler());
        me.putString("last", lastPush);
        ListTag l = new ListTag();
        for (PatternData d : patterns()) {
            ItemStack o = d.primaryOutput();
            l.add(StringTag.valueOf((d.processing() ? "P " : "C ") + o.getCount() + " x " + o.getHoverName().getString()));
        }
        me.put("patterns", l);
    }

    @Override
    public List<String> showMeLines() {
        List<String> out = super.showMeLines();
        out.add("Faces ............ " + facing().getName() + (target() == null ? " (no inventory)" : " (inventory)"));
        out.add("Blocking mode .... " + (blocking ? "on" : "off") + ", assembler " + (hasAssembler() ? "attached" : "none"));
        List<PatternData> ps = patterns();
        out.add("Patterns (" + ps.size() + "/" + SLOTS + "):");
        for (PatternData d : ps) {
            MeKey k = MeKey.of(d.primaryOutput());
            out.add("  " + (d.processing() ? "processing " : "crafting   ") + d.primaryOutput().getCount() + " x "
                    + (k == null ? "?" : k.itemId()));
        }
        return out;
    }
}
