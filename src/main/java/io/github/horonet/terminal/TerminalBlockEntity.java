package io.github.horonet.terminal;

import io.github.horonet.net.NetDeviceBlockEntity;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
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
