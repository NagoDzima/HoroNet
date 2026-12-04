package io.github.horonet.network;

import io.github.horonet.HoroNet;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Server -> player: the screen of a network node. kind 0 = DHCP server, 1 = DNS server, 2 = repeater.
 * entries: DHCP leases (address, device), DNS records (address, name) or, for a repeater, the networks it can
 * join (id = router position, ip = 1 if connected to it, text = network name); suggestions: DNS only, devices
 * that have no name yet.
 */
public record ServiceSyncPayload(BlockPos pos, int kind, boolean owner, String ssid, String subnet, int routerIp,
                                 int ip, boolean enabled, boolean online, int poolStart, int poolMax,
                                 int poolGateway, int poolDns, List<Row> entries, List<Row> suggestions)
        implements CustomPacketPayload {
    public record Row(long id, int ip, String text) {}

    public static final int DHCP = 0;
    public static final int DNS = 1;
    public static final int REPEATER = 2;

    public static final Type<ServiceSyncPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(HoroNet.MODID, "service_sync"));

    public static final StreamCodec<FriendlyByteBuf, ServiceSyncPayload> STREAM_CODEC =
            StreamCodec.of((buf, p) -> p.write(buf), ServiceSyncPayload::read);

    public String full(int last) {
        return Ip.full(subnet, last);
    }

    private void write(FriendlyByteBuf buf) {
        buf.writeBlockPos(pos);
        buf.writeVarInt(kind);
        buf.writeBoolean(owner);
        buf.writeUtf(ssid, 32);
        buf.writeUtf(subnet, 16);
        buf.writeVarInt(routerIp);
        buf.writeVarInt(ip);
        buf.writeBoolean(enabled);
        buf.writeBoolean(online);
        buf.writeVarInt(poolStart);
        buf.writeVarInt(poolMax);
        buf.writeVarInt(poolGateway);
        buf.writeVarInt(poolDns);
        rows(buf, entries);
        rows(buf, suggestions);
    }

    private static void rows(FriendlyByteBuf buf, List<Row> rows) {
        int n = Math.min(256, rows.size());
        buf.writeVarInt(n);
        for (int i = 0; i < n; i++) {
            buf.writeLong(rows.get(i).id());
            buf.writeVarInt(rows.get(i).ip());
            String t = rows.get(i).text();
            buf.writeUtf(t.length() > 48 ? t.substring(0, 48) : t, 48);
        }
    }

    private static List<Row> readRows(FriendlyByteBuf buf) {
        int n = buf.readVarInt();
        if (n > 256 || n < 0) {
            throw new io.netty.handler.codec.DecoderException("too many rows");
        }
        List<Row> out = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            out.add(new Row(buf.readLong(), buf.readVarInt(), buf.readUtf(48)));
        }
        return out;
    }

    private static ServiceSyncPayload read(FriendlyByteBuf buf) {
        return new ServiceSyncPayload(buf.readBlockPos(), buf.readVarInt(), buf.readBoolean(), buf.readUtf(32),
                buf.readUtf(16), buf.readVarInt(), buf.readVarInt(), buf.readBoolean(), buf.readBoolean(),
                buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), readRows(buf), readRows(buf));
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
