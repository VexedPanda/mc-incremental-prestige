package io.github.vexedpanda.mcincremental.prestige.gametest;

import com.gregtechceu.gtceu.api.data.chemical.material.Material;
import com.gregtechceu.gtceu.api.data.chemical.material.properties.HazardProperty;
import com.gregtechceu.gtceu.api.data.chemical.material.properties.PropertyKey;

import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import io.github.vexedpanda.mcincremental.prestige.hazard.FluidHazards;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Which fluids get GregTech's hazard warning in their tooltips ({@link FluidHazards}; the tooltip text itself is GT's,
 * client-only and not tested): the ender air centrifuge's nitrogen dioxide (Poisoning) and liquid ender air (Cancer)
 * do; ender air, deuterium and water don't.
 */
@GameTestHolder(McIncrementalPrestige.MODID)
@PrefixGameTestTemplate(false)
public class FluidHazardGameTests {
    @GameTest(template = GameTests.EMPTY_TEMPLATE)
    public static void hazardousFluidsAreTheirMaterialsAndHarmlessOnesNone(GameTestHelper helper) {
        assertHazard(helper, "gtceu:nitrogen_dioxide", "gtceu:poison");
        assertHazard(helper, "gtceu:liquid_ender_air", "gtceu:carcinogen");
        for (Fluid fluid : new Fluid[] {gtFluid(helper, "gtceu:ender_air"), gtFluid(helper, "gtceu:deuterium"), Fluids.WATER}) {
            helper.assertTrue(FluidHazards.hazardousMaterial(fluid) == null, BuiltInRegistries.FLUID.getKey(fluid) + " should carry no hazard");
        }
        helper.succeed();
    }

    private static void assertHazard(GameTestHelper helper, String fluidId, String condition) {
        Material material = FluidHazards.hazardousMaterial(gtFluid(helper, fluidId));
        helper.assertTrue(material != null, fluidId + " should carry a hazard");
        HazardProperty hazard = material.getProperty(PropertyKey.HAZARD);
        String actual = hazard.condition.unwrapKey().map(key -> key.location().toString()).orElse("?");
        helper.assertTrue(actual.equals(condition), fluidId + " should cause " + condition + ", got " + actual);
    }

    private static Fluid gtFluid(GameTestHelper helper, String id) {
        Fluid fluid = BuiltInRegistries.FLUID.get(ResourceLocation.parse(id));
        helper.assertTrue(fluid != Fluids.EMPTY, id + " is not registered");
        return fluid;
    }
}
