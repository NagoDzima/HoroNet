package io.github.horonet.network;

import io.github.horonet.HoroNet;
import io.netty.buffer.ByteBuf;
import java.util.UUID;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Client -> server: remove the wire {@code id}; {@code segment} is the part the player aimed at (reach check). */
public record WireRemovePayload(UUID id, int segment) implements CustomPacketPayload {
    public static final Type<WireRemovePayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(HoroNet.MODID, "wire_remove"));

    public static final StreamCodec<ByteBuf, WireRemovePayload> STREAM_CODEC = StreamCodec.composite(
            UUIDUtil.STREAM_CODEC, WireRemovePayload::id, ByteBufCodecs.VAR_INT, WireRemovePayload::segment,
            WireRemovePayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
