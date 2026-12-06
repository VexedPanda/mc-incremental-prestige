package io.github.vexedpanda.mcincremental.prestige.preview.gt;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.gregtechceu.gtceu.api.capability.recipe.ItemRecipeCapability;
import com.gregtechceu.gtceu.api.recipe.GTRecipe;
import com.gregtechceu.gtceu.api.recipe.GTRecipeType;
import com.gregtechceu.gtceu.api.recipe.content.Content;

import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeManager;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.OnDatapackSyncEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;

/**
 * The items GregTech machine recipes take as direct item inputs: what makes a block a resource worth listing as
 * undiscovered (VexedPanda/Mc-incremental#128; the rule is in {@code docs/candidate-areas.md}, "Undiscovered blocks").
 * Keep every GT type inside this package.
 *
 * <p>The set is read when the server starts and again after a datapack reload, so the candidate search's lookups never
 * pay for it. A lookup against a {@link RecipeManager} other than the one read (which a reload replaces, also rebinding
 * the tags the ingredients expand) reads it again first. Server thread only.
 */
@EventBusSubscriber(modid = McIncrementalPrestige.MODID)
public final class GtRecipeInputs {
    private static RecipeManager readFrom;
    private static Set<Item> inputs = Set.of();

    private GtRecipeInputs() {}

    /** Whether some GT machine recipe, recycling aside, takes this item as an input. */
    public static boolean uses(RecipeManager recipes, Item item) {
        if (recipes != readFrom) warm(recipes, "lookup");
        return inputs.contains(item);
    }

    @SubscribeEvent
    static void onServerStarted(ServerStartedEvent event) {
        warm(event.getServer().getRecipeManager(), "server start");
    }

    /** After a datapack reload (no player: the sync to everyone), once the new recipes and tags are in place. */
    @SubscribeEvent
    static void onDatapackSync(OnDatapackSyncEvent event) {
        if (event.getPlayer() == null) warm(event.getPlayerList().getServer().getRecipeManager(), "datapack reload");
    }

    private static void warm(RecipeManager recipes, String reason) {
        long start = System.nanoTime();
        inputs = read(recipes);
        readFrom = recipes;
        McIncrementalPrestige.LOGGER.info("GT recipe inputs ({}): {} items, read in {} ms", reason, inputs.size(),
                (System.nanoTime() - start) / 1_000_000);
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
