package io.github.horonet.scenario;

import io.github.horonet.net.Ip;
import io.github.horonet.net.NetDeviceBlockEntity;
import io.github.horonet.net.Proto;
import io.github.horonet.net.device.Control;
import io.github.horonet.net.device.Remote;
import io.github.horonet.net.device.StorageInterfaceBlockEntity;
import io.github.horonet.net.device.Telemetry;
import io.github.horonet.net.engine.HostStatus;
import io.github.horonet.net.engine.NetEngine;
import io.github.horonet.net.engine.TraceResult;
import io.github.horonet.network.ScenarioData;
import io.github.horonet.network.ScenarioPayloads;
import io.github.horonet.terminal.HoroRegistry;
import java.util.ArrayList;
import java.util.Arrays;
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
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.ItemHandlerHelper;

/**
 * The Scenario Controller: a smart-home hub and a network host with up to {@link ScenarioPayloads#MAX} rules
 * "WHEN something happens -> THEN do something". Devices are named by IP or DNS name and are looked up from the
 * controller on every run, so the network decides: sensors are read with TELEMETRY, actuators and other devices
 * get CONTROL commands ({@link Control}), storages are used with STORAGE; ACLs, routes and DNS apply.
 * Triggers fire on an edge (a condition becoming true), so a rule runs once per event, not every second.
 * Each rule keeps a status line: the last result or why it failed ("acl_denied (R1)").
 */
public class ScenarioBlockEntity extends NetDeviceBlockEntity {
    /** How many items one MOVE may carry at most (per run). */
    private static final int MOVE_LIMIT = 64 * 27;
    /** Rules are checked this often (ticks); redstone input every tick. */
    public static final int CHECK_PERIOD = 20;
    /** Players this close get messages. */
    private static final double NEAR = 32.0;
    public static final String ST_DONE = "horonet.scenario.status.done";
    public static final String ST_MOVED = "horonet.scenario.status.moved";
    public static final String ST_NOTHING = "horonet.scenario.status.nothing";
    public static final String ST_MESSAGE = "horonet.scenario.status.message";
    public static final String ST_OUTPUT = "horonet.scenario.status.output";
    public static final String ST_FAILED = "horonet.scenario.status.failed";
    public static final String ST_NOT_STORAGE = "horonet.scenario.status.not_storage";
    public static final String ST_NO_TARGET = "horonet.scenario.status.no_target";
    public static final String ST_NOT_SHARED = "horonet.scenario.status.not_shared";
    public static final String ST_CRAFTING = "horonet.scenario.status.crafting";
    public static final String ST_NOT_ME = "horonet.scenario.status.not_me";

    private final List<ScenarioData> scenarios = new ArrayList<>();
    /** "service scenario on|off": all rules. */
    private boolean service = true;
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
    private boolean online;

    public ScenarioBlockEntity(BlockPos pos, BlockState state) {
        super(HoroRegistry.SCENARIO_BE.get(), pos, state);
    }

    public List<ScenarioData> scenarios() {
        return scenarios;
    }

    public boolean powered() {
        return steady || pulse > 0;
    }

    public boolean serviceOn() {
        return service;
    }

    /** "service scenario on|off" (CLI, CONTROL, the screen). Off: no rule runs; edges restart when it comes back. */
    public void setService(boolean on) {
        if (service != on) {
            service = on;
            resetState();
            logEvent("%SCENARIO-5-SERVICE: rules " + (on ? "enabled" : "disabled"));
            setChanged();
        }
    }

    /** May this player change the rules? Same as configuring the device (owner or console password). */
    public boolean canEdit(Player p) {
        return canConfigure(p);
    }

    /** Is the controller on the network (link + usable address)? */
    public boolean online() {
        return level instanceof ServerLevel sl && NetEngine.of(sl).status(this).usable();
    }

    /** Its address ("10.0.0.5") or "" when it has none. */
    public String address() {
        if (!(level instanceof ServerLevel sl)) {
            return "";
        }
        HostStatus st = NetEngine.of(sl).status(this);
        return st.ip() != 0 && st.usable() ? Ip.format(st.ip()) : "";
    }

    /** Forget edges and counters (after an edit): the next check only looks, it does not fire. */
    void resetState() {
        Arrays.fill(last, false);
        Arrays.fill(counter, 0);
        primed = false;
    }

    /** Lines for the CLI's "show scenario" (English). */
    public List<String> showLines() {
        List<String> out = new ArrayList<>();
        out.add("Service scenario " + (service ? "on" : "off") + ", output " + power() + ", "
                + scenarios.size() + "/" + ScenarioPayloads.MAX + " rules");
        for (int i = 0; i < scenarios.size(); i++) {
            ScenarioData s = scenarios.get(i);
            out.add(String.format("%d %-3s %s: %s -> %s (ran %d)", i + 1, s.enabled ? "on" : "off",
                    s.name.isEmpty() ? "#" + (i + 1) : s.name, describeTrigger(s), describeAction(s), s.fired));
            if (s.statusCode != ScenarioData.S_NONE) {
                out.add("    " + (s.statusCode == ScenarioData.S_OK ? "" : s.statusCode == ScenarioData.S_WHEN ? "WHEN: " : "DO: ")
                        + plainStatus(s));
            }
        }
        return out;
    }

    private static String describeTrigger(ScenarioData s) {
        String item = s.tItem.isEmpty() ? "items" : s.tItem;
        return switch (s.trigger) {
            case ScenarioData.T_REDSTONE -> "redstone in";
            case ScenarioData.T_INTERVAL -> "every " + s.tSeconds + " s";
            case ScenarioData.T_SENSOR -> s.tTarget + " value " + new String[] {">=", "<=", "=="}[s.tCmp] + " " + s.tValue;
            case ScenarioData.T_ACTIVE -> s.tTarget + " active";
            case ScenarioData.T_BELOW -> s.tTarget + " " + item + " < " + s.tCount;
            case ScenarioData.T_ABOVE -> s.tTarget + " " + item + " > " + s.tCount;
            case ScenarioData.T_DAY -> "morning";
            case ScenarioData.T_NIGHT -> "night";
            default -> "?";
        };
    }

    private static String describeAction(ScenarioData s) {
        return switch (s.action) {
            case ScenarioData.A_CONTROL -> "control " + s.aTarget + " " + s.aCommand;
            case ScenarioData.A_MOVE -> "move " + (s.aItem.isEmpty() ? "items" : s.aItem) + " x" + s.aCount + " "
                    + s.aFrom + " -> " + s.aTo;
            case ScenarioData.A_MESSAGE -> "message";
            case ScenarioData.A_PULSE -> "pulse";
            case ScenarioData.A_ON -> "output on";
            case ScenarioData.A_OFF -> "output off";
            case ScenarioData.A_ME_CRAFT -> "me craft " + s.aCount + " " + (s.aItem.isEmpty() ? "?" : s.aItem) + " @ " + s.aTarget;
            default -> "?";
        };
    }

    private static String plainStatus(ScenarioData s) {
        if (s.status.startsWith("horonet.")) {
            return Remote.shortReason(s.status, s.statusArg);
        }
        return s.status;
    }

    // ------------------------------------------------------------------ ticking

    @Override
    public void serverTick() {
        if (!(level instanceof ServerLevel sl)) {
            return;
        }
        boolean was = powered();
        if (pulse > 0) {
            pulse--;
        }
        // redstone input, every tick; our own output (fed back by dust next to us) is ignored
        boolean input = sl.hasNeighborSignal(worldPosition);
        boolean rising = input && !lastInput && quiet == 0 && !powered();
        lastInput = input;
        if (quiet > 0) {
            quiet--;
        }
        boolean checkNow = ++tick % CHECK_PERIOD == 0;
        if (rising || checkNow) {
            online = online();
        }
        if (rising && online && service) {
            for (ScenarioData s : List.copyOf(scenarios)) {
                if (s.enabled && s.trigger == ScenarioData.T_REDSTONE) {
                    run(sl, s);
                }
            }
        }
        if (checkNow && online && service) {
            check(sl);
        }
        if (was != powered()) {
            updatePower();
        }
    }

    private void check(ServerLevel sl) {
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
                Boolean now = condition(sl, s);
                if (now == null) {
                    last[i] = false;
                    continue;
                }
                fire = primed && now && !last[i];
                last[i] = now;
            }
            if (fire) {
                run(sl, s);
            }
        }
        primed = true;
    }

    /** The trigger condition now, or null when it could not be read (status says why). */
    @Nullable
    private Boolean condition(ServerLevel sl, ScenarioData s) {
        switch (s.trigger) {
            case ScenarioData.T_DAY -> {
                return sl.isDay();
            }
            case ScenarioData.T_NIGHT -> {
                return sl.isNight();
            }
            case ScenarioData.T_SENSOR, ScenarioData.T_ACTIVE, ScenarioData.T_BELOW, ScenarioData.T_ABOVE -> {
                if (s.tTarget.isEmpty()) {
                    status(s, ScenarioData.S_WHEN, ST_NO_TARGET, "");
                    return null;
                }
                boolean items = s.trigger == ScenarioData.T_BELOW || s.trigger == ScenarioData.T_ABOVE;
                Telemetry.Reading r = NetEngine.quietly(sl,
                        () -> Telemetry.read(sl, this, s.tTarget, items ? item(s.tItem) : null));
                if (!r.ok()) {
                    status(s, ScenarioData.S_WHEN, r.reason(), r.detail());
                    return null;
                }
                if (items && !(r.host() instanceof StorageInterfaceBlockEntity)
                        && !(r.host() instanceof io.github.horonet.me.MeControllerBlockEntity)) {
                    status(s, ScenarioData.S_WHEN, ST_NOT_STORAGE, s.tTarget);
                    return null;
                }
                if (s.statusCode == ScenarioData.S_WHEN) {
                    status(s, ScenarioData.S_NONE, "", ""); // the trigger device answers again
                }
                return switch (s.trigger) {
                    case ScenarioData.T_SENSOR -> switch (s.tCmp) {
                        case ScenarioData.CMP_LE -> r.value() <= s.tValue;
                        case ScenarioData.CMP_EQ -> r.value() == s.tValue;
                        default -> r.value() >= s.tValue;
                    };
                    case ScenarioData.T_ACTIVE -> r.active();
                    case ScenarioData.T_BELOW -> r.raw() < s.tCount;
                    default -> r.raw() > s.tCount;
                };
            }
            default -> {
                return false;
            }
        }
    }

    /** Runs a rule's action now and records the result in its status line. */
    void run(ServerLevel sl, ScenarioData s) {
        switch (s.action) {
            case ScenarioData.A_PULSE -> {
                pulse = 10;
                status(s, ScenarioData.S_OK, ST_OUTPUT, "pulse");
            }
            case ScenarioData.A_ON -> {
                steady = true;
                status(s, ScenarioData.S_OK, ST_OUTPUT, "15");
            }
            case ScenarioData.A_OFF -> {
                steady = false;
                status(s, ScenarioData.S_OK, ST_OUTPUT, "0");
            }
            case ScenarioData.A_CONTROL -> {
                if (s.aTarget.isEmpty() || s.aCommand.isEmpty()) {
                    status(s, ScenarioData.S_DO, ST_NO_TARGET, "");
                } else {
                    Control.Sent r = Control.send(sl, this, s.aTarget, s.aCommand);
                    if (!r.reason().isEmpty()) {
                        status(s, ScenarioData.S_DO, r.reason(), r.detail());
                    } else if (!r.ok()) {
                        status(s, ScenarioData.S_DO, ST_FAILED, trimPercent(r.output()));
                    } else {
                        status(s, ScenarioData.S_OK, ST_DONE, r.output());
                    }
                }
            }
            case ScenarioData.A_MOVE -> move(sl, s);
            case ScenarioData.A_ME_CRAFT -> meCraft(sl, s);
            case ScenarioData.A_MESSAGE -> {
                Component msg = Component.translatable("horonet.scenario.message",
                        s.name.isEmpty() ? Component.literal(hostname()) : Component.literal(s.name), s.aText);
                int n = 0;
                for (ServerPlayer p : sl.players()) {
                    if (p.distanceToSqr(worldPosition.getCenter()) <= NEAR * NEAR) {
                        p.displayClientMessage(msg, true);
                        n++;
                    }
                }
                status(s, ScenarioData.S_OK, ST_MESSAGE, String.valueOf(n));
            }
            default -> { }
        }
        if (powered()) {
            quiet = 4;
        }
        s.fired++;
        setChanged();
        updatePower();
    }

    /** "ME craft N of item": the controller is reached over the network like any explicit ME traffic. */
    private void meCraft(ServerLevel sl, ScenarioData s) {
        Item it = item(s.aItem);
        if (s.aTarget.isEmpty() || it == null || it == net.minecraft.world.item.Items.AIR) {
            status(s, ScenarioData.S_DO, ST_NO_TARGET, "");
            return;
        }
        io.github.horonet.me.MeWorld.Link l = NetEngine.quietly(sl,
                () -> io.github.horonet.me.MeWorld.link(sl, this, s.aTarget, true));
        if (!l.ok()) {
            status(s, ScenarioData.S_DO, l.reason().isEmpty() ? ST_NOT_ME : l.reason(), l.detail());
            return;
        }
        io.github.horonet.me.MeGrid g = l.controller().grid();
        io.github.horonet.me.MeKey key = io.github.horonet.me.MeKey.of(new net.minecraft.world.item.ItemStack(it));
        if (io.github.horonet.me.craft.CraftService.running(g, key) != null) {
            status(s, ScenarioData.S_OK, ST_CRAFTING, s.aItem);
            return;
        }
        if (!io.github.horonet.me.craft.CraftService.INSTANCE.craftables(g).contains(key)) {
            status(s, ScenarioData.S_DO, ST_FAILED, "no pattern");
            return;
        }
        io.github.horonet.me.craft.CraftPlanner.Plan plan = io.github.horonet.me.craft.CraftService.planNow(g, key,
                Math.max(1, Math.min(s.aCount, 100000)));
        String err = io.github.horonet.me.craft.CraftService.start(g, plan, null, null, "rules " + hostname());
        if (err.isEmpty()) {
            status(s, ScenarioData.S_OK, ST_CRAFTING, s.aCount + " " + s.aItem);
        } else {
            status(s, ScenarioData.S_DO, ST_FAILED, io.github.horonet.me.craft.CraftCli.errText(err));
        }
    }

    private static String trimPercent(String s) {
        String t = s.startsWith("%") ? s.substring(1).trim() : s;
        return t.length() > 96 ? t.substring(0, 96) : t;
    }

    private void move(ServerLevel sl, ScenarioData s) {
        if (s.aFrom.isEmpty() || s.aTo.isEmpty()) {
            status(s, ScenarioData.S_DO, ST_NO_TARGET, "");
            return;
        }
        IItemHandler from = storage(sl, s, s.aFrom);
        if (from == null) {
            return;
        }
        IItemHandler to = storage(sl, s, s.aTo);
        if (to == null) {
            return;
        }
        if (from == to) {
            status(s, ScenarioData.S_DO, ST_NOTHING, "");
            return;
        }
        Item item = item(s.aItem);
        int left = Math.min(s.aCount, MOVE_LIMIT);
        int moved = 0;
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
            int n = got.getCount();
            ItemStack back = ItemHandlerHelper.insertItemStacked(to, got, false);
            n -= back.getCount();
            left -= n;
            moved += n;
            if (!back.isEmpty()) { // the target changed its mind: return it, never lose it
                back = ItemHandlerHelper.insertItemStacked(from, back, false);
                if (!back.isEmpty()) {
                    Containers.dropItemStack(sl, worldPosition.getX() + 0.5, worldPosition.getY() + 1,
                            worldPosition.getZ() + 0.5, back);
                }
            }
        }
        if (moved > 0) {
            status(s, ScenarioData.S_OK, ST_MOVED, moved + " " + (item == null ? "" : s.aItem));
        } else {
            status(s, ScenarioData.S_OK, ST_NOTHING, "");
        }
    }

    /** The inventory behind a storage interface named by IP / DNS name, if STORAGE reaches it; else sets the status. */
    @Nullable
    private IItemHandler storage(ServerLevel sl, ScenarioData s, String target) {
        Remote.Found f = Remote.find(sl, this, target, Proto.STORAGE);
        if (!f.ok()) {
            status(s, ScenarioData.S_DO, f.reason(), f.detail().isEmpty() ? target : f.detail());
            return null;
        }
        if (!(f.host().device() instanceof StorageInterfaceBlockEntity si)) {
            status(s, ScenarioData.S_DO, ST_NOT_STORAGE, target);
            return null;
        }
        if (!si.usableBy(owner())) {
            status(s, ScenarioData.S_DO, ST_NOT_SHARED, si.hostname());
            return null;
        }
        IItemHandler h = si.inventory();
        if (h == null) {
            status(s, ScenarioData.S_DO, TraceResult.SERVICE_OFF, target);
        }
        return h;
    }

    private void status(ScenarioData s, int code, String key, String arg) {
        String a = arg == null ? "" : arg.length() > 96 ? arg.substring(0, 96) : arg;
        if (s.statusCode != code || !s.status.equals(key) || !s.statusArg.equals(a)) {
            s.statusCode = code;
            s.status = key;
            s.statusArg = a;
            setChanged();
        }
    }

    @Nullable
    static Item item(String id) {
        if (id == null || id.isEmpty()) {
            return null;
        }
        ResourceLocation rl = ResourceLocation.tryParse(id);
        return rl == null ? null : BuiltInRegistries.ITEM.getOptional(rl).orElse(null);
    }

    private void updatePower() {
        setRedstone(powered() ? 15 : 0);
        BlockState st = getBlockState();
        if (level != null && st.hasProperty(ScenarioBlock.POWERED) && st.getValue(ScenarioBlock.POWERED) != powered()) {
            level.setBlock(worldPosition, st.setValue(ScenarioBlock.POWERED, powered()), 3);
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
        tag.putBoolean("service", service);
    }

    @Override
    protected void loadExtra(CompoundTag tag, HolderLookup.Provider registries) {
        scenarios.clear();
        ListTag list = tag.getList("scenarios", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size() && scenarios.size() < ScenarioPayloads.MAX; i++) {
            ScenarioData d = ScenarioData.load(list.getCompound(i));
            if (d != null) {
                scenarios.add(d);
            }
        }
        steady = tag.getBoolean("steady");
        service = !tag.contains("service") || tag.getBoolean("service");
        resetState();
    }

    @Override
    protected void writeSync(CompoundTag tag, ServerPlayer viewer) {
        CompoundTag s = new CompoundTag();
        s.putBoolean("service", service);
        s.putInt("rules", scenarios.size());
        s.putInt("output", power());
        tag.put("scenario", s);
    }
}
