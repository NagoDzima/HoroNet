package io.github.horonet.me;

import io.github.horonet.Config;
import io.github.horonet.net.NetHost;
import io.github.horonet.net.TabletHost;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.ResultContainer;
import net.minecraft.world.inventory.ResultSlot;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.inventory.TransientCraftingContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * Menu of the ME terminal / crafting terminal (block, PC or tablet). Real slots: the player's 36 (+ the 3x3
 * crafting grid and its result). The storage list is virtual: the server sends it ({@link MePayloads.ListSync},
 * full on open, then deltas at most every {@link #SYNC_TICKS} ticks) and clicks on it come back as
 * {@link MePayloads.Click}. The client never changes anything itself: the cursor stack and all slots come from the
 * server, so a laggy or modified client cannot create items.
 */
public class MeTerminalMenu extends AbstractContainerMenu implements MeGrid.Listener {
    public static final int SYNC_TICKS = 4;
    /** Click actions. */
    public static final int CLICK_LEFT = 0;
    public static final int CLICK_RIGHT = 1;
    public static final int CLICK_SHIFT = 2;
    public static final int CLICK_MIDDLE = 3;
    /** Menu buttons. */
    public static final int BUTTON_CLEAR_GRID = 0;
    public static final int BUTTON_SETTINGS = 1;
    /** Pattern mode of the crafting terminal (ME-2): off / on, wipe the pattern in the output slot. */
    public static final int BUTTON_MODE_CRAFT = 2;
    public static final int BUTTON_MODE_PATTERN = 3;
    public static final int BUTTON_CLEAR_PATTERN = 4;
    /** Clicks per player per second before the rest are ignored. */
    public static final int MAX_CLICKS_PER_SECOND = 40;
    private static final int MAX_PENDING = 4096;

    public static final int INV_START = 0;
    public static final int INV_END = 36;
    public static final int GRID_START = 36;
    public static final int RESULT = 45;
    /** Crafting terminal only: blank patterns in, encoded pattern out (shown in pattern mode). */
    public static final int PATTERN_IN = 46;
    public static final int PATTERN_OUT = 47;

    /** Where a terminal gets its grid from (a block terminal, a PC or a tablet). Server only. */
    public interface Access {
        /** The grid now, or null (offline: reason says why). */
        @Nullable
        MeGrid grid(ServerPlayer player);

        /** Lang key why there is no grid. */
        String reason();

        String detail();

        boolean stillValid(ServerPlayer player);

        /** Block terminal position for the settings button (null for PC / tablet). */
        @Nullable
        default BlockPos settingsPos() {
            return null;
        }
    }

    public final boolean crafting;
    private final Inventory inventory;
    public final TransientCraftingContainer craftSlots;
    public final ResultContainer resultSlots = new ResultContainer();
    /** Pattern mode slots (0 blank patterns, 1 encoded pattern); given back to the player on close. */
    public final net.minecraft.world.SimpleContainer patternSlots = new net.minecraft.world.SimpleContainer(2);
    /** Pattern mode on (client: what the screen shows; server: set by the mode buttons). */
    public boolean patternMode;
    /** The pattern being drafted (client only). */
    public final io.github.horonet.me.craft.PatternEncoding.Draft draft = new io.github.horonet.me.craft.PatternEncoding.Draft();

    // server
    @Nullable private final Access access;
    @Nullable private MeGrid grid;
    private final Set<MeKey> pending = new LinkedHashSet<>();
    private boolean needFull = true;
    private long lastFlush = Long.MIN_VALUE / 2;
    private CompoundTag lastInfo = new CompoundTag();
    private long craftVersion = -1;
    private boolean refillNext;
    private static final Map<UUID, long[]> FLOOD = new HashMap<>();

    // client
    public final MeClientList list = new MeClientList();
    public CompoundTag info = new CompoundTag();

    // ------------------------------------------------------------------ opening

    /** Opens a terminal for a player (server). */
    public static void open(ServerPlayer player, Access access, boolean crafting, Component title) {
        player.openMenu(new SimpleMenuProvider((id, inv, p) -> new MeTerminalMenu(id, inv, crafting, access), title),
                buf -> buf.writeBoolean(crafting));
    }

    /** Block terminal access: the terminal's grid while the player stays near and may use it. */
    public static Access blockAccess(MeTerminalBlockEntity be) {
        return new Access() {
            @Override
            public MeGrid grid(ServerPlayer player) {
                MeGrid g = be.isRemoved() ? null : be.grid();
                return g != null && be.mayUse(player) ? g : null;
            }

            @Override
            public String reason() {
                return be.online() ? MeWorld.DENIED : be.meReason();
            }

            @Override
            public String detail() {
                return be.meDetail();
            }

            @Override
            public boolean stillValid(ServerPlayer player) {
                double r = Config.SERVER.openRange.get() + 2;
                return !be.isRemoved() && player.level() == be.getLevel()
                        && player.distanceToSqr(Vec3.atCenterOf(be.getBlockPos())) <= r * r;
            }

            @Override
            public BlockPos settingsPos() {
                return be.getBlockPos();
            }
        };
    }

    /**
     * PC / tablet access: the host's {@code me server} target, re-resolved every {@link MeWorld#INTERVAL} ticks
     * (the tablet moves). Range does not matter, the network path does.
     */
    public static Access remoteAccess(NetHost host, String target, @Nullable BlockPos pc) {
        return new Access() {
            private MeWorld.Link link;
            private long at = Long.MIN_VALUE / 2;

            private MeWorld.Link link(ServerPlayer player) {
                long now = player.level().getGameTime();
                if (link == null || now - at >= MeWorld.INTERVAL) {
                    NetHost h = host instanceof TabletHost ? TabletHost.find(player) : host;
                    link = h == null ? new MeWorld.Link(null, "horonet.pull.why.no_tablet", "")
                            : MeWorld.link(player.serverLevel(), h, target, false);
                    at = now;
                }
                return link;
            }

            @Override
            public MeGrid grid(ServerPlayer player) {
                MeWorld.Link l = link(player);
                return l.ok() && !l.controller().isRemoved() ? l.controller().grid() : null;
            }

            @Override
            public String reason() {
                return link == null ? MeWorld.NO_SERVER : link.reason();
            }

            @Override
            public String detail() {
                return link == null ? "" : link.detail();
            }

            @Override
            public boolean stillValid(ServerPlayer player) {
                if (host instanceof TabletHost) {
                    return TabletHost.carries(player);
                }
                if (pc == null || host.device() == null || host.device().isRemoved()
                        || host.device().getLevel() != player.level() || !player.level().isLoaded(pc)) {
                    return false;
                }
                double r = Config.SERVER.openRange.get() + 2;
                return player.distanceToSqr(Vec3.atCenterOf(pc)) <= r * r;
            }
        };
    }

    // ------------------------------------------------------------------ construction

    /** Client constructor (from the open packet). */
    public MeTerminalMenu(int id, Inventory inv, RegistryFriendlyByteBuf buf) {
        this(id, inv, buf.readBoolean(), null);
    }

    public MeTerminalMenu(int id, Inventory inv, boolean crafting, @Nullable Access access) {
        super(MeRegistry.TERMINAL_MENU.get(), id);
        this.crafting = crafting;
        this.inventory = inv;
        this.access = access;
        this.craftSlots = new TransientCraftingContainer(this, 3, 3);
        // player inventory first (0..35: main 9..35 as 0..26, hotbar as 27..35); the screen places them
        for (int r = 0; r < 3; r++) {
            for (int c = 0; c < 9; c++) {
                addSlot(new Slot(inv, 9 + r * 9 + c, 8 + c * 18, 100 + r * 18));
            }
        }
        for (int c = 0; c < 9; c++) {
            addSlot(new Slot(inv, c, 8 + c * 18, 158));
        }
        if (crafting) {
            for (int r = 0; r < 3; r++) {
                for (int c = 0; c < 3; c++) {
                    addSlot(new Slot(craftSlots, c + r * 3, 26 + c * 18, 40 + r * 18) {
                        @Override
                        public boolean isActive() {
                            return !patternMode;
                        }
                    });
                }
            }
            addSlot(new RefillResultSlot(inv.player, craftSlots, resultSlots, 0, 120, 58));
            addSlot(new Slot(patternSlots, 0, 150, 40) {
                @Override
                public boolean mayPlace(ItemStack stack) {
                    return io.github.horonet.me.craft.PatternEncoding.isBlank(stack);
                }

                @Override
                public boolean isActive() {
                    return patternMode;
                }
            });
            addSlot(new Slot(patternSlots, 1, 150, 76) {
                @Override
                public boolean mayPlace(ItemStack stack) {
                    return io.github.horonet.me.craft.PatternEncoding.isEncoded(stack);
                }

                @Override
                public int getMaxStackSize() {
                    return 1;
                }

                @Override
                public boolean isActive() {
                    return patternMode;
                }
            });
        }
    }

    // ------------------------------------------------------------------ validity

    @Override
    public boolean stillValid(Player player) {
        return access == null || player instanceof ServerPlayer sp && access.stillValid(sp);
    }

    // ------------------------------------------------------------------ grid listener + sync

    @Override
    public void changed(MeKey key) {
        if (pending.size() >= MAX_PENDING) {
            needFull = true;
            pending.clear();
            return;
        }
        if (!needFull) {
            pending.add(key);
        }
    }

    @Override
    public void reset() {
        needFull = true;
        pending.clear();
    }

    @Override
    public void broadcastChanges() {
        super.broadcastChanges();
        if (access == null || !(inventory.player instanceof ServerPlayer sp)) {
            return;
        }
        long now = sp.level().getGameTime();
        if (now - lastFlush < SYNC_TICKS) {
            return;
        }
        lastFlush = now;
        MeGrid g = access.grid(sp);
        if (g != grid) {
            if (grid != null) {
                grid.removeListener(this);
            }
            grid = g;
            if (grid != null) {
                grid.addListener(this);
            }
            needFull = true;
        }
        long cv = grid == null ? -1 : MeHooks.crafting().craftablesVersion(grid);
        if (cv != craftVersion) {
            craftVersion = cv;
            needFull = true;
        }
        CompoundTag info = info();
        boolean infoChanged = !info.equals(lastInfo);
        lastInfo = info;
        if (needFull) {
            needFull = false;
            pending.clear();
            sendFull(sp, info);
        } else if (!pending.isEmpty() || infoChanged) {
            List<MePayloads.Entry> out = new ArrayList<>();
            Set<MeKey> craftables = grid == null ? Set.of() : MeHooks.crafting().craftables(grid);
            for (MeKey k : pending) {
                out.add(new MePayloads.Entry(k.stack(1), grid == null ? 0 : grid.count(k), craftables.contains(k)));
                if (out.size() >= MePayloads.ListSync.PAGE) {
                    PacketDistributor.sendToPlayer(sp, new MePayloads.ListSync(containerId, false, out, info));
                    out = new ArrayList<>();
                }
            }
            pending.clear();
            PacketDistributor.sendToPlayer(sp, new MePayloads.ListSync(containerId, false, out, info));
        }
    }

    private void sendFull(ServerPlayer sp, CompoundTag info) {
        List<MePayloads.Entry> out = new ArrayList<>();
        boolean first = true;
        if (grid != null) {
            Set<MeKey> craftables = MeHooks.crafting().craftables(grid);
            Set<MeKey> seen = new HashSet<>();
            for (Map.Entry<MeKey, Long> e : grid.entries().entrySet()) {
                seen.add(e.getKey());
                out.add(new MePayloads.Entry(e.getKey().stack(1), e.getValue(), craftables.contains(e.getKey())));
                if (out.size() >= MePayloads.ListSync.PAGE) {
                    PacketDistributor.sendToPlayer(sp, new MePayloads.ListSync(containerId, first, out, info));
                    first = false;
                    out = new ArrayList<>();
                }
            }
            for (MeKey k : craftables) {
                if (!seen.contains(k)) {
                    out.add(new MePayloads.Entry(k.stack(1), 0, true));
                    if (out.size() >= MePayloads.ListSync.PAGE) {
                        PacketDistributor.sendToPlayer(sp, new MePayloads.ListSync(containerId, first, out, info));
                        first = false;
                        out = new ArrayList<>();
                    }
                }
            }
        }
        PacketDistributor.sendToPlayer(sp, new MePayloads.ListSync(containerId, first, out, info));
    }

    private CompoundTag info() {
        CompoundTag t = new CompoundTag();
        t.putBoolean("online", grid != null);
        t.putBoolean("settings", access != null && access.settingsPos() != null);
        if (grid != null) {
            t.putLong("used", grid.usedBytes());
            t.putLong("total", grid.totalBytes());
            t.putInt("types", grid.types());
            t.putString("controller", grid.controller().hostname());
        } else if (access != null) {
            t.putString("reason", access.reason());
            t.putString("detail", access.detail());
        }
        return t;
    }

    /** The grid the server uses for this menu right now (server only), or null. */
    @Nullable
    public MeGrid grid() {
        return grid;
    }

    // ------------------------------------------------------------------ clicks on the virtual list

    private static boolean flooded(ServerPlayer player) {
        long now = player.level().getGameTime();
        long[] w = FLOOD.computeIfAbsent(player.getUUID(), k -> new long[] {now, 0});
        if (now - w[0] >= 20 || now < w[0]) {
            w[0] = now;
            w[1] = 0;
        }
        if (FLOOD.size() > 1024) {
            FLOOD.clear();
        }
        return ++w[1] > MAX_CLICKS_PER_SECOND;
    }

    /** A click on the storage list (server). key = the entry clicked (empty = free space). */
    public void handleClick(ServerPlayer player, ItemStack keyStack, int action) {
        MeKey key = MeKey.of(keyStack);
        MeKey held = MeKey.of(getCarried());
        if (access == null || flooded(player) || !stillValid(player)) {
            resync(player, key, held);
            return;
        }
        MeGrid g = access.grid(player);
        if (g == null) {
            resync(player, key, held);
            return;
        }
        ItemStack carried = getCarried();
        switch (action) {
            case CLICK_LEFT -> {
                if (!carried.isEmpty()) {
                    setCarried(g.insert(carried, false));
                } else if (key != null) {
                    setCarried(g.extractStack(key, key.maxStackSize(), false));
                }
            }
            case CLICK_RIGHT -> {
                if (carried.isEmpty()) {
                    if (key != null) {
                        long avail = g.extract(key, key.maxStackSize(), true);
                        setCarried(g.extractStack(key, (int) ((avail + 1) / 2), false));
                    }
                } else if (key != null && key.matches(carried) && carried.getCount() < carried.getMaxStackSize()) {
                    ItemStack one = g.extractStack(key, 1, false);
                    if (!one.isEmpty()) {
                        carried.grow(one.getCount());
                        setCarried(carried);
                    }
                } else {
                    ItemStack rest = g.insert(carried.copyWithCount(1), false);
                    if (rest.isEmpty()) {
                        carried.shrink(1);
                        setCarried(carried);
                    }
                }
            }
            case CLICK_SHIFT -> {
                if (key != null) {
                    int room = io.github.horonet.net.device.NetPull.roomFor(player.getInventory(), key.view());
                    int n = Math.min(room, key.maxStackSize());
                    if (n > 0) {
                        ItemStack got = g.extractStack(key, n, false);
                        if (!got.isEmpty()) {
                            player.getInventory().add(got);
                            if (!got.isEmpty()) {
                                ItemStack rest = g.insert(got, false);
                                if (!rest.isEmpty()) {
                                    player.drop(rest, false);
                                }
                            }
                        }
                    }
                }
            }
            case CLICK_MIDDLE -> {
                if (key != null && MeHooks.craftable(g, key)) {
                    MeHooks.crafting().openCraftDialog(player, this, key);
                }
            }
            default -> { }
        }
        resync(player, key, held);
    }

    /**
     * The client predicts its own clicks, so it always gets the real cursor and the real counts back at once, also for a
     * click that changed nothing (rejected, storage full): vanilla would not send an unchanged cursor.
     */
    private void resync(ServerPlayer player, @Nullable MeKey clicked, @Nullable MeKey held) {
        player.connection.send(new ClientboundContainerSetSlotPacket(-1, incrementStateId(), -1, getCarried().copy()));
        if (clicked != null) {
            pending.add(clicked);
        }
        if (held != null) {
            pending.add(held);
        }
        lastFlush = Long.MIN_VALUE / 2;
        broadcastChanges();
    }

    @Override
    public void clicked(int slotId, int button, ClickType type, Player player) {
        super.clicked(slotId, button, type, player);
        lastFlush = Long.MIN_VALUE / 2; // a player's own click shows in the list right away, not 4 ticks later
    }

    // ------------------------------------------------------------------ crafting grid

    @Override
    public void slotsChanged(Container container) {
        if (crafting && container == craftSlots && inventory.player instanceof ServerPlayer sp) {
            updateResult(sp);
        }
        super.slotsChanged(container);
    }

    private void updateResult(ServerPlayer sp) {
        ServerLevel level = sp.serverLevel();
        CraftingInput input = craftSlots.asCraftInput();
        ItemStack out = ItemStack.EMPTY;
        Optional<RecipeHolder<CraftingRecipe>> recipe = level.getServer().getRecipeManager()
                .getRecipeFor(RecipeType.CRAFTING, input, level);
        if (recipe.isPresent() && resultSlots.setRecipeUsed(level, sp, recipe.get())) {
            ItemStack made = recipe.get().value().assemble(input, level.registryAccess());
            if (made.isItemEnabled(level.enabledFeatures())) {
                out = made;
            }
        }
        resultSlots.setItem(0, out);
        setRemoteSlot(RESULT, out);
        sp.connection.send(new ClientboundContainerSetSlotPacket(containerId, incrementStateId(), RESULT, out));
    }

    /** The result slot: after a shift-craft, empty grid slots are refilled from storage with what was there. */
    private final class RefillResultSlot extends ResultSlot {
        RefillResultSlot(Player player, TransientCraftingContainer grid, ResultContainer result, int index, int x, int y) {
            super(player, grid, result, index, x, y);
        }

        @Override
        public boolean isActive() {
            return !patternMode;
        }

        @Override
        public void onTake(Player player, ItemStack stack) {
            MeKey[] before = new MeKey[9];
            for (int i = 0; i < 9; i++) {
                before[i] = MeKey.of(craftSlots.getItem(i));
            }
            super.onTake(player, stack);
            boolean refill = refillNext;
            refillNext = false;
            if (!refill || !(player instanceof ServerPlayer sp) || access == null) {
                return;
            }
            MeGrid g = access.grid(sp);
            if (g == null) {
                return;
            }
            for (int i = 0; i < 9; i++) {
                if (before[i] != null && craftSlots.getItem(i).isEmpty()) {
                    ItemStack one = g.extractStack(before[i], 1, false);
                    if (!one.isEmpty()) {
                        craftSlots.setItem(i, one);
                    }
                }
            }
        }
    }

    /** Puts the crafting grid back into storage (whatever does not fit goes to the player). Server. */
    private void returnGrid(ServerPlayer player, @Nullable MeGrid g) {
        for (int i = 0; i < 9; i++) {
            ItemStack s = craftSlots.removeItemNoUpdate(i);
            if (s.isEmpty()) {
                continue;
            }
            ItemStack rest = g == null ? s : g.insert(s, false);
            if (!rest.isEmpty()) {
                player.getInventory().placeItemBackInInventory(rest);
            }
        }
        slotsChanged(craftSlots);
    }

    @Override
    public boolean clickMenuButton(Player player, int id) {
        if (!(player instanceof ServerPlayer sp) || access == null || !stillValid(player)) {
            return false;
        }
        if (id == BUTTON_CLEAR_GRID && crafting) {
            returnGrid(sp, access.grid(sp));
            return true;
        }
        if ((id == BUTTON_MODE_CRAFT || id == BUTTON_MODE_PATTERN) && crafting) {
            patternMode = id == BUTTON_MODE_PATTERN;
            return true;
        }
        if (id == BUTTON_CLEAR_PATTERN && crafting) {
            io.github.horonet.me.craft.PatternEncoding.clear(this);
            return true;
        }
        if (id == BUTTON_SETTINGS && access.settingsPos() != null
                && sp.level().isLoaded(access.settingsPos())
                && sp.level().getBlockEntity(access.settingsPos()) instanceof MeDeviceBlockEntity be
                && be.canConfigure(sp)) {
            io.github.horonet.net.DeviceUi.open(sp, be);
            return true;
        }
        return false;
    }

    /**
     * JEI / EMI recipe transfer: puts the grid back, then fills each of the 9 positions with the first accepted
     * item that storage or the player's inventory has (storage first). max = as many crafts as possible (up to a
     * stack), otherwise one.
     */
    public void handleFill(ServerPlayer player, List<List<ItemStack>> inputs, boolean max) {
        if (!crafting || access == null || flooded(player) || !stillValid(player)) {
            return;
        }
        MeGrid g = access.grid(player);
        returnGrid(player, g);
        MeKey[] chosen = new MeKey[9];
        Map<MeKey, Integer> uses = new HashMap<>();
        for (int i = 0; i < 9 && i < inputs.size(); i++) {
            for (ItemStack alt : inputs.get(i)) {
                MeKey k = MeKey.of(alt);
                if (k == null) {
                    continue;
                }
                int need = uses.getOrDefault(k, 0) + 1;
                if (available(player, g, k) >= need) {
                    chosen[i] = k;
                    uses.put(k, need);
                    break;
                }
            }
        }
        int sets = 1;
        if (max) {
            sets = 64;
            for (Map.Entry<MeKey, Integer> e : uses.entrySet()) {
                sets = (int) Math.min(sets, Math.min(e.getKey().maxStackSize(), available(player, g, e.getKey()) / e.getValue()));
            }
            sets = Math.max(1, sets);
        }
        for (int i = 0; i < 9; i++) {
            if (chosen[i] == null) {
                continue;
            }
            int got = 0;
            if (g != null) {
                got = (int) g.extract(chosen[i], sets, false);
            }
            if (got < sets) {
                got += takeFromInventory(player, chosen[i], sets - got);
            }
            if (got > 0) {
                craftSlots.setItem(i, chosen[i].stack(got));
            }
        }
        slotsChanged(craftSlots);
        broadcastChanges();
    }

    private static long available(ServerPlayer player, @Nullable MeGrid g, MeKey k) {
        // cached total, not a simulated extraction: up to 9 x 64 alternatives per fill would rescan every external
        // inventory each time; the real extraction below takes only what is there
        long n = g == null ? 0 : g.count(k);
        for (ItemStack s : player.getInventory().items) {
            if (k.matches(s)) {
                n += s.getCount();
            }
        }
        return n;
    }

    private static int takeFromInventory(ServerPlayer player, MeKey k, int n) {
        int got = 0;
        for (ItemStack s : player.getInventory().items) {
            if (got >= n) {
                break;
            }
            if (k.matches(s)) {
                int t = Math.min(n - got, s.getCount());
                s.shrink(t);
                got += t;
            }
        }
        return got;
    }

    // ------------------------------------------------------------------ shift-click

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        if (index < 0 || index >= slots.size()) {
            return ItemStack.EMPTY;
        }
        Slot slot = slots.get(index);
        if (!slot.hasItem()) {
            return ItemStack.EMPTY;
        }
        if (index < INV_END && crafting && patternMode) {
            // pattern mode: blank / encoded patterns go to their slot
            ItemStack in = slot.getItem();
            int to = io.github.horonet.me.craft.PatternEncoding.isBlank(in) ? PATTERN_IN
                    : io.github.horonet.me.craft.PatternEncoding.isEncoded(in) ? PATTERN_OUT : -1;
            if (to >= 0) {
                ItemStack copy = in.copy();
                if (!moveItemStackTo(in, to, to + 1, false)) {
                    return ItemStack.EMPTY;
                }
                slot.setChanged();
                return in.getCount() == copy.getCount() ? ItemStack.EMPTY : copy;
            }
        }
        if (index < INV_END) {
            // your inventory -> storage (server only; the client waits for the result)
            if (!(player instanceof ServerPlayer sp) || access == null) {
                return ItemStack.EMPTY;
            }
            MeGrid g = access.grid(sp);
            if (g == null) {
                return ItemStack.EMPTY;
            }
            ItemStack in = slot.getItem();
            ItemStack rest = g.insert(in, false);
            if (rest.getCount() != in.getCount()) {
                slot.set(rest);
                slot.setChanged();
            }
            return ItemStack.EMPTY;
        }
        ItemStack stack = slot.getItem();
        ItemStack copy = stack.copy();
        if (index == RESULT) {
            if (player instanceof ServerPlayer sp) {
                stack.getItem().onCraftedBy(stack, sp.level(), player);
            }
            if (!moveItemStackTo(stack, INV_START, INV_END, true)) {
                return ItemStack.EMPTY;
            }
            slot.onQuickCraft(stack, copy);
            refillNext = true;
        } else if (!moveItemStackTo(stack, INV_START, INV_END, false)) {
            return ItemStack.EMPTY;
        }
        if (stack.isEmpty()) {
            slot.setByPlayer(ItemStack.EMPTY);
        } else {
            slot.setChanged();
        }
        if (stack.getCount() == copy.getCount()) {
            refillNext = false;
            return ItemStack.EMPTY;
        }
        slot.onTake(player, stack);
        refillNext = false;
        if (index == RESULT) {
            player.drop(stack, false);
        }
        return copy;
    }

    @Override
    public boolean canTakeItemForPickAll(ItemStack stack, Slot slot) {
        return slot.container != resultSlots && super.canTakeItemForPickAll(stack, slot);
    }

    // ------------------------------------------------------------------ closing

    @Override
    public void removed(Player player) {
        super.removed(player);
        if (player instanceof ServerPlayer sp) {
            if (grid != null) {
                grid.removeListener(this);
            }
            if (crafting) {
                returnGrid(sp, access == null ? null : access.grid(sp));
                for (int i = 0; i < patternSlots.getContainerSize(); i++) {
                    ItemStack s = patternSlots.removeItemNoUpdate(i);
                    if (!s.isEmpty()) {
                        sp.getInventory().placeItemBackInInventory(s);
                    }
                }
                io.github.horonet.me.craft.PatternEncoding.forget(sp);
            }
            FLOOD.remove(sp.getUUID());
        }
    }
}
