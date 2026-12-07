package io.github.horonet.terminal;

import io.github.horonet.Config;
import io.github.horonet.net.Ip;
import io.github.horonet.net.Kind;
import io.github.horonet.net.NetDeviceBlockEntity;
import io.github.horonet.net.NetHost;
import io.github.horonet.net.Proto;
import io.github.horonet.net.device.Remote;
import io.github.horonet.net.device.StorageInterfaceBlockEntity;
import io.github.horonet.net.engine.HostStatus;
import io.github.horonet.net.engine.NetEngine;
import io.github.horonet.net.engine.TraceResult;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The Network Terminal: a host that shows the storages it reaches with STORAGE (storage interfaces in its own
 * broadcast domain, plus the "mapped" ones of its config). It remembers where the player put each storage.
 */
public class TerminalBlockEntity extends NetDeviceBlockEntity {
    /** Terminal layout places of a device. */
    public static final int TABS = 0;
    public static final int LEFT = 1;
    public static final int RIGHT = 2;
    private static final int MAX_LAYOUT = 128;

    /** Inventory position -> {side, rank}. */
    private final Map<Long, int[]> layout = new LinkedHashMap<>();

    public TerminalBlockEntity(BlockPos pos, BlockState state) {
        super(HoroRegistry.TERMINAL_BE.get(), pos, state);
    }

    // ------------------------------------------------------------------ storages over the network

    /** A storage the terminal reaches; label = the mapped name / address, or the interface's hostname. */
    public record Storage(StorageInterfaceBlockEntity iface, String label, boolean mapped) {
    }

    /**
     * Storage interfaces in the terminal's own broadcast domain (discovered) plus the mapped ones (IP or DNS name
     * through the terminal's DNS server), each reached with STORAGE both ways, at most
     * {@code terminalMaxDevices}. Server only.
     */
    public List<Storage> storages() {
        if (!(level instanceof ServerLevel sl)) {
            return new ArrayList<>();
        }
        return NetEngine.quietly(sl, () -> storages(sl));
    }

    private List<Storage> storages(ServerLevel sl) {
        List<Storage> out = new ArrayList<>();
        NetEngine engine = NetEngine.of(sl);
        int max = Config.SERVER.terminalMaxDevices.get();
        for (NetHost h : engine.discover(this, Proto.STORAGE, Set.of(Kind.STORAGE_INTERFACE))) {
            if (out.size() < max && h.device() instanceof StorageInterfaceBlockEntity si && si.usableBy(owner())
                    && !contains(out, si)) {
                out.add(new Storage(si, si.hostname(), false));
            }
        }
        if (terminal != null) {
            for (String target : List.copyOf(terminal.mapped)) {
                if (out.size() >= max) {
                    break;
                }
                Remote.Found f = Remote.find(sl, this, target, Proto.STORAGE);
                if (f.ok() && f.host().device() instanceof StorageInterfaceBlockEntity si && si.usableBy(owner())
                        && !contains(out, si)) {
                    out.add(new Storage(si, target, true));
                }
            }
        }
        return out;
    }

    private static boolean contains(List<Storage> list, StorageInterfaceBlockEntity si) {
        for (Storage s : list) {
            if (s.iface() == si) {
                return true;
            }
        }
        return false;
    }

    /** Lines for the CLI's "show storage": local and mapped storages, reachable or why not (English). */
    public List<String> showStorageLines() {
        List<String> out = new ArrayList<>();
        if (!(level instanceof ServerLevel sl)) {
            return out;
        }
        NetEngine engine = NetEngine.of(sl);
        HostStatus st = engine.status(this);
        if (!st.usable()) {
            out.add("Terminal offline: " + Remote.shortReason(st.reason().isEmpty() ? TraceResult.NO_IP : st.reason(), ""));
            return out;
        }
        out.add("Local (this broadcast domain):");
        int n = 0;
        for (NetHost h : engine.discover(this, Proto.STORAGE, Set.of(Kind.STORAGE_INTERFACE))) {
            if (h.device() instanceof StorageInterfaceBlockEntity si && si.usableBy(owner())) {
                HostStatus hs = engine.status(si);
                out.add(String.format("  %-24s %-15s fill %2d/15", si.hostname(), hs.ip() == 0 ? "-" : Ip.format(hs.ip()),
                        si.comparator()));
                n++;
            }
        }
        if (n == 0) {
            out.add("  (none)");
        }
        out.add("Mapped:");
        if (terminal == null || terminal.mapped.isEmpty()) {
            out.add("  (none) - add with: storage add IP|NAME");
        } else {
            for (String target : terminal.mapped) {
                Remote.Found f = Remote.find(sl, this, target, Proto.STORAGE);
                String state;
                if (!f.ok()) {
                    state = "unreachable: " + f.shortReason();
                } else if (f.host().device() instanceof StorageInterfaceBlockEntity si && !si.usableBy(owner())) {
                    state = "not shared by its owner (" + si.ownerName() + ")";
                } else if (f.host().device() instanceof StorageInterfaceBlockEntity si) {
                    state = "ok " + Ip.format(f.ip()) + " " + si.hostname() + " fill " + si.comparator() + "/15";
                } else {
                    state = "not a storage interface (" + f.host().hostname() + ")";
                }
                out.add(String.format("  %-24s %s", target, state));
            }
        }
        return out;
    }

    public int[] layout(BlockPos inventory) {
        int[] l = layout.get(inventory.asLong());
        return l == null ? new int[] {TABS, 0} : l.clone();
    }

    public void applyLayout(List<Long> positions, List<Integer> sides, List<Integer> ranks) {
        for (int i = 0; i < positions.size(); i++) {
            if (layout.size() >= MAX_LAYOUT && !layout.containsKey(positions.get(i))) {
                layout.remove(layout.keySet().iterator().next());
            }
            layout.put(positions.get(i), new int[] {sides.get(i), ranks.get(i)});
        }
        setChanged();
    }

    @Override
    protected void saveExtra(CompoundTag tag, HolderLookup.Provider registries) {
        ListTag list = new ListTag();
        for (Map.Entry<Long, int[]> e : layout.entrySet()) {
            CompoundTag t = new CompoundTag();
            t.putLong("pos", e.getKey());
            t.putInt("side", e.getValue()[0]);
            t.putInt("rank", e.getValue()[1]);
            list.add(t);
        }
        tag.put("layout", list);
    }

    @Override
    protected void loadExtra(CompoundTag tag, HolderLookup.Provider registries) {
        layout.clear();
        ListTag list = tag.getList("layout", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size() && i < MAX_LAYOUT; i++) {
            CompoundTag t = list.getCompound(i);
            int side = t.getInt("side");
            layout.put(t.getLong("pos"), new int[] {side == LEFT || side == RIGHT ? side : TABS,
                    Math.max(0, Math.min(255, t.getInt("rank")))});
        }
    }
}
