package io.github.vexedpanda.mcincremental.prestige.gametest;

import java.util.Arrays;
import java.util.List;

import com.gregtechceu.gtceu.api.capability.recipe.ItemRecipeCapability;
import com.gregtechceu.gtceu.api.recipe.GTRecipe;
import com.gregtechceu.gtceu.api.recipe.GTRecipeType;
import com.gregtechceu.gtceu.api.recipe.content.Content;

import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import io.github.vexedpanda.mcincremental.prestige.preview.gt.GtRecipeInputs;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeManager;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** {@link GtRecipeInputs}: the items GregTech machine recipes take as inputs (VexedPanda/Mc-incremental#128). */
@GameTestHolder(McIncrementalPrestige.MODID)
@PrefixGameTestTemplate(false)
public class GtRecipeInputsGameTests {
    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "gt_recipe_inputs")
    public static void anItemOnlyATagIngredientTakesIsAnInput(GameTestHelper helper) {
        RecipeManager recipes = helper.getLevel().getServer().getRecipeManager();
        // GT recipes take saplings only as #minecraft:saplings (e.g. the greenhouse), never as the item itself.
        helper.assertFalse(takenOtherThanByTag(recipes, Items.OAK_SAPLING),
                "Precondition: no GT recipe takes oak saplings other than through a tag");
        helper.assertTrue(GtRecipeInputs.uses(recipes, Items.OAK_SAPLING),
                "A GT recipe takes #minecraft:saplings, so oak saplings are an input");
        helper.succeed();
    }

    /** Whether some GT recipe ingredient holds the item as an item value, or as a custom ingredient. */
    private static boolean takenOtherThanByTag(RecipeManager recipes, Item item) {
        for (var type : BuiltInRegistries.RECIPE_TYPE) {
            if (!(type instanceof GTRecipeType gtType)) continue;
            for (RecipeHolder<GTRecipe> holder : recipes.getAllRecipesFor(gtType)) {
                for (Content content : holder.value().inputs.getOrDefault(ItemRecipeCapability.CAP, List.of())) {
                    Ingredient ingredient = ItemRecipeCapability.CAP.of(content.content()).ingredient();
                    if (ingredient.isCustom() ? ingredient.test(new ItemStack(item))
                            : Arrays.stream(ingredient.getValues()).anyMatch(value -> !(value instanceof Ingredient.TagValue)
                                    && value.getItems().stream().anyMatch(stack -> stack.is(item)))) return true;
                }
            }
        }
        return false;
    }
}
