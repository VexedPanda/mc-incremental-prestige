package io.github.vexedpanda.mcincremental.prestige.gametest;

import static io.github.vexedpanda.mcincremental.prestige.gametest.PrestigeSweepGameTests.learn;
import static io.github.vexedpanda.mcincremental.prestige.gametest.PrestigeSweepGameTests.level;
import static io.github.vexedpanda.mcincremental.prestige.gametest.PrestigeSweepGameTests.startRun;
import static io.github.vexedpanda.mcincremental.prestige.gametest.PrestigeSweepGameTests.surface;
import static io.github.vexedpanda.mcincremental.prestige.gametest.PrestigeSweepInventoryGameTests.container;

import java.math.BigInteger;
import java.util.List;

import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import io.github.vexedpanda.mcincremental.prestige.emc.WorldEmc;
import io.github.vexedpanda.mcincremental.prestige.run.RunArea;
import moze_intel.projecte.api.proxy.IEMCProxy;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.vehicle.MinecartChest;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.BundleContents;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.ItemLike;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Baseline: does the Prestige sweep credit the full EMC of containers and what they hold (a container item's own value
 * plus its contents')? Expected values are computed here from plain, empty stacks ({@code getValue(new ItemStack(item))
 * × count}), never from the filled stack, so ProjectE's Container- and Bundle-Processors aren't used to check
 * themselves. Each test logs a {@code SWEEP-BASELINE} line with the expected and credited EMC before asserting. Same
 * pattern as {@link PrestigeSweepGameTests}; each test learns everything it puts in the Run area.
 */
@GameTestHolder(McIncrementalPrestige.MODID)
@PrefixGameTestTemplate(false)
public class PrestigeSweepContainerBaselineGameTests {
    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "sweep_baseline_chest", timeoutTicks = 400)
    public static void placedChestIsCreditedWithItsContents(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        MinecraftServer server = helper.getLevel().getServer();
        helper.startSequence()
                .thenWaitUntil(() -> GameTests.assertEmcMapBuilt(helper))
                .thenExecute(() -> PrestigeGameTests.withWorldRestored(helper, () -> {
                    learn(helper, Items.CHEST, Items.DIAMOND, Items.IRON_INGOT, Items.COAL);
                    RunArea area = startRun(helper);
                    ServerLevel level = level(helper);
                    BlockPos pos = surface(helper, area);
                    level.setBlockAndUpdate(pos, Blocks.CHEST.defaultBlockState());
                    container(level, pos).setItem(0, new ItemStack(Items.DIAMOND, 3));
                    container(level, pos).setItem(5, new ItemStack(Items.IRON_INGOT, 20));
                    container(level, pos).setItem(26, new ItemStack(Items.COAL, 7));
                    long expected = emc(Items.CHEST) + 3 * emc(Items.DIAMOND) + 20 * emc(Items.IRON_INGOT) + 7 * emc(Items.COAL);
                    BigInteger before = WorldEmc.balance(server);

                    PrestigeGameTests.runPrestigeAndChoose(helper);

                    assertCreditedAndLog(helper, "1 chest", before, expected);
                    helper.assertTrue(level.getBlockState(pos).isAir(), "The chest should be swept");
                    PrestigeSweepInventoryGameTests.assertNoItemEntities(helper, area);
                }))
                .thenSucceed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "sweep_baseline_shulker_block", timeoutTicks = 400)
    public static void placedShulkerBoxIsCreditedWithItsContents(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        MinecraftServer server = helper.getLevel().getServer();
        helper.startSequence()
                .thenWaitUntil(() -> GameTests.assertEmcMapBuilt(helper))
                .thenExecute(() -> PrestigeGameTests.withWorldRestored(helper, () -> {
                    learn(helper, Items.SHULKER_BOX, Items.DIAMOND, Items.IRON_INGOT);
                    RunArea area = startRun(helper);
                    ServerLevel level = level(helper);
                    BlockPos pos = surface(helper, area);
                    try {
                        level.setBlockAndUpdate(pos, Blocks.SHULKER_BOX.defaultBlockState());
                        container(level, pos).setItem(0, new ItemStack(Items.DIAMOND, 2));
                        container(level, pos).setItem(10, new ItemStack(Items.IRON_INGOT, 16));
                        long expected = emc(Items.SHULKER_BOX) + 2 * emc(Items.DIAMOND) + 16 * emc(Items.IRON_INGOT);
                        BigInteger before = WorldEmc.balance(server);

                        PrestigeGameTests.runPrestigeAndChoose(helper);

                        assertCreditedAndLog(helper, "2 shulker box block", before, expected);
                        helper.assertTrue(level.getBlockState(pos).isAir(), "The shulker box should be swept");
                        PrestigeSweepInventoryGameTests.assertNoItemEntities(helper, area);
                    } finally {
                        clear(level, pos);
                    }
                }))
                .thenSucceed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "sweep_baseline_shulker_in_chest", timeoutTicks = 400)
    public static void filledShulkerBoxItemInAChestIsCreditedWithItsContents(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        MinecraftServer server = helper.getLevel().getServer();
        helper.startSequence()
                .thenWaitUntil(() -> GameTests.assertEmcMapBuilt(helper))
                .thenExecute(() -> PrestigeGameTests.withWorldRestored(helper, () -> {
                    learn(helper, Items.CHEST, Items.SHULKER_BOX, Items.DIAMOND, Items.IRON_INGOT);
                    RunArea area = startRun(helper);
                    ServerLevel level = level(helper);
                    BlockPos pos = surface(helper, area);
                    try {
                        ItemStack shulker = shulker(new ItemStack(Items.DIAMOND, 4), new ItemStack(Items.IRON_INGOT, 32));
                        logKnows(server, "3 shulker in chest", shulker);
                        level.setBlockAndUpdate(pos, Blocks.CHEST.defaultBlockState());
                        container(level, pos).setItem(0, shulker);
                        long expected = emc(Items.CHEST) + emc(Items.SHULKER_BOX) + 4 * emc(Items.DIAMOND) + 32 * emc(Items.IRON_INGOT);
                        BigInteger before = WorldEmc.balance(server);

                        PrestigeGameTests.runPrestigeAndChoose(helper);

                        assertCreditedAndLog(helper, "3 shulker in chest", before, expected);
                        helper.assertTrue(level.getBlockState(pos).isAir(), "The chest should be swept");
                        PrestigeSweepInventoryGameTests.assertNoItemEntities(helper, area);
                    } finally {
                        clear(level, pos);
                    }
                }))
                .thenSucceed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "sweep_baseline_shulker_in_inventory", timeoutTicks = 400)
    public static void filledShulkerBoxItemInAPlayersInventoryIsKeptUncredited(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        MinecraftServer server = helper.getLevel().getServer();
        helper.startSequence()
                .thenWaitUntil(() -> GameTests.assertEmcMapBuilt(helper))
                .thenExecute(() -> PrestigeGameTests.withWorldRestored(helper, () -> {
                    learn(helper, Items.SHULKER_BOX, Items.DIAMOND, Items.IRON_INGOT);
                    startRun(helper);
                    // Players keep their inventory at Prestige, uncredited (Prestige#sweepOldRun): only the ender chest
                    // is converted. So the filled shulker box should still be there, contents and all, and nothing credited.
                    ServerPlayer player = GameTests.joinedPlayer(helper, "shulker");
                    try {
                        ItemStack shulker = shulker(new ItemStack(Items.DIAMOND, 4), new ItemStack(Items.IRON_INGOT, 32));
                        logKnows(server, "4 shulker in inventory", shulker);
                        int slot = player.getInventory().getFreeSlot();
                        helper.assertTrue(slot >= 0, "The player needs a free inventory slot");
                        player.getInventory().setItem(slot, shulker.copy());
                        BigInteger before = WorldEmc.balance(server);

                        PrestigeGameTests.runPrestigeAndChoose(helper);

                        assertCreditedAndLog(helper, "4 shulker in inventory (kept)", before, 0);
                        ItemStack kept = player.getInventory().getItem(slot);
                        helper.assertTrue(ItemStack.isSameItemSameComponents(kept, shulker),
                                "The filled shulker box should be kept in the inventory with its contents, found " + kept
                                        + " " + kept.get(DataComponents.CONTAINER));
                    } finally {
                        player.discard();
                    }
                }))
                .thenSucceed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "sweep_baseline_bundle_in_chest", timeoutTicks = 400)
    public static void bundleWithContentsInAChestIsCreditedWithItsContents(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        MinecraftServer server = helper.getLevel().getServer();
        helper.startSequence()
                .thenWaitUntil(() -> GameTests.assertEmcMapBuilt(helper))
                .thenExecute(() -> PrestigeGameTests.withWorldRestored(helper, () -> {
                    learn(helper, Items.CHEST, Items.BUNDLE, Items.DIAMOND, Items.IRON_INGOT);
                    RunArea area = startRun(helper);
                    ServerLevel level = level(helper);
                    BlockPos pos = surface(helper, area);
                    try {
                        ItemStack bundle = new ItemStack(Items.BUNDLE);
                        bundle.set(DataComponents.BUNDLE_CONTENTS, new BundleContents(List.of(
                                new ItemStack(Items.DIAMOND, 2), new ItemStack(Items.IRON_INGOT, 5))));
                        logKnows(server, "5 bundle in chest", bundle);
                        level.setBlockAndUpdate(pos, Blocks.CHEST.defaultBlockState());
                        container(level, pos).setItem(0, bundle);
                        long expected = emc(Items.CHEST) + emc(Items.BUNDLE) + 2 * emc(Items.DIAMOND) + 5 * emc(Items.IRON_INGOT);
                        BigInteger before = WorldEmc.balance(server);

                        PrestigeGameTests.runPrestigeAndChoose(helper);

                        assertCreditedAndLog(helper, "5 bundle in chest", before, expected);
                        helper.assertTrue(level.getBlockState(pos).isAir(), "The chest should be swept");
                        PrestigeSweepInventoryGameTests.assertNoItemEntities(helper, area);
                    } finally {
                        clear(level, pos);
                    }
                }))
                .thenSucceed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "sweep_baseline_chest_minecart", timeoutTicks = 400)
    public static void chestMinecartIsCreditedWithItsContents(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        MinecraftServer server = helper.getLevel().getServer();
        helper.startSequence()
                .thenWaitUntil(() -> GameTests.assertEmcMapBuilt(helper))
                .thenExecute(() -> PrestigeGameTests.withWorldRestored(helper, () -> {
                    learn(helper, Items.CHEST_MINECART, Items.DIAMOND, Items.IRON_INGOT);
                    RunArea area = startRun(helper);
                    ServerLevel level = level(helper);
                    BlockPos pos = surface(helper, area);
                    MinecartChest cart = new MinecartChest(level, pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
                    try {
                        cart.setItem(0, new ItemStack(Items.DIAMOND, 3));
                        cart.setItem(13, new ItemStack(Items.IRON_INGOT, 10));
                        helper.assertTrue(level.addFreshEntity(cart), "The chest minecart should spawn");
                        long expected = emc(Items.CHEST_MINECART) + 3 * emc(Items.DIAMOND) + 10 * emc(Items.IRON_INGOT);
                        BigInteger before = WorldEmc.balance(server);

                        PrestigeGameTests.runPrestigeAndChoose(helper);

                        assertCreditedAndLog(helper, "6 chest minecart", before, expected);
                        helper.assertTrue(cart.isRemoved(), "The chest minecart should be swept");
                        helper.assertTrue(level.getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(8)).isEmpty(),
                                "Sweeping the minecart should drop nothing");
                    } finally {
                        cart.discard();
                    }
                }))
                .thenSucceed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "sweep_baseline_shulker_with_valueless", timeoutTicks = 400)
    public static void shulkerBoxItemHoldingAValuelessItemIsStillCreditedForTheRest(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        MinecraftServer server = helper.getLevel().getServer();
        helper.startSequence()
                .thenWaitUntil(() -> GameTests.assertEmcMapBuilt(helper))
                .thenExecute(() -> PrestigeGameTests.withWorldRestored(helper, () -> {
                    helper.assertFalse(IEMCProxy.INSTANCE.hasValue(new ItemStack(Items.BEDROCK)), "Precondition: bedrock has no EMC");
                    learn(helper, Items.CHEST, Items.SHULKER_BOX, Items.DIAMOND, Items.IRON_INGOT);
                    RunArea area = startRun(helper);
                    ServerLevel level = level(helper);
                    BlockPos pos = surface(helper, area);
                    try {
                        ItemStack shulker = shulker(new ItemStack(Items.DIAMOND, 4), new ItemStack(Items.IRON_INGOT, 32),
                                new ItemStack(Items.BEDROCK));
                        logKnows(server, "9 shulker with bedrock", shulker);
                        level.setBlockAndUpdate(pos, Blocks.CHEST.defaultBlockState());
                        container(level, pos).setItem(0, shulker);
                        // The bedrock is worth nothing; everything else is still owed.
                        long expected = emc(Items.CHEST) + emc(Items.SHULKER_BOX) + 4 * emc(Items.DIAMOND) + 32 * emc(Items.IRON_INGOT);
                        BigInteger before = WorldEmc.balance(server);

                        PrestigeGameTests.runPrestigeAndChoose(helper);

                        boolean chestKept = level.getBlockState(pos).is(Blocks.CHEST);
                        ItemStack left = chestKept ? container(level, pos).getItem(0) : ItemStack.EMPTY;
                        List<ItemEntity> dropped = level.getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(8));
                        McIncrementalPrestige.LOGGER.info("SWEEP-BASELINE 9 shulker with bedrock: after the sweep chest kept={}, "
                                + "slot 0={}, item entities nearby={}", chestKept, left, dropped);
                        assertCreditedAndLog(helper, "9 shulker with bedrock", before, expected);
                    } finally {
                        clear(level, pos);
                    }
                }))
                .thenSucceed();
    }

    /** A shulker box item holding {@code contents}. */
    static ItemStack shulker(ItemStack... contents) {
        ItemStack shulker = new ItemStack(Items.SHULKER_BOX);
        shulker.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(contents)));
        return shulker;
    }

    /** ProjectE's value of one plain, component-free {@code item}. */
    static long emc(ItemLike item) {
        return IEMCProxy.INSTANCE.getValue(new ItemStack(item));
    }

    static void logKnows(MinecraftServer server, String test, ItemStack filled) {
        McIncrementalPrestige.LOGGER.info("SWEEP-BASELINE {}: Knowledge holds the filled stack: {}; persistent info {}; "
                        + "ProjectE value of the filled stack {}, of the empty {} {}",
                test, WorldEmc.knows(server, filled), IEMCProxy.INSTANCE.getPersistentInfo(
                        moze_intel.projecte.api.ItemInfo.fromStack(filled)), IEMCProxy.INSTANCE.getValue(filled),
                filled.getItem(), emc(filled.getItem()));
    }

    /** Logs the expected and credited EMC (so every case reports a number), then asserts they match. */
    static void assertCreditedAndLog(GameTestHelper helper, String test, BigInteger before, long expected) {
        BigInteger credited = WorldEmc.balance(helper.getLevel().getServer()).subtract(before);
        McIncrementalPrestige.LOGGER.info("SWEEP-BASELINE {}: expected {} EMC, credited {} EMC -> {}", test, expected, credited,
                credited.equals(BigInteger.valueOf(expected)) ? "MATCH" : "MISMATCH");
        PrestigeSweepGameTests.assertCredited(helper, before, expected);
    }

    /** Removes whatever the sweep may have left at {@code pos}: the test world persists between runs. */
    static void clear(ServerLevel level, BlockPos pos) {
        level.removeBlockEntity(pos);
        level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
    }
}
