package io.github.horonet.network;

import io.github.horonet.HoroNet;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.BlockPos;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Client -> server: the window of the device at pos was closed (closes the device's front lid, see Lids). */
public record DeviceClosePayload(BlockPos pos) implements CustomPacketPayload {
    public static final Type<DeviceClosePayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(HoroNet.MODID, "device_close"));

    public static final StreamCodec<ByteBuf, DeviceClosePayload> STREAM_CODEC =
            BlockPos.STREAM_CODEC.map(DeviceClosePayload::new, DeviceClosePayload::pos);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
