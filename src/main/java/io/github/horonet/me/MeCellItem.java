package io.github.horonet.me;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;

/**
 * A storage cell (1k / 4k / 16k / 64k bytes). The item carries only its id ({@code horonet:cell_id}, given when it
 * first enters a drive) and a cached summary for the tooltip ({@code horonet:cell_summary}); the contents live in
 * {@link MeCells}. Copying a cell in creative mode copies the id, so both copies show the same contents.
 */
public class MeCellItem extends Item {
    /** Tooltip summary, refreshed by the drive holding the cell. */
    public record Summary(long bytes, int types) {
        public static final Codec<Summary> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.LONG.fieldOf("bytes").forGetter(Summary::bytes),
                Codec.INT.fieldOf("types").forGetter(Summary::types)).apply(i, Summary::new));
        public static final StreamCodec<RegistryFriendlyByteBuf, Summary> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_LONG, Summary::bytes, ByteBufCodecs.VAR_INT, Summary::types, Summary::new);
    }

    private final long bytes;
    private final String tier;

    public MeCellItem(Properties properties, long bytes, String tier) {
        super(properties);
        this.bytes = bytes;
        this.tier = tier;
    }

    public long bytes() {
        return bytes;
    }

    public String tierName() {
        return tier;
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        Summary s = stack.get(MeRegistry.CELL_SUMMARY.get());
        long used = s == null ? 0 : s.bytes();
        int types = s == null ? 0 : s.types();
        tooltip.add(Component.translatable("horonet.me.cell.bytes", used, bytes).withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("horonet.me.cell.types", types, MeCells.MAX_TYPES).withStyle(ChatFormatting.GRAY));
        if (!stack.has(MeRegistry.CELL_ID.get())) {
            tooltip.add(Component.translatable("horonet.me.cell.new").withStyle(ChatFormatting.DARK_GRAY));
        }
    }
}
