package io.github.vexedpanda.mcincremental.prestige.gametest;

import static io.github.vexedpanda.mcincremental.prestige.gametest.PrestigeSweepGameTests.assertCredited;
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
 * The Prestige sweep of containers and container items (shulker boxes, bundles, nested ones): every content is
 * credited at its own value, and nothing is destroyed uncredited. What can't be credited (unknown, or worthless, such
 * as bedrock) is a leftover: it stays where it was, in its container item, and whatever holds it (a block, an entity)
 * is kept with it. Container items a player holds (inventory, offhand, ender chest) are never touched. Expected values are computed from plain, empty stacks ({@code getValue(new
 * ItemStack(item)) × count}), never from a filled stack, so ProjectE's Container- and Bundle-Processors aren't used to
 * check themselves. Same pattern as {@link PrestigeSweepGameTests}; each test learns what it expects swept.
 */
@GameTestHolder(McIncrementalPrestige.MODID)
@PrefixGameTestTemplate(false)
public class PrestigeSweepContainerGameTests {
    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "sweep_container_chest", timeoutTicks = 400)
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

                    assertCredited(helper, before, expected);
                    helper.assertTrue(level.getBlockState(pos).isAir(), "The chest should be swept");
                    PrestigeSweepInventoryGameTests.assertNoItemEntities(helper, area);
                }))
                .thenSucceed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "sweep_container_shulker_block", timeoutTicks = 400)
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

                        assertCredited(helper, before, expected);
                        helper.assertTrue(level.getBlockState(pos).isAir(), "The shulker box should be swept");
                        PrestigeSweepInventoryGameTests.assertNoItemEntities(helper, area);
                    } finally {
                        clear(level, pos);
                    }
                }))
                .thenSucceed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "sweep_container_shulker_in_chest", timeoutTicks = 400)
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
                        level.setBlockAndUpdate(pos, Blocks.CHEST.defaultBlockState());
                        container(level, pos).setItem(0, shulker(new ItemStack(Items.DIAMOND, 4), new ItemStack(Items.IRON_INGOT, 32)));
                        long expected = emc(Items.CHEST) + emc(Items.SHULKER_BOX) + 4 * emc(Items.DIAMOND) + 32 * emc(Items.IRON_INGOT);
                        BigInteger before = WorldEmc.balance(server);

                        PrestigeGameTests.runPrestigeAndChoose(helper);

                        assertCredited(helper, before, expected);
                        helper.assertTrue(level.getBlockState(pos).isAir(), "The chest should be swept");
                        PrestigeSweepInventoryGameTests.assertNoItemEntities(helper, area);
                    } finally {
                        clear(level, pos);
                    }
                }))
                .thenSucceed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "sweep_container_nested_shulker", timeoutTicks = 400)
    public static void shulkerBoxInsideAShulkerBoxIsUnpackedAllTheWayDown(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        MinecraftServer server = helper.getLevel().getServer();
        helper.startSequence()
                .thenWaitUntil(() -> GameTests.assertEmcMapBuilt(helper))
                .thenExecute(() -> PrestigeGameTests.withWorldRestored(helper, () -> {
                    learn(helper, Items.CHEST, Items.SHULKER_BOX, Items.DIAMOND, Items.IRON_INGOT, Items.COAL);
                    RunArea area = startRun(helper);
                    ServerLevel level = level(helper);
                    BlockPos pos = surface(helper, area);
                    try {
                        ItemStack inner = shulker(new ItemStack(Items.DIAMOND, 2), new ItemStack(Items.IRON_INGOT, 8));
                        level.setBlockAndUpdate(pos, Blocks.CHEST.defaultBlockState());
                        container(level, pos).setItem(0, shulker(inner, new ItemStack(Items.COAL, 5)));
                        long expected = emc(Items.CHEST) + 2 * emc(Items.SHULKER_BOX) + 2 * emc(Items.DIAMOND)
                                + 8 * emc(Items.IRON_INGOT) + 5 * emc(Items.COAL);
                        BigInteger before = WorldEmc.balance(server);

                        PrestigeGameTests.runPrestigeAndChoose(helper);

                        assertCredited(helper, before, expected);
                        helper.assertTrue(level.getBlockState(pos).isAir(), "The chest should be swept");
                        PrestigeSweepInventoryGameTests.assertNoItemEntities(helper, area);
                    } finally {
                        clear(level, pos);
                    }
                }))
                .thenSucceed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "sweep_container_shulker_in_inventory", timeoutTicks = 400)
    public static void filledShulkerBoxItemInAPlayersInventoryIsKeptUncredited(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        MinecraftServer server = helper.getLevel().getServer();
        helper.startSequence()
                .thenWaitUntil(() -> GameTests.assertEmcMapBuilt(helper))
                .thenExecute(() -> PrestigeGameTests.withWorldRestored(helper, () -> {
                    learn(helper, Items.SHULKER_BOX, Items.DIAMOND, Items.IRON_INGOT);
                    startRun(helper);
                    // Players keep their inventory and ender chest at Prestige, uncredited.
                    ServerPlayer player = GameTests.joinedPlayer(helper, "shulker");
                    try {
                        ItemStack shulker = shulker(new ItemStack(Items.DIAMOND, 4), new ItemStack(Items.IRON_INGOT, 32));
                        int slot = player.getInventory().getFreeSlot();
                        helper.assertTrue(slot >= 0, "The player needs a free inventory slot");
                        player.getInventory().setItem(slot, shulker.copy());
                        BigInteger before = WorldEmc.balance(server);

                        PrestigeGameTests.runPrestigeAndChoose(helper);

                        assertCredited(helper, before, 0);
                        ItemStack kept = player.getInventory().getItem(slot);
                        helper.assertTrue(ItemStack.matches(kept, shulker),
                                "The filled shulker box should be kept in the inventory with its contents, found " + kept
                                        + " " + kept.get(DataComponents.CONTAINER));
                    } finally {
                        player.discard();
                    }
                }))
                .thenSucceed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "sweep_container_bundle_in_chest", timeoutTicks = 400)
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
                        level.setBlockAndUpdate(pos, Blocks.CHEST.defaultBlockState());
                        container(level, pos).setItem(0, bundle);
                        long expected = emc(Items.CHEST) + emc(Items.BUNDLE) + 2 * emc(Items.DIAMOND) + 5 * emc(Items.IRON_INGOT);
                        BigInteger before = WorldEmc.balance(server);

                        PrestigeGameTests.runPrestigeAndChoose(helper);

                        assertCredited(helper, before, expected);
                        helper.assertTrue(level.getBlockState(pos).isAir(), "The chest should be swept");
                        PrestigeSweepInventoryGameTests.assertNoItemEntities(helper, area);
                    } finally {
                        clear(level, pos);
                    }
                }))
                .thenSucceed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "sweep_container_chest_minecart", timeoutTicks = 400)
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

                        assertCredited(helper, before, expected);
                        helper.assertTrue(cart.isRemoved(), "The chest minecart should be swept");
                        assertNoItemEntitiesNear(helper, pos);
                    } finally {
                        cart.discard();
                    }
                }))
                .thenSucceed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "sweep_container_shulker_with_worthless", timeoutTicks = 400)
    public static void shulkerBoxHoldingAWorthlessItemKeepsItAndIsKeptInItsChest(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        MinecraftServer server = helper.getLevel().getServer();
        helper.startSequence()
                .thenWaitUntil(() -> GameTests.assertEmcMapBuilt(helper))
                .thenExecute(() -> PrestigeGameTests.withWorldRestored(helper, () -> {
                    assertWorthless(helper, Items.BEDROCK);
                    learn(helper, Items.CHEST, Items.SHULKER_BOX, Items.DIAMOND, Items.IRON_INGOT);
                    RunArea area = startRun(helper);
                    ServerLevel level = level(helper);
                    BlockPos pos = surface(helper, area);
                    try {
                        level.setBlockAndUpdate(pos, Blocks.CHEST.defaultBlockState());
                        container(level, pos).setItem(0, shulker(new ItemStack(Items.DIAMOND, 4),
                                new ItemStack(Items.IRON_INGOT, 32), new ItemStack(Items.BEDROCK)));
                        BigInteger before = WorldEmc.balance(server);

                        PrestigeGameTests.runPrestigeAndChoose(helper);

                        // The diamonds and iron are taken; the shulker box still holds the bedrock, so it isn't
                        // credited, and the chest holding it is kept, uncredited.
                        assertCredited(helper, before, 4 * emc(Items.DIAMOND) + 32 * emc(Items.IRON_INGOT));
                        helper.assertTrue(level.getBlockState(pos).is(Blocks.CHEST),
                                "The chest holding the leftover should be kept, found " + level.getBlockState(pos));
                        assertHoldsOnly(helper, container(level, pos).getItem(0), new ItemStack(Items.BEDROCK));
                        assertNoItemEntitiesNear(helper, pos);
                    } finally {
                        clear(level, pos);
                    }
                }))
                .thenSucceed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "sweep_container_worthless_in_chest", timeoutTicks = 400)
    public static void worthlessItemInAChestStaysAndTheChestIsKept(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        MinecraftServer server = helper.getLevel().getServer();
        helper.startSequence()
                .thenWaitUntil(() -> GameTests.assertEmcMapBuilt(helper))
                .thenExecute(() -> PrestigeGameTests.withWorldRestored(helper, () -> {
                    assertWorthless(helper, Items.BEDROCK);
                    learn(helper, Items.CHEST, Items.DIAMOND);
                    RunArea area = startRun(helper);
                    ServerLevel level = level(helper);
                    BlockPos pos = surface(helper, area);
                    try {
                        level.setBlockAndUpdate(pos, Blocks.CHEST.defaultBlockState());
                        container(level, pos).setItem(0, new ItemStack(Items.DIAMOND, 2));
                        container(level, pos).setItem(1, new ItemStack(Items.BEDROCK, 3));
                        BigInteger before = WorldEmc.balance(server);

                        PrestigeGameTests.runPrestigeAndChoose(helper);

                        assertCredited(helper, before, 2 * emc(Items.DIAMOND));
                        helper.assertTrue(level.getBlockState(pos).is(Blocks.CHEST),
                                "The chest holding bedrock should be kept, found " + level.getBlockState(pos));
                        helper.assertTrue(container(level, pos).getItem(0).isEmpty(), "The diamonds should be taken");
                        ItemStack left = container(level, pos).getItem(1);
                        helper.assertTrue(left.is(Items.BEDROCK) && left.getCount() == 3, "The bedrock should stay, found " + left);
                    } finally {
                        clear(level, pos);
                    }
                }))
                .thenSucceed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "sweep_container_unknown_in_shulker", timeoutTicks = 400)
    public static void unknownItemInAShulkerBoxStaysInItAndTheRestIsCredited(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        MinecraftServer server = helper.getLevel().getServer();
        helper.startSequence()
                .thenWaitUntil(() -> GameTests.assertEmcMapBuilt(helper))
                .thenExecute(() -> PrestigeGameTests.withWorldRestored(helper, () -> {
                    long emeraldEmc = emc(Items.EMERALD);
                    helper.assertTrue(emeraldEmc > 0, "Emeralds need an EMC value for this test to mean anything");
                    learn(helper, Items.CHEST, Items.SHULKER_BOX, Items.DIAMOND);
                    // Nobody ever held an emerald.
                    ItemStack emerald = new ItemStack(Items.EMERALD);
                    WorldEmc.forget(server, emerald);
                    RunArea area = startRun(helper);
                    ServerLevel level = level(helper);
                    // In the sweep margin, past the Run area the Prestige's Discovery scan reads, so the emeralds stay
                    // unknown.
                    BlockPos middle = surface(helper, area);
                    BlockPos pos = new BlockPos(area.maxBlockX() + 8, middle.getY(), middle.getZ());
                    try {
                        level.setBlockAndUpdate(pos, Blocks.CHEST.defaultBlockState());
                        container(level, pos).setItem(0, shulker(new ItemStack(Items.DIAMOND, 3), emerald.copyWithCount(5)));
                        BigInteger before = WorldEmc.balance(server);

                        PrestigeGameTests.runPrestigeAndChoose(helper);

                        assertCredited(helper, before, 3 * emc(Items.DIAMOND));
                        helper.assertTrue(level.getBlockState(pos).is(Blocks.CHEST),
                                "The chest holding the unknown emeralds should be kept, found " + level.getBlockState(pos));
                        assertHoldsOnly(helper, container(level, pos).getItem(0), emerald.copyWithCount(5));
                        helper.assertFalse(WorldEmc.knows(server, emerald), "The sweep should not discover emeralds");
                    } finally {
                        clear(level, pos);
                    }
                }))
                .thenSucceed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "sweep_container_minecart_with_leftover", timeoutTicks = 400)
    public static void chestMinecartHoldingAShulkerBoxWithAWorthlessItemIsKept(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        MinecraftServer server = helper.getLevel().getServer();
        helper.startSequence()
                .thenWaitUntil(() -> GameTests.assertEmcMapBuilt(helper))
                .thenExecute(() -> PrestigeGameTests.withWorldRestored(helper, () -> {
                    assertWorthless(helper, Items.BEDROCK);
                    learn(helper, Items.CHEST_MINECART, Items.SHULKER_BOX, Items.DIAMOND, Items.IRON_INGOT);
                    RunArea area = startRun(helper);
                    ServerLevel level = level(helper);
                    BlockPos pos = surface(helper, area);
                    MinecartChest cart = new MinecartChest(level, pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
                    try {
                        cart.setItem(0, shulker(new ItemStack(Items.DIAMOND, 2), new ItemStack(Items.BEDROCK)));
                        cart.setItem(1, new ItemStack(Items.IRON_INGOT, 6));
                        helper.assertTrue(level.addFreshEntity(cart), "The chest minecart should spawn");
                        BigInteger before = WorldEmc.balance(server);

                        PrestigeGameTests.runPrestigeAndChoose(helper);

                        // The diamonds and iron are taken; the minecart and the shulker box still holding the bedrock
                        // stay, uncredited.
                        assertCredited(helper, before, 2 * emc(Items.DIAMOND) + 6 * emc(Items.IRON_INGOT));
                        helper.assertFalse(cart.isRemoved(), "The chest minecart holding the leftover should be kept");
                        assertHoldsOnly(helper, cart.getItem(0), new ItemStack(Items.BEDROCK));
                        helper.assertTrue(cart.getItem(1).isEmpty(), "The iron should be taken, found " + cart.getItem(1));
                        assertNoItemEntitiesNear(helper, pos);
                    } finally {
                        cart.discard();
                    }
                }))
                .thenSucceed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "sweep_container_shulkers_held", timeoutTicks = 400)
    public static void filledShulkerBoxesInTheInventoryOffhandAndEnderChestAreKeptUncredited(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        MinecraftServer server = helper.getLevel().getServer();
        helper.startSequence()
                .thenWaitUntil(() -> GameTests.assertEmcMapBuilt(helper))
                .thenExecute(() -> PrestigeGameTests.withWorldRestored(helper, () -> {
                    startRun(helper);
                    ServerPlayer player = GameTests.joinedPlayer(helper, "shulkers");
                    try {
                        HeldShulkers held = HeldShulkers.give(helper, player);
                        BigInteger before = WorldEmc.balance(server);

                        PrestigeGameTests.runPrestigeAndChoose(helper);

                        held.assertKept(helper, player);
                        assertCredited(helper, before, 0);
                    } finally {
                        player.discard();
                    }
                }))
                .thenSucceed();
    }

    /**
     * A filled shulker box (known diamonds and an unknown emerald, which the sweep would take or leave) in each place a
     * player holds things through a Prestige: a main inventory slot, the offhand and the ender chest. Each must come back
     * identical, contents and all, with nothing credited and the emerald still undiscovered.
     */
    record HeldShulkers(int slot, ItemStack inventory, ItemStack offhand, ItemStack enderChest) {
        static HeldShulkers give(GameTestHelper helper, ServerPlayer player) {
            MinecraftServer server = helper.getLevel().getServer();
            // Known, so the sweep would take them if it reached them; nobody ever held an emerald.
            learn(helper, Items.SHULKER_BOX, Items.DIAMOND);
            WorldEmc.forget(server, new ItemStack(Items.EMERALD));
            ItemStack shulker = shulker(new ItemStack(Items.DIAMOND, 3), new ItemStack(Items.EMERALD, 2));
            int slot = player.getInventory().getFreeSlot();
            helper.assertTrue(slot >= 0, "The player needs a free inventory slot");
            HeldShulkers held = new HeldShulkers(slot, shulker.copy(), shulker.copy(), shulker.copy());
            player.getInventory().setItem(slot, held.inventory.copy());
            player.getInventory().offhand.set(0, held.offhand.copy());
            player.getEnderChestInventory().setItem(4, held.enderChest.copy());
            return held;
        }

        void assertKept(GameTestHelper helper, ServerPlayer player) {
            assertSame(helper, "inventory", inventory, player.getInventory().getItem(slot));
            assertSame(helper, "offhand", offhand, player.getInventory().offhand.get(0));
            assertSame(helper, "ender chest", enderChest, player.getEnderChestInventory().getItem(4));
            helper.assertFalse(WorldEmc.knows(helper.getLevel().getServer(), new ItemStack(Items.EMERALD)),
                    "The emeralds inside the shulker boxes should not be discovered");
        }

        private static void assertSame(GameTestHelper helper, String where, ItemStack expected, ItemStack found) {
            helper.assertTrue(ItemStack.matches(found, expected), "The filled shulker box in the " + where
                    + " should be kept with its contents, found " + found + " " + found.get(DataComponents.CONTAINER));
        }
    }

    /** A shulker box item holding {@code contents}, from its first slot. */
    static ItemStack shulker(ItemStack... contents) {
        ItemStack shulker = new ItemStack(Items.SHULKER_BOX);
        shulker.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(contents)));
        return shulker;
    }

    /** ProjectE's value of one plain, component-free {@code item}. */
    static long emc(ItemLike item) {
        return IEMCProxy.INSTANCE.getValue(new ItemStack(item));
    }

    static void assertWorthless(GameTestHelper helper, ItemLike item) {
        helper.assertFalse(IEMCProxy.INSTANCE.hasValue(new ItemStack(item)), "Precondition: " + item + " has no EMC");
    }

    /** {@code stack} is a shulker box holding exactly {@code only}. */
    static void assertHoldsOnly(GameTestHelper helper, ItemStack stack, ItemStack only) {
        ItemContainerContents contents = stack.get(DataComponents.CONTAINER);
        List<ItemStack> held = contents == null ? List.of() : contents.nonEmptyStream().toList();
        helper.assertTrue(stack.is(Items.SHULKER_BOX) && held.size() == 1 && ItemStack.matches(held.get(0), only),
                "A shulker box holding only " + only + " should stay, found " + stack + " holding " + held);
    }

    static void assertNoItemEntitiesNear(GameTestHelper helper, BlockPos pos) {
        List<ItemEntity> items = level(helper).getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(8));
        helper.assertTrue(items.isEmpty(), "Nothing should be dropped, found " + items);
    }

    /** Removes whatever the sweep may have left at {@code pos}: the test world persists between runs. */
    static void clear(ServerLevel level, BlockPos pos) {
        level.removeBlockEntity(pos);
        level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
    }
}
