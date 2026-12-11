package io.github.horonet.me.craft;

import io.github.horonet.me.MeTerminalMenu;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.RecipeHolder;

/**
 * Server side of the crafting terminal's pattern mode: turns the client's draft into an encoded pattern on a blank
 * pattern (or rewrites the pattern already in the output slot), and wipes a pattern back to blank. The draft is only a
 * description: CRAFTING outputs are always resolved from the server's recipes.
 */
public final class PatternEncoding {
    private static final Map<UUID, long[]> FLOOD = new HashMap<>();

    private PatternEncoding() {}

    /** Draft of the pattern being edited (client only; sent with {@link CraftPayloads.Encode}). */
    public static final class Draft {
        public final ItemStack[] inputs = new ItemStack[9];
        public final ItemStack[] outputs = new ItemStack[3];
        public boolean processing;
        public boolean substitutes;

        public Draft() {
            clear();
        }

        public void clear() {
            java.util.Arrays.fill(inputs, ItemStack.EMPTY);
            java.util.Arrays.fill(outputs, ItemStack.EMPTY);
        }

        /**
         * Fills the draft from a recipe viewer ("+" in pattern mode): crafting = the 9 grid cells, processing = up to
         * 9 inputs and 3 outputs with their counts.
         */
        public void fill(List<ItemStack> in, List<ItemStack> out, boolean asProcessing) {
            clear();
            processing = asProcessing;
            int n = 0;
            for (int i = 0; i < in.size() && n < 9; i++) {
                ItemStack s = in.get(i);
                if (asProcessing && s.isEmpty()) {
                    continue; // processing inputs are a list, not positions
                }
                inputs[asProcessing ? n : i] = s.isEmpty() ? ItemStack.EMPTY
                        : s.copyWithCount(asProcessing ? Math.max(1, Math.min(PatternData.MAX_COUNT, s.getCount())) : 1);
                n = asProcessing ? n + 1 : i + 1;
            }
            int k = 0;
            for (int i = 0; i < out.size() && k < 3; i++) {
                ItemStack s = out.get(i);
                if (!s.isEmpty()) {
                    outputs[k++] = s.copyWithCount(Math.max(1, Math.min(PatternData.MAX_COUNT, s.getCount())));
                }
            }
        }
    }

    private static boolean flooded(ServerPlayer p) {
        long now = p.level().getGameTime();
        long[] w = FLOOD.computeIfAbsent(p.getUUID(), k -> new long[] {now, 0});
        if (now - w[0] >= 20 || now < w[0]) {
            w[0] = now;
            w[1] = 0;
        }
        if (FLOOD.size() > 1024) {
            FLOOD.clear();
        }
        return ++w[1] > 8;
    }

    static void encode(ServerPlayer player, MeTerminalMenu menu, CraftPayloads.Encode e) {
        if (!menu.crafting || flooded(player) || !menu.stillValid(player)) {
            return;
        }
        ServerLevel level = player.serverLevel();
        List<ItemStack> in = new ArrayList<>();
        List<ItemStack> out = new ArrayList<>();
        if (e.processing()) {
            for (ItemStack s : e.inputs()) {
                if (!s.isEmpty()) {
                    in.add(s.copyWithCount(Math.max(1, Math.min(PatternData.MAX_COUNT, s.getCount()))));
                }
            }
            for (ItemStack s : e.outputs()) {
                if (!s.isEmpty()) {
                    out.add(s.copyWithCount(Math.max(1, Math.min(PatternData.MAX_COUNT, s.getCount()))));
                }
            }
            if (in.isEmpty() || out.isEmpty()) {
                player.displayClientMessage(Component.translatable("horonet.me.pattern.need_both"), true);
                return;
            }
        } else {
            for (int i = 0; i < 9; i++) {
                ItemStack s = i < e.inputs().size() ? e.inputs().get(i) : ItemStack.EMPTY;
                in.add(s.isEmpty() ? ItemStack.EMPTY : s.copyWithCount(1));
            }
            Optional<RecipeHolder<CraftingRecipe>> r = Pattern.recipe(in, level);
            ItemStack made = r.map(h -> h.value().assemble(CraftingInput.of(3, 3, in), level.registryAccess()))
                    .orElse(ItemStack.EMPTY);
            if (made.isEmpty()) {
                player.displayClientMessage(Component.translatable("horonet.me.pattern.no_recipe"), true);
                return;
            }
            out.add(made.copyWithCount(Math.min(PatternData.MAX_COUNT, made.getCount())));
        }
        PatternData data = new PatternData(e.processing(), !e.processing() && e.substitutes(), in, out);
        if (!data.valid()) {
            player.displayClientMessage(Component.translatable("horonet.me.pattern.need_both"), true);
            return;
        }
        ItemStack target = menu.patternSlots.getItem(1);
        if (target.getItem() instanceof PatternItem) {
            target.set(CraftRegistry.PATTERN.get(), data); // rewrite the pattern in the output slot
        } else if (target.isEmpty()) {
            ItemStack blank = menu.patternSlots.getItem(0);
            if (!blank.is(CraftRegistry.BLANK_PATTERN.get())) {
                player.displayClientMessage(Component.translatable("horonet.me.pattern.need_blank"), true);
                return;
            }
            blank.shrink(1);
            menu.patternSlots.setItem(0, blank.isEmpty() ? ItemStack.EMPTY : blank);
            ItemStack p = new ItemStack(CraftRegistry.ENCODED_PATTERN.get());
            p.set(CraftRegistry.PATTERN.get(), data);
            menu.patternSlots.setItem(1, p);
        } else {
            player.displayClientMessage(Component.translatable("horonet.me.pattern.out_busy"), true);
            return;
        }
        menu.patternSlots.setChanged();
        menu.broadcastChanges();
    }

    /** "Clear": the pattern in the output slot becomes a blank pattern again. */
    public static void clear(MeTerminalMenu menu) {
        ItemStack target = menu.patternSlots.getItem(1);
        if (target.getItem() instanceof PatternItem) {
            menu.patternSlots.setItem(1, new ItemStack(CraftRegistry.BLANK_PATTERN.get(), target.getCount()));
            menu.patternSlots.setChanged();
        }
    }

    public static boolean isBlank(ItemStack s) {
        return s.is(CraftRegistry.BLANK_PATTERN.get());
    }

    public static boolean isEncoded(ItemStack s) {
        return s.getItem() instanceof PatternItem;
    }

    public static void forget(ServerPlayer p) {
        FLOOD.remove(p.getUUID());
    }
}
