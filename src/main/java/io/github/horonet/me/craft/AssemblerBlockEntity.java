package io.github.horonet.me.craft;

import io.github.horonet.Config;
import io.github.horonet.me.MeDeviceBlockEntity;
import io.github.horonet.me.MeGrid;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Containers;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Molecular-style assembler: crafts one CRAFTING run at a time for a job (given to it by a pattern provider it
 * touches), {@code me.assemblerTicks} ticks per run. The result (plus the recipe's leftovers, e.g. empty buckets)
 * goes back to the job's CPU; if the recipe does not give what the pattern says any more, the inputs go back
 * instead. While the CPU is not loaded the items wait here (saved); if the job is gone they go into storage. Broken,
 * the block drops everything it holds.
 */
public class AssemblerBlockEntity extends MeDeviceBlockEntity {
    @Nullable private BlockPos cpu;
    private int jobId;
    private int step = -1;
    @Nullable private PatternData pattern;
    private final List<ItemStack> grid = new ArrayList<>();
    private final List<ItemStack> results = new ArrayList<>();
    private boolean ok;
    private int progress;
    private int retry;
    private long crafted;
    /** Synced to clients: the arm moves while a job is in the assembler. Client-only: arm animation state. */
    private boolean working;
    public float armPhase;
    public float armAmp;
    public float armClock = Float.NaN;

    public AssemblerBlockEntity(BlockPos pos, BlockState state) {
        super(CraftRegistry.ASSEMBLER_BE.get(), pos, state);
    }

    public boolean idle() {
        return cpu == null && results.isEmpty() && online();
    }

    /** Does this assembler hold a run (or its results) of that job? */
    public boolean holds(BlockPos cpuPos, int job) {
        return cpu != null && cpu.equals(cpuPos) && jobId == job;
    }

    void accept(BlockPos cpuPos, int job, int stepIndex, PatternData data, List<ItemStack> inputs) {
        cpu = cpuPos;
        jobId = job;
        step = stepIndex;
        pattern = data;
        grid.clear();
        for (ItemStack s : inputs) {
            grid.add(s.copy());
        }
        results.clear();
        progress = 0;
        setChanged();
    }

    @Override
    public void serverTick() {
        super.serverTick();
        if (level instanceof ServerLevel s && working != (cpu != null)) {
            working = cpu != null;
            s.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
        }
        if (!(level instanceof ServerLevel sl) || cpu == null) {
            return;
        }
        if (results.isEmpty()) {
            if (++progress < Config.SERVER.meAssemblerTicks.get()) {
                return;
            }
            craft(sl);
            setChanged();
        }
        if (retry > 0) {
            retry--;
            return;
        }
        deliver(sl);
    }

    private void craft(ServerLevel sl) {
        ok = false;
        results.clear();
        if (pattern != null) {
            List<ItemStack> nine = new ArrayList<>();
            for (int i = 0; i < 9; i++) {
                nine.add(i < grid.size() ? grid.get(i) : ItemStack.EMPTY);
            }
            CraftingInput input = CraftingInput.of(3, 3, nine);
            Optional<RecipeHolder<CraftingRecipe>> r = sl.getServer().getRecipeManager()
                    .getRecipeFor(RecipeType.CRAFTING, input, sl);
            if (r.isPresent()) {
                ItemStack made = r.get().value().assemble(input, sl.registryAccess());
                ItemStack want = pattern.primaryOutput();
                if (!made.isEmpty() && ItemStack.isSameItemSameComponents(made, want) && made.getCount() >= want.getCount()) {
                    ok = true;
                    results.add(made);
                    for (ItemStack rem : r.get().value().getRemainingItems(input)) {
                        if (!rem.isEmpty()) {
                            results.add(rem.copy());
                        }
                    }
                    crafted++;
                }
            }
        }
        if (!ok) {
            for (ItemStack s : grid) {
                if (!s.isEmpty()) {
                    results.add(s.copy());
                }
            }
        }
        grid.clear();
    }

    /** Results to the CPU; to storage when the job is gone; wait while the CPU is not loaded. */
    private void deliver(ServerLevel sl) {
        if (cpu == null) {
            return;
        }
        if (!sl.isLoaded(cpu)) {
            retry = 20;
            return;
        }
        boolean taken = false;
        if (sl.getBlockEntity(cpu) instanceof CraftingCpuBlockEntity c && !c.isRemoved()) {
            taken = c.deliver(jobId, worldPosition, step, results, ok);
        }
        if (!taken) {
            MeGrid g = grid();
            for (ItemStack s : results) {
                if (g != null) {
                    g.spill(s);
                } else {
                    Containers.dropItemStack(sl, worldPosition.getX() + 0.5, worldPosition.getY() + 1.1,
                            worldPosition.getZ() + 0.5, s);
                }
            }
        }
        results.clear();
        cpu = null;
        pattern = null;
        step = -1;
        progress = 0;
        setChanged();
    }

    public boolean working() {
        return working;
    }

    @Override
    public net.minecraft.nbt.CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        CompoundTag t = super.getUpdateTag(registries);
        t.putBoolean("working", working);
        return t;
    }

    @Override
    public net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket getUpdatePacket() {
        return net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket.create(this);
    }

    @Override
    public void handleUpdateTag(CompoundTag tag, HolderLookup.Provider registries) {
        working = tag.getBoolean("working");
        super.handleUpdateTag(tag, registries);
    }

    @Override
    public void onDataPacket(net.minecraft.network.Connection net,
                             net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket pkt,
                             HolderLookup.Provider registries) {
        handleUpdateTag(pkt.getTag(), registries);
    }

    /** Everything in here, for dropping when the block breaks. */
    List<ItemStack> drops() {
        List<ItemStack> out = new ArrayList<>();
        for (ItemStack s : grid) {
            if (!s.isEmpty()) {
                out.add(s.copy());
            }
        }
        for (ItemStack s : results) {
            if (!s.isEmpty()) {
                out.add(s.copy());
            }
        }
        return out;
    }

    void clear() {
        grid.clear();
        results.clear();
        cpu = null;
        pattern = null;
    }

    // ------------------------------------------------------------------ saving / sync / CLI

    @Override
    protected void saveMe(CompoundTag tag, HolderLookup.Provider registries) {
        tag.putLong("crafted", crafted);
        if (cpu == null) {
            return;
        }
        tag.putLong("cpu", cpu.asLong());
        tag.putInt("job", jobId);
        tag.putInt("step", step);
        tag.putBoolean("ok", ok);
        tag.putInt("progress", progress);
        if (pattern != null) {
            PatternData.CODEC.encodeStart(registries.createSerializationContext(NbtOps.INSTANCE), pattern).result()
                    .ifPresent(t -> tag.put("pattern", t));
        }
        tag.put("grid", saveList(grid, registries));
        tag.put("results", saveList(results, registries));
    }

    private static ListTag saveList(List<ItemStack> l, HolderLookup.Provider registries) {
        ListTag out = new ListTag();
        for (ItemStack s : l) {
            out.add(s.isEmpty() ? new CompoundTag() : s.save(registries));
        }
        return out;
    }

    private static void loadList(ListTag l, List<ItemStack> into, HolderLookup.Provider registries) {
        into.clear();
        for (int i = 0; i < l.size(); i++) {
            CompoundTag c = l.getCompound(i);
            into.add(c.isEmpty() ? ItemStack.EMPTY : ItemStack.parse(registries, c).orElse(ItemStack.EMPTY));
        }
    }

    @Override
    protected void loadMe(CompoundTag tag, HolderLookup.Provider registries) {
        crafted = tag.getLong("crafted");
        cpu = tag.contains("cpu") ? BlockPos.of(tag.getLong("cpu")) : null;
        jobId = tag.getInt("job");
        step = tag.contains("step") ? tag.getInt("step") : -1;
        ok = tag.getBoolean("ok");
        progress = tag.getInt("progress");
        pattern = tag.contains("pattern") ? PatternData.CODEC.parse(registries.createSerializationContext(NbtOps.INSTANCE),
                tag.get("pattern")).result().orElse(null) : null;
        loadList(tag.getList("grid", Tag.TAG_COMPOUND), grid, registries);
        loadList(tag.getList("results", Tag.TAG_COMPOUND), results, registries);
    }

    @Override
    protected void writeMeSync(CompoundTag me, ServerPlayer viewer) {
        me.putBoolean("busy", cpu != null);
        me.putString("making", pattern == null ? "" : pattern.primaryOutput().getHoverName().getString());
        me.putInt("progress", Math.min(100, progress * 100 / Math.max(1, Config.SERVER.meAssemblerTicks.get())));
        me.putLong("crafted", crafted);
        me.putBoolean("provider", nextToProvider());
    }

    private boolean nextToProvider() {
        if (level == null) {
            return false;
        }
        for (net.minecraft.core.Direction d : net.minecraft.core.Direction.values()) {
            BlockPos p = worldPosition.relative(d);
            if (level.isLoaded(p) && level.getBlockEntity(p) instanceof PatternProviderBlockEntity) {
                return true;
            }
        }
        return false;
    }

    @Override
    public List<String> showMeLines() {
        List<String> out = super.showMeLines();
        out.add("Provider ......... " + (nextToProvider() ? "attached" : "none (place it next to a pattern provider)"));
        out.add("State ............ " + (cpu == null ? "idle" : "crafting "
                + (pattern == null ? "?" : pattern.primaryOutput().getHoverName().getString()) + " for job " + jobId));
        out.add("Speed ............ " + Config.SERVER.meAssemblerTicks.get() + " ticks per craft, " + crafted + " crafted");
        return out;
    }
}
