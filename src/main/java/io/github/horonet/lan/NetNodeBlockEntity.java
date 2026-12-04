package io.github.horonet.lan;

import io.github.horonet.terminal.HoroRegistry;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Repeaters, DHCP and DNS servers, configured like in Cisco Packet Tracer:
 * <ul>
 *   <li>servers have a static address of their own and a service switch;</li>
 *   <li>DHCP: a pool (default gateway, DNS server, start address, maximum number of users);</li>
 *   <li>DNS: a table of A records (name -> address);</li>
 *   <li>repeaters: the router they were connected to by a player (nothing joins by itself).</li>
 * </ul>
 */
public class NetNodeBlockEntity extends BlockEntity {
    /** Own address (last part), 0 = not configured. */
    int ip;
    /** Service on / off (DHCP and DNS). */
    boolean enabled = true;
    /** DHCP pool: first address and how many clients at most. */
    int poolStart;
    int poolMax = 50;
    /** DHCP pool: what clients are told (last parts), 0 = empty. */
    int poolGateway;
    int poolDns;
    /** DNS: address (last part) -> name. */
    final Map<Integer, String> records = new LinkedHashMap<>();
    /** Who placed it (DHCP / DNS): only they configure it, and only their own routers use it. */
    @Nullable java.util.UUID owner;
    /** Repeater: the router it was connected to. */
    @Nullable BlockPos link;
    /** Computed by the router's scan: the server answers (address set, no conflict, service on). */
    boolean online;

    public NetNodeBlockEntity(BlockPos pos, BlockState state) {
        super(HoroRegistry.NET_NODE_BE.get(), pos, state);
    }

    public NetIndex.Kind kind() {
        return getBlockState().getBlock() instanceof NetBlock nb ? nb.kind : NetIndex.Kind.REPEATER;
    }

    public int ip() {
        return ip;
    }

    /** Last address of the DHCP pool. */
    int poolEnd() {
        return poolStart <= 0 ? 0 : Math.min(254, poolStart + Math.max(1, poolMax) - 1);
    }

    @Override
    public void onLoad() {
        super.onLoad();
        if (level != null) {
            NetIndex.add(level, kind(), worldPosition);
        }
    }

    @Override
    public void setRemoved() {
        super.setRemoved();
        if (level != null) {
            NetIndex.remove(level, kind(), worldPosition);
        }
    }

    @Override
    public void onChunkUnloaded() {
        super.onChunkUnloaded();
        if (level != null) {
            NetIndex.remove(level, kind(), worldPosition);
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        tag.putInt("ip", ip);
        tag.putBoolean("enabled", enabled);
        tag.putInt("poolStart", poolStart);
        tag.putInt("poolMax", poolMax);
        tag.putInt("poolGateway", poolGateway);
        tag.putInt("poolDns", poolDns);
        CompoundTag recs = new CompoundTag();
        records.forEach((k, v) -> recs.putString(String.valueOf(k), v));
        tag.put("records", recs);
        if (link != null) {
            tag.putLong("link", link.asLong());
        }
        if (owner != null) {
            tag.putUUID("owner", owner);
        }
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        ip = octet(tag.getInt("ip"));
        enabled = !tag.contains("enabled") || tag.getBoolean("enabled");
        poolStart = octet(tag.getInt("poolStart"));
        if (tag.contains("poolMax")) {
            poolMax = Math.max(1, Math.min(254, tag.getInt("poolMax")));
        } else if (tag.contains("poolEnd")) { // 0.12: start..end
            poolMax = Math.max(1, Math.min(254, tag.getInt("poolEnd") - poolStart + 1));
        }
        poolGateway = octet(tag.getInt("poolGateway"));
        if (!tag.contains("poolMax") && poolStart > 0 && poolGateway == 0) {
            poolGateway = 1; // 0.12 pools had no gateway; old routers migrate to .1
        }
        poolDns = octet(tag.getInt("poolDns"));
        records.clear();
        CompoundTag recs = tag.getCompound("records");
        for (String k : recs.getAllKeys()) {
            try {
                int a = Integer.parseInt(k);
                if (a >= 1 && a <= 254 && records.size() < 256) {
                    records.put(a, RouterBlockEntity.cleanHost(recs.getString(k)));
                }
            } catch (NumberFormatException ignored) {
                // a broken record is dropped
            }
        }
        link = tag.contains("link") ? BlockPos.of(tag.getLong("link")) : null;
        owner = tag.hasUUID("owner") ? tag.getUUID("owner") : null;
    }

    /** Owner check; an unowned (pre-0.13) server is claimed by the first network owner who edits it. */
    boolean ownedBy(java.util.UUID id) {
        if (owner == null) {
            owner = id;
            setChanged();
        }
        return owner.equals(id);
    }

    static int octet(int v) {
        return v >= 1 && v <= 254 ? v : 0;
    }
}
