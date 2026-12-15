package io.github.horonet.network;

import io.github.horonet.HoroNet;
import io.netty.buffer.ByteBuf;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Server -> client: the player's wire in progress (start point, then the waypoints) in 1/16 block units, flat
 * x, y, z triples; at most 18 points. An empty list clears it (finish, cancel, timeout, logout, dimension change).
 */
public record WireDraftPayload(List<Integer> coords) implements CustomPacketPayload {
    public static final int MAX_POINTS = 18;
    public static final Type<WireDraftPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(HoroNet.MODID, "wire_draft"));

    public static final StreamCodec<ByteBuf, WireDraftPayload> STREAM_CODEC =
            ByteBufCodecs.VAR_INT.apply(ByteBufCodecs.list(MAX_POINTS * 3)).map(WireDraftPayload::new, WireDraftPayload::coords);

    public static WireDraftPayload of(List<int[]> points) {
        List<Integer> flat = new ArrayList<>();
        for (int[] p : points.subList(0, Math.min(points.size(), MAX_POINTS))) {
            flat.add(p[0]);
            flat.add(p[1]);
            flat.add(p[2]);
        }
        return new WireDraftPayload(flat);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
