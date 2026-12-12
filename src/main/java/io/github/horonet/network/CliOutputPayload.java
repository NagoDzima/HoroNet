package io.github.horonet.network;

import io.github.horonet.HoroNet;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Server -> client: output of a command line and the prompt to show next (e.g. "R1(config-if)#").
 * Sizes are capped in the constructor so encoding never fails: {@link #MAX_LINES} lines of {@link #MAX_WIDTH}.
 */
public record CliOutputPayload(BlockPos pos, int slot, boolean tablet, String prompt, List<String> lines)
        implements CustomPacketPayload {
    public static final int MAX_LINES = 512;
    public static final int MAX_WIDTH = 256;
    public static final int MAX_PROMPT = 64;
    public static final Type<CliOutputPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(HoroNet.MODID, "cli_output"));
    public static final StreamCodec<FriendlyByteBuf, CliOutputPayload> STREAM_CODEC = StreamCodec.composite(
            BlockPos.STREAM_CODEC, CliOutputPayload::pos,
            ByteBufCodecs.VAR_INT, CliOutputPayload::slot,
            ByteBufCodecs.BOOL, CliOutputPayload::tablet,
            ByteBufCodecs.stringUtf8(MAX_PROMPT), CliOutputPayload::prompt,
            ByteBufCodecs.stringUtf8(MAX_WIDTH).apply(ByteBufCodecs.list(MAX_LINES)), CliOutputPayload::lines,
            CliOutputPayload::new);

    public CliOutputPayload {
        if (prompt.length() > MAX_PROMPT) {
            prompt = prompt.substring(0, MAX_PROMPT);
        }
        List<String> capped = new ArrayList<>(Math.min(lines.size(), MAX_LINES));
        for (String l : lines) {
            if (capped.size() >= MAX_LINES) {
                break;
            }
            capped.add(l.length() > MAX_WIDTH ? l.substring(0, MAX_WIDTH) : l);
        }
        lines = List.copyOf(capped);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
