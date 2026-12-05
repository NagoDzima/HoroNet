package io.github.horonet.scenario;

import io.github.horonet.net.Ip;
import io.github.horonet.net.NetDeviceBlockEntity;
import io.github.horonet.net.NetHost;
import io.github.horonet.net.Proto;
import io.github.horonet.net.device.StorageInterfaceBlockEntity;
import io.github.horonet.net.engine.HostStatus;
import io.github.horonet.net.engine.NetEngine;
import io.github.horonet.network.ScenarioData;
import io.github.horonet.network.ScenarioPayloads;
import io.github.horonet.terminal.HoroRegistry;
import java.util.ArrayList;
import java.util.List;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Containers;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.ItemHandlerHelper;

/**
 * A smart-home hub on a HoroNet network: up to {@link ScenarioPayloads#MAX} rules "WHEN something happens ->
 * DO something". It is a network host: it needs a working IP configuration; storages are addressed by the last
 * part of their address in the controller's own /24 and must be reachable with STORAGE.
 * (Interim 0.14 version: package S reworks the rules around sensors and actuators.)
 * Triggers fire on an edge (a condition becoming true), so a rule runs once per event, not every second.
 */
public class ScenarioBlockEntity extends NetDeviceBlockEntity {
    /** How many items one MOVE may carry at most (per run). */
    private static final int MOVE_LIMIT = 64 * 27;

    /** Players this close get messages / count for "player nearby". */
    private static final double NEAR = 32.0;
    private final List<ScenarioData> scenarios = new ArrayList<>();
    /** Steady output set by ON / OFF; a PULSE adds a short signal on top. */
    private boolean steady;
    private int pulse;
    // transient trigger state
    private final boolean[] last = new boolean[ScenarioPayloads.MAX];
    private final int[] counter = new int[ScenarioPayloads.MAX];
    private boolean primed;
    private boolean lastInput;
    private int quiet;
    private int tick;

    public ScenarioBlockEntity(BlockPos pos, BlockState state) {
        super(HoroRegistry.SCENARIO_BE.get(), pos, state);
    }

    public List<ScenarioData> scenarios() {
        return scenarios;
    }

    public boolean powered() {
        return steady || pulse > 0;
    }

    /** May this player change the rules? Same as configuring the device (owner or console password). */
    public boolean canEdit(Player p) {
        return canConfigure(p);
    }

    /** Is the controller on the network (link + usable address)? */
    public boolean online() {
        return level instanceof ServerLevel sl && NetEngine.of(sl).status(this).usable();
    }

    /** Forget edges and counters (after an edit): the next check only looks, it does not fire. */
    void resetState() {
        java.util.Arrays.fill(last, false);
        java.util.Arrays.fill(counter, 0);
        primed = false;
    }

    // ------------------------------------------------------------------ ticking

    @Override
    public void serverTick() {
        if (level instanceof ServerLevel sl) {
            tick(sl, worldPosition);
        }
    }

    private void tick(ServerLevel level, BlockPos pos) {
        boolean was = powered();
        if (pulse > 0) {
            pulse--;
        }
        // redstone input, every tick; our own output (fed back by dust next to us) is ignored
        boolean input = level.hasNeighborSignal(pos);
        boolean rising = input && !lastInput && quiet == 0 && !powered();
        lastInput = input;
        if (quiet > 0) {
            quiet--;
        }
        boolean router = false;
        if (rising || ++tick % 20 == 0) {
            router = online();
        }
        if (rising && router) {
            for (int i = 0; i < scenarios.size(); i++) {
                ScenarioData s = scenarios.get(i);
                if (s.enabled && s.trigger == ScenarioData.T_REDSTONE) {
                    run(level, s);
                }
            }
        }
        if (tick % 20 == 0 && router) {
            check(level);
        }
        if (was != powered()) {
            updatePower(level, pos);
        }
    }

    private void check(ServerLevel level) {
        for (int i = 0; i < scenarios.size(); i++) {
            ScenarioData s = scenarios.get(i);
            if (!s.enabled) {
                continue;
            }
            boolean fire = false;
            if (s.trigger == ScenarioData.T_INTERVAL) {
                if (++counter[i] >= s.tSeconds) {
                    counter[i] = 0;
                    fire = primed;
                }
            } else if (s.trigger != ScenarioData.T_REDSTONE) {
                boolean now = condition(level, s);
                fire = primed && now && !last[i];
                last[i] = now;
            }
            if (fire) {
                run(level, s);
            }
        }
        primed = true;
    }

    private boolean condition(ServerLevel level, ScenarioData s) {
        return switch (s.trigger) {
            case ScenarioData.T_BELOW, ScenarioData.T_ABOVE -> {
                IItemHandler h = handler(level, s.tDevice);
                if (h == null) {
                    yield false;
                }
                Item item = item(s.tItem);
                long n = 0;
                for (int i = 0; i < h.getSlots(); i++) {
                    ItemStack st = h.getStackInSlot(i);
                    if (!st.isEmpty() && (item == null || st.is(item))) {
                        n += st.getCount();
                    }
                }
                yield s.trigger == ScenarioData.T_BELOW ? n < s.tCount : n > s.tCount;
            }
            case ScenarioData.T_DAY -> level.isDay();
            case ScenarioData.T_NIGHT -> level.isNight();
            case ScenarioData.T_PLAYER -> {
                for (ServerPlayer p : level.players()) {
                    if (!p.isSpectator() && p.distanceToSqr(worldPosition.getCenter()) <= NEAR * NEAR) {
                        yield true;
                    }
                }
                yield false;
            }
            default -> false;
        };
    }

    /** Runs a rule's action now. */
    void run(ServerLevel level, ScenarioData s) {
        switch (s.action) {
            case ScenarioData.A_PULSE -> pulse = 10;
            case ScenarioData.A_ON -> steady = true;
            case ScenarioData.A_OFF -> steady = false;
            case ScenarioData.A_MOVE -> move(level, s);
            case ScenarioData.A_MESSAGE -> {
                Component msg = Component.translatable("horonet.scenario.message",
                        s.name.isEmpty() ? Component.translatable("block.horonet.scenario_controller") : Component.literal(s.name),
                        s.aText);
                for (ServerPlayer p : level.players()) {
                    if (p.distanceToSqr(worldPosition.getCenter()) <= NEAR * NEAR) {
                        p.displayClientMessage(msg, true);
                    }
                }
            }
            default -> { }
        }
        if (powered()) {
            quiet = 4;
        }
        s.fired++;
        setChanged();
        updatePower(level, worldPosition);
    }

    private void move(ServerLevel level, ScenarioData s) {
        if (s.aFrom == s.aTo) {
            return;
        }
        IItemHandler from = handler(level, s.aFrom);
        IItemHandler to = handler(level, s.aTo);
        if (from == null || to == null) {
            return;
        }
        Item item = item(s.aItem);
        int left = Math.min(s.aCount, MOVE_LIMIT);
        for (int i = 0; i < from.getSlots() && left > 0; i++) {
            ItemStack peek = from.extractItem(i, left, true);
            if (peek.isEmpty() || (item != null && !peek.is(item))) {
                continue;
            }
            ItemStack rest = ItemHandlerHelper.insertItemStacked(to, peek, true);
            int can = peek.getCount() - rest.getCount();
            if (can <= 0) {
                continue;
            }
            ItemStack got = from.extractItem(i, can, false);
            if (got.isEmpty()) {
                continue;
            }
            left -= got.getCount();
            ItemStack back = ItemHandlerHelper.insertItemStacked(to, got, false);
            if (!back.isEmpty()) { // the target changed its mind: return it, never lose it
                back = ItemHandlerHelper.insertItemStacked(from, back, false);
                if (!back.isEmpty()) {
                    Containers.dropItemStack(level, worldPosition.getX() + 0.5, worldPosition.getY() + 1,
                            worldPosition.getZ() + 0.5, back);
                }
            }
        }
    }

    /** The storage behind a storage interface at "own /24 + octet", if reachable with STORAGE. */
    @Nullable
    private IItemHandler handler(ServerLevel level, int octet) {
        if (octet <= 0 || octet > 255) {
            return null;
        }
        NetEngine engine = NetEngine.of(level);
        HostStatus st = engine.status(this);
        if (!st.usable()) {
            return null;
        }
        int ip = (st.ip() & 0xFFFFFF00) | octet;
        NetHost h = engine.findByIp(this, ip);
        if (h != null && h.device() instanceof StorageInterfaceBlockEntity si && engine.reach(this, si, Proto.STORAGE)) {
            return si.inventory();
        }
        return null;
    }

    /** First three parts of the controller's address ("10.0.0"), or "" when it has none. */
    public String subnetPrefix() {
        if (!(level instanceof ServerLevel sl)) {
            return "";
        }
        HostStatus st = NetEngine.of(sl).status(this);
        if (st.ip() == 0 || !st.usable()) {
            return "";
        }
        String f = Ip.format(st.ip());
        return f.substring(0, f.lastIndexOf('.'));
    }

    @Nullable
    static Item item(String id) {
        if (id == null || id.isEmpty()) {
            return null;
        }
        ResourceLocation rl = ResourceLocation.tryParse(id);
        return rl == null ? null : BuiltInRegistries.ITEM.getOptional(rl).orElse(null);
    }

    private void updatePower(Level level, BlockPos pos) {
        BlockState st = getBlockState();
        if (st.hasProperty(ScenarioBlock.POWERED) && st.getValue(ScenarioBlock.POWERED) != powered()) {
            level.setBlock(pos, st.setValue(ScenarioBlock.POWERED, powered()), 3);
        }
    }

    // ------------------------------------------------------------------ saving

    @Override
    public int power() {
        return powered() ? 15 : 0;
    }

    @Override
    protected void saveExtra(CompoundTag tag, HolderLookup.Provider registries) {
        ListTag list = new ListTag();
        for (ScenarioData s : scenarios) {
            list.add(s.save());
        }
        tag.put("scenarios", list);
        tag.putBoolean("steady", steady);
    }

    @Override
    protected void loadExtra(CompoundTag tag, HolderLookup.Provider registries) {
        scenarios.clear();
        ListTag list = tag.getList("scenarios", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size() && i < ScenarioPayloads.MAX; i++) {
            scenarios.add(ScenarioData.load(list.getCompound(i)));
        }
        steady = tag.getBoolean("steady");
        resetState();
    }
}
