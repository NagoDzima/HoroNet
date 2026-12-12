package io.github.horonet.network;

import io.github.horonet.HoroNet;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Server -> client: a device's config + live status (layout in docs/sync-0.14.md). {@code open} = open the
 * device's screen (right-click); otherwise only refresh a screen that is already open for this device.
 * The tablet uses {@link #TABLET_POS} with kind TABLET.
 */
public record DeviceSyncPayload(BlockPos pos, int slot, int kind, boolean open, CompoundTag data) implements CustomPacketPayload {
    public static final BlockPos TABLET_POS = BlockPos.ZERO;
    public static final Type<DeviceSyncPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(HoroNet.MODID, "device_sync"));
    public static final StreamCodec<FriendlyByteBuf, DeviceSyncPayload> STREAM_CODEC = StreamCodec.composite(
            BlockPos.STREAM_CODEC, DeviceSyncPayload::pos,
            ByteBufCodecs.VAR_INT, DeviceSyncPayload::slot,
            ByteBufCodecs.VAR_INT, DeviceSyncPayload::kind,
            ByteBufCodecs.BOOL, DeviceSyncPayload::open,
            ByteBufCodecs.COMPOUND_TAG, DeviceSyncPayload::data,
            DeviceSyncPayload::new);

    /** The kind as an enum. */
    public io.github.horonet.net.Kind kindEnum() {
        return io.github.horonet.net.Kind.byOrdinal(kind);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
