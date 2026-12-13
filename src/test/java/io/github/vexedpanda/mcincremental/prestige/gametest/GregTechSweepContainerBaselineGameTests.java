package io.github.vexedpanda.mcincremental.prestige.gametest;

import static io.github.vexedpanda.mcincremental.prestige.gametest.PrestigeSweepContainerBaselineGameTests.assertCreditedAndLog;
import static io.github.vexedpanda.mcincremental.prestige.gametest.PrestigeSweepContainerBaselineGameTests.clear;
import static io.github.vexedpanda.mcincremental.prestige.gametest.PrestigeSweepContainerBaselineGameTests.emc;
import static io.github.vexedpanda.mcincremental.prestige.gametest.PrestigeSweepGameTests.learn;
import static io.github.vexedpanda.mcincremental.prestige.gametest.PrestigeSweepGameTests.level;
import static io.github.vexedpanda.mcincremental.prestige.gametest.PrestigeSweepGameTests.startRun;
import static io.github.vexedpanda.mcincremental.prestige.gametest.PrestigeSweepGameTests.surface;

import java.math.BigInteger;
import java.util.List;

import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import io.github.vexedpanda.mcincremental.prestige.emc.WorldEmc;
import io.github.vexedpanda.mcincremental.prestige.run.RunArea;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.ItemHandlerHelper;

/**
 * Baseline for GregTech blocks holding items ({@link PrestigeSweepContainerBaselineGameTests} for the vanilla cases):
 * a machine with items in its input slots, and a crate. GT drums hold fluids, not items, so the crate stands in for "a
 * GT block that holds items". Expected values come from plain stacks' ProjectE values.
 */
@GameTestHolder(McIncrementalPrestige.MODID)
@PrefixGameTestTemplate(false)
public class GregTechSweepContainerBaselineGameTests {
    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "sweep_baseline_gt_machine_inputs", timeoutTicks = 1200)
    public static void gtMachineIsCreditedWithItsInputSlots(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        MinecraftServer server = helper.getLevel().getServer();
        helper.startSequence()
                .thenWaitUntil(() -> GameTests.assertEmcMapBuilt(helper))
                .thenExecute(() -> PrestigeGameTests.withWorldRestored(helper, () -> {
                    Item tin = gtItem("tin_ingot");
                    learn(helper, gt("lv_alloy_smelter"), Items.COPPER_INGOT, tin);
                    RunArea area = startRun(helper);
                    ServerLevel level = level(helper);
                    BlockPos pos = surface(helper, area);
                    try {
                        level.setBlockAndUpdate(pos, gt("lv_alloy_smelter").defaultBlockState());
                        IItemHandler handler = level.getCapability(Capabilities.ItemHandler.BLOCK, pos, null);
                        helper.assertTrue(handler != null, "The alloy smelter should have an item handler");
                        // Unpowered, and nothing ticks before the Prestige: the inputs stay in their slots.
                        for (ItemStack stack : List.of(new ItemStack(Items.COPPER_INGOT, 5), new ItemStack(tin, 2))) {
                            ItemStack rest = ItemHandlerHelper.insertItem(handler, stack, false);
                            helper.assertTrue(rest.isEmpty(), "The alloy smelter should take " + stack + ", left " + rest);
                        }
                        long smelter = emc(gt("lv_alloy_smelter"));
                        McIncrementalPrestige.LOGGER.info("SWEEP-BASELINE 7 GT machine: alloy smelter {}, copper {}, tin {}",
                                smelter, emc(Items.COPPER_INGOT), emc(tin));
                        long expected = smelter + 5 * emc(Items.COPPER_INGOT) + 2 * emc(tin);
                        BigInteger before = WorldEmc.balance(server);

                        PrestigeGameTests.runPrestigeAndChoose(helper);

                        assertCreditedAndLog(helper, "7 GT machine inputs", before, expected);
                        helper.assertTrue(level.getBlockState(pos).isAir(), "The alloy smelter should be swept");
                        PrestigeSweepInventoryGameTests.assertNoItemEntities(helper, area);
                    } finally {
                        clear(level, pos);
                    }
                }))
                .thenSucceed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "sweep_baseline_gt_crate", timeoutTicks = 1200)
    public static void gtCrateIsCreditedWithItsContents(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        MinecraftServer server = helper.getLevel().getServer();
        helper.startSequence()
                .thenWaitUntil(() -> GameTests.assertEmcMapBuilt(helper))
                .thenExecute(() -> PrestigeGameTests.withWorldRestored(helper, () -> {
                    learn(helper, gt("wood_crate"), Items.DIAMOND, Items.IRON_INGOT);
                    RunArea area = startRun(helper);
                    ServerLevel level = level(helper);
                    BlockPos pos = surface(helper, area);
                    try {
                        level.setBlockAndUpdate(pos, gt("wood_crate").defaultBlockState());
                        IItemHandler handler = level.getCapability(Capabilities.ItemHandler.BLOCK, pos, null);
                        helper.assertTrue(handler != null, "The wood crate should have an item handler");
                        for (ItemStack stack : List.of(new ItemStack(Items.DIAMOND, 3), new ItemStack(Items.IRON_INGOT, 40))) {
                            ItemStack rest = ItemHandlerHelper.insertItem(handler, stack, false);
                            helper.assertTrue(rest.isEmpty(), "The crate should take " + stack + ", left " + rest);
                        }
                        long crate = emc(gt("wood_crate"));
                        McIncrementalPrestige.LOGGER.info("SWEEP-BASELINE 8 GT crate: wood crate {}", crate);
                        long expected = crate + 3 * emc(Items.DIAMOND) + 40 * emc(Items.IRON_INGOT);
                        BigInteger before = WorldEmc.balance(server);

                        PrestigeGameTests.runPrestigeAndChoose(helper);

                        assertCreditedAndLog(helper, "8 GT crate", before, expected);
                        helper.assertTrue(level.getBlockState(pos).isAir(), "The crate should be swept");
                        PrestigeSweepInventoryGameTests.assertNoItemEntities(helper, area);
                    } finally {
                        clear(level, pos);
                    }
                }))
                .thenSucceed();
    }

    private static Item gtItem(String id) {
        Item item = BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath("gtceu", id));
        if (item == Items.AIR) throw new IllegalStateException("No GregTech item gtceu:" + id);
        return item;
    }

    private static Block gt(String id) {
        Block block = BuiltInRegistries.BLOCK.get(ResourceLocation.fromNamespaceAndPath("gtceu", id));
        if (block == Blocks.AIR) throw new IllegalStateException("No GregTech block gtceu:" + id);
        return block;
    }
}
