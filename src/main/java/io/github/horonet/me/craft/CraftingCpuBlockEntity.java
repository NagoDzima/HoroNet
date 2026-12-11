package io.github.horonet.me.craft;

import io.github.horonet.me.MeDeviceBlockEntity;
import io.github.horonet.me.MeGrid;
import io.github.horonet.me.MeKey;
import java.util.List;
import java.util.Map;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Crafting CPU: runs one {@link CraftJob} at a time. Its tier (block) gives the bytes a job may use and the
 * co-processor threads (runs started per operation). One operation every {@link #PERIOD} ticks while the CPU is
 * loaded and online; offline, the job waits with a reason.
 */
public class CraftingCpuBlockEntity extends MeDeviceBlockEntity {
    public static final int PERIOD = 4;
    @Nullable private CraftJob job;

    public CraftingCpuBlockEntity(BlockPos pos, BlockState state) {
        super(CraftRegistry.CPU_BE.get(), pos, state);
    }

    public long bytes() {
        return getBlockState().getBlock() instanceof CraftBlocks.Cpu c ? c.bytes : 1024;
    }

    public int threads() {
        return getBlockState().getBlock() instanceof CraftBlocks.Cpu c ? c.threads : 1;
    }

    @Nullable
    public CraftJob job() {
        return job;
    }

    public boolean busy() {
        return job != null;
    }

    void begin(CraftJob j) {
        job = j;
        j.bind(worldPosition);
        setChanged();
        logEvent("%ME-5-CRAFT: job " + j.id + " started: " + j.amount + " x " + j.target.itemId() + " for " + j.who);
    }

    /** Asks the job to stop: everything it holds goes back to storage (at the next operation when online). */
    public boolean cancel() {
        if (job == null) {
            return false;
        }
        job.cancelled = true;
        setChanged();
        if (level instanceof ServerLevel sl) {
            MeGrid g = grid();
            if (g != null) {
                stop(sl, g);
            }
        }
        return true;
    }

    private void stop(ServerLevel sl, @Nullable MeGrid g) {
        if (job == null) {
            return;
        }
        job.dump(g, sl, worldPosition);
        logEvent("%ME-5-CRAFT: job " + job.id + " cancelled");
        job = null;
        setChanged();
    }

    /** An assembler returns a run. False when this CPU has no such job any more (the caller stores the items). */
    boolean deliver(int jobId, BlockPos assembler, int step, List<ItemStack> items, boolean ok) {
        if (job == null || job.id != jobId || job.cancelled) {
            return false;
        }
        job.deliver(assembler, step, items, ok);
        setChanged();
        return true;
    }

    @Override
    public void serverTick() {
        super.serverTick();
        if (!(level instanceof ServerLevel sl) || job == null
                || (sl.getGameTime() + Math.floorMod(worldPosition.hashCode(), PERIOD)) % PERIOD != 0) {
            return;
        }
        MeGrid g = grid();
        if (g == null) {
            job.reason = CraftJob.WHY + "offline";
            job.detail = "";
            return;
        }
        if (job.cancelled) {
            stop(sl, g);
            return;
        }
        if (job.tick(this, g, sl, threads())) {
            job = null;
        }
        setChanged();
    }

    /** The block is broken: whatever the job holds goes to storage (or is dropped here). */
    void broken() {
        if (job != null && level instanceof ServerLevel sl) {
            job.dump(grid(), sl, worldPosition);
            job = null;
        }
    }

    // ------------------------------------------------------------------ saving / sync / CLI

    @Override
    protected void saveMe(CompoundTag tag, HolderLookup.Provider registries) {
        if (job != null) {
            tag.put("job", job.save(registries));
        }
    }

    @Override
    protected void loadMe(CompoundTag tag, HolderLookup.Provider registries) {
        job = tag.contains("job") ? CraftJob.load(tag.getCompound("job"), registries) : null;
        if (job != null) {
            job.bind(worldPosition);
        }
    }

    @Override
    protected void writeMeSync(CompoundTag me, ServerPlayer viewer) {
        me.putLong("bytes", bytes());
        me.putInt("threads", threads());
        if (job != null) {
            me.put("job", jobTag(job));
        }
    }

    /** Short job summary for device windows (controller and CPU). */
    static CompoundTag jobTag(CraftJob j) {
        CompoundTag t = new CompoundTag();
        t.putInt("id", j.id);
        t.putString("item", j.target.view().getHoverName().getString());
        t.putLong("amount", j.amount);
        t.putInt("percent", j.percent());
        t.putString("reason", j.reason());
        t.putString("detail", j.detail());
        t.putString("who", j.who);
        t.putLong("bytes", j.bytes);
        ListTag rows = new ListTag();
        int n = 0;
        for (Map.Entry<MeKey, long[]> e : j.progress().entrySet()) {
            if (n++ >= 12) {
                break;
            }
            CompoundTag r = new CompoundTag();
            r.putString("item", e.getKey().view().getHoverName().getString());
            r.putLong("held", e.getValue()[0]);
            r.putLong("todo", e.getValue()[1]);
            r.putLong("active", e.getValue()[2]);
            rows.add(r);
        }
        t.put("rows", rows);
        return t;
    }

    @Override
    public List<String> showMeLines() {
        List<String> out = super.showMeLines();
        out.add("Tier ............. " + bytes() + " bytes, " + threads() + " thread" + (threads() == 1 ? "" : "s"));
        if (job == null) {
            out.add("Job .............. none");
        } else {
            out.addAll(CraftService.jobLines(this, job));
        }
        return out;
    }
}
