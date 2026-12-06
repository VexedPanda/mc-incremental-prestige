package io.github.vexedpanda.mcincremental.prestige.gametest;

import java.math.BigInteger;

import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import io.github.vexedpanda.mcincremental.prestige.barrel.EmcBarrels;
import io.github.vexedpanda.mcincremental.prestige.emc.WorldEmc;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * The EMC barrel pushing fluid into a GregTech block that takes any amount (a steel drum), as it would feed a GT pipe
 * or a steam machine, which don't pull. Lava is worth 1500 per 1000 mB in tests, so the amount pushed is a fraction of
 * an EMC's worth off a whole number, and the debit must be exact. See {@link EmcBarrelPushGameTests} for how these
 * tests handle the global world balance.
 */
@GameTestHolder(McIncrementalPrestige.MODID)
@PrefixGameTestTemplate(false)
public class GregTechBarrelPushGameTests {
    private static final BlockPos DRUM = new BlockPos(2, 1, 1);

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "emc_barrel_push_gt_drum", timeoutTicks = 400)
    public static void fluidIsPushedIntoADrumAtItsExactFractionalValue(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        BigInteger[] saved = new BigInteger[1];
        BigInteger[] before = new BigInteger[1];
        helper.startSequence()
                .thenExecute(() -> {
                    helper.setBlock(DRUM, gt("steel_drum"));
                    IFluidHandler drum = drum(helper);
                    helper.assertTrue(drum != null && drum.fill(new FluidStack(Fluids.LAVA, 1000), FluidAction.SIMULATE) == 1000,
                            "Precondition: the steel drum should take lava from the barrel's side");
                    helper.setBlock(EmcBarrelPushGameTests.BARREL, EmcBarrels.BLOCK.get());
                    WorldEmc.learnFluid(server, Fluids.LAVA);
                    EmcBarrelGameTests.configure(helper, Items.LAVA_BUCKET);
                    // 11 EMC (plus under one EMC of fractional EMC) pays for 7 mB of lava (10.5 EMC), not 8 (12 EMC).
                    saved[0] = EmcBarrelPushGameTests.setBalance(server, BigInteger.valueOf(11));
                    before[0] = EmcBarrelFluidGameTests.milliBalance(server);
                })
                .thenWaitUntil(() -> helper.assertTrue(lava(helper) == 7, "The drum should get 7 mB of lava, has " + lava(helper)))
                .thenIdle(EmcBarrelPushGameTests.SEVERAL_PUSHES)
                .thenExecute(() -> {
                    int lava = lava(helper);
                    BigInteger delta = EmcBarrelFluidGameTests.milliBalance(server).subtract(before[0]);
                    EmcBarrelPushGameTests.removeBarrelAndRestore(helper, server, saved[0]);
                    helper.setBlock(DRUM, Blocks.AIR);
                    helper.assertTrue(lava == 7, "No more lava should be pushed once the balance is short, drum has " + lava + " mB");
                    helper.assertTrue(delta.equals(BigInteger.valueOf(-10_500)),
                            "Pushing 7 mB of lava should debit exactly 10.5 EMC, debited " + delta + " thousandths");
                })
                .thenSucceed();
    }

    /** The drum's fluid handler on the side facing the barrel (west of it), as the barrel finds it. */
    private static IFluidHandler drum(GameTestHelper helper) {
        return helper.getLevel().getCapability(Capabilities.FluidHandler.BLOCK, helper.absolutePos(DRUM), Direction.WEST);
    }

    private static int lava(GameTestHelper helper) {
        IFluidHandler drum = drum(helper);
        int mB = 0;
        for (int tank = 0; tank < drum.getTanks(); tank++) {
            if (drum.getFluidInTank(tank).is(Fluids.LAVA)) mB += drum.getFluidInTank(tank).getAmount();
        }
        return mB;
    }

    private static Block gt(String id) {
        Block block = BuiltInRegistries.BLOCK.get(ResourceLocation.fromNamespaceAndPath("gtceu", id));
        if (block == Blocks.AIR) throw new IllegalStateException("No GregTech block gtceu:" + id);
        return block;
    }
}
