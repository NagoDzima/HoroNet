package io.github.horonet.terminal;

import io.github.horonet.Config;
import io.github.horonet.net.DeviceUi;
import io.github.horonet.net.Kind;
import io.github.horonet.net.NetHost;
import io.github.horonet.net.Proto;
import io.github.horonet.net.device.StorageInterfaceBlockEntity;
import io.github.horonet.net.engine.HostStatus;
import io.github.horonet.net.engine.NetEngine;
import io.github.horonet.net.engine.Resolution;
import java.util.Set;
import net.minecraft.core.registries.BuiltInRegistries;
import java.util.ArrayList;
import java.util.List;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.ItemStackHandler;

/**
 * The Network Terminal's menu: the real slots of the inventories behind the storage interfaces the terminal
 * reaches with STORAGE (auto-discovered in its broadcast domain + mapped by IP / DNS name), then the player's
 * 36 slots. That is what lets you use several storages at once without switching:
 * vanilla only ever has one menu open, and this is it. Machines show the item slots they expose.
 */
public class ManagerMenu extends AbstractContainerMenu {
    /** At most this many slots of one device are shown (enough for the biggest Iron Chests: 108). */
    public static final int MAX_SLOTS_PER_LINK = 216;
    public static final int BUTTON_BIND = 0;
    public static final int BUTTON_SETTINGS = 1;
    public static final int BUTTON_FOCUS = 100;
    public static final int BUTTON_FOCUS_NONE = 99;
    /** Extra distance before an open terminal closes, so stepping back a little does not close it. */
    public static final double CLOSE_MARGIN = 2.0;

    /** What the screen needs to know about one device. side / rank are edited by the screen. */
    public static final class LinkInfo {
        public final BlockPos pos;
        public final ResourceLocation block;
        /** Its DNS name, or its address when the network has no DNS server. */
        public final String label;
        public final int start;
        public final int count;
        public final boolean placeable;
        /** Backed by a real vanilla container ({@link DeviceSlot}); otherwise by its item handler ({@link ManagerSlot}). */
        public final boolean vanilla;
        public int side;
        public int rank;

        /** Server only: the container found when the terminal was opened. */
        @Nullable DeviceSlot.Resolved resolved;

        LinkInfo(BlockPos pos, ResourceLocation block, String label, int start, int count, boolean placeable,
                 boolean vanilla, int side, int rank) {
            this.pos = pos;
            this.block = block;
            this.label = label;
            this.start = start;
            this.count = count;
            this.placeable = placeable;
            this.vanilla = vanilla;
            this.side = side;
            this.rank = rank;
        }
    }

    /** The terminal block. */
    public final BlockPos managerPos;
    public final List<LinkInfo> links;
    public final int playerStart;
    public final String ssid;
    private final int revision;
    @Nullable private final TerminalBlockEntity terminalBe;
    /** Per link: its item handler, or null for a vanilla container (DeviceSlot). */
    private final List<IItemHandler> handlers = new ArrayList<>();
    /** The device shown in the main window (shift-click from your inventory goes there first). */
    private int focus;

    // ------------------------------------------------------------------ opening

    /** Opens a terminal for a player (server): the storages it reaches over the network. */
    public static void open(ServerPlayer player, BlockPos terminal) {
        ServerLevel level = (ServerLevel) player.level();
        if (!level.isLoaded(terminal) || !(level.getBlockEntity(terminal) instanceof TerminalBlockEntity tbe)) {
            return;
        }
        NetEngine engine = NetEngine.of(level);
        HostStatus st = engine.status(tbe);
        if (!st.usable()) {
            player.displayClientMessage(Component.translatable("horonet.terminal.offline",
                    Component.translatable(st.reason().isEmpty() ? "horonet.net.unreachable.no_ip" : st.reason())), true);
            return;
        }
        List<StorageInterfaceBlockEntity> storages = storages(engine, tbe);
        if (storages.isEmpty()) {
            player.displayClientMessage(Component.translatable("horonet.terminal.no_storage"), true);
        }
        List<LinkInfo> infos = describe(level, tbe, storages);
        int revision = 0;
        String title = tbe.hostname();
        player.openMenu(new SimpleMenuProvider(
                        (id, inv, p) -> new ManagerMenu(id, inv, terminal, tbe, infos, revision, title),
                        Component.translatable("block.horonet.terminal")),
                buf -> write(buf, terminal, revision, title, infos));
    }

    /** Local storage interfaces (same broadcast domain) plus the mapped ones, all reachable with STORAGE. */
    private static List<StorageInterfaceBlockEntity> storages(NetEngine engine, TerminalBlockEntity tbe) {
        int max = Config.SERVER.terminalMaxDevices.get();
        List<StorageInterfaceBlockEntity> out = new ArrayList<>();
        for (NetHost h : engine.discover(tbe, Proto.STORAGE, Set.of(Kind.STORAGE_INTERFACE))) {
            if (out.size() < max && h.device() instanceof StorageInterfaceBlockEntity si && !out.contains(si)) {
                out.add(si);
            }
        }
        if (tbe.terminal != null) {
            for (String target : List.copyOf(tbe.terminal.mapped)) {
                if (out.size() >= max) {
                    break;
                }
                Resolution r = engine.resolve(tbe, target);
                NetHost h = r.ok() ? engine.findByIp(tbe, r.ip()) : null;
                if (h != null && h.device() instanceof StorageInterfaceBlockEntity si && !out.contains(si)
                        && engine.reach(tbe, si, Proto.STORAGE)) {
                    out.add(si);
                }
            }
        }
        return out;
    }

    private static List<LinkInfo> describe(ServerLevel level, TerminalBlockEntity tbe,
                                           List<StorageInterfaceBlockEntity> storages) {
        List<LinkInfo> out = new ArrayList<>();
        int start = 0;
        for (StorageInterfaceBlockEntity si : storages) {
            if (out.size() >= 64) {
                break; // the client reads at most 64; never let the two disagree
            }
            BlockPos inv = si.inventoryPos();
            if (!level.isLoaded(inv)) {
                continue;
            }
            DeviceSlot.Resolved res = DeviceSlot.resolve(level, inv);
            int count = Math.min(MAX_SLOTS_PER_LINK, res != null ? res.container().getContainerSize()
                    : LinkedHandler.slotsOf(level, inv));
            ResourceLocation block = BuiltInRegistries.BLOCK.getKey(level.getBlockState(inv).getBlock());
            int[] place = tbe.layout(inv);
            String label = si.hostname();
            LinkInfo info = new LinkInfo(inv, block, label.length() > 32 ? label.substring(0, 32) : label, start, count,
                    res != null || LinkedHandler.modifiable(level, inv), res != null, place[0], place[1]);
            info.resolved = res;
            out.add(info);
            start += count;
        }
        return out;
    }

    private static void write(RegistryFriendlyByteBuf buf, BlockPos terminal, int revision, String ssid,
                              List<LinkInfo> infos) {
        buf.writeBlockPos(terminal);
        buf.writeVarInt(revision);
        buf.writeUtf(ssid, 32);
        buf.writeVarInt(infos.size());
        for (LinkInfo l : infos) {
            buf.writeBlockPos(l.pos);
            buf.writeResourceLocation(l.block);
            buf.writeUtf(l.label, 32);
            buf.writeVarInt(l.count);
            buf.writeBoolean(l.placeable);
            buf.writeBoolean(l.vanilla);
            buf.writeVarInt(l.side);
            buf.writeVarInt(l.rank);
        }
    }

    // ------------------------------------------------------------------ construction

    /** Server side: slots backed by the network's devices. */
    private ManagerMenu(int id, Inventory inv, BlockPos terminal, TerminalBlockEntity tbe, List<LinkInfo> infos,
                        int revision, String ssid) {
        super(HoroRegistry.MANAGER_MENU.get(), id);
        this.managerPos = terminal;
        this.links = infos;
        this.revision = revision;
        this.terminalBe = tbe;
        this.ssid = ssid;
        ServerLevel level = (ServerLevel) tbe.getLevel();
        for (int li = 0; li < infos.size(); li++) {
            LinkInfo l = infos.get(li);
            if (l.vanilla) {
                // the real container, so vanilla click handling and other mods' slot / container rules apply
                DeviceSlot.Resolved res = l.resolved;
                l.resolved = null;
                Container c;
                DeviceSlot.Live live;
                if (res != null && res.container().getContainerSize() >= l.count && res.live().alive()) {
                    c = res.container();
                    live = res.live();
                } else {
                    c = new SimpleContainer(Math.max(1, l.count));
                    live = DeviceSlot.Live.DEAD;
                }
                handlers.add(null);
                for (int i = 0; i < l.count; i++) {
                    addSlot(new DeviceSlot(c, i, li, live));
                }
                continue;
            }
            IItemHandler h = new LinkedHandler(level, l.pos, l.count);
            handlers.add(h);
            for (int i = 0; i < l.count; i++) {
                addSlot(new ManagerSlot(h, i, li, l.placeable));
            }
        }
        this.playerStart = slots.size();
        addPlayerSlots(inv);
    }

    /** Client side: the same slots, backed by plain storage the server keeps in sync. */
    public ManagerMenu(int id, Inventory inv, RegistryFriendlyByteBuf buf) {
        super(HoroRegistry.MANAGER_MENU.get(), id);
        this.managerPos = buf.readBlockPos();
        this.revision = buf.readVarInt();
        this.ssid = buf.readUtf(32);
        int n = Math.min(64, buf.readVarInt());
        this.links = new ArrayList<>(n);
        this.terminalBe = null;
        int start = 0;
        for (int li = 0; li < n; li++) {
            BlockPos pos = buf.readBlockPos();
            ResourceLocation block = buf.readResourceLocation();
            String label = buf.readUtf(32);
            int count = Math.min(MAX_SLOTS_PER_LINK, buf.readVarInt());
            boolean placeable = buf.readBoolean();
            boolean vanilla = buf.readBoolean();
            int side = buf.readVarInt();
            int rank = buf.readVarInt();
            links.add(new LinkInfo(pos, block, label, start, count, placeable, vanilla, side, rank));
            if (vanilla) {
                // one container object per device, so client sorting mods treat each device as its own inventory
                SimpleContainer c = new SimpleContainer(Math.max(1, count));
                handlers.add(null);
                for (int i = 0; i < count; i++) {
                    addSlot(new DeviceSlot(c, i, li, null));
                }
            } else {
                IItemHandler h = new ItemStackHandler(count);
                handlers.add(h);
                for (int i = 0; i < count; i++) {
                    addSlot(new ManagerSlot(h, i, li, placeable));
                }
            }
            start += count;
        }
        this.playerStart = slots.size();
        addPlayerSlots(inv);
    }

    private void addPlayerSlots(Inventory inv) {
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 9; col++) {
                addSlot(new Slot(inv, col + row * 9 + 9, 0, 0));
            }
        }
        for (int col = 0; col < 9; col++) {
            addSlot(new Slot(inv, col, 0, 0));
        }
    }

    // ------------------------------------------------------------------ behaviour

    @Override
    public boolean stillValid(Player player) {
        if (terminalBe == null) {
            return true; // client
        }
        // Network changes do not close the terminal: its slots read the storages live (a removed one is just
        // empty), and reopening shows the new set.
        if (terminalBe.isRemoved() || terminalBe.getLevel() != player.level()
                || !player.level().isLoaded(managerPos) || player.level().getBlockEntity(managerPos) != terminalBe) {
            return false;
        }
        double range = Config.SERVER.openRange.get() + CLOSE_MARGIN;
        return player.distanceToSqr(Vec3.atCenterOf(managerPos)) <= range * range;
    }

    /** Buttons: 0 = use as my inventory; 1 = the terminal's network settings; 99 / 100 + n = which device is in the main window. */
    @Override
    public boolean clickMenuButton(Player player, int id) {
        if (id == BUTTON_BIND && player instanceof ServerPlayer sp) {
            Binding.toggle(sp, managerPos);
            return true;
        }
        if (id == BUTTON_SETTINGS && player instanceof ServerPlayer sp && terminalBe != null) {
            DeviceUi.open(sp, terminalBe); // the terminal's own network settings
            return true;
        }
        if (id == BUTTON_FOCUS_NONE) {
            focus = -1;
            return true;
        }
        if (id >= BUTTON_FOCUS && id < BUTTON_FOCUS + links.size()) {
            focus = id - BUTTON_FOCUS;
            return true;
        }
        return false;
    }

    /** The layout the player arranged (server): saved per storage in the terminal. */
    public void applyLayout(Player player, List<Integer> sides, List<Integer> ranks) {
        if (terminalBe == null || !stillValid(player) || sides.size() != links.size() || ranks.size() != links.size()) {
            return;
        }
        List<Long> positions = new ArrayList<>(links.size());
        List<Integer> s = new ArrayList<>(sides.size());
        List<Integer> r = new ArrayList<>(ranks.size());
        for (int i = 0; i < links.size(); i++) {
            int side = sides.get(i);
            positions.add(links.get(i).pos.asLong());
            s.add(side == TerminalBlockEntity.LEFT || side == TerminalBlockEntity.RIGHT ? side : TerminalBlockEntity.TABS);
            r.add(Math.max(0, Math.min(255, ranks.get(i))));
        }
        terminalBe.applyLayout(positions, s, r);
        for (int i = 0; i < links.size(); i++) {
            links.get(i).side = s.get(i);
            links.get(i).rank = r.get(i);
        }
    }

    // ------------------------------------------------------------------ clicks on linked slots

    /**
     * Slots of plain containers ({@link DeviceSlot}) are left to vanilla, exactly like a chest menu.
     * Every click on a slot of any other linked block goes through the storage's own insert / extract, never through
     * vanilla's direct slot writes (which skip a machine's rules and, for storages that cannot be written
     * directly, could duplicate or delete items). Your own inventory slots stay fully vanilla.
     */
    @Override
    public void clicked(int index, int button, ClickType type, Player player) {
        if (index >= 0 && index < playerStart && slots.get(index) instanceof ManagerSlot ms) {
            switch (type) {
                case PICKUP -> pickup(ms, button, player);
                case SWAP -> swap(ms, button, player);
                case THROW -> {
                    if (getCarried().isEmpty()) {
                        int n = button == 0 ? 1 : ms.getItem().getMaxStackSize();
                        ItemStack out = ms.getItemHandler().extractItem(ms.getSlotIndex(), n, false);
                        if (!out.isEmpty()) {
                            player.drop(out, true);
                        }
                    }
                }
                case QUICK_MOVE, CLONE -> super.clicked(index, button, type, player);
                default -> { } // drag-splitting into linked slots and pick-all are not used here
            }
            return;
        }
        super.clicked(index, button, type, player);
    }

    private void pickup(ManagerSlot ms, int button, Player player) {
        IItemHandler h = ms.getItemHandler();
        int i = ms.getSlotIndex();
        ItemStack carried = getCarried();
        ItemStack inSlot = h.getStackInSlot(i);
        if (carried.isEmpty()) {
            if (inSlot.isEmpty()) {
                return;
            }
            int n = Math.min(inSlot.getCount(), inSlot.getMaxStackSize());
            if (button == 1) {
                n = (n + 1) / 2;
            }
            setCarried(h.extractItem(i, n, false));
            return;
        }
        // put down (right click: one), as far as the storage accepts it
        ItemStack offer = button == 1 ? carried.copyWithCount(1) : carried.copy();
        ItemStack rest = h.insertItem(i, offer, true);
        if (rest.getCount() < offer.getCount()) {
            rest = h.insertItem(i, offer, false);
            int used = offer.getCount() - rest.getCount();
            ItemStack left = carried.copy();
            left.shrink(used);
            setCarried(left);
            return;
        }
        if (inSlot.isEmpty()) {
            return;
        }
        if (ItemStack.isSameItemSameComponents(inSlot, carried)) {
            // an output slot that takes nothing: add more of the same to the cursor instead
            int room = carried.getMaxStackSize() - carried.getCount();
            if (room > 0) {
                ItemStack took = h.extractItem(i, room, false);
                ItemStack grown = carried.copy();
                grown.grow(took.getCount());
                setCarried(grown);
            }
            return;
        }
        // different items: swap, but only if the whole stack comes out and the carried one fully goes in
        if (!h.isItemValid(i, carried)) {
            return; // an output slot (or one that never takes this item): no swap
        }
        ItemStack sim = h.extractItem(i, inSlot.getCount(), true);
        if (sim.getCount() != inSlot.getCount()) {
            return;
        }
        ItemStack out = h.extractItem(i, inSlot.getCount(), false);
        if (!h.insertItem(i, carried.copy(), true).isEmpty()) {
            giveBack(h, i, out, player); // put it back, nothing changes
            return;
        }
        ItemStack left = h.insertItem(i, carried.copy(), false);
        if (!left.isEmpty()) {
            player.getInventory().placeItemBackInInventory(left);
        }
        setCarried(out);
    }

    /** Number keys / offhand key over a linked slot: exchange with that hotbar slot, through insert / extract. */
    private void swap(ManagerSlot ms, int button, Player player) {
        Inventory inv = player.getInventory();
        if (button != 40 && (button < 0 || button > 8)) {
            return;
        }
        IItemHandler h = ms.getItemHandler();
        int i = ms.getSlotIndex();
        ItemStack hot = inv.getItem(button);
        ItemStack inSlot = h.getStackInSlot(i);
        if (inSlot.isEmpty()) {
            if (hot.isEmpty()) {
                return;
            }
            ItemStack rest = h.insertItem(i, hot.copy(), false);
            inv.setItem(button, rest);
            return;
        }
        ItemStack sim = h.extractItem(i, inSlot.getMaxStackSize(), true);
        if (sim.isEmpty()) {
            return;
        }
        if (hot.isEmpty()) {
            inv.setItem(button, h.extractItem(i, sim.getCount(), false));
            return;
        }
        if (sim.getCount() != inSlot.getCount() || !h.isItemValid(i, hot)) {
            return; // cannot take all of it out, or the hotbar item may not go in: no swap
        }
        ItemStack out = h.extractItem(i, sim.getCount(), false);
        if (!h.insertItem(i, hot.copy(), true).isEmpty()) {
            giveBack(h, i, out, player);
            return;
        }
        h.insertItem(i, hot.copy(), false);
        inv.setItem(button, out);
    }

    /**
     * Shift-click. Out of a linked block: into your inventory. Out of your inventory: into the link shown in the
     * main window first, then the docked ones, then the tabs. Plain containers behave like a chest menu
     * (moveItemStackTo over their slots, so slot rules apply); everything else goes through the storage's own
     * insert / extract (never by editing its stacks directly), so machines keep their rules and nothing is
     * duplicated or lost.
     */
    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        if (index < 0 || index >= slots.size()) {
            return ItemStack.EMPTY;
        }
        Slot slot = slots.get(index);
        if (!slot.hasItem()) {
            return ItemStack.EMPTY;
        }
        if (slot instanceof DeviceSlot) {
            ItemStack stack = slot.getItem();
            ItemStack copy = stack.copy();
            if (!moveItemStackTo(stack, playerStart, playerStart + 36, true)) {
                return ItemStack.EMPTY;
            }
            if (stack.isEmpty()) {
                slot.setByPlayer(ItemStack.EMPTY);
            } else {
                slot.setChanged();
            }
            return copy;
        }
        if (slot instanceof ManagerSlot ms) {
            IItemHandler h = ms.getItemHandler();
            ItemStack sim = h.extractItem(ms.getSlotIndex(), ms.getItem().getMaxStackSize(), true);
            if (sim.isEmpty()) {
                return ItemStack.EMPTY;
            }
            ItemStack moving = sim.copy();
            int before = moving.getCount();
            moveItemStackTo(moving, playerStart, playerStart + 36, true);
            int moved = before - moving.getCount();
            if (moved <= 0) {
                return ItemStack.EMPTY;
            }
            ItemStack real = h.extractItem(ms.getSlotIndex(), moved, false);
            if (real.getCount() < moved) {
                // the storage gave less than it promised: take the difference back out of the inventory
                removeFromPlayer(player, sim, moved - real.getCount());
            }
            return ItemStack.EMPTY;
        }
        // from your inventory into the links
        ItemStack stack = slot.getItem();
        int before = stack.getCount();
        for (int li : shiftOrder()) {
            if (stack.isEmpty()) {
                break;
            }
            LinkInfo l = links.get(li);
            IItemHandler h = handlers.get(li);
            if (h == null) {
                if (l.count > 0) {
                    moveItemStackTo(stack, l.start, l.start + l.count, false);
                }
                continue;
            }
            ItemStack rest = stack.copy();
            for (int i = 0; i < l.count && !rest.isEmpty(); i++) {
                rest = h.insertItem(i, rest, false);
            }
            stack.setCount(rest.getCount());
        }
        if (stack.getCount() != before) {
            slot.setChanged();
        }
        return ItemStack.EMPTY;
    }

    /**
     * Double-click collecting never reaches into linked blocks: the server does not know which of them you
     * can see, and emptying a hidden chest by accident would be a nasty surprise.
     */
    @Override
    public boolean canTakeItemForPickAll(ItemStack stack, Slot slot) {
        return !(slot instanceof TerminalSlot) && super.canTakeItemForPickAll(stack, slot);
    }

    /** Drag-splitting never writes into handler-backed storages (plain containers take it like a chest). */
    @Override
    public boolean canDragTo(Slot slot) {
        return !(slot instanceof ManagerSlot) && super.canDragTo(slot);
    }

    /** Puts a stack back into the slot it came from; whatever does not fit goes to the player, never lost. */
    private static void giveBack(IItemHandler h, int slot, ItemStack stack, Player player) {
        ItemStack rest = h.insertItem(slot, stack, false);
        if (!rest.isEmpty()) {
            player.getInventory().placeItemBackInInventory(rest);
        }
    }

    private List<Integer> shiftOrder() {
        List<Integer> order = new ArrayList<>();
        if (focus >= 0 && focus < links.size()) {
            order.add(focus);
        }
        for (int side : new int[] {TerminalBlockEntity.LEFT, TerminalBlockEntity.RIGHT,
                TerminalBlockEntity.TABS}) {
            List<Integer> part = new ArrayList<>();
            for (int i = 0; i < links.size(); i++) {
                if (links.get(i).side == side && !order.contains(i)) {
                    part.add(i);
                }
            }
            part.sort((a, b) -> Integer.compare(links.get(a).rank, links.get(b).rank));
            order.addAll(part);
        }
        return order;
    }

    private void removeFromPlayer(Player player, ItemStack like, int amount) {
        for (int i = playerStart; i < playerStart + 36 && amount > 0; i++) {
            ItemStack s = slots.get(i).getItem();
            if (ItemStack.isSameItemSameComponents(s, like)) {
                int n = Math.min(amount, s.getCount());
                s.shrink(n);
                slots.get(i).setChanged();
                amount -= n;
            }
        }
    }
}
