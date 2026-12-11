package io.github.horonet.network;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;

/**
 * One rule of a Scenario Controller: WHEN (trigger) -> THEN (action). Devices are given by IP address or DNS name
 * (resolved from the controller each run, reach checked); items by their id ("" = any item). Shared by the block
 * entity, the packets and the screen. The status fields are written by the server only.
 */
public final class ScenarioData {
    public static final int VERSION = 2;

    // triggers
    public static final int T_REDSTONE = 0;
    public static final int T_INTERVAL = 1;
    public static final int T_SENSOR = 2;
    public static final int T_ACTIVE = 3;
    public static final int T_BELOW = 4;
    public static final int T_ABOVE = 5;
    public static final int T_DAY = 6;
    public static final int T_NIGHT = 7;
    public static final int TRIGGERS = 8;
    // compare (T_SENSOR)
    public static final int CMP_GE = 0;
    public static final int CMP_LE = 1;
    public static final int CMP_EQ = 2;
    public static final int CMPS = 3;
    // actions
    public static final int A_CONTROL = 0;
    public static final int A_MOVE = 1;
    public static final int A_MESSAGE = 2;
    public static final int A_PULSE = 3;
    public static final int A_ON = 4;
    public static final int A_OFF = 5;
    /** ME-2: order N of aItem from the ME controller aTarget (autocrafting). */
    public static final int A_ME_CRAFT = 6;
    public static final int ACTIONS = 7;
    // status codes
    public static final int S_NONE = 0;
    public static final int S_OK = 1;
    public static final int S_WHEN = 2;
    public static final int S_DO = 3;

    public static final int MAX_TARGET = 64;
    public static final int MAX_COMMAND = 48;

    public String name = "";
    public boolean enabled = true;
    public int trigger = T_INTERVAL;
    /** Trigger device: IP or DNS name (sensor / storage interface). */
    public String tTarget = "";
    public int tCmp = CMP_GE;
    public int tValue = 8;
    public String tItem = "";
    public int tCount = 16;
    public int tSeconds = 10;
    public int action = A_CONTROL;
    /** CONTROL target and its command line. */
    public String aTarget = "";
    public String aCommand = "toggle";
    public String aFrom = "";
    public String aTo = "";
    public String aItem = "";
    public int aCount = 64;
    public String aText = "";
    /** How many times it fired (shown on the screen). */
    public int fired;
    /** Last result: S_* code, a lang key (or plain text) and its argument. */
    public int statusCode = S_NONE;
    public String status = "";
    public String statusArg = "";

    public ScenarioData copy() {
        ScenarioData c = new ScenarioData();
        c.name = name;
        c.enabled = enabled;
        c.trigger = trigger;
        c.tTarget = tTarget;
        c.tCmp = tCmp;
        c.tValue = tValue;
        c.tItem = tItem;
        c.tCount = tCount;
        c.tSeconds = tSeconds;
        c.action = action;
        c.aTarget = aTarget;
        c.aCommand = aCommand;
        c.aFrom = aFrom;
        c.aTo = aTo;
        c.aItem = aItem;
        c.aCount = aCount;
        c.aText = aText;
        c.fired = fired;
        c.statusCode = statusCode;
        c.status = status;
        c.statusArg = statusArg;
        return c;
    }

    /** Copies the server-owned fields (counter and status) from another copy of the same rule. */
    public ScenarioData keepState(ScenarioData from) {
        fired = from.fired;
        statusCode = from.statusCode;
        status = from.status;
        statusArg = from.statusArg;
        return this;
    }

    /** Keeps every value in a sane range (anything from a packet goes through this). */
    public ScenarioData clean() {
        name = cut(name, 24);
        trigger = Math.floorMod(trigger, TRIGGERS);
        tCmp = Math.floorMod(tCmp, CMPS);
        tValue = Math.max(0, Math.min(15, tValue));
        action = Math.floorMod(action, ACTIONS);
        tTarget = target(tTarget);
        aTarget = target(aTarget);
        aFrom = target(aFrom);
        aTo = target(aTo);
        aCommand = cut(aCommand, MAX_COMMAND).trim();
        tItem = cut(tItem, 64);
        aItem = cut(aItem, 64);
        tCount = Math.max(0, Math.min(100000, tCount));
        tSeconds = Math.max(1, Math.min(3600, tSeconds));
        aCount = Math.max(1, Math.min(100000, aCount));
        aText = cut(aText, 64);
        fired = Math.max(0, fired);
        statusCode = Math.max(0, Math.min(S_DO, statusCode));
        status = cut(status, 96);
        statusArg = cut(statusArg, 96);
        return this;
    }

    /** IP or DNS name: lower case, no spaces. */
    private static String target(String s) {
        return cut(s, MAX_TARGET).trim().replace(" ", "").toLowerCase(java.util.Locale.ROOT);
    }

    private static String cut(String s, int n) {
        if (s == null) {
            return "";
        }
        StringBuilder b = new StringBuilder(Math.min(s.length(), n));
        for (int i = 0; i < s.length() && b.length() < n; i++) {
            char c = s.charAt(i);
            if (c >= 32 && c != 127 && c != '§') {
                b.append(c);
            }
        }
        return b.toString();
    }

    public CompoundTag save() {
        CompoundTag t = new CompoundTag();
        t.putInt("v", VERSION);
        t.putString("name", name);
        t.putBoolean("on", enabled);
        t.putInt("trigger", trigger);
        t.putString("tTarget", tTarget);
        t.putInt("tCmp", tCmp);
        t.putInt("tValue", tValue);
        t.putString("tItem", tItem);
        t.putInt("tCount", tCount);
        t.putInt("tSeconds", tSeconds);
        t.putInt("action", action);
        t.putString("aTarget", aTarget);
        t.putString("aCommand", aCommand);
        t.putString("aFrom", aFrom);
        t.putString("aTo", aTo);
        t.putString("aItem", aItem);
        t.putInt("aCount", aCount);
        t.putString("aText", aText);
        t.putInt("fired", fired);
        t.putInt("sCode", statusCode);
        t.putString("status", status);
        t.putString("sArg", statusArg);
        return t;
    }

    /** Null for rules of older versions (their numbering meant other things). */
    @javax.annotation.Nullable
    public static ScenarioData load(CompoundTag t) {
        if (t.getInt("v") != VERSION) {
            return null;
        }
        ScenarioData d = new ScenarioData();
        d.name = t.getString("name");
        d.enabled = t.getBoolean("on");
        d.trigger = t.getInt("trigger");
        d.tTarget = t.getString("tTarget");
        d.tCmp = t.getInt("tCmp");
        d.tValue = t.getInt("tValue");
        d.tItem = t.getString("tItem");
        d.tCount = t.getInt("tCount");
        d.tSeconds = t.getInt("tSeconds");
        d.action = t.getInt("action");
        d.aTarget = t.getString("aTarget");
        d.aCommand = t.getString("aCommand");
        d.aFrom = t.getString("aFrom");
        d.aTo = t.getString("aTo");
        d.aItem = t.getString("aItem");
        d.aCount = t.getInt("aCount");
        d.aText = t.getString("aText");
        d.fired = t.getInt("fired");
        d.statusCode = t.getInt("sCode");
        d.status = t.getString("status");
        d.statusArg = t.getString("sArg");
        return d.clean();
    }

    public void write(FriendlyByteBuf buf) {
        buf.writeUtf(name, 24);
        buf.writeBoolean(enabled);
        buf.writeVarInt(trigger);
        buf.writeUtf(tTarget, MAX_TARGET);
        buf.writeVarInt(tCmp);
        buf.writeVarInt(tValue);
        buf.writeUtf(tItem, 64);
        buf.writeVarInt(tCount);
        buf.writeVarInt(tSeconds);
        buf.writeVarInt(action);
        buf.writeUtf(aTarget, MAX_TARGET);
        buf.writeUtf(aCommand, MAX_COMMAND);
        buf.writeUtf(aFrom, MAX_TARGET);
        buf.writeUtf(aTo, MAX_TARGET);
        buf.writeUtf(aItem, 64);
        buf.writeVarInt(aCount);
        buf.writeUtf(aText, 64);
        buf.writeVarInt(fired);
        buf.writeVarInt(statusCode);
        buf.writeUtf(status, 96);
        buf.writeUtf(statusArg, 96);
    }

    public static ScenarioData read(FriendlyByteBuf buf) {
        ScenarioData d = new ScenarioData();
        d.name = buf.readUtf(24);
        d.enabled = buf.readBoolean();
        d.trigger = buf.readVarInt();
        d.tTarget = buf.readUtf(MAX_TARGET);
        d.tCmp = buf.readVarInt();
        d.tValue = buf.readVarInt();
        d.tItem = buf.readUtf(64);
        d.tCount = buf.readVarInt();
        d.tSeconds = buf.readVarInt();
        d.action = buf.readVarInt();
        d.aTarget = buf.readUtf(MAX_TARGET);
        d.aCommand = buf.readUtf(MAX_COMMAND);
        d.aFrom = buf.readUtf(MAX_TARGET);
        d.aTo = buf.readUtf(MAX_TARGET);
        d.aItem = buf.readUtf(64);
        d.aCount = buf.readVarInt();
        d.aText = buf.readUtf(64);
        d.fired = buf.readVarInt();
        d.statusCode = buf.readVarInt();
        d.status = buf.readUtf(96);
        d.statusArg = buf.readUtf(96);
        return d.clean();
    }
}
