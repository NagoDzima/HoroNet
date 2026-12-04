package io.github.horonet.network;

import io.github.horonet.HoroNet;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.BlockPos;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Client -> server: one change in the router settings screen (validated on the server). */
public record RouterActionPayload(BlockPos router, int action, long target, int value, String text)
        implements CustomPacketPayload {
    public static final int SET_SSID = 0;
    /** IP configuration of a device: value = Ip.pack(ip, gateway, dns, dhcp ? 1 : 0). */
    public static final int SET_IP = 1;
    public static final int SET_HOST = 2;
    public static final int TOGGLE_TERMINAL = 3;
    public static final int TOGGLE_INCLUDE = 4;
    public static final int ADD_PLAYER = 5;
    public static final int REMOVE_PLAYER = 6;
    public static final int SET_OPEN = 7;
    public static final int REFRESH = 8;
    /** The router's interface address, text = "192.168.1.1". */
    public static final int SET_INTERFACE = 9;
    /** Every device without an address switches to DHCP. */
    public static final int ALL_DHCP = 10;

    public static final Type<RouterActionPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(HoroNet.MODID, "router_action"));

    public static final StreamCodec<ByteBuf, RouterActionPayload> STREAM_CODEC = StreamCodec.composite(
            BlockPos.STREAM_CODEC, RouterActionPayload::router,
            ByteBufCodecs.VAR_INT, RouterActionPayload::action,
            ByteBufCodecs.VAR_LONG, RouterActionPayload::target,
            ByteBufCodecs.VAR_INT, RouterActionPayload::value,
            ByteBufCodecs.stringUtf8(32), RouterActionPayload::text,
            RouterActionPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
