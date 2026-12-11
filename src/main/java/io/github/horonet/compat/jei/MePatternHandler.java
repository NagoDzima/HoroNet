package io.github.horonet.compat.jei;

import io.github.horonet.client.me.MeRecipeFill;
import io.github.horonet.me.MeRegistry;
import io.github.horonet.me.MeTerminalMenu;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import javax.annotation.Nullable;
import mezz.jei.api.gui.ingredient.IRecipeSlotView;
import mezz.jei.api.gui.ingredient.IRecipeSlotsView;
import mezz.jei.api.recipe.RecipeIngredientRole;
import mezz.jei.api.recipe.transfer.IRecipeTransferError;
import mezz.jei.api.recipe.transfer.IRecipeTransferHandlerHelper;
import mezz.jei.api.recipe.transfer.IUniversalRecipeTransferHandler;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;

/** JEI "+" for any non-crafting recipe while the crafting terminal is in pattern mode: a processing pattern draft. */
final class MePatternHandler implements IUniversalRecipeTransferHandler<MeTerminalMenu> {
    private final IRecipeTransferHandlerHelper helper;

    MePatternHandler(IRecipeTransferHandlerHelper helper) {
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

    @Nullable
    @Override
    public IRecipeTransferError transferRecipe(MeTerminalMenu menu, Object recipe, IRecipeSlotsView view, Player player,
                                               boolean maxTransfer, boolean doTransfer) {
        if (!menu.crafting || !menu.patternMode) {
            return helper.createInternalError();
        }
        List<List<ItemStack>> in = new ArrayList<>();
        for (IRecipeSlotView s : view.getSlotViews(RecipeIngredientRole.INPUT)) {
            List<ItemStack> alts = s.getItemStacks().filter(st -> !st.isEmpty()).toList();
            if (!alts.isEmpty()) {
                in.add(alts);
            }
        }
        List<ItemStack> out = new ArrayList<>();
        for (IRecipeSlotView s : view.getSlotViews(RecipeIngredientRole.OUTPUT)) {
            s.getDisplayedItemStack().or(() -> s.getItemStacks().findFirst()).ifPresent(out::add);
        }
        if (in.isEmpty() || out.isEmpty()) {
            return helper.createInternalError();
        }
        if (doTransfer) {
            MeRecipeFill.fillDraft(menu, in, out, true);
        }
        return null;
    }
}
