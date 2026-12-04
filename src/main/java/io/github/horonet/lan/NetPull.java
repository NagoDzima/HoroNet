package io.github.horonet.lan;

import io.github.horonet.network.NetworkItemsPayload;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.annotation.Nullable;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * Crafting from the network: while you use a crafting station inside a network you may use, recipe fill
 * (JEI / EMI) takes the missing ingredients from the network's storages that have an address.
 */
public final class NetPull {
    private NetPull() {}

    /** The network the player stands in and may use, if any. */
    @Nullable
    public static RouterBlockEntity networkOf(ServerPlayer player) {
        RouterBlockEntity r = NetIndex.covering(player.level(), player.blockPosition());
        return r != null && r.allows(player) ? r : null;
    }

    /** Storage handlers of the network that may give items. */
    public static List<IItemHandler> sources(ServerPlayer player, RouterBlockEntity r, List<Long> ids) {
        List<IItemHandler> out = new ArrayList<>();
        for (RouterBlockEntity.Device d : r.devices()) {
            if (!d.usable() || !d.storage || !player.level().isLoaded(d.pos)) {
                continue;
            }
            IItemHandler h = player.level().getCapability(Capabilities.ItemHandler.BLOCK, d.pos, null);
            if (h != null) {
                out.add(h);
                ids.add(d.pos.asLong());
            }
        }
        return out;
    }

    /** Sends the player what the network holds (or nothing when they are not in a usable network). */
    public static int sendSummary(ServerPlayer player, int lastHash) {
        RouterBlockEntity r = networkOf(player);
        if (r == null) {
            if (lastHash != 0) {
                PacketDistributor.sendToPlayer(player, NetworkItemsPayload.empty());
            }
            return 0;
        }
        // one entry per item (components left out: a full shulker box would make the packet huge);
        // the real pull still checks each stack exactly
        Map<net.minecraft.world.item.Item, Integer> sum = new LinkedHashMap<>();
        for (IItemHandler h : sources(player, r, new ArrayList<>())) {
            for (int i = 0; i < h.getSlots(); i++) {
                ItemStack s = h.getStackInSlot(i);
                if (!s.isEmpty() && (sum.containsKey(s.getItem()) || sum.size() < NetworkItemsPayload.MAX)) {
                    sum.merge(s.getItem(), s.getCount(), Integer::sum);
                }
            }
        }
        List<ItemStack> keys = new ArrayList<>(sum.size());
        for (net.minecraft.world.item.Item item : sum.keySet()) {
            keys.add(new ItemStack(item));
        }
        List<Integer> counts = new ArrayList<>(keys.size());
        int hash = 1;
        for (ItemStack k : keys) {
            int c = sum.get(k.getItem());
            counts.add(c);
            hash = 31 * hash + k.getItem().hashCode() * 7 + c;
        }
        hash = hash == 0 ? 1 : hash;
        if (hash != lastHash) {
            PacketDistributor.sendToPlayer(player, new NetworkItemsPayload(keys, counts));
        }
        return hash;
    }

    /** Tells the player why the network gave nothing (shown when recipe fill still misses items). */
    public static void explain(ServerPlayer player) {
        RouterBlockEntity r = NetIndex.covering(player.level(), player.blockPosition());
        String key;
        if (r == null) {
            key = "horonet.pull.why.no_network";
        } else if (!r.allows(player)) {
            key = "horonet.pull.why.no_access";
        } else if (!r.configured()) {
            key = "horonet.net.router_unconfigured";
        } else if (sources(player, r, new ArrayList<>()).isEmpty()) {
            key = "horonet.pull.why.no_storage";
        } else {
            key = "horonet.pull.why.missing";
        }
        player.displayClientMessage(net.minecraft.network.chat.Component.translatable(key), true);
    }

    /** How many of this item the player's main inventory can still take. */
    public static int roomFor(Inventory inv, ItemStack stack) {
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
}
