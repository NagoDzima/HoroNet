package io.github.horonet.compat.jei;

import io.github.horonet.client.me.MeRecipeFill;
import io.github.horonet.me.MeRegistry;
import io.github.horonet.me.MeTerminalMenu;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import javax.annotation.Nullable;
import mezz.jei.api.constants.RecipeTypes;
import mezz.jei.api.gui.ingredient.IRecipeSlotView;
import mezz.jei.api.gui.ingredient.IRecipeSlotsView;
import mezz.jei.api.recipe.RecipeIngredientRole;
import mezz.jei.api.recipe.RecipeType;
import mezz.jei.api.recipe.transfer.IRecipeTransferError;
import mezz.jei.api.recipe.transfer.IRecipeTransferHandler;
import mezz.jei.api.recipe.transfer.IRecipeTransferHandlerHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.RecipeHolder;

/** JEI "+" on the ME crafting terminal: fills the grid from storage (and your inventory). */
final class MeTransferHandler implements IRecipeTransferHandler<MeTerminalMenu, RecipeHolder<CraftingRecipe>> {
    private final IRecipeTransferHandlerHelper helper;

    MeTransferHandler(IRecipeTransferHandlerHelper helper) {
        this.helper = helper;
    }

    @Override
    public Class<? extends MeTerminalMenu> getContainerClass() {
        return MeTerminalMenu.class;
    }

    @Override
    public Optional<MenuType<MeTerminalMenu>> getMenuType() {
        return Optional.of(MeRegistry.TERMINAL_MENU.get());
    }

    @Override
    public RecipeType<RecipeHolder<CraftingRecipe>> getRecipeType() {
        return RecipeTypes.CRAFTING;
    }

    @Nullable
    @Override
    public IRecipeTransferError transferRecipe(MeTerminalMenu menu, RecipeHolder<CraftingRecipe> recipe,
                                               IRecipeSlotsView view, Player player, boolean maxTransfer,
                                               boolean doTransfer) {
        if (!menu.crafting) {
            return helper.createInternalError();
        }
        List<IRecipeSlotView> slots = view.getSlotViews(RecipeIngredientRole.INPUT);
        List<List<ItemStack>> inputs = new ArrayList<>();
        for (IRecipeSlotView s : slots) {
            inputs.add(s.getItemStacks().filter(st -> !st.isEmpty()).toList());
        }
        int width = recipe.value() instanceof net.minecraft.world.item.crafting.ShapedRecipe sr ? sr.getWidth() : 3;
        List<List<ItemStack>> grid = MeRecipeFill.toGrid(inputs, width);
        if (menu.patternMode) {
            if (doTransfer) {
                MeRecipeFill.fillDraft(menu, grid, List.of(), false);
            }
            return null;
        }
        boolean[] ok = MeRecipeFill.coverage(menu, grid);
        List<IRecipeSlotView> missing = new ArrayList<>();
        if (slots.size() == 9) {
            for (int i = 0; i < 9; i++) {
                if (!ok[i]) {
                    missing.add(slots.get(i));
                }
            }
        } else {
            for (boolean b : ok) {
                if (!b) {
                    missing.addAll(slots); // positions unknown: mark all
                    break;
                }
            }
        }
        if (!missing.isEmpty()) {
            return helper.createUserErrorForMissingSlots(Component.translatable("horonet.me.jei.missing"), missing);
        }
        if (doTransfer) {
            MeRecipeFill.send(menu, grid, maxTransfer);
        }
        return null;
    }
}
