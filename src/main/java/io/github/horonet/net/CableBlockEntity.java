package io.github.horonet.net;

import io.github.horonet.net.cabinet.CabinetBlock;
import io.github.horonet.net.engine.NetEngine;
import io.github.horonet.terminal.HoroRegistry;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.client.model.data.ModelData;
import net.neoforged.neoforge.client.model.data.ModelProperty;

/**
 * The strands of a cable block: at most one per {@link DyeColor}, each with a connection mask (bit =
 * {@link Direction#ordinal()}), plus which strand is plugged into each adjacent device. Never empty.
 *
 * <p><b>Migration:</b> cables saved before 0.17 have no block entity. Whoever first asks for it gets one built by
 * this constructor from the old block state (colour + six side flags), so nothing is lost; until then every reader
 * goes through {@link CableBlock#strands}, which falls back to the same state.
 */
public class CableBlockEntity extends BlockEntity {
    public static final ModelProperty<Map<DyeColor, Integer>> STRANDS = new ModelProperty<>();

    private final EnumMap<DyeColor, Integer> strands = new EnumMap<>(DyeColor.class);
    private final EnumMap<Direction, DyeColor> plugs = new EnumMap<>(Direction.class);

    public CableBlockEntity(BlockPos pos, BlockState state) {
        super(HoroRegistry.CABLE_BE.get(), pos, state);
        strands.putAll(CableBlock.legacyStrands(state));
    }

    public Map<DyeColor, Integer> strands() {
        return Collections.unmodifiableMap(strands);
    }

    /** The strand a device on this side is plugged into: the stored choice, else the first colour. */
    public DyeColor plug(Direction dir) {
        DyeColor c = plugs.get(dir);
        return c != null && strands.containsKey(c) ? c : strands.keySet().iterator().next();
    }

    // ------------------------------------------------------------------ server edits

    /** Recomputes the connection masks from the neighbours; unloaded neighbours keep their bits. */
    public void refresh(ServerLevel level) {
        EnumMap<DyeColor, Integer> next = new EnumMap<>(DyeColor.class);
        strands.keySet().forEach(c -> next.put(c, 0));
        EnumMap<Direction, DyeColor> oldPlugs = new EnumMap<>(Direction.class);
        oldPlugs.putAll(plugs);
        for (Direction dir : Direction.values()) {
            BlockPos n = worldPosition.relative(dir);
            int bit = 1 << dir.ordinal();
            if (!level.isLoaded(n)) {
                strands.forEach((c, mask) -> next.merge(c, mask & bit, (a, b) -> a | b));
                continue;
            }
            BlockState ns = level.getBlockState(n);
            if (ns.getBlock() instanceof CableBlock) {
                plugs.remove(dir);
                for (DyeColor c : CableBlock.strands(level, n).keySet()) {
                    next.computeIfPresent(c, (k, m) -> m | bit);
                }
            } else if (ns.getBlock() instanceof CabinetBlock && CabinetBlock.facing(ns) == dir) {
                plugs.remove(dir); // the cabinet's back face takes every strand (its uplink ports)
                next.replaceAll((c, mask) -> mask | bit);
            } else if (ns.getBlock() instanceof NetDeviceBlock d && d.isPort(ns, dir.getOpposite())
                    && !io.github.horonet.net.wire.Ports.wiredFace(level, n, dir.getOpposite())) {
                DyeColor c = plug(dir);
                plugs.put(dir, c);
                next.merge(c, bit, (a, b) -> a | b);
            } else {
                plugs.remove(dir);
            }
        }
        if (!next.equals(strands) || !plugs.equals(oldPlugs)) {
            strands.putAll(next);
            sync();
        }
    }

    public void addStrand(ServerLevel level, DyeColor color) {
        refresh(level); // remember the current plugs first: a new strand must not steal a device
        strands.putIfAbsent(color, 0);
        changed(level);
    }

    public void removeStrand(ServerLevel level, DyeColor color) {
        if (strands.size() < 2 || strands.remove(color) == null) {
            return;
        }
        plugs.values().removeIf(c -> c == color);
        changed(level);
    }

    public void recolor(ServerLevel level, DyeColor from, DyeColor to) {
        if (!strands.containsKey(from) || strands.containsKey(to)) {
            return;
        }
        refresh(level);
        strands.put(to, strands.remove(from));
        plugs.replaceAll((d, c) -> c == from ? to : c);
        changed(level);
    }

    /** Plugs the next strand (in colour order) into the device on this side. */
    public DyeColor cyclePlug(ServerLevel level, Direction dir) {
        DyeColor[] all = strands.keySet().toArray(DyeColor[]::new);
        DyeColor current = plug(dir);
        int i = 0;
        while (all[i] != current) {
            i++;
        }
        DyeColor next = all[(i + 1) % all.length];
        plugs.put(dir, next);
        changed(level);
        return next;
    }

    private void changed(ServerLevel level) {
        sync();
        CableBlock.refreshAround(level, worldPosition);
    }

    private void sync() {
        setChanged();
        if (level != null) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
            NetEngine.markDirty(level);
        }
    }

    // ------------------------------------------------------------------ data

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        CompoundTag s = new CompoundTag();
        strands.forEach((c, mask) -> s.putByte(c.getName(), mask.byteValue()));
        tag.put("strands", s);
        CompoundTag p = new CompoundTag();
        plugs.forEach((d, c) -> p.putString(d.getName(), c.getName()));
        tag.put("plugs", p);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        CompoundTag s = tag.getCompound("strands");
        EnumMap<DyeColor, Integer> loaded = new EnumMap<>(DyeColor.class);
        for (String key : s.getAllKeys()) {
            DyeColor c = color(key);
            if (c != null) {
                loaded.put(c, s.getByte(key) & 63);
            }
        }
        if (!loaded.isEmpty()) {
            strands.clear();
            strands.putAll(loaded);
        }
        plugs.clear();
        CompoundTag p = tag.getCompound("plugs");
        for (String key : p.getAllKeys()) {
            Direction d = Direction.byName(key.toLowerCase(Locale.ROOT));
            DyeColor c = color(p.getString(key));
            if (d != null && c != null) {
                plugs.put(d, c);
            }
        }
        if (level != null && level.isClientSide) {
            requestModelDataUpdate();
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    @Nullable
    private static DyeColor color(String name) {
        return DyeColor.byName(name, null);
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        return saveWithoutMetadata(registries);
    }

    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override
    public ModelData getModelData() {
        EnumMap<DyeColor, Integer> copy = new EnumMap<>(strands);
        return ModelData.builder().with(STRANDS, Collections.unmodifiableMap(copy)).build();
    }
}
