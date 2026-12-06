package io.github.vexedpanda.mcincremental.prestige.gametest;

import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import io.github.vexedpanda.mcincremental.prestige.emc.FluidEmc;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Fluid EMC values, loaded from {@code fluid_emc/*.json} in datapacks. The values here come from the GameTest-only
 * file {@code src/test/resources/data/mcincremental_prestige/fluid_emc/gametest.json}: lava 1500 per 1000 mB and water
 * listed at 0 (a free fluid, as in the Pack).
 */
@GameTestHolder(McIncrementalPrestige.MODID)
@PrefixGameTestTemplate(false)
public class FluidEmcGameTests {
    @GameTest(template = GameTests.EMPTY_TEMPLATE)
    public static void fluidValuesComeFromDataAndWaterListedAtZeroIsFree(GameTestHelper helper) {
        helper.assertTrue(FluidEmc.valuePerBucket(Fluids.LAVA) == 1500, "Lava should be worth 1500 per 1000 mB, got "
                + FluidEmc.valuePerBucket(Fluids.LAVA));
        helper.assertTrue(FluidEmc.valuePerBucket(Fluids.FLOWING_LAVA) == 1500, "Flowing lava is valued as its source");
        helper.assertFalse(FluidEmc.isFree(Fluids.LAVA), "Lava has a value, so it isn't free");

        helper.assertTrue(FluidEmc.valuePerBucket(Fluids.WATER) == 0, "Water listed at 0 should be worth 0");
        helper.assertFalse(FluidEmc.hasValue(Fluids.WATER), "Water listed at 0 has no value");
        helper.assertTrue(FluidEmc.isFree(Fluids.WATER), "Water listed at 0 is a free fluid");
        helper.assertTrue(FluidEmc.isFree(Fluids.FLOWING_WATER), "Flowing water is free as its source");

        Fluid unlisted = unlistedValuelessFluid(helper);
        helper.assertFalse(FluidEmc.isFree(unlisted), "An unlisted fluid with no value (" + BuiltInRegistries.FLUID.getKey(unlisted)
                + ") isn't free");
        helper.assertFalse(FluidEmc.hasValue(Fluids.EMPTY) || FluidEmc.isFree(Fluids.EMPTY), "The empty fluid is neither valued nor free");
        helper.succeed();
    }

    /**
     * An installed source fluid that no fluid EMC file lists and that has no derived value either, such as a GregTech
     * fluid no recipe values (GregTech is in the dev runtime): valueless, so the EMC barrel refuses it and it isn't free.
     */
    static Fluid unlistedValuelessFluid(GameTestHelper helper) {
        for (Fluid fluid : BuiltInRegistries.FLUID) {
            if (fluid != Fluids.EMPTY && FluidEmc.source(fluid) == fluid && FluidEmc.listedValuePerBucket(fluid).isEmpty()
                    && !FluidEmc.hasValue(fluid)) {
                return fluid;
            }
        }
        throw new GameTestAssertException("No installed fluid is unlisted and valueless");
    }
}
