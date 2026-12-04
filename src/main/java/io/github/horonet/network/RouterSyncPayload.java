package io.github.horonet.network;

import io.github.horonet.HoroNet;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Server -> player: everything the router settings screen shows. */
public record RouterSyncPayload(BlockPos router, boolean owner, String ssid, String subnet, int routerIp,
                                String ownerName, boolean open, int dhcpServers, int dnsServers, int repeaters,
                                int coverage, List<String> allowed, List<Entry> devices) implements CustomPacketPayload {
    /** One device row: its IP configuration and whether it is online. */
    public record Entry(BlockPos pos, ResourceLocation block, int ip, String host, boolean include, boolean terminal,
                        boolean storage, boolean dhcp, int gateway, int dns, boolean online, boolean client) {}

    public static final Type<RouterSyncPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(HoroNet.MODID, "router_sync"));

    public static final StreamCodec<FriendlyByteBuf, RouterSyncPayload> STREAM_CODEC =
            StreamCodec.of((buf, p) -> p.write(buf), RouterSyncPayload::read);

    public boolean configured() {
        return !subnet.isEmpty() && routerIp > 0;
    }

    public String full(int last) {
        return Ip.full(subnet, last);
    }

    private void write(FriendlyByteBuf buf) {
        buf.writeBlockPos(router);
        buf.writeBoolean(owner);
        buf.writeUtf(ssid, 32);
        buf.writeUtf(subnet, 16);
        buf.writeVarInt(routerIp);
        buf.writeUtf(ownerName, 32);
        buf.writeBoolean(open);
        buf.writeVarInt(dhcpServers);
        buf.writeVarInt(dnsServers);
        buf.writeVarInt(repeaters);
        buf.writeVarInt(coverage);
        buf.writeVarInt(allowed.size());
        for (String s : allowed) {
            buf.writeUtf(s, 32);
        }
        buf.writeVarInt(devices.size());
        for (Entry e : devices) {
            buf.writeBlockPos(e.pos());
            buf.writeResourceLocation(e.block());
            buf.writeVarInt(e.ip());
            buf.writeUtf(e.host(), 32);
            buf.writeBoolean(e.include());
            buf.writeBoolean(e.terminal());
            buf.writeBoolean(e.storage());
            buf.writeBoolean(e.dhcp());
            buf.writeVarInt(e.gateway());
            buf.writeVarInt(e.dns());
            buf.writeBoolean(e.online());
            buf.writeBoolean(e.client());
        }
    }

    private static RouterSyncPayload read(FriendlyByteBuf buf) {
        BlockPos router = buf.readBlockPos();
        boolean owner = buf.readBoolean();
        String ssid = buf.readUtf(32);
        String subnet = buf.readUtf(16);
        int routerIp = buf.readVarInt();
        String ownerName = buf.readUtf(32);
        boolean open = buf.readBoolean();
        int dhcp = buf.readVarInt();
        int dns = buf.readVarInt();
        int repeaters = buf.readVarInt();
        int coverage = buf.readVarInt();
        int na = Math.min(64, buf.readVarInt());
        List<String> allowed = new ArrayList<>(na);
        for (int i = 0; i < na; i++) {
            allowed.add(buf.readUtf(32));
        }
        int nd = Math.min(512, buf.readVarInt());
        List<Entry> devices = new ArrayList<>(nd);
        for (int i = 0; i < nd; i++) {
            devices.add(new Entry(buf.readBlockPos(), buf.readResourceLocation(), buf.readVarInt(), buf.readUtf(32),
                    buf.readBoolean(), buf.readBoolean(), buf.readBoolean(), buf.readBoolean(), buf.readVarInt(),
                    buf.readVarInt(), buf.readBoolean(), buf.readBoolean()));
        }
        return new RouterSyncPayload(router, owner, ssid, subnet, routerIp, ownerName, open, dhcp, dns, repeaters,
                coverage, allowed, devices);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
