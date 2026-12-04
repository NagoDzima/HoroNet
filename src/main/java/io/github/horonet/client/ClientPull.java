package io.github.horonet.client;

import io.github.horonet.Config;
import io.github.horonet.network.PullDonePayload;
import io.github.horonet.network.PullRequestPayload;
import io.github.horonet.network.SlotView;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.annotation.Nullable;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.FurnaceResultSlot;
import net.minecraft.world.inventory.ResultSlot;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * "Pull ingredients": lets JEI / EMI recipe fill use items that lie in your pinned chests.
 * The client only checks whether that could work and asks the server; the server moves the missing items
 * into your inventory, then the normal JEI / EMI fill runs as if they had been there all along.
 */
public final class ClientPull {
    private static final long FLASH_MS = 900;
    private static final Map<Long, Long> FLASH = new HashMap<>();

    private static int nextToken;
    private static int pendingToken = -1;
    @Nullable private static Runnable pendingAction;
    private static long pendingTime;
    private static int pendingContainer = -1;

    private ClientPull() {}

    /** What the HoroNet network you stand in holds (sent by the server while a screen is open). */
    private static final List<ItemStack> NETWORK = new ArrayList<>();

    public static void handleNetwork(io.github.horonet.network.NetworkItemsPayload payload) {
        NETWORK.clear();
        for (int i = 0; i < payload.items().size() && i < payload.counts().size(); i++) {
            NETWORK.add(payload.items().get(i).copyWithCount(Math.max(1, payload.counts().get(i))));
        }
    }

    /** Is pulling possible at all right now? */
    public static boolean enabled() {
        return Config.CLIENT.pullIngredients.get()
                && Minecraft.getInstance().getConnection() != null
                && (!ClientPins.PINS.isEmpty() || !NETWORK.isEmpty());
    }

    /**
     * Everything recipe fill may count on besides your inventory: pinned storages plus the network you stand in.
     * EMI asks for this to decide whether "+" is available.
     */
    public static List<ItemStack> extraStacks() {
        List<ItemStack> out = new ArrayList<>(pinnedStacks());
        for (ItemStack s : NETWORK) {
            out.add(s.copy());
        }
        return out;
    }

    /** Items lying in pinned storages that the server may take (best guess from the last snapshots). */
    public static List<ItemStack> pinnedStacks() {
        List<ItemStack> out = new ArrayList<>();
        for (PinnedWindow w : ClientPins.PINS.values()) {
            if (w.id == ClientPins.activePinId || !isStorage(w)) {
                continue;
            }
            for (SlotView s : w.snapshot.slots()) {
                if (s.transferable() && !s.playerInv() && !s.stack().isEmpty()) {
                    out.add(s.stack());
                }
            }
        }
        return out;
    }

    /** Furnaces (they show progress) and brewing stands never give their items away. */
    private static boolean isStorage(PinnedWindow w) {
        return w.snapshot.burn() < 0f && w.snapshot.lit() < 0f && !w.snapshot.type().getPath().contains("brewing");
    }

    /** What you already have: inventory + what lies in the input slots of the open window. */
    private static List<ItemStack> ownStacks() {
        List<ItemStack> out = new ArrayList<>();
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) {
            return out;
        }
        for (ItemStack s : player.getInventory().items) {
            if (!s.isEmpty()) {
                out.add(s.copy());
            }
        }
        // the JEI / EMI recipe screen may be on top, so look at the menu rather than the screen
        if (player.containerMenu != player.inventoryMenu) {
            for (Slot slot : player.containerMenu.slots) {
                if (slot instanceof io.github.horonet.terminal.TerminalSlot && !NETWORK.isEmpty()) {
                    continue; // a terminal's slots are network devices: already counted in NETWORK
                }
                if (!(slot.container instanceof Inventory) && slot.hasItem()
                        && !(slot instanceof ResultSlot) && !(slot instanceof FurnaceResultSlot)) {
                    out.add(slot.getItem().copy());
                }
            }
        }
        return out;
    }

    /** Can one craft be filled using your inventory plus your pinned storages? */
    public static boolean canCover(List<List<ItemStack>> inputs) {
        if (inputs.isEmpty()) {
            return false;
        }
        List<ItemStack> pool = ownStacks();
        for (ItemStack s : pinnedStacks()) {
            pool.add(s.copy());
        }
        for (ItemStack s : NETWORK) {
            pool.add(s.copy());
        }
        for (List<ItemStack> alts : inputs) {
            if (alts.isEmpty()) {
                continue;
            }
            boolean found = false;
            for (ItemStack have : pool) {
                if (!have.isEmpty() && matches(alts, have)) {
                    have.shrink(1);
                    found = true;
                    break;
                }
            }
            if (!found) {
                return false;
            }
        }
        return true;
    }

    private static boolean matches(List<ItemStack> alts, ItemStack stack) {
        for (ItemStack alt : alts) {
            if (alt.is(stack.getItem())
                    && (alt.getComponentsPatch().isEmpty() || ItemStack.isSameItemSameComponents(alt, stack))) {
                return true;
            }
        }
        return false;
    }

    /** Ask the server for the missing items; {@code after} runs once they have arrived (the real JEI / EMI fill). */
    public static void request(List<List<ItemStack>> inputs, int sets, Runnable after) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (mc.getConnection() == null || player == null) {
            after.run();
            return;
        }
        List<List<ItemStack>> clean = new ArrayList<>();
        for (List<ItemStack> alts : inputs) {
            if (clean.size() >= PullRequestPayload.MAX_INPUTS) {
                break;
            }
            List<ItemStack> list = new ArrayList<>();
            for (ItemStack a : alts) {
                if (!a.isEmpty() && list.size() < PullRequestPayload.MAX_ALTERNATIVES) {
                    list.add(a.copyWithCount(1));
                }
            }
            clean.add(list);
        }
        pendingToken = ++nextToken & 0x7FFFFFFF;
        pendingAction = after;
        pendingTime = System.currentTimeMillis();
        pendingContainer = player.containerMenu.containerId;
        PacketDistributor.sendToServer(new PullRequestPayload(pendingToken, Math.max(1, Math.min(64, sets)), clean));
    }

    public static void handleDone(PullDonePayload payload) {
        long now = System.currentTimeMillis();
        for (Long id : payload.pins()) {
            FLASH.put(id, now + FLASH_MS);
        }
        if (payload.token() != pendingToken || pendingAction == null) {
            return;
        }
        Runnable action = pendingAction;
        pendingAction = null;
        pendingToken = -1;
        Minecraft mc = Minecraft.getInstance();
        boolean sameWindow = mc.player != null && mc.player.containerMenu.containerId == pendingContainer;
        if (sameWindow && now - pendingTime < 5000) {
            action.run(); // inventory updates came in before this packet, so the client sees the pulled items now
        }
    }

    /** 0..1 highlight of a tab / window that items were just taken from. */
    static float flash(long pinId) {
        Long until = FLASH.get(pinId);
        if (until == null) {
            return 0f;
        }
        long left = until - System.currentTimeMillis();
        if (left <= 0) {
            FLASH.remove(pinId);
            return 0f;
        }
        return left / (float) FLASH_MS;
    }

    static void clear() {
        FLASH.clear();
        NETWORK.clear();
        pendingAction = null;
        pendingToken = -1;
    }
}
