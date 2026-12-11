package io.github.horonet.me.craft;

import io.github.horonet.me.MeKey;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import javax.annotation.Nullable;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeType;

/**
 * A pattern prepared for planning and dispatch (server): its input "slots" with the items each slot accepts (the
 * encoded item first, then recipe substitutes when allowed) and its outputs per run. Built once per distinct
 * {@link PatternData} and cached by {@link CraftService}.
 */
public final class Pattern {
    /** One input position: accepted items (first = the encoded one) and how many per run. */
    public record Slot(int pos, List<MeKey> alts, int count) {
    }

    public static final int MAX_ALTS = 16;

    public final PatternData data;
    public final List<Slot> slots;
    public final Map<MeKey, Long> outputs;
    public final MeKey primary;

    private Pattern(PatternData data, List<Slot> slots, Map<MeKey, Long> outputs, MeKey primary) {
        this.data = data;
        this.slots = slots;
        this.outputs = outputs;
        this.primary = primary;
    }

    /** Null for an unusable pattern. */
    @Nullable
    public static Pattern of(PatternData d, @Nullable ServerLevel level) {
        if (d == null || !d.valid()) {
            return null;
        }
        MeKey primary = MeKey.of(d.primaryOutput());
        if (primary == null) {
            return null;
        }
        List<Slot> slots = new ArrayList<>();
        if (d.processing()) {
            for (int i = 0; i < d.inputs().size(); i++) {
                ItemStack s = d.inputs().get(i);
                MeKey k = MeKey.of(s);
                if (k != null) {
                    slots.add(new Slot(i, List.of(k), s.getCount()));
                }
            }
        } else {
            List<Ingredient> ingredients = d.substitutes() && level != null ? ingredients(d, level) : List.of();
            for (int i = 0; i < 9; i++) {
                MeKey k = MeKey.of(d.inputs().get(i));
                if (k == null) {
                    continue;
                }
                List<MeKey> alts = new ArrayList<>();
                alts.add(k);
                for (Ingredient ing : ingredients) {
                    if (!ing.isEmpty() && ing.test(k.view())) {
                        for (ItemStack alt : ing.getItems()) {
                            MeKey a = MeKey.of(alt);
                            if (a != null && !alts.contains(a) && alts.size() < MAX_ALTS) {
                                alts.add(a);
                            }
                        }
                        break;
                    }
                }
                slots.add(new Slot(i, List.copyOf(alts), 1));
            }
        }
        Map<MeKey, Long> outs = new LinkedHashMap<>(d.outputTotals());
        return slots.isEmpty() || outs.isEmpty() ? null : new Pattern(d, List.copyOf(slots), outs, primary);
    }

    private static List<Ingredient> ingredients(PatternData d, ServerLevel level) {
        Optional<RecipeHolder<CraftingRecipe>> r = recipe(d.inputs(), level);
        return r.map(h -> (List<Ingredient>) h.value().getIngredients()).orElse(List.of());
    }

    /** The crafting recipe for a 3x3 grid of stacks (count ignored). */
    public static Optional<RecipeHolder<CraftingRecipe>> recipe(List<ItemStack> grid, ServerLevel level) {
        List<ItemStack> nine = new ArrayList<>();
        for (int i = 0; i < 9; i++) {
            ItemStack s = i < grid.size() ? grid.get(i) : ItemStack.EMPTY;
            nine.add(s.isEmpty() ? ItemStack.EMPTY : s.copyWithCount(1));
        }
        return level.getServer().getRecipeManager().getRecipeFor(RecipeType.CRAFTING, CraftingInput.of(3, 3, nine), level);
    }

    /** How many of key one run gives (0 if none). */
    public long makes(MeKey key) {
        return outputs.getOrDefault(key, 0L);
    }

    public boolean crafting() {
        return !data.processing();
    }
}
