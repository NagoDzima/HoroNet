package io.github.horonet.me;

import io.github.horonet.net.Ip;
import io.github.horonet.net.NetDeviceBlockEntity;
import io.github.horonet.net.config.Text;
import java.util.Locale;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Base of every ME block. Non-controller devices point at their controller with {@code me server IP|NAME}
 * (resolved through the device's own DNS server, like a client pointing at a server) and join its grid when
 * {@link MeWorld} finds the controller reachable with {@link io.github.horonet.net.Proto#ME} and the owner rule
 * allows it. The link (or the reason why not) is runtime state kept here.
 *
 * <p>ME-2 blocks (pattern provider, assembler, crafting CPU) extend this class; they get {@link #grid()} for free.
 */
public class MeDeviceBlockEntity extends NetDeviceBlockEntity {
    public static final int MAX_TARGET = 64;

    /** "me server" target: an IP address or DNS name ("" = none). */
    protected String meServer = "";
    // runtime, server only (set by MeWorld)
    @Nullable private BlockPos controllerPos;
    private String meReason = MeWorld.NO_SERVER;
    private String meDetail = "";

    public MeDeviceBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
    }

    // ------------------------------------------------------------------ config

    public String meServer() {
        return meServer;
    }

    /** Sets the controller target ("" = none); false if it is neither an IP address nor a DNS name. */
    public boolean setMeServer(String target) {
        String t = target == null ? "" : target.trim().toLowerCase(Locale.ROOT);
        if (!t.isEmpty() && Ip.parse(t).isEmpty() && !Text.DNS_NAME.matcher(t).matches()) {
            return false;
        }
        meServer = t.length() > MAX_TARGET ? t.substring(0, MAX_TARGET) : t;
        setChanged();
        if (level != null) {
            MeWorld.markDirty(level);
        }
        return true;
    }

    // ------------------------------------------------------------------ link (runtime)

    /** Called by {@link MeWorld} after each membership pass. */
    void setLink(@Nullable BlockPos controller, String reason, String detail) {
        controllerPos = controller;
        meReason = reason;
        meDetail = detail;
    }

    public boolean online() {
        return controllerPos != null && grid() != null;
    }

    /** Lang key why this device is not in a grid ("" = online). */
    public String meReason() {
        return online() ? "" : meReason;
    }

    public String meDetail() {
        return meDetail;
    }

    @Nullable
    public BlockPos controllerPos() {
        return controllerPos;
    }

    /** The controller this device is linked to (loaded), or null. */
    @Nullable
    public MeControllerBlockEntity controller() {
        if (controllerPos == null || !(level instanceof ServerLevel sl) || !sl.isLoaded(controllerPos)) {
            return null;
        }
        return sl.getBlockEntity(controllerPos) instanceof MeControllerBlockEntity c && !c.isRemoved() ? c : null;
    }

    /** The grid this device belongs to, or null (offline). The controller is its own grid's member. */
    @Nullable
    public MeGrid grid() {
        MeControllerBlockEntity c = controller();
        return c == null ? null : c.grid();
    }

    // ------------------------------------------------------------------ lifecycle

    @Override
    public void onLoad() {
        super.onLoad();
        if (level != null && !level.isClientSide) {
            MeWorld.markDirty(level);
        }
    }

    @Override
    public void setRemoved() {
        super.setRemoved();
        if (level != null && !level.isClientSide) {
            MeWorld.markDirty(level);
        }
    }

    // ------------------------------------------------------------------ saving / sync

    @Override
    protected void saveExtra(CompoundTag tag, HolderLookup.Provider registries) {
        tag.putString("meServer", meServer);
        CompoundTag me = new CompoundTag();
        saveMe(me, registries);
        tag.put("me", me);
    }

    @Override
    protected void loadExtra(CompoundTag tag, HolderLookup.Provider registries) {
        String t = Text.clean(tag.getString("meServer"), MAX_TARGET).toLowerCase(Locale.ROOT);
        meServer = t.isEmpty() || Ip.parse(t).isPresent() || Text.DNS_NAME.matcher(t).matches() ? t : "";
        loadMe(tag.getCompound("me"), registries);
    }

    /** Subclass data (saved under "hn.extra.me"). */
    protected void saveMe(CompoundTag tag, HolderLookup.Provider registries) {
    }

    protected void loadMe(CompoundTag tag, HolderLookup.Provider registries) {
    }

    @Override
    protected void writeSync(CompoundTag tag, ServerPlayer viewer) {
        CompoundTag me = new CompoundTag();
        me.putString("server", meServer);
        me.putBoolean("online", online());
        me.putString("reason", meReason());
        me.putString("detail", meDetail);
        MeControllerBlockEntity c = controller();
        me.putString("controller", c == null ? "" : c.hostname());
        writeMeSync(me, viewer);
        tag.put("me", me);
    }

    /** Subclass live data for the device window, inside the "me" compound. */
    protected void writeMeSync(CompoundTag me, ServerPlayer viewer) {
    }

    /** Lines for "show me" (English, CLI). */
    public java.util.List<String> showMeLines() {
        java.util.List<String> out = new java.util.ArrayList<>();
        out.add("ME server ........ " + (meServer.isEmpty() ? "(not set: me server IP|NAME)" : meServer));
        MeControllerBlockEntity c = controller();
        if (online() && c != null) {
            out.add("State ............ online, controller " + c.hostname());
        } else {
            out.add("State ............ offline: " + MeWorld.shortReason(meReason, meDetail));
        }
        return out;
    }
}
