package io.github.horonet.net.device;

import io.github.horonet.net.Kind;
import io.github.horonet.net.Proto;
import io.github.horonet.net.TabletHost;
import io.github.horonet.net.engine.DeviceIndex;
import io.github.horonet.net.engine.HostStatus;
import io.github.horonet.net.engine.NetEngine;
import io.github.horonet.network.NetworkItemsPayload;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * Crafting from the network: recipe fill (JEI / EMI) may take missing ingredients from every storage interface
 * the player's tablet reaches with STORAGE (both ways). Without a working tablet: an explanation.
 */
public final class NetPull {
    /** At most this many storages are used for one player. */
    public static final int MAX_SOURCES = 64;

    private NetPull() {}

    /** Why the network cannot give anything right now (lang key), or "" when it can try. */
    public static String why(ServerPlayer player) {
        TabletHost tablet = TabletHost.find(player);
        if (tablet == null) {
            return "horonet.pull.why.no_tablet";
        }
        HostStatus st = NetEngine.of((ServerLevel) player.level()).status(tablet);
        if (!st.link()) {
            return "horonet.pull.why.no_wifi";
        }
        if (!st.usable()) {
            return "horonet.pull.why.no_ip";
        }
        return "";
    }

    /** Item handlers of the storages the player's tablet reaches; ids gets one id per handler (interface pos). */
    public static List<IItemHandler> sources(ServerPlayer player, List<Long> ids) {
        List<IItemHandler> out = new ArrayList<>();
        if (!why(player).isEmpty()) {
            return out;
        }
        ServerLevel level = (ServerLevel) player.level();
        TabletHost tablet = TabletHost.find(player);
        NetEngine engine = NetEngine.of(level);
        for (Map.Entry<BlockPos, Kind> e : DeviceIndex.snapshot(level).entrySet()) {
            if (out.size() >= MAX_SOURCES) {
                break;
            }
            if (e.getValue() != Kind.STORAGE_INTERFACE || !level.isLoaded(e.getKey())
                    || !(level.getBlockEntity(e.getKey()) instanceof StorageInterfaceBlockEntity si)) {
                continue;
            }
            if (!si.usableBy(player.getUUID())) {
                continue; // another player's storage that is not shared
            }
            IItemHandler h = si.inventory();
            if (h != null && engine.reach(tablet, si, Proto.STORAGE)) {
                out.add(h);
                ids.add(e.getKey().asLong());
            }
        }
        return out;
    }

    /** Sends the player what the reachable storages hold (one entry per item). Returns the new hash. */
    public static int sendSummary(ServerPlayer player, int lastHash) {
        List<IItemHandler> sources = NetEngine.quietly((ServerLevel) player.level(),
                () -> sources(player, new ArrayList<>()));
        if (sources.isEmpty()) {
            if (lastHash != 0) {
                PacketDistributor.sendToPlayer(player, NetworkItemsPayload.empty());
            }
            return 0;
        }
        Map<net.minecraft.world.item.Item, Integer> sum = new LinkedHashMap<>();
        for (IItemHandler h : sources) {
            for (int i = 0; i < h.getSlots(); i++) {
                ItemStack s = h.getStackInSlot(i);
                if (!s.isEmpty() && (sum.containsKey(s.getItem()) || sum.size() < NetworkItemsPayload.MAX)) {
                    sum.merge(s.getItem(), s.getCount(), Integer::sum);
                }
            }
        }
        List<ItemStack> keys = new ArrayList<>(sum.size());
        List<Integer> counts = new ArrayList<>(sum.size());
        int hash = 1;
        for (Map.Entry<net.minecraft.world.item.Item, Integer> e : sum.entrySet()) {
            keys.add(new ItemStack(e.getKey()));
            counts.add(e.getValue());
            hash = 31 * hash + e.getKey().hashCode() * 7 + e.getValue();
        }
        hash = hash == 0 ? 1 : hash;
        if (hash != lastHash) {
            PacketDistributor.sendToPlayer(player, new NetworkItemsPayload(keys, counts));
        }
        return hash;
    }

    /** Tells the player why the network gave nothing (when recipe fill still misses items). */
    public static void explain(ServerPlayer player) {
        String key = why(player);
        if (key.equals("horonet.pull.why.no_wifi")) {
            // say what is wrong with the Wi-Fi when the engine knows (no SSID, wrong key, out of range)
            HostStatus st = NetEngine.of((ServerLevel) player.level()).status(TabletHost.find(player));
            if (st.reason().startsWith("horonet.wifi.")) {
                player.displayClientMessage(Component.translatable("horonet.pull.why.wifi_reason",
                        Component.translatable(st.reason())), true);
                return;
            }
        }
        if (key.isEmpty()) {
            if (!sources(player, new ArrayList<>()).isEmpty()) {
                key = "horonet.pull.why.missing";
            } else {
                Component reason = nearestFailure(player);
                if (reason != null) {
                    player.displayClientMessage(Component.translatable("horonet.pull.why.unreachable", reason), true);
                    return;
                }
                key = "horonet.pull.why.no_storage";
            }
        }
        player.displayClientMessage(Component.translatable(key), true);
    }

    /** Why the tablet does not reach the nearest storage interface with an address ("name: reason"), or null. */
    @javax.annotation.Nullable
    private static Component nearestFailure(ServerPlayer player) {
        ServerLevel level = (ServerLevel) player.level();
        TabletHost tablet = TabletHost.find(player);
        if (tablet == null) {
            return null;
        }
        NetEngine engine = NetEngine.of(level);
        StorageInterfaceBlockEntity best = null;
        int bestIp = 0;
        double bestDist = Double.MAX_VALUE;
        for (Map.Entry<BlockPos, Kind> e : DeviceIndex.snapshot(level).entrySet()) {
            if (e.getValue() != Kind.STORAGE_INTERFACE || !level.isLoaded(e.getKey())
                    || !(level.getBlockEntity(e.getKey()) instanceof StorageInterfaceBlockEntity si)) {
                continue;
            }
            HostStatus st = engine.status(si);
            double d = player.distanceToSqr(e.getKey().getCenter());
            if (st.usable() && st.ip() != 0 && d < bestDist) {
                best = si;
                bestIp = st.ip();
                bestDist = d;
            }
        }
        if (best == null) {
            return null;
        }
        io.github.horonet.net.engine.TraceResult r = engine.reach(tablet, bestIp, Proto.STORAGE);
        if (r.ok()) {
            return null;
        }
        Component why = Component.translatable(r.reason().isEmpty()
                ? io.github.horonet.net.engine.TraceResult.HOST_DOWN : r.reason());
        if (!r.detail().isEmpty()) {
            why = Component.empty().append(why).append(" (" + r.detail() + ")");
        }
        return Component.literal(best.hostname() + ": ").append(why);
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
