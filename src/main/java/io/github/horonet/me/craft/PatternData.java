package io.github.horonet.me.craft;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.github.horonet.me.MeKey;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.annotation.Nullable;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.item.ItemStack;

/**
 * What an encoded pattern says (data component {@code horonet:pattern}).
 * <ul>
 *   <li>CRAFTING ({@code processing = false}): {@code inputs} = the 3x3 grid (9 entries, empty = free cell, count 1),
 *   {@code outputs} = the one result, resolved from the recipe when the pattern was encoded.
 *   {@code substitutes} = other items the recipe accepts in a cell may be used.</li>
 *   <li>PROCESSING: {@code inputs} = 1..9 stacks (with counts) pushed into a machine, {@code outputs} = 1..3 stacks
 *   expected back.</li>
 * </ul>
 * Equality compares the stacks by item, components and count (ItemStack itself has identity equality), so equal
 * patterns stack, compare equal as storage keys and can be matched between a job and a provider.
 */
public record PatternData(boolean processing, boolean substitutes, List<ItemStack> inputs, List<ItemStack> outputs) {
    public static final int MAX_INPUTS = 9;
    public static final int MAX_OUTPUTS = 3;
    public static final int MAX_COUNT = 99;

    public static final Codec<PatternData> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.BOOL.fieldOf("processing").forGetter(PatternData::processing),
            Codec.BOOL.optionalFieldOf("substitutes", false).forGetter(PatternData::substitutes),
            ItemStack.OPTIONAL_CODEC.listOf().fieldOf("inputs").forGetter(PatternData::inputs),
            ItemStack.OPTIONAL_CODEC.listOf().fieldOf("outputs").forGetter(PatternData::outputs)
    ).apply(i, PatternData::new));

    public static final StreamCodec<RegistryFriendlyByteBuf, PatternData> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.BOOL, PatternData::processing,
            ByteBufCodecs.BOOL, PatternData::substitutes,
            ItemStack.OPTIONAL_STREAM_CODEC.apply(ByteBufCodecs.list(MAX_INPUTS)), PatternData::inputs,
            ItemStack.OPTIONAL_STREAM_CODEC.apply(ByteBufCodecs.list(MAX_OUTPUTS)), PatternData::outputs,
            PatternData::new);

    public PatternData {
        inputs = copyAll(inputs, MAX_INPUTS);
        outputs = copyAll(outputs, MAX_OUTPUTS);
    }

    private static List<ItemStack> copyAll(List<ItemStack> in, int max) {
        List<ItemStack> out = new ArrayList<>();
        for (int i = 0; i < in.size() && i < max; i++) {
            ItemStack s = in.get(i);
            out.add(s == null || s.isEmpty() ? ItemStack.EMPTY : s.copyWithCount(Math.max(1, Math.min(MAX_COUNT, s.getCount()))));
        }
        return List.copyOf(out);
    }

    /** A sane pattern: something in, something out. */
    public boolean valid() {
        boolean anyIn = false;
        for (ItemStack s : inputs) {
            anyIn |= !s.isEmpty();
        }
        boolean anyOut = false;
        for (ItemStack s : outputs) {
            anyOut |= !s.isEmpty();
        }
        return anyIn && anyOut && (processing || inputs.size() == 9 && outputs.size() == 1);
    }

    /** The first output (what the pattern is "for"). */
    public ItemStack primaryOutput() {
        for (ItemStack s : outputs) {
            if (!s.isEmpty()) {
                return s;
            }
        }
        return ItemStack.EMPTY;
    }

    /** Outputs per run, summed by key. */
    public Map<MeKey, Long> outputTotals() {
        return totals(outputs);
    }

    /** Inputs per run, summed by key (primary items, no substitutes). */
    public Map<MeKey, Long> inputTotals() {
        return totals(inputs);
    }

    private static Map<MeKey, Long> totals(List<ItemStack> list) {
        Map<MeKey, Long> m = new LinkedHashMap<>();
        for (ItemStack s : list) {
            MeKey k = MeKey.of(s);
            if (k != null) {
                m.merge(k, (long) s.getCount(), Long::sum);
            }
        }
        return m;
    }

    @Nullable
    public static PatternData of(ItemStack stack) {
        return stack.isEmpty() ? null : stack.get(CraftRegistry.PATTERN.get());
    }

    // ------------------------------------------------------------------ equality by content

    private static boolean same(List<ItemStack> a, List<ItemStack> b) {
        if (a.size() != b.size()) {
            return false;
        }
        for (int i = 0; i < a.size(); i++) {
            if (!ItemStack.matches(a.get(i), b.get(i))) {
                return false;
            }
        }
        return true;
    }

    private static int hash(List<ItemStack> l) {
        int h = 1;
        for (ItemStack s : l) {
            h = 31 * h + (s.isEmpty() ? 0 : ItemStack.hashItemAndComponents(s) * 31 + s.getCount());
        }
        return h;
    }

    @Override
    public boolean equals(Object o) {
        return this == o || o instanceof PatternData p && p.processing == processing && p.substitutes == substitutes
                && same(p.inputs, inputs) && same(p.outputs, outputs);
    }

    @Override
    public int hashCode() {
        return ((Boolean.hashCode(processing) * 31 + Boolean.hashCode(substitutes)) * 31 + hash(inputs)) * 31 + hash(outputs);
    }

    @Override
    public String toString() {
        return (processing ? "processing " : "crafting ") + primaryOutput();
    }
}
