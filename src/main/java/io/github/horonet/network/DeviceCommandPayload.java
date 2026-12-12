package io.github.horonet.network;

import io.github.horonet.HoroNet;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Client -> server: one command line for a device (GUIs and the console both send these). tablet = the player's
 * own tablet (pos is ignored). An empty line just asks for the prompt. Lines are capped at {@link #MAX_LINE}.
 */
public record DeviceCommandPayload(BlockPos pos, int slot, boolean tablet, String line) implements CustomPacketPayload {
    public static final int MAX_LINE = 256;
    public static final Type<DeviceCommandPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(HoroNet.MODID, "device_command"));
    public static final StreamCodec<FriendlyByteBuf, DeviceCommandPayload> STREAM_CODEC = StreamCodec.composite(
            BlockPos.STREAM_CODEC, DeviceCommandPayload::pos,
            ByteBufCodecs.VAR_INT, DeviceCommandPayload::slot,
            ByteBufCodecs.BOOL, DeviceCommandPayload::tablet,
            ByteBufCodecs.stringUtf8(MAX_LINE), DeviceCommandPayload::line,
            DeviceCommandPayload::new);

    public DeviceCommandPayload {
        if (line.length() > MAX_LINE) {
            line = line.substring(0, MAX_LINE);
        }
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
