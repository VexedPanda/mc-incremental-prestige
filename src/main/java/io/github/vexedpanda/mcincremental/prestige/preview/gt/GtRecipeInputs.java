package io.github.vexedpanda.mcincremental.prestige.preview.gt;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.gregtechceu.gtceu.api.capability.recipe.ItemRecipeCapability;
import com.gregtechceu.gtceu.api.recipe.GTRecipe;
import com.gregtechceu.gtceu.api.recipe.GTRecipeType;
import com.gregtechceu.gtceu.api.recipe.content.Content;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeManager;

/**
 * The items GregTech machine recipes take as direct item inputs: what makes a block a resource worth listing as
 * undiscovered (VexedPanda/Mc-incremental#128). Every item input counts, consumed or not (molds, circuits), with tag
 * ingredients expanded; GT's recycling categories ({@code *_recycling}: macerator, arc furnace and extractor recycling)
 * don't, as they take nearly any GT-made item. Keep every GT type inside this package.
 *
 * <p>The set is read from the server's recipes on first use and kept until a datapack reload replaces the server's
 * {@link RecipeManager} (which also rebinds the tags the ingredients expand). Server thread only.
 */
public final class GtRecipeInputs {
    private static RecipeManager readFrom;
    private static Set<Item> inputs = Set.of();

    private GtRecipeInputs() {}

    /** Whether some GT machine recipe, recycling aside, takes this item as an input. */
    public static boolean uses(MinecraftServer server, Item item) {
        RecipeManager recipes = server.getRecipeManager();
        if (recipes != readFrom) {
            inputs = read(recipes);
            readFrom = recipes;
        }
        return inputs.contains(item);
    }

    private static Set<Item> read(RecipeManager recipes) {
        Set<Item> found = new HashSet<>();
        for (var type : BuiltInRegistries.RECIPE_TYPE) {
            if (!(type instanceof GTRecipeType gtType)) continue;
            for (RecipeHolder<GTRecipe> holder : recipes.getAllRecipesFor(gtType)) {
                GTRecipe recipe = holder.value();
                if (recipe.recipeCategory != null && recipe.recipeCategory.id.getPath().endsWith("_recycling")) continue;
                for (Content content : recipe.inputs.getOrDefault(ItemRecipeCapability.CAP, List.of())) {
                    for (ItemStack stack : ItemRecipeCapability.CAP.of(content.content()).ingredient().getItems()) {
                        found.add(stack.getItem());
                    }
                }
            }
        }
        return Set.copyOf(found);
    }
}
