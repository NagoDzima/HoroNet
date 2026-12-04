package io.github.horonet.network;

import io.github.horonet.HoroNet;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.BlockPos;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Client -> server: one change on a DHCP / DNS server or repeater screen (checked on the server). */
public record ServiceActionPayload(BlockPos pos, int action, int a, int b, long target, String text)
        implements CustomPacketPayload {
    /** a = Ip.pack(ip, on, 0, 0); b = Ip.pack(poolStart, poolMax, poolGateway, poolDns). */
    public static final int SET_DHCP = 0;
    /** a = Ip.pack(ip, on, 0, 0). */
    public static final int SET_DNS = 1;
    /** a = address (last part), text = name. */
    public static final int DNS_ADD = 3;
    public static final int DNS_REMOVE = 4;
    /** Repeater: connect to the router at target / disconnect. */
    public static final int LINK = 5;
    public static final int UNLINK = 6;

    public static final Type<ServiceActionPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(HoroNet.MODID, "service_action"));

    public static final StreamCodec<ByteBuf, ServiceActionPayload> STREAM_CODEC = StreamCodec.composite(
            BlockPos.STREAM_CODEC, ServiceActionPayload::pos,
            ByteBufCodecs.VAR_INT, ServiceActionPayload::action,
            ByteBufCodecs.INT, ServiceActionPayload::a,
            ByteBufCodecs.INT, ServiceActionPayload::b,
            ByteBufCodecs.VAR_LONG, ServiceActionPayload::target,
            ByteBufCodecs.stringUtf8(32), ServiceActionPayload::text,
            ServiceActionPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
