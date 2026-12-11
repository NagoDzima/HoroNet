package io.github.horonet.compat.jei;

import io.github.horonet.HoroNet;
import io.github.horonet.client.ScreenHandler;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import mezz.jei.api.IModPlugin;
import mezz.jei.api.JeiPlugin;
import mezz.jei.api.gui.handlers.IGlobalGuiHandler;
import mezz.jei.api.constants.RecipeTypes;
import mezz.jei.api.recipe.RecipeType;
import mezz.jei.api.recipe.transfer.IRecipeTransferHandlerHelper;
import mezz.jei.api.recipe.transfer.IRecipeTransferInfo;
import mezz.jei.api.registration.IGuiHandlerRegistration;
import mezz.jei.api.registration.IRecipeTransferRegistration;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.BlastFurnaceMenu;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.FurnaceMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.SmokerMenu;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.resources.ResourceLocation;

/** Tells JEI where our extra windows and tabs are, so its item list moves out of the way. Loaded only if JEI is installed. */
@JeiPlugin
public class HoloJeiPlugin implements IModPlugin {
    @Override
    public ResourceLocation getPluginUid() {
        return ResourceLocation.fromNamespaceAndPath(HoroNet.MODID, "windows");
    }

    /**
     * Same handlers JEI registers for vanilla blocks, wrapped so they can also pull from pinned chests.
     * Our plugin loads after JEI's vanilla one, so these replace them.
     */
    @Override
    public void registerRecipeTransferHandlers(IRecipeTransferRegistration registration) {
        add(registration, CraftingMenu.class, MenuType.CRAFTING, RecipeTypes.CRAFTING, 1, 9, 10, 36);
        add(registration, FurnaceMenu.class, MenuType.FURNACE, RecipeTypes.SMELTING, 0, 1, 3, 36);
        add(registration, SmokerMenu.class, MenuType.SMOKER, RecipeTypes.SMOKING, 0, 1, 3, 36);
        add(registration, BlastFurnaceMenu.class, MenuType.BLAST_FURNACE, RecipeTypes.BLASTING, 0, 1, 3, 36);
        registration.addRecipeTransferHandler(new MeTransferHandler(registration.getTransferHelper()), RecipeTypes.CRAFTING);
        registration.addUniversalRecipeTransferHandler(new MePatternHandler(registration.getTransferHelper()));
    }

    /** ME terminal search sync: the terminal pushes its search text into JEI's filter. */
    @Override
    public void onRuntimeAvailable(mezz.jei.api.runtime.IJeiRuntime runtime) {
        io.github.horonet.client.me.MeClient.jeiSearch = text -> runtime.getIngredientFilter().setFilterText(text);
    }

    @Override
    public void onRuntimeUnavailable() {
        io.github.horonet.client.me.MeClient.jeiSearch = null;
    }

    private static <C extends AbstractContainerMenu, R> void add(IRecipeTransferRegistration registration,
            Class<? extends C> menuClass, MenuType<C> menuType, RecipeType<R> recipeType,
            int recipeStart, int recipeCount, int inventoryStart, int inventoryCount) {
        IRecipeTransferHandlerHelper helper = registration.getTransferHelper();
        IRecipeTransferInfo<C, R> info = helper.createBasicRecipeTransferInfo(menuClass, menuType, recipeType,
                recipeStart, recipeCount, inventoryStart, inventoryCount);
        registration.addRecipeTransferHandler(
                new PullingTransferHandler<>(helper.createUnregisteredRecipeTransferHandler(info)), recipeType);
    }

    @Override
    public void registerGuiHandlers(IGuiHandlerRegistration registration) {
        registration.addGlobalGuiHandler(new IGlobalGuiHandler() {
            @Override
            public Collection<Rect2i> getGuiExtraAreas() {
                List<Rect2i> out = new ArrayList<>();
                for (int[] r : ScreenHandler.exclusionAreas()) {
                    out.add(new Rect2i(r[0], r[1], r[2], r[3]));
                }
                return out;
            }
        });
    }
}
