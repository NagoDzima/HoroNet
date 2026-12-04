package io.github.horonet.server;

import io.github.horonet.Config;
import io.github.horonet.HoroNet;
import io.github.horonet.network.ActiveStatePayload;
import io.github.horonet.network.MenuSnapshot;
import io.github.horonet.network.MenuViewPayload;
import io.github.horonet.network.PinActionPayload;
import io.github.horonet.network.PinViewPayload;
import io.github.horonet.network.PullDonePayload;
import io.github.horonet.network.PullRequestPayload;
import io.github.horonet.network.SlotView;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.CompoundContainer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.AbstractFurnaceMenu;
import net.minecraft.world.inventory.FurnaceFuelSlot;
import net.minecraft.world.inventory.FurnaceResultSlot;
import net.minecraft.world.inventory.ResultSlot;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BrewingStandBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * Server side of the mod.
 * <ul>
 *   <li>Watches what every player has open and sends a snapshot to everyone who can see them (holograms).</li>
 *   <li>Remembers which block a menu was opened from, so it can be pinned.</li>
 *   <li>Keeps pinned menus alive, sends their live contents to the owner,
 *       and re-opens a pinned block when the owner clicks its window.</li>
 * </ul>
 * Only ONE menu is ever really open per player, exactly like vanilla; that is what keeps
 * JEI / EMI / Mouse Tweaks and other mods working.
 */
@EventBusSubscriber(modid = HoroNet.MODID)
public final class MenuTracker {
    /** Pseudo menu type used for the player's own inventory screen. */
    public static final ResourceLocation INVENTORY = ResourceLocation.fromNamespaceAndPath(HoroNet.MODID, "inventory");
    public static final ResourceLocation UNKNOWN = ResourceLocation.fromNamespaceAndPath(HoroNet.MODID, "unknown");

    private static final Map<UUID, State> STATES = new HashMap<>();

    private MenuTracker() {}

    private static final class Pin {
        final BlockPos pos;
        final net.minecraft.world.level.block.Block block;
        AbstractContainerMenu menu;
        ResourceLocation type;
        Component title;
        @Nullable MenuSnapshot last;

        Pin(BlockPos pos, net.minecraft.world.level.block.Block block, AbstractContainerMenu menu,
            ResourceLocation type, Component title) {
            this.pos = pos;
            this.block = block;
            this.menu = menu;
            this.type = type;
            this.title = title;
        }
    }

    private static final class State {
        // what is open right now
        int containerId = -1;
        ResourceLocation type = UNKNOWN;
        Component title = Component.empty();
        @Nullable BlockPos activePos;
        boolean inventoryScreen;

        // captured while a menu is being opened
        @Nullable Component pendingTitle;
        @Nullable BlockPos pendingPos;
        @Nullable BlockPos lastInteractPos;
        int lastInteractTick = -100;

        // hologram for other players
        boolean shown;
        List<MenuSnapshot> lastShared = List.of();

        // pins
        final LinkedHashMap<Long, Pin> pins = new LinkedHashMap<>();
        @Nullable ResourceKey<Level> pinDimension;

        // remote slot clicks per tick (flood protection)
        int clickTick = -1;
        int clicksThisTick;
        int lastPullTick = -100;

        // what the player's network holds, last sent (0 = nothing sent)
        int netHash;
        int netTick = -100;

        // last ActiveStatePayload sent to the owner
        boolean sentOnce;
        boolean sentPinnable;
        boolean sentPinned;
        long sentPinId = ActiveStatePayload.NO_PIN;
    }

    private static State state(ServerPlayer player) {
        return STATES.computeIfAbsent(player.getUUID(), id -> new State());
    }

    private static int now(ServerPlayer player) {
        return player.getServer() != null ? player.getServer().getTickCount() : player.tickCount;
    }

    // ---------------------------------------------------------------- hooks

    /** Called from the mixin right before a menu is opened: remembers its title and block. */
    public static void captureOpen(ServerPlayer player, @Nullable MenuProvider provider) {
        State st = state(player);
        if (provider != null) {
            st.pendingTitle = provider.getDisplayName();
        }
        boolean fromBlock = st.lastInteractPos != null && now(player) - st.lastInteractTick <= 1;
        st.pendingPos = fromBlock ? st.lastInteractPos : null;
    }

    public static void onInventoryScreen(ServerPlayer player, boolean open) {
        state(player).inventoryScreen = open;
        update(player);
    }

    public static void onPinAction(ServerPlayer player, int action, long pinId) {
        State st = state(player);
        update(player); // make sure activePos is current
        switch (action) {
            case PinActionPayload.TOGGLE_ACTIVE -> togglePin(player, st);
            case PinActionPayload.ACTIVATE -> activate(player, st, pinId);
            case PinActionPayload.UNPIN -> {
                if (st.pins.remove(pinId) != null) {
                    PacketDistributor.sendToPlayer(player, PinViewPayload.closed(pinId));
                }
            }
            default -> { }
        }
        update(player);
    }

    /**
     * A click on a slot of a pinned window that is not the open one: move items between that slot and the
     * cursor of the open window. Only for slots stored in a block (chest, furnace, barrel...): those keep
     * their items no matter which window is open. Anything else (crafting grid...) only exists while its
     * window is open, so there we just switch to that window instead.
     */
    public static void onPinSlot(ServerPlayer player, long pinId, int slotIndex, int button, boolean shift) {
        State st = state(player);
        update(player);
        if (!canUseRemote(player, st)) {
            return;
        }
        Pin pin = st.pins.get(pinId);
        if (pin == null || pin.pos.equals(st.activePos)) {
            return;
        }
        if (slotIndex < 0 || slotIndex >= pin.menu.slots.size()) {
            return;
        }
        Slot slot = pin.menu.getSlot(slotIndex);
        if (!isStoredInBlock(slot)) {
            activate(player, st, pinId);
            update(player);
            return;
        }
        if (!pinValid(player, pin, Config.SERVER.pinRange.get())) {
            return;
        }
        // simple flood protection: at most a few remote clicks per tick
        int now = now(player);
        if (st.clickTick != now) {
            st.clickTick = now;
            st.clicksThisTick = 0;
        }
        if (++st.clicksThisTick > 8) {
            return;
        }
        AbstractContainerMenu open = player.containerMenu;
        ItemStack carried = open.getCarried();

        if (shift) {
            // straight into the player's inventory
            if (!slot.hasItem() || !slot.mayPickup(player)) {
                return;
            }
            int fit = roomFor(player.getInventory(), slot.getItem());
            if (fit <= 0) {
                return;
            }
            ItemStack moved = slot.safeTake(Math.min(fit, slot.getItem().getCount()), Integer.MAX_VALUE, player);
            player.getInventory().add(moved);
            if (!moved.isEmpty()) {
                ItemStack rest = slot.safeInsert(moved);
                if (!rest.isEmpty()) {
                    player.drop(rest, false);
                }
            }
        } else if (carried.isEmpty()) {
            // pick up (right click: half)
            if (!slot.hasItem()) {
                return;
            }
            int count = slot.getItem().getCount();
            if (button == 1) {
                count = (count + 1) / 2;
            }
            open.setCarried(slot.safeTake(count, Integer.MAX_VALUE, player));
        } else if (slot.mayPlace(carried)) {
            ItemStack inSlot = slot.getItem();
            if (inSlot.isEmpty() || ItemStack.isSameItemSameComponents(inSlot, carried)) {
                // put down (right click: one)
                int n = button == 1 ? 1 : carried.getCount();
                open.setCarried(slot.safeInsert(carried, n));
            } else if (slot.mayPickup(player) && carried.getCount() <= slot.getMaxStackSize(carried)) {
                // swap (like vanilla doClick): only if the whole stack really came out
                ItemStack taken = slot.safeTake(inSlot.getCount(), Integer.MAX_VALUE, player);
                if (taken.isEmpty()) {
                    return;
                }
                if (slot.hasItem()) { // partial take: put it back, change nothing
                    slot.safeInsert(taken);
                    return;
                }
                slot.setByPlayer(carried);
                open.setCarried(taken);
            }
        } else if (ItemStack.isSameItemSameComponents(slot.getItem(), carried) && slot.mayPickup(player)) {
            // output slots (furnace result): add more of the same to the cursor
            int room = carried.getMaxStackSize() - carried.getCount();
            if (room > 0) {
                ItemStack taken = slot.safeTake(slot.getItem().getCount(), room, player);
                carried.grow(taken.getCount());
                open.setCarried(carried);
            }
        }
        open.broadcastChanges();
        update(player);
    }

    /**
     * JEI / EMI is about to fill a recipe and the player is missing ingredients: move just the missing ones
     * from pinned storages into the player's inventory (inventory first, then pins in pin order).
     * The normal JEI / EMI transfer runs afterwards on the client, so their own rules still apply.
     */
    public static void onPull(ServerPlayer player, int token, int sets, List<List<ItemStack>> inputs) {
        State st = state(player);
        List<Long> touched = new ArrayList<>();
        try {
            if (!Config.SERVER.allowIngredientPull.get() || inputs.isEmpty()
                    || inputs.size() > PullRequestPayload.MAX_INPUTS) {
                return;
            }
            int now = now(player);
            if (now - st.lastPullTick < 4) { // flood protection
                return;
            }
            st.lastPullTick = now;
            update(player);
            if (!canUseRemote(player, st)) {
                return;
            }
            sets = Mth.clamp(sets, 1, 64);

            // what the player already has: inventory + whatever already lies in the open window's input slots
            List<ItemStack> pool = new ArrayList<>();
            for (ItemStack s : player.getInventory().items) {
                if (!s.isEmpty()) {
                    pool.add(s.copy());
                }
            }
            for (Slot slot : player.containerMenu.slots) {
                if (!(slot.container instanceof Inventory) && slot.hasItem() && !isOutput(slot)) {
                    pool.add(slot.getItem().copy());
                }
            }
            int[] deficit = new int[inputs.size()];
            boolean any = false;
            for (int i = 0; i < inputs.size(); i++) {
                List<ItemStack> alts = inputs.get(i);
                if (alts.isEmpty()) {
                    continue;
                }
                int need = sets;
                for (ItemStack have : pool) {
                    if (need <= 0) {
                        break;
                    }
                    if (!have.isEmpty() && matches(alts, have)) {
                        int take = Math.min(need, have.getCount());
                        have.shrink(take);
                        need -= take;
                    }
                }
                deficit[i] = need;
                any |= need > 0;
            }
            if (!any) {
                return;
            }

            double range = Config.SERVER.pinRange.get();
            Inventory inv = player.getInventory();
            outer:
            for (Map.Entry<Long, Pin> e : st.pins.entrySet()) {
                Pin pin = e.getValue();
                if (pin.pos.equals(st.activePos) || !pinValid(player, pin, range)) {
                    continue;
                }
                boolean took = false;
                for (Slot slot : pin.menu.slots) {
                    if (!isPullSource(slot) || !slot.hasItem() || !slot.mayPickup(player)) {
                        continue;
                    }
                    for (int i = 0; i < deficit.length; i++) {
                        ItemStack it = slot.getItem();
                        if (it.isEmpty()) {
                            break;
                        }
                        if (deficit[i] <= 0 || !matches(inputs.get(i), it)) {
                            continue;
                        }
                        int fit = roomFor(inv, it);
                        if (fit <= 0) {
                            break outer; // inventory full
                        }
                        ItemStack taken = slot.safeTake(Math.min(fit, Math.min(deficit[i], it.getCount())),
                                Integer.MAX_VALUE, player);
                        int n = taken.getCount();
                        if (n == 0) {
                            continue;
                        }
                        inv.add(taken); // shrinks 'taken' by what fitted
                        int added = n - taken.getCount();
                        if (!taken.isEmpty()) { // inventory full: put the rest back
                            ItemStack rest = slot.safeInsert(taken);
                            if (!rest.isEmpty()) {
                                player.drop(rest, false);
                            }
                        }
                        deficit[i] -= added;
                        took |= added > 0;
                        if (added < n) {
                            if (took) {
                                touched.add(e.getKey());
                            }
                            break outer;
                        }
                    }
                }
                if (took) {
                    touched.add(e.getKey());
                }
            }
            pullFromNetwork(player, inputs, deficit, touched);
            boolean missing = false;
            for (int d : deficit) {
                missing |= d > 0;
            }
            if (missing && touched.isEmpty()) {
                io.github.horonet.lan.NetPull.explain(player);
            }
            if (!touched.isEmpty()) {
                player.containerMenu.broadcastChanges();
                if (player.containerMenu != player.inventoryMenu) {
                    player.inventoryMenu.broadcastChanges();
                }
                update(player);
            }
        } finally {
            // always answer, so the client can go on with the normal JEI / EMI fill
            PacketDistributor.sendToPlayer(player, new PullDonePayload(token, touched));
        }
    }

    /**
     * After the pinned windows: the storages of the HoroNet network the player stands in (if they may use it),
     * through each storage's own extract, never more than fits into the inventory.
     */
    private static void pullFromNetwork(ServerPlayer player, List<List<ItemStack>> inputs, int[] deficit,
                                        List<Long> touched) {
        boolean any = false;
        for (int d : deficit) {
            any |= d > 0;
        }
        io.github.horonet.lan.RouterBlockEntity net = any ? io.github.horonet.lan.NetPull.networkOf(player) : null;
        if (net == null) {
            return;
        }
        Inventory inv = player.getInventory();
        List<Long> ids = new ArrayList<>();
        List<net.neoforged.neoforge.items.IItemHandler> sources = io.github.horonet.lan.NetPull.sources(player, net, ids);
        for (int hi = 0; hi < sources.size(); hi++) {
            net.neoforged.neoforge.items.IItemHandler h = sources.get(hi);
            boolean took = false;
            for (int slot = 0; slot < h.getSlots(); slot++) {
                for (int i = 0; i < deficit.length; i++) {
                    ItemStack it = h.getStackInSlot(slot);
                    if (it.isEmpty()) {
                        break;
                    }
                    if (deficit[i] <= 0 || !matches(inputs.get(i), it)) {
                        continue;
                    }
                    int fit = io.github.horonet.lan.NetPull.roomFor(inv, it);
                    if (fit <= 0) {
                        if (took) {
                            touched.add(ids.get(hi));
                        }
                        return; // inventory full
                    }
                    ItemStack out = h.extractItem(slot, Math.min(fit, Math.min(deficit[i], it.getCount())), false);
                    int n = out.getCount();
                    if (n == 0) {
                        continue;
                    }
                    inv.add(out);
                    int added = n - out.getCount();
                    if (!out.isEmpty()) {
                        ItemStack rest = h.insertItem(slot, out, false);
                        if (!rest.isEmpty()) {
                            player.drop(rest, false);
                        }
                    }
                    deficit[i] -= added;
                    took |= added > 0;
                }
            }
            if (took) {
                touched.add(ids.get(hi));
            }
        }
    }

    /** Does this item fit one of the accepted alternatives? Components only matter if the recipe asks for them. */
    private static boolean matches(List<ItemStack> alts, ItemStack stack) {
        for (ItemStack alt : alts) {
            if (alt.is(stack.getItem())
                    && (alt.getComponentsPatch().isEmpty() || ItemStack.isSameItemSameComponents(alt, stack))) {
                return true;
            }
        }
        return false;
    }

    private static boolean isOutput(Slot slot) {
        return slot instanceof ResultSlot || slot instanceof FurnaceResultSlot;
    }

    /** Plain storage slots only: chests, barrels, shulkers... never furnace fuel / outputs or brewing stands. */
    private static boolean isPullSource(Slot slot) {
        return isStoredInBlock(slot)
                && !isOutput(slot) && !(slot instanceof FurnaceFuelSlot)
                && !(slot.container instanceof AbstractFurnaceBlockEntity)
                && !(slot.container instanceof BrewingStandBlockEntity);
    }

    private static boolean same(List<MenuSnapshot> a, List<MenuSnapshot> b) {
        if (a.size() != b.size()) {
            return false;
        }
        for (int i = 0; i < a.size(); i++) {
            if (!a.get(i).sameAs(b.get(i))) {
                return false;
            }
        }
        return true;
    }

    private static MenuSnapshot withoutPlayerInventory(MenuSnapshot snap) {
        List<SlotView> slots = new ArrayList<>();
        for (SlotView s : snap.slots()) {
            if (!s.playerInv()) {
                slots.add(s);
            }
        }
        return new MenuSnapshot(snap.type(), snap.title(), slots, snap.burn(), snap.lit());
    }

    /**
     * Our own validity check instead of the menu's stillValid(): vanilla only allows about 8 blocks,
     * which silently dropped pins when you went to a chest further away.
     * The block must still be the same block, its chunk loaded, its storage not removed, and within range.
     */
    private static boolean pinValid(ServerPlayer player, Pin pin, double range) {
        Level level = player.level();
        if (!level.isLoaded(pin.pos) || !level.getBlockState(pin.pos).is(pin.block)) {
            return false;
        }
        if (player.distanceToSqr(Vec3.atCenterOf(pin.pos)) > range * range) {
            return false;
        }
        for (Slot slot : pin.menu.slots) {
            if (slot.container instanceof BlockEntity be
                    && (be.isRemoved() || level.getBlockEntity(be.getBlockPos()) != be)) {
                return false;
            }
            if (slot.container instanceof CompoundContainer cc && !compoundIntact(level, pin.pos, cc)) {
                return false;
            }
        }
        return true;
    }

    /** A double chest stays valid only while both halves are the very same block entities it was built from. */
    private static boolean compoundIntact(Level level, BlockPos pos, CompoundContainer cc) {
        BlockState state = level.getBlockState(pos);
        if (!(level.getBlockEntity(pos) instanceof net.minecraft.world.Container self) || !cc.contains(self)) {
            return false;
        }
        if (!state.hasProperty(net.minecraft.world.level.block.ChestBlock.TYPE)) {
            return true; // some other mod's compound storage: the half we know is still there
        }
        if (state.getValue(net.minecraft.world.level.block.ChestBlock.TYPE)
                == net.minecraft.world.level.block.state.properties.ChestType.SINGLE) {
            return false; // was double, is single now
        }
        BlockPos other = pos.relative(net.minecraft.world.level.block.ChestBlock.getConnectedDirection(state));
        return level.getBlockEntity(other) instanceof net.minecraft.world.Container half && cc.contains(half);
    }

    /** Remote clicks / pulls only for a living, non-spectator player whose screen really is open. */
    private static boolean canUseRemote(ServerPlayer player, State st) {
        if (player.isSpectator() || !player.isAlive()) {
            return false;
        }
        return player.containerMenu != player.inventoryMenu || st.inventoryScreen;
    }

    /** How many of this item the player's main inventory can still take. */
    private static int roomFor(Inventory inv, ItemStack stack) {
        int room = 0;
        int max = Math.min(stack.getMaxStackSize(), inv.getMaxStackSize());
        for (ItemStack s : inv.items) {
            if (s.isEmpty()) {
                room += max;
            } else if (ItemStack.isSameItemSameComponents(s, stack)) {
                room += Math.max(0, Math.min(max, s.getMaxStackSize()) - s.getCount());
            }
        }
        return room;
    }

    private static boolean isStoredInBlock(Slot slot) {
        return !(slot.container instanceof Inventory)
                && (slot.container instanceof BlockEntity || slot.container instanceof CompoundContainer);
    }

    // ---------------------------------------------------------------- events

    @SubscribeEvent
    public static void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            State st = state(player);
            st.lastInteractPos = event.getPos().immutable();
            st.lastInteractTick = now(player);
        }
    }

    @SubscribeEvent
    public static void onPlayerTick(PlayerTickEvent.Post event) {
        if (event.getEntity() instanceof ServerPlayer player
                && player.tickCount % Config.SERVER.updateInterval.get() == 0) {
            update(player);
        }
    }

    @SubscribeEvent
    public static void onStartTracking(PlayerEvent.StartTracking event) {
        if (event.getTarget() instanceof ServerPlayer target && event.getEntity() instanceof ServerPlayer watcher) {
            State st = STATES.get(target.getUUID());
            if (st != null && st.shown && !st.lastShared.isEmpty()) {
                PacketDistributor.sendToPlayer(watcher, new MenuViewPayload(target.getId(), true, st.lastShared));
            }
        }
    }

    @SubscribeEvent
    public static void onChangeDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            clearPins(player, state(player));
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        STATES.remove(event.getEntity().getUUID());
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        STATES.clear();
    }

    // ---------------------------------------------------------------- main loop

    private static void update(ServerPlayer player) {
        State st = state(player);
        AbstractContainerMenu menu = player.containerMenu;
        boolean isInventory = menu == player.inventoryMenu;
        if (!isInventory) {
            st.inventoryScreen = false; // the inventory screen was replaced by another menu
        }

        // 1) detect a newly opened menu
        ResourceLocation type = isInventory ? INVENTORY : menuTypeId(menu);
        if (st.containerId != menu.containerId || !type.equals(st.type)) {
            st.containerId = menu.containerId;
            st.type = type;
            st.title = isInventory || st.pendingTitle == null ? Component.empty() : st.pendingTitle;
            st.activePos = isInventory || menu instanceof io.github.horonet.terminal.ManagerMenu
                    ? null : st.pendingPos;
            st.pendingTitle = null;
            st.pendingPos = null;
            st.sentOnce = false; // the client forgets the pin state whenever a screen opens: always resend
            st.netTick = -100; // a new screen: tell it at once what the network holds
            if (st.activePos != null) {
                Pin pin = st.pins.get(st.activePos.asLong());
                if (pin != null) { // re-opened a pinned block: follow the fresh menu object
                    pin.menu = menu;
                    pin.type = type;
                    pin.title = st.title;
                }
            }
        }

        // 2) pinned windows of this player (first, the hologram below shows them too)
        updatePins(player, st);

        // 3) hologram for other players: the open window first, then the pinned ones
        // The open window is shared unless it is your own inventory (privacy, off by default);
        // pinned windows are shared whenever some screen is open.
        boolean screenOpen = !isInventory || st.inventoryScreen;
        boolean shareActive = !isInventory
                ? Config.SERVER.shareContainers.get() && !(menu instanceof io.github.horonet.terminal.ManagerMenu)
                : Config.SERVER.shareInventoryScreen.get();
        boolean sharePins = Config.SERVER.sharePinnedWindows.get() && !st.pins.isEmpty();
        boolean show = !player.isSpectator() && screenOpen && (shareActive || sharePins);
        if (!show) {
            if (st.shown) {
                st.shown = false;
                st.lastShared = List.of();
                PacketDistributor.sendToPlayersTrackingEntity(player, MenuViewPayload.closed(player.getId()));
            }
        } else {
            // your inventory slots stay private unless you share the inventory screen itself
            boolean hide = Config.SERVER.hidePlayerInventorySlots.get() || !Config.SERVER.shareInventoryScreen.get();
            List<MenuSnapshot> shared = new ArrayList<>();
            if (shareActive) {
                shared.add(snapshot(menu, type, st.title, hide));
            }
            if (sharePins) {
                for (Pin pin : st.pins.values()) {
                    if (shared.size() >= 12) { // rows of 3: more than 12 would get too small to read
                        break;
                    }
                    if (!pin.pos.equals(st.activePos) && pin.last != null) {
                        shared.add(hide ? withoutPlayerInventory(pin.last) : pin.last);
                    }
                }
            }
            if (shared.isEmpty()) {
                if (st.shown) {
                    st.shown = false;
                    st.lastShared = List.of();
                    PacketDistributor.sendToPlayersTrackingEntity(player, MenuViewPayload.closed(player.getId()));
                }
            } else if (!st.shown || !same(shared, st.lastShared)) {
                st.shown = true;
                st.lastShared = shared;
                PacketDistributor.sendToPlayersTrackingEntity(player,
                        new MenuViewPayload(player.getId(), true, shared));
            }
        }

        // 4) what the player's network holds, while a screen is open (for recipe fill)
        if (screenOpen) {
            int t = now(player);
            if (t - st.netTick >= 40) {
                st.netTick = t;
                st.netHash = io.github.horonet.lan.NetPull.sendSummary(player, st.netHash == 0 ? -1 : st.netHash);
            }
        } else if (st.netHash != 0) {
            st.netHash = 0;
            PacketDistributor.sendToPlayer(player, io.github.horonet.network.NetworkItemsPayload.empty());
        }

        // 5) tell the owner whether the current GUI can be pinned
        boolean pinnable = st.activePos != null && !isInventory && pinnableBlock(player, st.activePos);
        long pinId = pinnable ? st.activePos.asLong() : ActiveStatePayload.NO_PIN;
        boolean pinned = pinnable && st.pins.containsKey(pinId);
        if (!st.sentOnce || st.sentPinnable != pinnable || st.sentPinned != pinned || st.sentPinId != pinId) {
            st.sentOnce = true;
            st.sentPinnable = pinnable;
            st.sentPinned = pinned;
            st.sentPinId = pinId;
            PacketDistributor.sendToPlayer(player, new ActiveStatePayload(pinnable, pinned, pinId, menu.containerId));
        }
    }

    // ---------------------------------------------------------------- pins

    /** Pinning from the window is for vanilla blocks; modded ones go through a Window Manager (config). */
    private static boolean pinnableBlock(ServerPlayer player, BlockPos pos) {
        if (!Config.SERVER.vanillaPinsOnly.get()) {
            return true;
        }
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(player.level().getBlockState(pos).getBlock());
        return "minecraft".equals(id.getNamespace());
    }

    private static void togglePin(ServerPlayer player, State st) {
        if (st.activePos == null || player.containerMenu == player.inventoryMenu
                || !pinnableBlock(player, st.activePos)) {
            return;
        }
        long id = st.activePos.asLong();
        if (st.pins.remove(id) != null) {
            PacketDistributor.sendToPlayer(player, PinViewPayload.closed(id));
            return;
        }
        if (st.pins.size() >= Config.SERVER.maxPins.get()) {
            tell(player, Component.translatable("horonet.msg.max_pins", Config.SERVER.maxPins.get()));
            return;
        }
        st.pinDimension = player.level().dimension();
        st.pins.put(id, new Pin(st.activePos, player.level().getBlockState(st.activePos).getBlock(),
                player.containerMenu, st.type, st.title));
    }

    /** Re-opens the pinned block as if the player right-clicked it with an empty hand. */
    private static void activate(ServerPlayer player, State st, long pinId) {
        Pin pin = st.pins.get(pinId);
        if (pin == null) {
            return;
        }
        if (pin.pos.equals(st.activePos) && player.containerMenu != player.inventoryMenu) {
            return; // already the active one
        }
        ServerLevel level = player.serverLevel();
        if (!pinValid(player, pin, Config.SERVER.pinRange.get()) || !player.canInteractWithBlock(pin.pos, 4.0)) {
            // vanilla closes block menus beyond reach on the next tick: refuse instead of flickering
            tell(player, Component.translatable("horonet.msg.unreachable", pinName(pin)));
            return;
        }
        BlockState blockState = level.getBlockState(pin.pos);
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(pin.pos), Direction.UP, pin.pos, false);

        st.lastInteractPos = pin.pos;
        st.lastInteractTick = now(player);

        ItemInteractionResult itemResult = blockState.useItemOn(ItemStack.EMPTY, level, player,
                InteractionHand.MAIN_HAND, hit);
        if (itemResult == ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION) {
            blockState.useWithoutItem(level, player, hit);
        }
    }

    private static void updatePins(ServerPlayer player, State st) {
        if (st.pins.isEmpty()) {
            return;
        }
        if (st.pinDimension != null && !player.level().dimension().equals(st.pinDimension)) {
            clearPins(player, st);
            return;
        }
        double range = Config.SERVER.pinRange.get();
        Iterator<Pin> it = st.pins.values().iterator();
        while (it.hasNext()) {
            Pin pin = it.next();
            if (!pinValid(player, pin, range)) {
                it.remove();
                PacketDistributor.sendToPlayer(player, PinViewPayload.closed(pin.pos.asLong()));
                boolean far = player.level().isLoaded(pin.pos) && player.level().getBlockState(pin.pos).is(pin.block);
                tell(player, Component.translatable(far ? "horonet.msg.too_far" : "horonet.msg.block_gone",
                        pinName(pin)));
                continue;
            }
            MenuSnapshot snap = snapshot(pin.menu, pin.type, pin.title, false);
            if (pin.last == null || !snap.sameAs(pin.last)) {
                pin.last = snap;
                PacketDistributor.sendToPlayer(player, new PinViewPayload(pin.pos.asLong(), true, snap));
            }
        }
    }

    /** Short message above the hotbar (translated on the client, so no protocol change). */
    private static void tell(ServerPlayer player, Component message) {
        player.displayClientMessage(message, true);
    }

    private static Component pinName(Pin pin) {
        return pin.title != null && !pin.title.getString().isEmpty() ? pin.title : pin.block.getName();
    }

    private static void clearPins(ServerPlayer player, State st) {
        if (!st.pins.isEmpty()) {
            tell(player, Component.translatable("horonet.msg.dimension"));
        }
        for (Long id : st.pins.keySet()) {
            PacketDistributor.sendToPlayer(player, PinViewPayload.closed(id));
        }
        st.pins.clear();
        st.pinDimension = null;
    }

    // ---------------------------------------------------------------- snapshots

    private static ResourceLocation menuTypeId(AbstractContainerMenu menu) {
        if (menu instanceof InventoryMenu) {
            return INVENTORY;
        }
        try {
            MenuType<?> type = menu.getType();
            ResourceLocation id = BuiltInRegistries.MENU.getKey(type);
            return id != null ? id : UNKNOWN;
        } catch (UnsupportedOperationException e) { // menus without a registered type
            return UNKNOWN;
        }
    }

    private static MenuSnapshot snapshot(AbstractContainerMenu menu, ResourceLocation type, Component title,
                                         boolean hidePlayerInventory) {
        List<SlotView> out = new ArrayList<>(menu.slots.size());
        for (Slot slot : menu.slots) {
            // Some mods park hidden slots far off-screen; skip those.
            if (!slot.isActive() || slot.x < -40 || slot.y < -40 || slot.x > 600 || slot.y > 600) {
                continue;
            }
            boolean playerInv = slot.container instanceof Inventory;
            if (playerInv && hidePlayerInventory) {
                continue;
            }
            out.add(new SlotView(slot.index, slot.x, slot.y, playerInv, isStoredInBlock(slot), slot.getItem().copy()));
            if (out.size() >= 1024) {
                break;
            }
        }

        float burn = -1f;
        float lit = -1f;
        if (menu instanceof AbstractFurnaceMenu furnace) {
            // quantised to what the GUI can actually show, so we only resend on visible changes
            burn = Mth.ceil(furnace.getBurnProgress() * 24f) / 24f;
            lit = furnace.isLit() ? Mth.ceil(furnace.getLitProgress() * 13f) / 13f : -1f;
        }
        return new MenuSnapshot(type, title, out, burn, lit);
    }
}
