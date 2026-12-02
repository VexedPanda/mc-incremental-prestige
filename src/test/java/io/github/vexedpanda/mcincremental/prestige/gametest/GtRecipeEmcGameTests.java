package io.github.vexedpanda.mcincremental.prestige.gametest;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import com.gregtechceu.gtceu.api.GTValues;
import com.gregtechceu.gtceu.api.capability.recipe.FluidRecipeCapability;
import com.gregtechceu.gtceu.api.capability.recipe.ItemRecipeCapability;
import com.gregtechceu.gtceu.api.recipe.GTRecipe;
import com.gregtechceu.gtceu.api.recipe.GTRecipeType;
import com.gregtechceu.gtceu.api.recipe.content.Content;
import com.gregtechceu.gtceu.api.recipe.ingredient.IntCircuitIngredient;
import com.gregtechceu.gtceu.utils.GTUtil;

import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import io.github.vexedpanda.mcincremental.prestige.emc.FluidEmc;
import io.github.vexedpanda.mcincremental.prestige.emc.WorldEmc;
import io.github.vexedpanda.mcincremental.prestige.emc.gt.GtRecipeEmcMapper;
import io.github.vexedpanda.mcincremental.prestige.run.RunArea;
import moze_intel.projecte.api.nss.NSSItem;
import moze_intel.projecte.api.proxy.IEMCProxy;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.fluids.crafting.SizedFluidIngredient;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * EMC values derived from GregTech machine recipes (VexedPanda/Mc-incremental#52). Leaf material prices and fluid
 * values come from the GameTest-only files {@code pe_custom_conversions/gt_leaf_materials.json} and
 * {@code fluid_emc/gt_recipes.json}; everything asserted here is derived from them through GT recipes.
 */
@GameTestHolder(McIncrementalPrestige.MODID)
@PrefixGameTestTemplate(false)
public class GtRecipeEmcGameTests {
    private static final String[] TIERS = {"lv", "mv", "hv", "ev"};
    /**
     * The macerator's EMC per tier in the pack's {@code docs/research/emc-economy.md} (§2, "Cost per tier"), costed from
     * GT's recipes with the research's material price ladder. The test's leaf prices ({@code gt_leaf_materials.json})
     * are close to that ladder but not equal, and the research costs some parts differently, so each tier only has to
     * be "roughly in line": within a factor of 2 either way. Measured with these prices, EU and machine time included
     * (VexedPanda/Mc-incremental#71): LV 13,868, MV 31,882, HV 72,014, EV 118,485 (0.75x, 1.04x, 0.97x, 1.21x the research).
     */
    private static final long[] RESEARCH_MACERATOR_EMC = {18_600, 30_600, 74_000, 98_000};

    @GameTest(template = GameTests.EMPTY_TEMPLATE, timeoutTicks = 600)
    public static void machinesAreValuedFromTheirRecipesAndCostMoreEachTier(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        helper.succeedWhen(() -> {
            GameTests.assertEmcMapBuilt(helper);
            long previous = 0;
            for (int i = 0; i < TIERS.length; i++) {
                String tier = TIERS[i];
                long emc = emc(helper, "gtceu:" + tier + "_macerator");
                helper.assertTrue(emc > previous, "The " + tier + " macerator should be worth more than the tier below ("
                        + previous + "), got " + emc);
                long research = RESEARCH_MACERATOR_EMC[i];
                McIncrementalPrestige.LOGGER.info("GT recipe EMC: {} macerator {} EMC (research {})", tier, emc, research);
                helper.assertTrue(emc >= research / 2 && emc <= research * 2, "The " + tier + " macerator should be within a "
                        + "factor of 2 of the research's " + research + " EMC, got " + emc);
                previous = emc;
            }
        });
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, timeoutTicks = 600)
    public static void circuitsOfEveryTierUpToEvAreValued(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        helper.succeedWhen(() -> {
            GameTests.assertEmcMapBuilt(helper);
            for (String circuit : new String[] {"basic_integrated_circuit", "good_integrated_circuit",
                    "advanced_integrated_circuit", "micro_processor_computer"}) {
                long emc = emc(helper, "gtceu:" + circuit);
                McIncrementalPrestige.LOGGER.info("GT recipe EMC: {} {} EMC", circuit, emc);
                helper.assertTrue(emc > 0, "gtceu:" + circuit + " should have EMC, got " + emc);
            }
        });
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, timeoutTicks = 600)
    public static void theLatheSplitsAnIngotBetweenItsRodAndSmallDusts(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        helper.succeedWhen(() -> {
            GameTests.assertEmcMapBuilt(helper);
            // gtceu:lathe/lathe_tungsten_to_rod: 1 tungsten ingot -> 1 rod + 2 small dusts.
            assertLatheBalanced(helper, "tungsten");
        });
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, timeoutTicks = 600)
    public static void aDecompositionValuesItsOutputsFromItsInput(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        helper.succeedWhen(() -> {
            GameTests.assertEmcMapBuilt(helper);
            // gtceu:electrolyzer/decomposition_electrolyzing_potash: 3 potash -> 2 potassium + 1000 mB oxygen (free here).
            // Potash is a test leaf price; nothing else makes potassium.
            long potash = emc(helper, "gtceu:potash_dust");
            long potassium = emc(helper, "gtceu:potassium_dust");
            helper.assertTrue(potash == 96, "Potash dust should be its test leaf price 96, got " + potash);
            helper.assertTrue(potassium > 0, "Potassium dust should be valued from electrolysing potash, got " + potassium);
            double cost = 3 * potash + euAndTime(gtRecipe(helper, "gtceu:electrolyzer/decomposition_electrolyzing_potash"));
            helper.assertTrue(2 * potassium <= cost + rounding(cost), "2 potassium dust (2 x " + potassium + ") should be "
                    + "worth no more than the 3 potash dust (3 x " + potash + ") they're electrolysed from, plus its EU and "
                    + "time (" + String.format("%.1f", cost) + " in all)");
        });
    }

    /**
     * A recipe's outputs total its materials plus its EU × the EU price plus its seconds × the time rate, at the recipe's
     * tier (VexedPanda/Mc-incremental#67, always counted since #71).
     */
    @GameTest(template = GameTests.EMPTY_TEMPLATE, timeoutTicks = 600)
    public static void euAndMachineTimeAreAddedToARecipesCostAtItsTier(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        helper.succeedWhen(() -> {
            GameTests.assertEmcMapBuilt(helper);
            // LV: gtceu:extractor/extract_arsenic_dust, 1 arsenic dust (512) -> 144 mB of molten arsenic (unlisted, so
            // valued only from this recipe), 30 EU/t for 75 ticks: 2,250 EU at 0.006317 and 3.75 s at 4 EMC/s.
            long arsenic = moltenValue(helper, "gtceu:arsenic");
            assertTotal(helper, "144 mB of molten arsenic", arsenic * 0.144, 512 + 2_250 * 0.006317 + 3.75 * 4);
            // HV: gtceu:chemical_reactor/cyclohexane, a nickel dust, 1000 mB of benzene and 6000 mB of hydrogen (free)
            // -> 1000 mB of cyclohexane (nothing else makes it), 480 EU/t for 400 ticks: 192,000 EU at 0.001235 and 20 s
            // at 16 EMC/s.
            double[] sides = sides(helper, CYCLOHEXANE);
            assertTotal(helper, "1000 mB of cyclohexane", sides[1], sides[0] + 192_000 * 0.001235 + 20 * 16);
            McIncrementalPrestige.LOGGER.info("GT recipe EMC: molten arsenic {} per 1000 mB; 1000 mB of cyclohexane {} from "
                    + "{} of materials", arsenic, sides[1], sides[0]);
        });
    }

    /**
     * Crafting-table recipes that use a GT tool are mapped, with the tool not consumed (VexedPanda/Mc-incremental#67):
     * gtceu:shaped/small_tungsten_pipe, a tungsten plate with a wrench and a hammer. It takes no time, so it is cheaper
     * than extruding an ingot at HV.
     */
    @GameTest(template = GameTests.EMPTY_TEMPLATE, timeoutTicks = 600)
    public static void aGtToolCraftCapsItsOutputAtItsIngredients(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        helper.succeedWhen(() -> {
            GameTests.assertEmcMapBuilt(helper);
            helper.assertTrue(craftedWithAGtTool(helper, "gtceu:tungsten_small_fluid_pipe"), "Expected a crafting recipe "
                    + "making a small tungsten fluid pipe with a GT tool");
            long plate = emc(helper, "gtceu:tungsten_plate");
            long pipe = emc(helper, "gtceu:tungsten_small_fluid_pipe");
            McIncrementalPrestige.LOGGER.info("GT recipe EMC: tungsten plate {}, small tungsten fluid pipe {}", plate, pipe);
            helper.assertTrue(plate > 0 && pipe > 0 && pipe <= plate, "A small tungsten fluid pipe should be worth no more "
                    + "than the tungsten plate it's crafted from with tools (" + plate + "), got " + pipe);
        });
    }

    /**
     * A machine route cheaper than a GT tool craft sets the price (VexedPanda/Mc-incremental#69). A rod is crafted from
     * one ingot with a file, which values it at a whole ingot; the lathe turns one ingot into a rod and 2 small dusts, so
     * it must value the rod at what's left of the ingot, its EU and its time once the small dusts are paid for. Checked
     * for RTM alloy and tungsten steel, the worst lathes in the Pack's audit.
     */
    @GameTest(template = GameTests.EMPTY_TEMPLATE, timeoutTicks = 600)
    public static void aLatheCheaperThanAToolCraftSetsTheRodsValue(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        helper.succeedWhen(() -> {
            GameTests.assertEmcMapBuilt(helper);
            for (String material : new String[] {"rtm_alloy", "tungsten_steel", "uranium_235"}) {
                helper.assertTrue(craftedWithAGtTool(helper, "gtceu:" + material + "_rod"), "Expected a crafting recipe "
                        + "making a " + material + " rod with a GT tool");
                assertLatheBalanced(helper, material);
            }
        });
    }

    /**
     * A desulfurization makes its fuel for less than other routes value it (VexedPanda/Mc-incremental#83): its outputs
     * (the fuel and hydrogen sulfide) are worth no more than its sulfuric fuel and hydrogen plus its EU and time. The fuel
     * is also distilled out of cracked fuels by single-output distillery recipes, each giving its whole cost to a small
     * fraction, which would otherwise set its value.
     */
    @GameTest(template = GameTests.EMPTY_TEMPLATE, timeoutTicks = 600)
    public static void aDesulfurizationSetsItsFuelsValue(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        helper.succeedWhen(() -> {
            GameTests.assertEmcMapBuilt(helper);
            for (String fuel : new String[] {"heavy_fuel", "light_fuel", "naphtha"}) {
                ResourceLocation id = ResourceLocation.parse("gtceu:chemical_reactor/desulfurize_" + fuel);
                double[] sides = sides(helper, id);
                double cost = sides[0] + euAndTime(gtRecipe(helper, id.toString()));
                McIncrementalPrestige.LOGGER.info("GT recipe EMC: {} costs {} and makes {}", id, String.format("%.1f", cost),
                        String.format("%.1f", sides[1]));
                helper.assertTrue(sides[1] <= cost + rounding(cost), id + " should make no more EMC than it costs ("
                        + String.format("%.1f", cost) + "), made " + String.format("%.1f", sides[1]));
            }
        });
    }

    /**
     * Distilling liquid ender air makes deuterium and tritium for less than the centrifuge chain values them
     * (VexedPanda/Mc-incremental#63, "2a"): the tower sets both their values (since v0.12.0 by amount, as every tower
     * prices its fractions) and its outputs are worth no more than its inputs plus its EU and time. Also logs
     * the values the rule can lower, to compare against a run before it.
     */
    @GameTest(template = GameTests.EMPTY_TEMPLATE, timeoutTicks = 600)
    public static void distillingLiquidEnderAirSetsDeuteriumAndTritiumsValues(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        helper.succeedWhen(() -> {
            GameTests.assertEmcMapBuilt(helper);
            ResourceLocation id = ResourceLocation.parse("gtceu:distillation_tower/distill_liquid_ender_air");
            double[] sides = sides(helper, id);
            double cost = sides[0] + euAndTime(gtRecipe(helper, id.toString()));
            StringBuilder values = new StringBuilder();
            for (String fluid : new String[] {"deuterium", "tritium", "helium", "helium_3", "argon", "ethylene", "propene",
                    "epoxy", "oil", "heavy_fuel", "light_fuel", "naphtha", "liquid_ender_air"}) {
                values.append(' ').append(fluid).append(' ')
                        .append(FluidEmc.valuePerBucket(BuiltInRegistries.FLUID.get(ResourceLocation.parse("gtceu:" + fluid))));
            }
            for (String item : new String[] {"gtceu:copper_dust", "gtceu:gold_dust", "gtceu:hematite_dust",
                    "gtceu:steel_ingot", "gtceu:lv_macerator", "gtceu:hv_macerator", "gtceu:basic_electronic_circuit"}) {
                values.append(' ').append(item).append(' ').append(emc(helper, item));
            }
            McIncrementalPrestige.LOGGER.info("GT recipe EMC: {} costs {} and makes {}; values:{}", id,
                    String.format("%.1f", cost), String.format("%.1f", sides[1]), values);
            helper.assertTrue(sides[1] <= cost + rounding(cost), id + " should make no more EMC than it costs ("
                    + String.format("%.1f", cost) + "), made " + String.format("%.1f", sides[1]));
        });
    }

    /**
     * Packing and unpacking don't price a resource (VexedPanda/Mc-incremental#63): Prussian blue is made by the chemical
     * reactor (51 potassium ferrocyanide and 4000 mB of iron III chloride into 1 Prussian blue and 24 rock salt), and
     * its tiny dusts packed back into a dust (9 tiny dusts, each a ninth of that recipe's cost, rounded down) must not
     * count as another route to it. The reactor sets its value: Prussian blue is worth what is left of the inputs, EU and
     * time once the rock salt is paid. In the Pack it was worth 9 tiny dusts (61,164), so the reactor gained the rock salt.
     */
    @GameTest(template = GameTests.EMPTY_TEMPLATE, timeoutTicks = 600)
    public static void packingTinyDustsDoesNotPricePrussianBlue(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        helper.succeedWhen(() -> {
            GameTests.assertEmcMapBuilt(helper);
            ResourceLocation id = ResourceLocation.parse("gtceu:chemical_reactor/prussian_blue");
            double[] sides = sides(helper, id);
            double cost = sides[0] + euAndTime(gtRecipe(helper, id.toString()));
            McIncrementalPrestige.LOGGER.info("GT recipe EMC: {} costs {} and makes {}; Prussian blue dust {}, tiny {}, "
                    + "rock salt dust {}, potassium ferrocyanide dust {}", id, String.format("%.1f", cost),
                    String.format("%.1f", sides[1]), emc(helper, "gtceu:prussian_blue_dust"),
                    emc(helper, "gtceu:tiny_prussian_blue_dust"), emc(helper, "gtceu:rock_salt_dust"),
                    emc(helper, "gtceu:potassium_ferrocyanide_dust"));
            helper.assertTrue(sides[1] <= cost + rounding(cost), id + " should make no more EMC than it costs ("
                    + String.format("%.1f", cost) + "), made " + String.format("%.1f", sides[1]));
            double rest = cost - 24 * emc(helper, "gtceu:rock_salt_dust");
            long prussianBlue = emc(helper, "gtceu:prussian_blue_dust");
            helper.assertTrue(prussianBlue >= 10_000 && prussianBlue <= rest + 2, "Prussian blue dust should be worth what's "
                    + "left of the recipe's cost once its rock salt is paid (" + String.format("%.1f", rest) + "), got " + prussianBlue);
        });
    }

    /**
     * Chlorine is made only by electrolysis, never as a recipe's first output (VexedPanda/Mc-incremental#63), so the seed
     * must value it from those recipes. And the loop through hydrochloric acid (chlorine and hydrogen into hydrochloric
     * acid, electrolysed back; chloroform making it from chlorine) must settle with chlorine above 0, and the recipes
     * making hydrochloric acid and chloroform from chlorine make no EMC.
     */
    @GameTest(template = GameTests.EMPTY_TEMPLATE, timeoutTicks = 600)
    public static void chlorineIsValuedFromItsElectrolysisAndItsLoopSettles(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        helper.succeedWhen(() -> {
            GameTests.assertEmcMapBuilt(helper);
            long chlorine = moltenValue(helper, "gtceu:chlorine");
            ResourceLocation salt = ResourceLocation.parse("gtceu:electrolyzer/decomposition_electrolyzing_salt");
            double route = sides(helper, salt)[0] + euAndTime(gtRecipe(helper, salt.toString())) - emc(helper, "gtceu:sodium_dust");
            McIncrementalPrestige.LOGGER.info("GT recipe EMC: chlorine {} per 1000 mB (salt electrolysis less its sodium {}), "
                    + "hydrochloric acid {}", chlorine, String.format("%.1f", route),
                    FluidEmc.valuePerBucket(BuiltInRegistries.FLUID.get(ResourceLocation.parse("gtceu:hydrochloric_acid"))));
            // Electrolysing salt doesn't lower chlorine here: the test's salt (16) is cheaper than the sodium and chlorine
            // it is made from, and a decomposition never lowers what the recipe making its input consumes.
            helper.assertTrue(chlorine > 0, "Chlorine should be valued, got " + chlorine);
            // Not their electrolysis: a recipe splitting its cost by value can make hydrochloric acid or chloroform for
            // less than the chlorine (and hydrogen) they hold, and a decomposition never lowers what the recipe making its
            // input consumes, so electrolysing them can gain (reported by the sweep); lowering chlorine there walked the
            // loop to 0.
            for (String id : new String[] {"gtceu:chemical_reactor/hydrochloric_acid", "gtceu:chemical_reactor/chloroform"}) {
                double[] sides = sides(helper, ResourceLocation.parse(id));
                double cost = sides[0] + euAndTime(gtRecipe(helper, id));
                McIncrementalPrestige.LOGGER.info("GT recipe EMC: {} costs {} and makes {} ({} pinned)", id,
                        String.format("%.1f", cost), String.format("%.1f", sides[1]), String.format("%.1f", sides[2]));
                if (sides[2] > cost) continue;
                helper.assertTrue(sides[1] <= cost + rounding(cost), id + " should make no more EMC than it costs ("
                        + String.format("%.1f", cost) + "), made " + String.format("%.1f", sides[1]));
            }
        });
    }

    /**
     * Crafting 4 small or 9 tiny dusts back into a dust doesn't set its price (VexedPanda/Mc-incremental#63): ProjectE
     * rounds each down, so walking that loop took a dust to a multiple of 36 below its route (soda ash 34 to 8). The dust
     * keeps its route; its small and tiny dusts are a quarter and a ninth of it, rounded down, and above 0 wherever the
     * dust is worth 9 or more. Sodium hydroxide keeps the salt water electrolysis's share, not a rounded one.
     */
    @GameTest(template = GameTests.EMPTY_TEMPLATE, timeoutTicks = 600)
    public static void smallAndTinyDustsDoNotPriceTheirDust(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        helper.succeedWhen(() -> {
            GameTests.assertEmcMapBuilt(helper);
            for (String material : new String[] {"soda_ash", "sodium_hydroxide", "gypsum", "prussian_blue", "salt", "copper"}) {
                long dust = emc(helper, "gtceu:" + material + "_dust");
                long small = emc(helper, "gtceu:small_" + material + "_dust");
                long tiny = emc(helper, "gtceu:tiny_" + material + "_dust");
                McIncrementalPrestige.LOGGER.info("GT recipe EMC: {} dust {}, small {}, tiny {}", material, dust, small, tiny);
                if (dust == 0) continue;
                helper.assertTrue(small == dust / 4 && tiny == dust / 9, material + " small and tiny dusts should be a quarter "
                        + "and a ninth of the dust (" + dust + "), rounded down, got " + small + " and " + tiny);
                if (dust >= 9) helper.assertTrue(tiny > 0, material + " tiny dust should be above 0, got " + tiny);
            }
            helper.assertTrue(emc(helper, "gtceu:soda_ash_dust") > 0 && emc(helper, "gtceu:sodium_hydroxide_dust") > 0,
                    "Soda ash and sodium hydroxide dusts should have EMC");
            // 1000 mB of salt water into 3 sodium hydroxide, chlorine and hydrogen: sodium hydroxide's share of it.
            String id = "gtceu:electrolyzer/salt_water_electrolysis";
            double[] sides = sides(helper, ResourceLocation.parse(id));
            double cost = sides[0] + euAndTime(gtRecipe(helper, id));
            long hydroxide = emc(helper, "gtceu:sodium_hydroxide_dust");
            helper.assertTrue(sides[1] <= cost + rounding(cost) && 3 * hydroxide >= (cost - 64) / 4, id + " should give sodium "
                    + "hydroxide a real share of its cost (" + String.format("%.1f", cost) + "), got 3 x " + hydroxide);
        });
    }

    /**
     * Soda ash keeps a value, and the blast furnace making it with calcium chloride from calcite and salt splits its cost
     * between them by their values before packing's rounding (VexedPanda/Mc-incremental#63: soda ash, rounded from 33
     * to 8 through its small and tiny dusts, got a share from the 8). With the test's cheap salt it is worth a few EMC,
     * so its tiny dust is below 1 EMC here; the Pack pins such tiny dusts at 1.
     */
    @GameTest(template = GameTests.EMPTY_TEMPLATE, timeoutTicks = 600)
    public static void sodaAshIsValuedFromItsBlastFurnace(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        helper.succeedWhen(() -> {
            GameTests.assertEmcMapBuilt(helper);
            long dust = emc(helper, "gtceu:soda_ash_dust");
            String id = "gtceu:electric_blast_furnace/soda_ash_from_calcite";
            double[] sides = sides(helper, ResourceLocation.parse(id));
            double cost = sides[0] + euAndTime(gtRecipe(helper, id));
            McIncrementalPrestige.LOGGER.info("GT recipe EMC: soda ash dust {}, tiny {}, sodium hydroxide dust {}; {} costs {} "
                    + "and makes {}", dust, emc(helper, "gtceu:tiny_soda_ash_dust"), emc(helper, "gtceu:sodium_hydroxide_dust"),
                    id, String.format("%.1f", cost), String.format("%.1f", sides[1]));
            helper.assertTrue(dust > 0, "Soda ash dust should have EMC, got " + dust);
            helper.assertTrue(sides[1] <= cost + rounding(cost), id + " should make no more EMC than it costs ("
                    + String.format("%.1f", cost) + "), made " + String.format("%.1f", sides[1]));
        });
    }

    /**
     * A turbine rotor is one item whose material and durability are data components (VexedPanda/Mc-incremental#63):
     * ProjectE values each assembled rotor stack from its own recipe, and falls back to the plain item for any other
     * stack, such as a rotor worn by one tick in a turbine. The plain item is worth the cheapest assembled rotor, so a
     * worn rotor (the plain value scaled by its durability) is worth no more than a fresh one, and never 0.
     */
    @GameTest(template = GameTests.EMPTY_TEMPLATE, timeoutTicks = 600)
    public static void aTurbineRotorsPlainItemIsWorthItsCheapestRotor(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        helper.succeedWhen(() -> {
            GameTests.assertEmcMapBuilt(helper);
            Item rotor = BuiltInRegistries.ITEM.get(ResourceLocation.parse("gtceu:turbine_rotor"));
            var assembler = (GTRecipeType) BuiltInRegistries.RECIPE_TYPE.get(ResourceLocation.parse("gtceu:assembler"));
            long cheapest = Long.MAX_VALUE;
            int valued = 0;
            for (RecipeHolder<GTRecipe> holder : helper.getLevel().getServer().getRecipeManager().getAllRecipesFor(assembler)) {
                List<Content> outputs = holder.value().outputs.getOrDefault(ItemRecipeCapability.CAP, List.of());
                if (outputs.size() != 1) continue;
                ItemStack[] items = ItemRecipeCapability.CAP.of(outputs.get(0).content()).ingredient().getItems();
                if (items.length != 1 || items[0].getItem() != rotor || items[0].getComponentsPatch().isEmpty()) continue;
                ItemStack fresh = items[0].copy();
                long value = IEMCProxy.INSTANCE.getValue(fresh);
                double[] sides = costAndOutputs(holder.value());
                if (value <= 0 || sides == null) continue;
                valued++;
                double cost = sides[0] + euAndTime(holder.value());
                ItemStack worn = fresh.copy();
                worn.setDamageValue(1);
                long wornValue = IEMCProxy.INSTANCE.getValue(worn);
                McIncrementalPrestige.LOGGER.info("GT recipe EMC: {} makes a rotor worth {} (cost {}), worn by 1: {}", holder.id(),
                        value, String.format("%.1f", cost), wornValue);
                helper.assertTrue(value <= cost + rounding(cost), holder.id() + " should make a rotor worth no more than it "
                        + "costs (" + String.format("%.1f", cost) + "), got " + value);
                helper.assertTrue(wornValue > 0 && wornValue <= value, "A rotor from " + holder.id() + " worn by 1 should be "
                        + "worth more than 0 and no more than the fresh rotor (" + value + "), got " + wornValue);
                cheapest = Math.min(cheapest, value);
            }
            helper.assertTrue(valued > 0, "Expected at least one assembled turbine rotor with EMC");
            long plain = IEMCProxy.INSTANCE.getValue(rotor);
            helper.assertTrue(plain == cheapest, "The plain turbine rotor should be worth the cheapest assembled rotor ("
                    + cheapest + "), got " + plain);
        });
    }

    /**
     * Crafting 9 tiny blaze dusts back into blaze powder doesn't set its price (VexedPanda/Mc-incremental#63): blaze
     * powder is a vanilla item GT uses as the blaze material's dust, so it isn't named {@code blaze_dust}, but it is
     * recognised by GT's material forms. Its value is that of its real routes (the rod crafted into 2 or ground into 3,
     * or a GT recipe), not walked down through rounded tiny dusts (512 would walk to 504, a multiple of 36).
     */
    @GameTest(template = GameTests.EMPTY_TEMPLATE, timeoutTicks = 600)
    public static void tinyBlazeDustsDoNotPriceBlazePowder(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        helper.succeedWhen(() -> {
            GameTests.assertEmcMapBuilt(helper);
            helper.assertTrue(GtRecipeEmcMapper.isReversePacking("minecraft:blaze_powder", "gtceu:tiny_blaze_dust", 9)
                    && GtRecipeEmcMapper.isReversePacking("minecraft:blaze_powder", "gtceu:small_blaze_dust", 4)
                    && GtRecipeEmcMapper.isReversePacking("minecraft:gunpowder", "gtceu:tiny_gunpowder_dust", 9)
                    && !GtRecipeEmcMapper.isReversePacking("minecraft:blaze_powder", "gtceu:tiny_gunpowder_dust", 9),
                    "Small and tiny blaze dusts and gunpowder dusts should be recognised as packing into their vanilla dust");
            long powder = emc(helper, "minecraft:blaze_powder");
            // A rod crafted into 2 powder, or ground into 3 in a mortar (a GT tool craft), or a GT recipe (not recycling,
            // which values no output another route values).
            double route = emc(helper, "minecraft:blaze_rod") / 3.0;
            Item item = BuiltInRegistries.ITEM.get(ResourceLocation.parse("minecraft:blaze_powder"));
            for (var type : BuiltInRegistries.RECIPE_TYPE) {
                if (!(type instanceof GTRecipeType gtType)) continue;
                for (RecipeHolder<GTRecipe> holder : helper.getLevel().getServer().getRecipeManager().getAllRecipesFor(gtType)) {
                    List<Content> outputs = holder.value().outputs.getOrDefault(ItemRecipeCapability.CAP, List.of());
                    if (outputs.size() != 1 || !holder.value().outputs.getOrDefault(FluidRecipeCapability.CAP, List.of()).isEmpty()
                            || outputs.get(0).chance() < outputs.get(0).maxChance()) continue;
                    var output = ItemRecipeCapability.CAP.of(outputs.get(0).content());
                    ItemStack[] items = output.ingredient().getItems();
                    if (items.length != 1 || items[0].getItem() != item || holder.id().getPath().contains("blaze_dust")
                            || (holder.value().recipeCategory != null
                                    && holder.value().recipeCategory.id.getPath().endsWith("_recycling"))) continue;
                    double[] sides = costAndOutputs(holder.value());
                    if (sides == null) continue;
                    route = Math.min(route, (sides[0] + euAndTime(holder.value())) / output.count());
                }
            }
            McIncrementalPrestige.LOGGER.info("GT recipe EMC: blaze powder {}, cheapest route {}, tiny blaze dust {}", powder,
                    String.format("%.1f", route), emc(helper, "gtceu:tiny_blaze_dust"));
            helper.assertTrue(powder > 0 && powder >= Math.floor(route) - 1, "Blaze powder should be worth its cheapest "
                    + "route (" + String.format("%.1f", route) + "), not less through its tiny dusts, got " + powder);
        });
    }

    /**
     * A recipe with only chanced outputs sets the price of an output it makes for far less than other routes value it
     * (VexedPanda/Mc-incremental#63): centrifuging ash gives a 15% chance of magnesia, which the magnesite route prices
     * at many times the ash. Its outputs are then worth no more than its inputs plus its EU and time.
     */
    @GameTest(template = GameTests.EMPTY_TEMPLATE, timeoutTicks = 600)
    public static void ashSeparationSetsMagnesiasValue(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        helper.succeedWhen(() -> {
            GameTests.assertEmcMapBuilt(helper);
            String id = "gtceu:centrifuge/ash_separation";
            double[] sides = sides(helper, ResourceLocation.parse(id));
            double cost = sides[0] + euAndTime(gtRecipe(helper, id));
            long magnesia = emc(helper, "gtceu:magnesia_dust");
            McIncrementalPrestige.LOGGER.info("GT recipe EMC: {} costs {} and makes {} ({} pinned); magnesia {}", id,
                    String.format("%.1f", cost), String.format("%.1f", sides[1]), String.format("%.1f", sides[2]), magnesia);
            helper.assertTrue(magnesia > 0, "Magnesia should have EMC, got " + magnesia);
            helper.assertTrue(sides[1] <= cost + rounding(cost), id + " should make no more EMC than it costs ("
                    + String.format("%.1f", cost) + "), made " + String.format("%.1f", sides[1]));
        });
    }

    /**
     * A recipe consuming no material is mapped at its EU and machine time (VexedPanda/Mc-incremental#63): the gas
     * collector makes 10,000 mB of air from nothing at LV, so air is worth that recipe's EU and time per 1000 mB (about
     * 6 EMC), not 0 and not the old lava anchor (64).
     */
    @GameTest(template = GameTests.EMPTY_TEMPLATE, timeoutTicks = 600)
    public static void airIsWorthTheGasCollectorsEuAndTime(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        helper.succeedWhen(() -> {
            GameTests.assertEmcMapBuilt(helper);
            double perBucket = euAndTime(gtRecipe(helper, "gtceu:gas_collector/air")) / 10;
            long air = moltenValue(helper, "gtceu:air");
            McIncrementalPrestige.LOGGER.info("GT recipe EMC: air {} per 1000 mB, gas collector {} per 1000 mB", air,
                    String.format("%.2f", perBucket));
            helper.assertTrue(perBucket > 5 && perBucket < 7, "The gas collector's EU and time should be about 6 EMC per "
                    + "1000 mB of air, got " + String.format("%.2f", perBucket));
            helper.assertTrue(air == (long) Math.floor(perBucket), "Air should be worth the gas collector's EU and time ("
                    + String.format("%.2f", perBucket) + " per 1000 mB), got " + air);
        });
    }

    /**
     * The main route owns the price (VexedPanda/Mc-incremental#63, design call 1A). Hydrogen's main routes make it as
     * their first output: water electrolysis (its EU and time less the oxygen, per 1000 mB) and reforming methane with
     * water (the methane, EU and time less the carbon dioxide, over 8000 mB), the cheaper here; hydrogen is worth the
     * cheaper of those (other main routes may only undercut it a little), not what an electrolysis of a compound leaves
     * (calcium hydroxide's left it 0.07). Since v0.13.0 a decomposition that would gain shares its cost by amount, so it
     * may price hydrogen lower: glycerol, cheap in the test prices, electrolysed into 3 carbon, 8000 mB of hydrogen and
     * 3000 mB of oxygen (its cost over 14 units, about 7.6 per 1000 mB). Oxygen has no main route of its own (only a
     * generator makes it first): air separation gives it its part of the cost by amount alongside nitrogen, so both are
     * about the same per 1000 mB, unless glycerol electrolysis gives it less.
     */
    @GameTest(template = GameTests.EMPTY_TEMPLATE, timeoutTicks = 600)
    public static void hydrogenAndOxygenAreValuedFromTheirMainRoutes(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        helper.succeedWhen(() -> {
            GameTests.assertEmcMapBuilt(helper);
            long hydrogen = moltenValue(helper, "gtceu:hydrogen");
            long oxygen = moltenValue(helper, "gtceu:oxygen");
            long nitrogen = moltenValue(helper, "gtceu:nitrogen");
            long air = moltenValue(helper, "gtceu:air");
            double electrolysis = (euAndTime(gtRecipe(helper, "gtceu:electrolyzer/water_electrolysis")) - oxygen) / 2;
            double reforming = (moltenValue(helper, "gtceu:methane") - moltenValue(helper, "gtceu:carbon_dioxide")
                    + euAndTime(gtRecipe(helper, "gtceu:chemical_reactor/carbon_dioxide_from_methane"))) / 8;
            double mainRoute = Math.min(electrolysis, reforming);
            String glycerol = "gtceu:electrolyzer/decomposition_electrolyzing_glycerol";
            double byAmount = (sides(helper, ResourceLocation.parse(glycerol))[0] + euAndTime(gtRecipe(helper, glycerol))) / 14;
            double cheapest = Math.min(mainRoute, byAmount);
            double separation = (10 * air + euAndTime(gtRecipe(helper, "gtceu:centrifuge/air_separation"))) / 4.9;
            McIncrementalPrestige.LOGGER.info("GT recipe EMC: hydrogen {}, oxygen {}, nitrogen {}, air {} per 1000 mB; water "
                    + "electrolysis gives hydrogen {}, reforming methane {}, air separation {} per 1000 mB", hydrogen, oxygen,
                    nitrogen, air, String.format("%.1f", electrolysis), String.format("%.1f", reforming),
                    String.format("%.1f", separation));
            helper.assertTrue(hydrogen <= mainRoute + 1 && hydrogen >= cheapest * 0.8, "Hydrogen should be worth its "
                    + "cheaper main route (water electrolysis " + String.format("%.1f", electrolysis) + ", reforming methane "
                    + String.format("%.1f", reforming) + ") or glycerol electrolysis by amount (" + String.format("%.1f",
                    byAmount) + "), not a byproduct's remainder; got " + hydrogen);
            helper.assertTrue(oxygen >= Math.min(separation / 2, byAmount * 0.8) && oxygen <= separation + 1, "Oxygen "
                    + "should be worth about its part of air separation by amount (" + String.format("%.1f", separation)
                    + ") or of glycerol electrolysis (" + String.format("%.1f", byAmount) + "), got " + oxygen);
            helper.assertTrue(nitrogen <= separation + 1 && nitrogen >= separation / 2, "Nitrogen should be worth about "
                    + "air separation by amount (" + String.format("%.1f", separation) + "), got " + nitrogen);
        });
    }

    /**
     * A compound costs at least its elements, so breaking it down only loses time (VexedPanda/Mc-incremental#63, design
     * call 1A): electrolysing hydrochloric acid back into hydrogen and chlorine, or chloroform, makes no EMC.
     */
    @GameTest(template = GameTests.EMPTY_TEMPLATE, timeoutTicks = 600)
    public static void electrolysingHydrochloricAcidMakesNoEmc(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        helper.succeedWhen(() -> {
            GameTests.assertEmcMapBuilt(helper);
            for (String id : new String[] {"gtceu:electrolyzer/decomposition_electrolyzing_hydrochloric_acid",
                    "gtceu:electrolyzer/decomposition_electrolyzing_chloroform"}) {
                double[] sides = sides(helper, ResourceLocation.parse(id));
                double cost = sides[0] + euAndTime(gtRecipe(helper, id));
                McIncrementalPrestige.LOGGER.info("GT recipe EMC: {} costs {} and makes {}", id, String.format("%.1f", cost),
                        String.format("%.1f", sides[1]));
                helper.assertTrue(sides[1] <= cost + rounding(cost), id + " should make no more EMC than it costs ("
                        + String.format("%.1f", cost) + "), made " + String.format("%.1f", sides[1]));
            }
        });
    }

    /**
     * A decomposition only leaves alone what the recipe pricing its input consumes (VexedPanda/Mc-incremental#63,
     * ADR-0010). Ammonia is made from nitrogen and hydrogen, but distilling fermented biomass (listed cheap in the test
     * fluids, as the Pack's is) makes it for far less, so electrolysing it back into 1000 mB of nitrogen and 3000 mB of
     * hydrogen is a real cheaper route to them: it shares its cost by amount instead of gaining, and nitrogen and
     * hydrogen stay above 0. Until v0.13.1 any recipe making ammonia from them locked both at their own routes'
     * values, so it gained (19 a run in the Pack).
     */
    @GameTest(template = GameTests.EMPTY_TEMPLATE, timeoutTicks = 600)
    public static void electrolysingAmmoniaMakesNoEmc(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        helper.succeedWhen(() -> {
            GameTests.assertEmcMapBuilt(helper);
            long ammonia = moltenValue(helper, "gtceu:ammonia");
            long nitrogen = moltenValue(helper, "gtceu:nitrogen");
            long hydrogen = moltenValue(helper, "gtceu:hydrogen");
            String synthesis = "gtceu:chemical_reactor/ammonia_from_elements";
            double fromElements = nitrogen + 3 * hydrogen + euAndTime(gtRecipe(helper, synthesis));
            String id = "gtceu:electrolyzer/decomposition_electrolyzing_ammonia";
            double[] sides = sides(helper, ResourceLocation.parse(id));
            double cost = sides[0] + euAndTime(gtRecipe(helper, id));
            McIncrementalPrestige.LOGGER.info("GT recipe EMC: ammonia {}, nitrogen {}, hydrogen {} per 1000 mB; {} costs {} "
                    + "and makes {}; {} costs {}", ammonia, nitrogen, hydrogen, id, String.format("%.1f", cost),
                    String.format("%.1f", sides[1]), synthesis, String.format("%.1f", fromElements));
            helper.assertTrue(ammonia < fromElements, "Ammonia should be priced below its synthesis from nitrogen and "
                    + "hydrogen (" + String.format("%.1f", fromElements) + ") for this test to mean anything, got " + ammonia);
            helper.assertTrue(nitrogen > 0 && hydrogen > 0, "Nitrogen and hydrogen should be valued, got " + nitrogen
                    + " and " + hydrogen);
            helper.assertTrue(sides[1] <= cost + rounding(cost), id + " should make no more EMC than it costs ("
                    + String.format("%.1f", cost) + "), made " + String.format("%.1f", sides[1]));
        });
    }

    /**
     * Breaking a raw material down into its elements makes no EMC (VexedPanda/Mc-incremental#63, ADR-0010): the
     * decomposition is a real route to its elements, held as a whole, so when its outputs at their other routes' values
     * are worth more than its cost they share it by amount instead. Salt and silicon dioxide are pinned; potassium
     * feldspar and ender pearl dust are made or priced by other recipes. (Clay is left out: the test prices pin
     * aluminium at 1,024, so its 2 aluminium alone are worth more than the clay; only re-pricing fixes that.) Ender pearl dust is the 10% leftover of
     * the liquid ender air tower, which must not set its price above the mixer that makes it.
     */
    @GameTest(template = GameTests.EMPTY_TEMPLATE, timeoutTicks = 600)
    public static void decomposingARawMaterialMakesNoEmc(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        helper.succeedWhen(() -> {
            GameTests.assertEmcMapBuilt(helper);
            for (String id : new String[] {"gtceu:electrolyzer/decomposition_electrolyzing_salt",
                    "gtceu:electrolyzer/decomposition_electrolyzing_silicon_dioxide",
                    "gtceu:electrolyzer/decomposition_electrolyzing_potassium_feldspar",
                    "gtceu:electrolyzer/decomposition_electrolyzing_ender_pearl"}) {
                double[] sides = sides(helper, ResourceLocation.parse(id));
                double cost = sides[0] + euAndTime(gtRecipe(helper, id));
                McIncrementalPrestige.LOGGER.info("GT recipe EMC: {} costs {} and makes {}", id, String.format("%.1f", cost),
                        String.format("%.1f", sides[1]));
                helper.assertTrue(sides[1] <= cost + rounding(cost), id + " should make no more EMC than it costs ("
                        + String.format("%.1f", cost) + "), made " + String.format("%.1f", sides[1]));
            }
            String mixer = "gtceu:mixer/ender_pearl_dust";
            double[] sides = sides(helper, ResourceLocation.parse(mixer));
            double cost = sides[0] + euAndTime(gtRecipe(helper, mixer));
            helper.assertTrue(sides[1] <= cost + rounding(cost), "Ender pearl dust should be worth no more than its mixer "
                    + "route (" + String.format("%.1f", cost) + " for 10), got " + String.format("%.1f", sides[1]));
        });
    }

    /**
     * A main route's byproducts are credited even when the route only becomes the cheapest after the seed
     * (VexedPanda/Mc-incremental#63): electrolysing enriched uranium hexafluoride makes uranium-235 and 6000 mB of
     * fluorine, and the uranium-235 takes the cost less the fluorine, so the recipe makes no EMC. Enriched uranium
     * hexafluoride is listed in the test fluids at the Pack's value (2,371 per 1000 mB).
     */
    @GameTest(template = GameTests.EMPTY_TEMPLATE, timeoutTicks = 600)
    public static void enrichedUraniumHexafluorideElectrolysisCreditsItsFluorine(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        helper.succeedWhen(() -> {
            GameTests.assertEmcMapBuilt(helper);
            String id = "gtceu:electrolyzer/enriched_uranium_hexafluoride_separation";
            double[] sides = sides(helper, ResourceLocation.parse(id));
            double cost = sides[0] + euAndTime(gtRecipe(helper, id));
            McIncrementalPrestige.LOGGER.info("GT recipe EMC: {} costs {} and makes {}; uranium-235 dust {}", id,
                    String.format("%.1f", cost), String.format("%.1f", sides[1]), emc(helper, "gtceu:uranium_235_dust"));
            helper.assertTrue(sides[1] <= cost + rounding(cost), id + " should make no more EMC than it costs ("
                    + String.format("%.1f", cost) + "), made " + String.format("%.1f", sides[1]));
        });
    }

    /**
     * Macerating a clay block is a form change, a main route to clay dust (VexedPanda/Mc-incremental#101): 4 clay dust
     * are worth no more than the block plus the macerator's EU and time.
     */
    @GameTest(template = GameTests.EMPTY_TEMPLATE, timeoutTicks = 600)
    public static void clayDustIsValuedFromMaceratingClay(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        helper.succeedWhen(() -> {
            GameTests.assertEmcMapBuilt(helper);
            String id = "gtceu:macerator/macerate_clay";
            double[] sides = sides(helper, ResourceLocation.parse(id));
            double cost = sides[0] + euAndTime(gtRecipe(helper, id));
            long dust = emc(helper, "gtceu:clay_dust");
            McIncrementalPrestige.LOGGER.info("GT recipe EMC: {} costs {}; clay dust {}", id, String.format("%.1f", cost), dust);
            helper.assertTrue(dust > 0 && 4 * dust <= cost + rounding(cost), "4 clay dust should be worth no more than "
                    + "macerating a clay block (" + String.format("%.1f", cost) + "), got 4 x " + dust);
        });
    }

    /**
     * A distillation tower prices its fractions by amount (VexedPanda/Mc-incremental#63, design call 2A): every
     * fraction costs the same per 1000 mB, except one another route makes for less, which keeps that value; together
     * they are worth the tower's inputs. Distilling oil (listed at 256 per 1000 mB here) into four sulfuric fractions:
     * each is worth the price per unit or less, at least two are at it, and the tower makes no EMC. The single-fraction
     * distilleries at the tower's ratio no longer give each fraction the whole feed's value.
     */
    @GameTest(template = GameTests.EMPTY_TEMPLATE, timeoutTicks = 600)
    public static void aDistillationTowerPricesItsFractionsPerUnit(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        helper.succeedWhen(() -> {
            GameTests.assertEmcMapBuilt(helper);
            String id = "gtceu:distillation_tower/distill_oil";
            GTRecipe recipe = gtRecipe(helper, id);
            double[] sides = sides(helper, ResourceLocation.parse(id));
            double cost = sides[0] + euAndTime(recipe);
            double amount = 0;
            List<long[]> fractions = new ArrayList<>();
            StringBuilder values = new StringBuilder();
            for (Content content : recipe.outputs.getOrDefault(FluidRecipeCapability.CAP, List.of())) {
                SizedFluidIngredient sized = FluidRecipeCapability.CAP.of(content.content());
                Fluid fluid = sized.getFluids()[0].getFluid();
                long value = FluidEmc.valuePerBucket(fluid);
                amount += sized.amount() / 1000.0;
                fractions.add(new long[] {value, sized.amount()});
                values.append(' ').append(BuiltInRegistries.FLUID.getKey(fluid)).append(' ').append(value);
            }
            double perUnit = cost / amount;
            McIncrementalPrestige.LOGGER.info("GT recipe EMC: {} costs {} and makes {}; {} per 1000 mB if split by amount; "
                    + "fractions:{}", id, String.format("%.1f", cost), String.format("%.1f", sides[1]),
                    String.format("%.1f", perUnit), values);
            helper.assertTrue(sides[1] <= cost + rounding(cost), id + " should make no more EMC than it costs ("
                    + String.format("%.1f", cost) + "), made " + String.format("%.1f", sides[1]));
            int atPrice = 0;
            for (long[] fraction : fractions) {
                helper.assertTrue(fraction[0] > 0, id + "'s fractions should all have EMC:" + values);
                if (fraction[0] >= perUnit * 0.95) atPrice++;
            }
            helper.assertTrue(atPrice >= 2, "At least two of " + id + "'s fractions should cost the tower's price per "
                    + "1000 mB (" + String.format("%.1f", perUnit) + " or more, when others are cheaper elsewhere):" + values);
        });
    }

    /** The lathe turning a material's ingot into a rod and 2 small dusts: those are worth no more than the ingot + EU + time. */
    private static void assertLatheBalanced(GameTestHelper helper, String material) {
        var holder = helper.getLevel().getServer().getRecipeManager()
                .byKey(ResourceLocation.parse("gtceu:lathe/lathe_" + material + "_to_rod"));
        helper.assertTrue(holder.isPresent() && holder.get().value() instanceof GTRecipe, "Expected the " + material
                + " lathe recipe");
        double euAndTime = euAndTime((GTRecipe) holder.get().value());
        long ingot = emc(helper, "gtceu:" + material + "_ingot");
        long rod = emc(helper, "gtceu:" + material + "_rod");
        long smallDust = emc(helper, "gtceu:small_" + material + "_dust");
        McIncrementalPrestige.LOGGER.info("GT recipe EMC: {} ingot {}, rod {}, small dust {}; lathe EU and time {}", material,
                ingot, rod, smallDust, String.format("%.1f", euAndTime));
        helper.assertTrue(ingot > 0 && rod > 0 && smallDust > 0, material + " ingot, rod and small dust need EMC, got "
                + ingot + ", " + rod + ", " + smallDust);
        double cost = ingot + euAndTime;
        helper.assertTrue(rod + 2 * smallDust <= cost + rounding(cost), "A " + material + " rod and 2 small dusts (" + rod
                + " + 2 x " + smallDust + ") should be worth no more than the ingot (" + ingot + ") plus the lathe's EU and "
                + "time (" + String.format("%.1f", euAndTime) + ")");
    }

    /**
     * A recipe's EU × the EU price plus its seconds × the time rate, at its tier (the spec of #67), from the built-in
     * rates, which {@link #theBuiltInTimeRateDoublesEveryTier} pins to the ticket's values.
     */
    private static double euAndTime(GTRecipe recipe) {
        if (!recipe.getOutputEUt().isEmpty()) return 0;
        var eu = recipe.getInputEUt();
        int tier = eu.isEmpty() ? GTValues.ULV : GTUtil.getTierByVoltage(eu.voltage());
        return (double) eu.getTotalEU() * recipe.duration * GtRecipeEmcMapper.euPrice(tier)
                + recipe.duration / 20.0 * GtRecipeEmcMapper.timeRate(tier);
    }

    /**
     * The built-in rates (VexedPanda/Mc-incremental#71): time is 4 EMC per machine-second at LV and doubles every tier, so
     * an overclocked recipe (twice as fast per tier above its own) never earns more than the faster machine's time; the EU
     * price per tier is the Pack's from {@code docs/research/emc-pricing/eu_price.py}.
     */
    @GameTest(template = GameTests.EMPTY_TEMPLATE)
    public static void theBuiltInTimeRateDoublesEveryTier(GameTestHelper helper) {
        helper.assertTrue(GtRecipeEmcMapper.timeRate(GTValues.ULV) == 2 && GtRecipeEmcMapper.timeRate(GTValues.LV) == 4
                && GtRecipeEmcMapper.timeRate(GTValues.MAX) == 32_768, "Time should be ULV 2, LV 4 and MAX 32,768 EMC per "
                + "machine-second, got " + GtRecipeEmcMapper.timeRate(GTValues.ULV) + ", "
                + GtRecipeEmcMapper.timeRate(GTValues.LV) + " and " + GtRecipeEmcMapper.timeRate(GTValues.MAX));
        for (int tier = GTValues.LV; tier <= GTValues.MAX; tier++) {
            helper.assertTrue(GtRecipeEmcMapper.timeRate(tier) == 2 * GtRecipeEmcMapper.timeRate(tier - 1), "The time rate at "
                    + GTValues.VN[tier] + " should be double " + GTValues.VN[tier - 1] + "'s, got "
                    + GtRecipeEmcMapper.timeRate(tier));
        }
        double[] euPrice = {0.006317, 0.006317, 0.003192, 0.001235, 0.0004671, 0.0004584, 9.765625e-05};
        for (int tier = GTValues.ULV; tier <= GTValues.MAX; tier++) {
            double expected = euPrice[Math.min(tier, euPrice.length - 1)];
            helper.assertTrue(GtRecipeEmcMapper.euPrice(tier) == expected, "The EU price at " + GTValues.VN[tier]
                    + " should be " + expected + ", got " + GtRecipeEmcMapper.euPrice(tier));
        }
        helper.succeed();
    }

    /** Whether a crafting-table recipe makes {@code id} from an ingredient that only GT tools match. */
    private static boolean craftedWithAGtTool(GameTestHelper helper, String id) {
        var server = helper.getLevel().getServer();
        Item output = BuiltInRegistries.ITEM.get(ResourceLocation.parse(id));
        for (var holder : server.getRecipeManager().getAllRecipesFor(RecipeType.CRAFTING)) {
            if (holder.value().getResultItem(server.registryAccess()).getItem() != output) continue;
            for (Ingredient ingredient : holder.value().getIngredients()) {
                ItemStack[] stacks = ingredient.getItems();
                if (stacks.length > 0 && Arrays.stream(stacks).allMatch(stack -> GtRecipeEmcMapper.isGtTool(stack.getItem()))) return true;
            }
        }
        return false;
    }

    private static final ResourceLocation CYCLOHEXANE = ResourceLocation.parse("gtceu:chemical_reactor/cyclohexane");

    /** A GT recipe's materials (consumed inputs) and outputs, in EMC per run ({@link #costAndOutputs}). */
    private static double[] sides(GameTestHelper helper, ResourceLocation id) {
        var holder = helper.getLevel().getServer().getRecipeManager().byKey(id);
        helper.assertTrue(holder.isPresent() && holder.get().value() instanceof GTRecipe, id + " should be a GT recipe");
        double[] sides = costAndOutputs((GTRecipe) holder.get().value());
        helper.assertTrue(sides != null && sides[0] > 0, id + "'s inputs need EMC");
        return sides;
    }

    /** An unlisted fluid's EMC per 1000 mB. */
    private static long moltenValue(GameTestHelper helper, String id) {
        Fluid fluid = BuiltInRegistries.FLUID.get(ResourceLocation.parse(id));
        helper.assertTrue(fluid != Fluids.EMPTY && FluidEmc.listedValuePerBucket(fluid).isEmpty(),
                id + " must be a registered, unlisted fluid");
        return FluidEmc.valuePerBucket(fluid);
    }

    private static void assertTotal(GameTestHelper helper, String what, double actual, double expected) {
        helper.assertTrue(Math.abs(actual - expected) <= rounding(expected), what + " should be worth " + String.format("%.1f",
                expected) + " (materials + EU x price + seconds x rate), got " + actual);
    }

    /**
     * Gain allowed per recipe run for rounding: 2 EMC, or 0.5% of the inputs' cost. Shares are rounded up, ProjectE
     * rounds values down, and a fixed share is refreshed from a private pass whose values can still move a little.
     */
    private static double rounding(double cost) {
        return Math.max(2, cost * 0.005);
    }

    /**
     * Sweeps every GT recipe and compares its outputs' EMC with its consumed inputs' plus its EU and machine time (the
     * rule of the pack's {@code docs/research/emc-pricing/audit.py}, independent of the mapper). A recipe the mapper split by
     * share (each output a fixed fraction of the inputs) must not make EMC beyond rounding (VexedPanda/Mc-incremental#83:
     * no exemption for inputs that fell since the seed). The others are reported, worst first: recipes split with fixed
     * values (loops, large or decomposition lowerings), whose values can lag behind their inputs; pinned outputs alone
     * worth more than the inputs (only re-pricing fixes those); and recipes left unsplit because their outputs valued
     * elsewhere are worth more than the inputs (see docs/gt-recipe-emc.md).
     */
    @GameTest(template = GameTests.EMPTY_TEMPLATE, timeoutTicks = 1200)
    public static void noSplitGtRecipeMakesMoreEmcThanItConsumes(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        helper.startSequence()
                .thenWaitUntil(() -> GameTests.assertEmcMapBuilt(helper))
                .thenExecute(() -> {
                    record Gain(String recipe, double cost, double outputs) {
                        double gain() { return outputs - cost; }
                    }
                    List<Gain> split = new ArrayList<>();
                    List<Gain> fixed = new ArrayList<>();
                    List<Gain> pinned = new ArrayList<>();
                    List<Gain> unsplit = new ArrayList<>();
                    int checked = 0;
                    int splitChecked = 0;
                    var recipes = helper.getLevel().getServer().getRecipeManager();
                    for (var type : BuiltInRegistries.RECIPE_TYPE) {
                        if (!(type instanceof GTRecipeType gtType)) continue;
                        for (RecipeHolder<GTRecipe> holder : recipes.getAllRecipesFor(gtType)) {
                            double[] sides = costAndOutputs(holder.value());
                            if (sides == null) continue;
                            sides[0] += euAndTime(holder.value());
                            checked++;
                            boolean isSplit = GtRecipeEmcMapper.isSplitByShare(holder.id());
                            boolean isFixed = GtRecipeEmcMapper.isSplitWithFixedValues(holder.id());
                            if (isSplit) splitChecked++;
                            if (sides[1] - sides[0] <= rounding(sides[0])) continue;
                            Gain gain = new Gain(holder.id().toString(), sides[0], sides[1]);
                            if (isSplit) split.add(gain);
                            else if (isFixed) fixed.add(gain);
                            else if (sides[2] > sides[0]) pinned.add(gain);
                            else unsplit.add(gain);
                        }
                    }
                    McIncrementalPrestige.LOGGER.info("GT recipe EMC: {} GT recipes checked, {} of them split by share; making "
                            + "more EMC than they consume: {} split by share, {} split with fixed values, {} with pinned "
                            + "outputs worth more than the inputs, {} others",
                            checked, splitChecked, split.size(), fixed.size(), pinned.size(), unsplit.size());
                    for (var group : List.of(Map.entry("split", split), Map.entry("fixed", fixed),
                            Map.entry("pinned", pinned), Map.entry("unsplit", unsplit))) {
                        List<Gain> gains = new ArrayList<>(group.getValue());
                        gains.sort(Comparator.comparingDouble(Gain::gain).reversed());
                        for (Gain gain : gains.subList(0, Math.min(15, gains.size()))) {
                            McIncrementalPrestige.LOGGER.info("GT recipe EMC: {} gains {} (cost {}, outputs {}): {}", group.getKey(),
                                    String.format("%.1f", gain.gain()), String.format("%.1f", gain.cost()),
                                    String.format("%.1f", gain.outputs()), gain.recipe());
                        }
                    }
                    helper.assertTrue(checked > 5_000, "Expected to check most GT recipes, checked " + checked);
                    helper.assertTrue(splitChecked > 50, "Expected the mapper to split many recipes by share, got " + splitChecked);
                    helper.assertTrue(split.isEmpty(), split.size() + " GT recipes split by share make more EMC "
                            + "than they consume, e.g. " + split.subList(0, Math.min(5, split.size())));
                })
                .thenSucceed();
    }

    /**
     * A GT recipe's consumed inputs' EMC and its outputs' EMC per run, chanced ones at their expected amount and fluids
     * at their fluid EMC per 1000 mB (the rule of the pack's {@code docs/research/emc-pricing/audit.py}), and the
     * part of the outputs' EMC that is pinned at a fixed value; null when an input has no EMC, so the recipe can't be
     * costed.
     */
    private static double[] costAndOutputs(GTRecipe recipe) {
        double cost = 0;
        double outputs = 0;
        double pinned = 0;
        for (Content content : recipe.inputs.getOrDefault(ItemRecipeCapability.CAP, List.of())) {
            if (content.chance() == 0) continue;
            Ingredient ingredient = ItemRecipeCapability.CAP.of(content.content()).ingredient();
            if (ingredient.getCustomIngredient() instanceof IntCircuitIngredient) continue;
            long cheapest = Long.MAX_VALUE;
            for (ItemStack stack : ingredient.getItems()) {
                long value = IEMCProxy.INSTANCE.getValue(stack.getItem());
                if (value > 0) cheapest = Math.min(cheapest, value);
            }
            if (cheapest == Long.MAX_VALUE) return null;
            cost += cheapest * expected(content, ItemRecipeCapability.CAP.of(content.content()).count());
        }
        for (Content content : recipe.inputs.getOrDefault(FluidRecipeCapability.CAP, List.of())) {
            if (content.chance() == 0) continue;
            SizedFluidIngredient sized = FluidRecipeCapability.CAP.of(content.content());
            long cheapest = Long.MAX_VALUE;
            for (FluidStack fluid : sized.getFluids()) {
                long value = fluidValue(fluid.getFluid());
                if (value >= 0) cheapest = Math.min(cheapest, value);
            }
            if (cheapest == Long.MAX_VALUE) return null;
            cost += cheapest * expected(content, sized.amount()) / 1000;
        }
        for (Content content : recipe.outputs.getOrDefault(ItemRecipeCapability.CAP, List.of())) {
            ItemStack[] items = ItemRecipeCapability.CAP.of(content.content()).ingredient().getItems();
            if (items.length != 1) continue;
            double worth = IEMCProxy.INSTANCE.getValue(items[0].getItem())
                    * expected(content, ItemRecipeCapability.CAP.of(content.content()).count());
            outputs += worth;
            if (GtRecipeEmcMapper.isPinned(NSSItem.createItem(items[0]))) pinned += worth;
        }
        for (Content content : recipe.outputs.getOrDefault(FluidRecipeCapability.CAP, List.of())) {
            SizedFluidIngredient sized = FluidRecipeCapability.CAP.of(content.content());
            FluidStack[] fluids = sized.getFluids();
            if (fluids.length != 1) continue;
            double worth = FluidEmc.valuePerBucket(fluids[0].getFluid()) * expected(content, sized.amount()) / 1000;
            outputs += worth;
            if (FluidEmc.listedValuePerBucket(fluids[0].getFluid()).isPresent()) pinned += worth;
        }
        return new double[] {cost, outputs, pinned};
    }

    /** EMC per 1000 mB: listed (0 for a free fluid such as water), else derived; -1 when the fluid has no value. */
    private static long fluidValue(Fluid fluid) {
        var listed = FluidEmc.listedValuePerBucket(fluid);
        if (listed.isPresent()) return listed.getAsLong();
        if (FluidEmc.source(fluid) == Fluids.WATER) return 0;
        long derived = FluidEmc.valuePerBucket(fluid);
        return derived > 0 ? derived : -1;
    }

    /** The GT recipe with this id. */
    private static GTRecipe gtRecipe(GameTestHelper helper, String id) {
        var holder = helper.getLevel().getServer().getRecipeManager().byKey(ResourceLocation.parse(id));
        helper.assertTrue(holder.isPresent() && holder.get().value() instanceof GTRecipe, id + " should be a GT recipe");
        return (GTRecipe) holder.get().value();
    }

    /** The GT recipe of a type (e.g. {@code laser_engraver}) whose only item output is {@code item}. */
    private static GTRecipe gtRecipeMaking(GameTestHelper helper, String type, String item) {
        var recipeType = (GTRecipeType) BuiltInRegistries.RECIPE_TYPE.get(ResourceLocation.parse("gtceu:" + type));
        Item output = BuiltInRegistries.ITEM.get(ResourceLocation.parse(item));
        for (RecipeHolder<GTRecipe> holder : helper.getLevel().getServer().getRecipeManager().getAllRecipesFor(recipeType)) {
            List<Content> outputs = holder.value().outputs.getOrDefault(ItemRecipeCapability.CAP, List.of());
            if (outputs.size() != 1) continue;
            ItemStack[] items = ItemRecipeCapability.CAP.of(outputs.get(0).content()).ingredient().getItems();
            if (items.length == 1 && items[0].getItem() == output) return holder.value();
        }
        throw new net.minecraft.gametest.framework.GameTestAssertException("No gtceu:" + type + " recipe makes " + item);
    }

    private static double expected(Content content, int amount) {
        return (double) amount * content.chance() / content.maxChance();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, timeoutTicks = 600)
    public static void fluidInputsUseTheirExplicitFluidValue(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        helper.succeedWhen(() -> {
            GameTests.assertEmcMapBuilt(helper);
            // The fluid solidifier makes an ingot from 144 mB; molten red alloy is listed at 16 per 1000 mB (2.3 EMC).
            long emc = emc(helper, "gtceu:red_alloy_ingot");
            double expected = 16 * 0.144 + euAndTime(gtRecipeMaking(helper, "fluid_solidifier", "gtceu:red_alloy_ingot"));
            helper.assertTrue(Math.abs(emc - expected) <= 1, "A red alloy ingot should cost its 144 mB of molten red alloy "
                    + "plus the solidifier's EU and time (" + String.format("%.1f", expected) + "), got " + emc);
        });
    }

    /**
     * The laser engraver turns a wafer into RAM wafers; its lens is not consumed, so a RAM wafer costs just its cheapest
     * engraving's wafer plus EU and time, per RAM wafer (a silicon wafer makes 1, a phosphorus wafer 4).
     */
    @GameTest(template = GameTests.EMPTY_TEMPLATE, timeoutTicks = 600)
    public static void nonConsumedInputsAddNoCost(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        helper.succeedWhen(() -> {
            GameTests.assertEmcMapBuilt(helper);
            long silicon = emc(helper, "gtceu:silicon_wafer");
            long ram = emc(helper, "gtceu:ram_wafer");
            helper.assertTrue(silicon > 0, "The silicon wafer needs EMC for this test to mean anything");
            double expected = Double.MAX_VALUE;
            String route = null;
            var engraver = (GTRecipeType) BuiltInRegistries.RECIPE_TYPE.get(ResourceLocation.parse("gtceu:laser_engraver"));
            Item ramWafer = BuiltInRegistries.ITEM.get(ResourceLocation.parse("gtceu:ram_wafer"));
            for (RecipeHolder<GTRecipe> holder : helper.getLevel().getServer().getRecipeManager().getAllRecipesFor(engraver)) {
                List<Content> outputs = holder.value().outputs.getOrDefault(ItemRecipeCapability.CAP, List.of());
                if (outputs.size() != 1) continue;
                var output = ItemRecipeCapability.CAP.of(outputs.get(0).content());
                ItemStack[] items = output.ingredient().getItems();
                if (items.length != 1 || items[0].getItem() != ramWafer) continue;
                double[] sides = costAndOutputs(holder.value());
                if (sides == null) continue;
                double each = (sides[0] + euAndTime(holder.value())) / output.count();
                if (each < expected) {
                    expected = each;
                    route = holder.id().toString();
                }
            }
            helper.assertTrue(route != null, "Expected a laser engraver recipe making RAM wafers");
            McIncrementalPrestige.LOGGER.info("GT recipe EMC: RAM wafer {}, cheapest engraving {} ({})", ram,
                    String.format("%.1f", expected), route);
            helper.assertTrue(Math.abs(ram - expected) <= rounding(expected), "A RAM wafer should cost just its cheapest "
                    + "engraving's wafer plus EU and time (" + String.format("%.1f", expected) + ", " + route + "), got " + ram);
        });
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "sweep_gt_mv_machine", timeoutTicks = 1200)
    public static void sweepingAPlacedMvMachineCreditsItsDerivedEmc(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        MinecraftServer server = helper.getLevel().getServer();
        helper.startSequence()
                .thenWaitUntil(() -> GameTests.assertEmcMapBuilt(helper))
                .thenExecute(() -> PrestigeGameTests.withWorldRestored(helper, () -> {
                    long macerator = emc(helper, "gtceu:mv_macerator");
                    helper.assertTrue(macerator > 0, "The MV macerator needs EMC for this test to mean anything");
                    RunArea area = PrestigeSweepGameTests.startRun(helper);
                    ServerLevel level = PrestigeSweepGameTests.level(helper);
                    BlockPos pos = PrestigeSweepGameTests.surface(helper, area);
                    Block block = BuiltInRegistries.BLOCK.get(ResourceLocation.parse("gtceu:mv_macerator"));
                    // The sweep takes only what the world's Knowledge holds.
                    PrestigeSweepGameTests.learn(helper, block);
                    level.setBlockAndUpdate(pos, block.defaultBlockState());
                    BigInteger before = WorldEmc.balance(server);

                    PrestigeGameTests.runPrestigeAndChoose(helper);

                    helper.assertTrue(level.getBlockState(pos).isAir(), "The MV macerator should be swept");
                    PrestigeSweepGameTests.assertCredited(helper, before, macerator);
                }))
                .thenSucceed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "gt_derived_fluid_intake", timeoutTicks = 600)
    public static void anUnlistedFluidIsWorthWhatItsRecipeCostsInTheIntake(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        MinecraftServer server = helper.getLevel().getServer();
        helper.startSequence()
                .thenWaitUntil(() -> GameTests.assertEmcMapBuilt(helper))
                .thenExecute(() -> {
                    Fluid copper = moltenCopper(helper);
                    // Molten copper is unlisted, so it is worth what its cheapest GT recipe costs: at most the fluid
                    // extractor melting a copper dust into 144 mB, with its EU and time.
                    long value = FluidEmc.valuePerBucket(copper);
                    double melt = (emc(helper, "gtceu:copper_dust")
                            + euAndTime(gtRecipe(helper, "gtceu:extractor/extract_copper_dust"))) * 1000 / 144;
                    helper.assertTrue(value > 0 && value <= melt + rounding(melt), "Molten copper should be worth what its "
                            + "recipe costs, at most " + String.format("%.1f", melt) + " per 1000 mB, got " + value);
                    IFluidHandler intake = EmcIntakeGameTests.placeIntakeTank(helper, new BlockPos(1, 1, 1));
                    BigInteger before = EmcBarrelFluidGameTests.milliBalance(server);

                    int filled = intake.fill(new FluidStack(copper, 144), IFluidHandler.FluidAction.EXECUTE);

                    helper.assertTrue(filled == 144, "The intake should take a dust's 144 mB of molten copper, took " + filled);
                    EmcBarrelFluidGameTests.assertMilliDelta(helper, server, before, value * 144, "after inserting 144 mB of molten copper");
                })
                .thenSucceed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "sweep_gt_derived_fluid", timeoutTicks = 1200)
    public static void sweepingATankOfAnUnlistedFluidCreditsItsDerivedValue(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        MinecraftServer server = helper.getLevel().getServer();
        helper.startSequence()
                .thenWaitUntil(() -> GameTests.assertEmcMapBuilt(helper))
                .thenExecute(() -> PrestigeGameTests.withWorldRestored(helper, () -> {
                    Fluid copper = moltenCopper(helper);
                    RunArea area = PrestigeSweepGameTests.startRun(helper);
                    ServerLevel level = PrestigeSweepGameTests.level(helper);
                    BlockPos pos = PrestigeSweepGameTests.surface(helper, area);
                    Block block = BuiltInRegistries.BLOCK.get(ResourceLocation.parse("gtceu:lv_input_hatch"));
                    // The sweep takes only what the world's Knowledge holds.
                    PrestigeSweepGameTests.learn(helper, block);
                    WorldEmc.learnFluid(server, copper);
                    level.setBlockAndUpdate(pos, block.defaultBlockState());
                    IFluidHandler hatch = level.getCapability(Capabilities.FluidHandler.BLOCK, pos, null);
                    int filled = hatch.fill(new FluidStack(copper, 1000), IFluidHandler.FluidAction.EXECUTE);
                    helper.assertTrue(filled == 1000, "The input hatch should take 1000 mB of molten copper, took " + filled);
                    BigInteger before = WorldEmc.balance(server);

                    PrestigeGameTests.runPrestigeAndChoose(helper);

                    // The hatch (pinned at 800 in gametest.json) and 1000 mB of molten copper at its derived value.
                    PrestigeSweepGameTests.assertCredited(helper, before, 800 + FluidEmc.valuePerBucket(copper));
                }))
                .thenSucceed();
    }

    /** GT's molten copper; asserts the copper dust it is melted from has EMC. */
    private static Fluid moltenCopper(GameTestHelper helper) {
        long dust = emc(helper, "gtceu:copper_dust");
        helper.assertTrue(dust > 0, "Copper dust should have EMC, got " + dust);
        Fluid copper = BuiltInRegistries.FLUID.get(ResourceLocation.parse("gtceu:copper"));
        helper.assertTrue(copper != Fluids.EMPTY, "gtceu:copper is not a registered fluid");
        helper.assertTrue(FluidEmc.listedValuePerBucket(copper).isEmpty(), "Molten copper must be unlisted for this test");
        return copper;
    }

    static long emc(GameTestHelper helper, String id) {
        Item item = BuiltInRegistries.ITEM.get(ResourceLocation.parse(id));
        helper.assertTrue(item != Items.AIR, id + " is not registered");
        return IEMCProxy.INSTANCE.getValue(item);
    }
}
