package io.github.horonet.compat.emi;

import dev.emi.emi.api.recipe.EmiPlayerInventory;
import dev.emi.emi.api.recipe.EmiRecipe;
import dev.emi.emi.api.recipe.VanillaEmiRecipeCategories;
import dev.emi.emi.api.recipe.handler.EmiCraftContext;
import dev.emi.emi.api.recipe.handler.EmiRecipeHandler;
import dev.emi.emi.api.stack.EmiIngredient;
import dev.emi.emi.api.stack.EmiStack;
import io.github.horonet.client.me.MeRecipeFill;
import io.github.horonet.me.MeClientList;
import io.github.horonet.me.MeTerminalMenu;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.item.ItemStack;

/** EMI fill on the ME crafting terminal: storage counts as inventory; filling asks the server to fill the grid. */
final class MeEmiHandler implements EmiRecipeHandler<MeTerminalMenu> {
    @Override
    public EmiPlayerInventory getInventory(AbstractContainerScreen<MeTerminalMenu> screen) {
        List<EmiStack> all = new ArrayList<>();
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) {
            for (ItemStack s : mc.player.getInventory().items) {
                if (!s.isEmpty()) {
                    all.add(EmiStack.of(s));
                }
            }
        }
        for (MeClientList.Item it : screen.getMenu().list.items()) {
            if (it.count() > 0) {
                all.add(EmiStack.of(it.key().view(), it.count()));
            }
        }
        return new EmiPlayerInventory(all);
    }

    @Override
    public boolean supportsRecipe(EmiRecipe recipe) {
        return recipe.supportsRecipeTree();
    }

    private static boolean isCrafting(EmiRecipe recipe) {
        return recipe.getCategory() == VanillaEmiRecipeCategories.CRAFTING;
    }

    @Override
    public boolean canCraft(EmiRecipe recipe, EmiCraftContext<MeTerminalMenu> context) {
        if (!context.getScreenHandler().crafting) {
            return false;
        }
        if (context.getScreenHandler().patternMode) {
            return !recipe.getInputs().isEmpty() && !recipe.getOutputs().isEmpty();
        }
        if (!isCrafting(recipe)) {
            return false;
        }
        boolean[] ok = MeRecipeFill.coverage(context.getScreenHandler(), grid(recipe));
        for (boolean b : ok) {
            if (!b) {
                return false;
            }
        }
        return true;
    }

    @Override
    public boolean craft(EmiRecipe recipe, EmiCraftContext<MeTerminalMenu> context) {
        if (!canCraft(recipe, context)) {
            return false;
        }
        MeTerminalMenu menu = context.getScreenHandler();
        if (menu.patternMode) {
            boolean crafting = isCrafting(recipe);
            List<ItemStack> outs = new ArrayList<>();
            for (EmiStack s : recipe.getOutputs()) {
                if (!s.getItemStack().isEmpty()) {
                    outs.add(s.getItemStack().copyWithCount((int) Math.max(1, Math.min(99, s.getAmount()))));
                }
            }
            List<List<ItemStack>> in = crafting ? grid(recipe) : amounts(recipe);
            MeRecipeFill.fillDraft(menu, in, outs, !crafting);
            Minecraft.getInstance().setScreen(context.getScreen());
            return true;
        }
        MeRecipeFill.send(context.getScreenHandler(), grid(recipe), context.getAmount() > 1);
        Minecraft.getInstance().setScreen(context.getScreen());
        return true;
    }

    /** Processing inputs with their amounts (first alternative counts). */
    private static List<List<ItemStack>> amounts(EmiRecipe recipe) {
        List<List<ItemStack>> out = new ArrayList<>();
        for (EmiIngredient ing : recipe.getInputs()) {
            List<ItemStack> alts = new ArrayList<>();
            for (EmiStack s : ing.getEmiStacks()) {
                ItemStack is = s.getItemStack();
                if (!is.isEmpty()) {
                    alts.add(is.copyWithCount((int) Math.max(1, Math.min(99, ing.getAmount()))));
                }
            }
            if (!alts.isEmpty()) {
                out.add(alts);
            }
        }
        return out;
    }

    private static List<List<ItemStack>> grid(EmiRecipe recipe) {
        List<List<ItemStack>> inputs = new ArrayList<>();
        for (EmiIngredient ing : recipe.getInputs()) {
            List<ItemStack> alts = new ArrayList<>();
            for (EmiStack s : ing.getEmiStacks()) {
                ItemStack is = s.getItemStack();
                if (!is.isEmpty()) {
                    alts.add(is);
                }
            }
            inputs.add(alts);
        }
        int width = 3;
        if (recipe.getBackingRecipe() != null
                && recipe.getBackingRecipe().value() instanceof net.minecraft.world.item.crafting.ShapedRecipe sr) {
            width = sr.getWidth();
        }
        return MeRecipeFill.toGrid(inputs, width);
    }
}
