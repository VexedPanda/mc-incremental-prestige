package io.github.vexedpanda.mcincremental.prestige.gametest;

import java.math.BigInteger;
import java.util.List;
import java.util.Optional;

import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import io.github.vexedpanda.mcincremental.prestige.barrel.EmcBarrelBlockEntity;
import io.github.vexedpanda.mcincremental.prestige.barrel.EmcBarrels;
import io.github.vexedpanda.mcincremental.prestige.intake.EmcIntakes;
import io.github.vexedpanda.mcincremental.prestige.emc.WorldEmc;
import io.github.vexedpanda.mcincremental.prestige.run.RunArea;
import io.github.vexedpanda.mcincremental.prestige.run.SpawnSearch;
import io.github.vexedpanda.mcincremental.prestige.run.RunAreas;
import io.github.vexedpanda.mcincremental.prestige.sweep.RunSnapshots;
import moze_intel.projecte.api.proxy.IEMCProxy;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.vehicle.MinecartChest;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ItemLike;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * The Prestige sweep of placed and changed blocks (ADR-0007), driven through {@code /prestige}. Each test Prestiges
 * once to start a Run in a fresh Run area, changes that area, then Prestiges again and checks what the sweep removed,
 * kept and credited. Nothing ticks between the two Prestiges, so the world changes only where the test changes it.
 * A Prestige moves the border and every player, so each test has its own batch. The sweep takes only what the world's
 * Knowledge holds, which is shared by every test: each test {@linkplain #learn learns} what it expects swept.
 */
@GameTestHolder(McIncrementalPrestige.MODID)
@PrefixGameTestTemplate(false)
public class PrestigeSweepGameTests {
    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "sweep_placed", timeoutTicks = 400)
    public static void placedBlockIsRemovedAndItsFullEmcCredited(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        MinecraftServer server = helper.getLevel().getServer();
        helper.startSequence()
                .thenWaitUntil(() -> GameTests.assertEmcMapBuilt(helper))
                .thenExecute(() -> PrestigeGameTests.withWorldRestored(helper, () -> {
                    BlockPos pos = surface(helper, startRun(helper));
                    learn(helper, Items.DIAMOND_BLOCK);
                    level(helper).setBlockAndUpdate(pos, Blocks.DIAMOND_BLOCK.defaultBlockState());
                    BigInteger before = WorldEmc.balance(server);

                    PrestigeGameTests.runPrestigeAndChoose(helper);

                    helper.assertTrue(level(helper).getBlockState(pos).isAir(),
                            "The placed diamond block should be swept, found " + level(helper).getBlockState(pos));
                    assertCredited(helper, before, diamondBlockEmc(helper));
                }))
                .thenSucceed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "sweep_ore", timeoutTicks = 400)
    public static void untouchedOreIsKeptAndCreditsNothing(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        MinecraftServer server = helper.getLevel().getServer();
        helper.startSequence()
                .thenWaitUntil(() -> GameTests.assertEmcMapBuilt(helper))
                .thenExecute(() -> PrestigeGameTests.withWorldRestored(helper, () -> {
                    // ProjectE's OreBlacklistMapper gives everything in c:ores 0 EMC, so an ore is kept whatever the sweep
                    // thinks of it. The amethyst block stands in for an ore with a value (as GT ores will have): it is
                    // natural (geodes) and valued, so keeping it is the sweep's decision.
                    long amethystEmc = IEMCProxy.INSTANCE.getValue(Items.AMETHYST_BLOCK);
                    helper.assertTrue(amethystEmc > 0, "Amethyst blocks need an EMC value for this test to mean anything");
                    RunArea area = startRun(helper);
                    ServerLevel level = level(helper);
                    BlockPos ore = surface(helper, area).below();
                    BlockPos valuable = ore.east(2);
                    BlockPos placed = ore.east(4);
                    level.setBlockAndUpdate(ore, Blocks.DIAMOND_ORE.defaultBlockState());
                    level.setBlockAndUpdate(valuable, Blocks.AMETHYST_BLOCK.defaultBlockState());
                    // The test world is flat, with no ore or geodes: put some in, then take the Run start snapshot
                    // again so they are part of the Run area's original terrain.
                    RunSnapshots.take(server, area);
                    // Control: the same valuable block placed during the Run is swept.
                    learn(helper, Items.AMETHYST_BLOCK);
                    level.setBlockAndUpdate(placed, Blocks.AMETHYST_BLOCK.defaultBlockState());
                    BigInteger before = WorldEmc.balance(server);

                    PrestigeGameTests.runPrestigeAndChoose(helper);

                    helper.assertTrue(level.getBlockState(ore).is(Blocks.DIAMOND_ORE),
                            "Untouched ore should be kept, found " + level.getBlockState(ore));
                    helper.assertTrue(level.getBlockState(valuable).is(Blocks.AMETHYST_BLOCK),
                            "An untouched natural block with EMC should be kept, found " + level.getBlockState(valuable));
                    helper.assertTrue(level.getBlockState(placed).isAir(),
                            "The amethyst block placed during the Run should be swept, found " + level.getBlockState(placed));
                    assertCredited(helper, before, amethystEmc);
                }))
                .thenSucceed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "sweep_natural", timeoutTicks = 400)
    public static void naturalChangesAreKeptEvenWhenKnown(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        MinecraftServer server = helper.getLevel().getServer();
        helper.startSequence()
                .thenWaitUntil(() -> GameTests.assertEmcMapBuilt(helper))
                .thenExecute(() -> PrestigeGameTests.withWorldRestored(helper, () -> {
                    long grassEmc = IEMCProxy.INSTANCE.getValue(Items.GRASS_BLOCK);
                    helper.assertTrue(grassEmc > 0 && IEMCProxy.INSTANCE.getValue(Items.OBSIDIAN) > 0,
                            "Grass blocks and obsidian need EMC values for this test to mean anything");
                    RunArea area = startRun(helper);
                    ServerLevel level = level(helper);
                    BlockPos snow = surface(helper, area);
                    BlockPos mushroom = snow.east(2);
                    BlockPos grass = snow.below().east(4);
                    BlockPos obsidian = snow.below().east(6);
                    BlockPos ice = snow.below().east(8);
                    BlockPos placed = snow.east(10);
                    BlockPos cane = snow.east(12);
                    BlockPos bud = snow.east(14);
                    level.setBlockAndUpdate(grass, Blocks.DIRT.defaultBlockState());
                    level.setBlockAndUpdate(obsidian, Blocks.LAVA.defaultBlockState());
                    level.setBlockAndUpdate(ice, Blocks.WATER.defaultBlockState());
                    // As if the dirt, lava pool and water were there when the Run started.
                    RunSnapshots.take(server, area);
                    // Known, so that only the natural change rule keeps them.
                    learn(helper, Items.SNOW, Items.BROWN_MUSHROOM, Items.GRASS_BLOCK, Items.OBSIDIAN, Items.ICE,
                            Items.SUGAR_CANE, Items.LARGE_AMETHYST_BUD);
                    BigInteger before = WorldEmc.balance(server);

                    // What the world does by itself during a Run: snowfall, mushroom and grass spread, water flowing
                    // onto a lava pool, water freezing, sugar cane and an amethyst bud growing.
                    level.setBlockAndUpdate(snow, Blocks.SNOW.defaultBlockState());
                    level.setBlockAndUpdate(mushroom, Blocks.BROWN_MUSHROOM.defaultBlockState());
                    level.setBlockAndUpdate(grass, Blocks.GRASS_BLOCK.defaultBlockState());
                    level.setBlockAndUpdate(obsidian, Blocks.OBSIDIAN.defaultBlockState());
                    level.setBlockAndUpdate(ice, Blocks.ICE.defaultBlockState());
                    level.setBlockAndUpdate(cane, Blocks.SUGAR_CANE.defaultBlockState());
                    level.setBlockAndUpdate(bud, Blocks.LARGE_AMETHYST_BUD.defaultBlockState());
                    // Control: a grass block placed where it couldn't have grown is still swept.
                    level.setBlockAndUpdate(placed, Blocks.GRASS_BLOCK.defaultBlockState());

                    PrestigeGameTests.runPrestigeAndChoose(helper);

                    for (BlockPos pos : new BlockPos[] {snow, mushroom, grass, obsidian, ice, cane, bud}) {
                        helper.assertFalse(level.getBlockState(pos).isAir(),
                                "A natural change should be kept at " + pos + ", found " + level.getBlockState(pos));
                    }
                    helper.assertTrue(level.getBlockState(placed).isAir(),
                            "The placed grass block should be swept, found " + level.getBlockState(placed));
                    assertCredited(helper, before, grassEmc);
                }))
                .thenSucceed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "sweep_same_block", timeoutTicks = 400)
    public static void cropGrowthAndFenceConnectionsAreIgnored(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        MinecraftServer server = helper.getLevel().getServer();
        helper.startSequence()
                .thenWaitUntil(() -> GameTests.assertEmcMapBuilt(helper))
                .thenExecute(() -> PrestigeGameTests.withWorldRestored(helper, () -> {
                    long fenceEmc = IEMCProxy.INSTANCE.getValue(Items.OAK_FENCE);
                    helper.assertTrue(fenceEmc > 0 && IEMCProxy.INSTANCE.getValue(Items.WHEAT_SEEDS) > 0,
                            "Fences and wheat need EMC values for this test to mean anything");
                    RunArea area = startRun(helper);
                    ServerLevel level = level(helper);
                    BlockPos crop = surface(helper, area);
                    BlockPos fence = crop.east(2);
                    level.setBlockAndUpdate(crop.below(), Blocks.FARMLAND.defaultBlockState());
                    level.setBlockAndUpdate(crop, Blocks.WHEAT.defaultBlockState());
                    level.setBlockAndUpdate(fence, Blocks.OAK_FENCE.defaultBlockState());
                    // As if the farm and fence were there when the Run started (e.g. a village).
                    RunSnapshots.take(server, area);
                    learn(helper, Items.OAK_FENCE, Items.WHEAT_SEEDS);
                    BigInteger before = WorldEmc.balance(server);

                    level.setBlockAndUpdate(crop, ((CropBlock) Blocks.WHEAT).getStateForAge(7));
                    // A fence placed next to the original one connects to it, changing the original's state.
                    level.setBlockAndUpdate(fence.east(), Blocks.OAK_FENCE.defaultBlockState());
                    helper.assertTrue(level.getBlockState(fence).getValue(FenceBlock.EAST),
                            "The original fence should have connected to the new one");

                    PrestigeGameTests.runPrestigeAndChoose(helper);

                    helper.assertTrue(level.getBlockState(crop).is(Blocks.WHEAT), "Grown wheat should be kept, found "
                            + level.getBlockState(crop));
                    helper.assertTrue(level.getBlockState(fence).is(Blocks.OAK_FENCE),
                            "The original fence should be kept, found " + level.getBlockState(fence));
                    helper.assertTrue(level.getBlockState(fence.east()).isAir(),
                            "The placed fence should be swept, found " + level.getBlockState(fence.east()));
                    assertCredited(helper, before, fenceEmc);
                }))
                .thenSucceed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "sweep_snapshot_overwritten", timeoutTicks = 400)
    public static void eachRunOverwritesTheOnlySnapshot(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        PrestigeGameTests.withWorldRestored(helper, () -> {
            RunArea first = startRun(helper);
            helper.assertTrue(RunSnapshots.area(server).equals(Optional.of(first)),
                    "The snapshot should be of the first Run's area " + first + ", is of " + RunSnapshots.area(server));
            RunArea second = startRun(helper);
            helper.assertTrue(RunSnapshots.area(server).equals(Optional.of(second)),
                    "The snapshot should now be of the second Run's area " + second + ", is of " + RunSnapshots.area(server));
            // The first area is not snapshotted any more: a block placed there now is never swept.
            BlockPos pos = surface(helper, first);
            level(helper).setBlockAndUpdate(pos, Blocks.DIAMOND_BLOCK.defaultBlockState());
            PrestigeGameTests.runPrestigeAndChoose(helper);
            helper.assertTrue(level(helper).getBlockState(pos).is(Blocks.DIAMOND_BLOCK),
                    "A Run area from before the last Run start should never be swept");
            level(helper).setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
        });
        helper.succeed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "sweep_barrel", timeoutTicks = 400)
    public static void emcBarrelIsSweptAtTheBlocksValueWithoutDrainingTheBalance(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        MinecraftServer server = helper.getLevel().getServer();
        helper.startSequence()
                .thenWaitUntil(() -> GameTests.assertEmcMapBuilt(helper))
                .thenExecute(() -> PrestigeGameTests.withWorldRestored(helper, () -> {
                    long barrelEmc = IEMCProxy.INSTANCE.getValue(EmcBarrels.ITEM.get());
                    helper.assertTrue(barrelEmc > 0, "The EMC barrel needs an EMC value for this test to mean anything");
                    WorldEmc.addEmc(server, 1_000_000);
                    learn(helper, Items.DIAMOND, EmcBarrels.ITEM.get());
                    BlockPos pos = surface(helper, startRun(helper));
                    ServerLevel level = level(helper);
                    level.setBlockAndUpdate(pos, EmcBarrels.BLOCK.get().defaultBlockState());
                    helper.assertTrue(level.getBlockEntity(pos) instanceof EmcBarrelBlockEntity barrel
                            && barrel.configure(new ItemStack(Items.DIAMOND)), "The barrel should take diamonds");
                    BigInteger before = WorldEmc.balance(server);

                    PrestigeGameTests.runPrestigeAndChoose(helper);

                    helper.assertTrue(level.getBlockState(pos).isAir(), "The barrel should be swept, found "
                            + level.getBlockState(pos));
                    assertCredited(helper, before, barrelEmc);
                }))
                .thenSucceed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "sweep_intake", timeoutTicks = 400)
    public static void emcIntakeIsSweptAtTheBlocksValue(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        MinecraftServer server = helper.getLevel().getServer();
        helper.startSequence()
                .thenWaitUntil(() -> GameTests.assertEmcMapBuilt(helper))
                .thenExecute(() -> PrestigeGameTests.withWorldRestored(helper, () -> {
                    long intakeEmc = IEMCProxy.INSTANCE.getValue(EmcIntakes.ITEM.get());
                    helper.assertTrue(intakeEmc > 0, "The EMC intake needs an EMC value for this test to mean anything");
                    learn(helper, EmcIntakes.ITEM.get());
                    BlockPos pos = surface(helper, startRun(helper));
                    ServerLevel level = level(helper);
                    level.setBlockAndUpdate(pos, EmcIntakes.BLOCK.get().defaultBlockState());
                    BigInteger before = WorldEmc.balance(server);

                    PrestigeGameTests.runPrestigeAndChoose(helper);

                    helper.assertTrue(level.getBlockState(pos).isAir(), "The intake should be swept, found "
                            + level.getBlockState(pos));
                    assertCredited(helper, before, intakeEmc);
                }))
                .thenSucceed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "sweep_dropped_item", timeoutTicks = 400)
    public static void droppedKnownItemIsCreditedAndRemovedAndUnknownOneLeft(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        MinecraftServer server = helper.getLevel().getServer();
        helper.startSequence()
                .thenWaitUntil(() -> GameTests.assertEmcMapBuilt(helper))
                .thenExecute(() -> PrestigeGameTests.withWorldRestored(helper, () -> {
                    BlockPos pos = surface(helper, startRun(helper));
                    ServerLevel level = level(helper);
                    // A player held diamonds, so they are known; nobody ever held an egg.
                    learn(helper, Items.DIAMOND);
                    WorldEmc.forget(server, new ItemStack(Items.EGG));
                    ItemEntity dropped = new ItemEntity(level, pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5,
                            new ItemStack(Items.DIAMOND, 3));
                    ItemEntity laid = new ItemEntity(level, pos.getX() + 2.5, pos.getY(), pos.getZ() + 0.5,
                            new ItemStack(Items.EGG));
                    helper.assertTrue(level.addFreshEntity(dropped) && level.addFreshEntity(laid), "The items should spawn");
                    BigInteger before = WorldEmc.balance(server);

                    PrestigeGameTests.runPrestigeAndChoose(helper);

                    helper.assertTrue(dropped.isRemoved(), "The dropped diamonds should be swept");
                    helper.assertFalse(laid.isRemoved(), "An item nobody held (a laid egg) should be left alone");
                    helper.assertFalse(WorldEmc.knows(server, new ItemStack(Items.EGG)), "The egg should not be discovered");
                    // ProjectE's default value for a diamond: 8192.
                    assertCredited(helper, before, 3 * 8192);
                }))
                .thenSucceed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "sweep_margin_fluid", timeoutTicks = 400)
    public static void fluidLeakedIntoTheMarginIsCredited(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        PrestigeGameTests.withWorldRestored(helper, () -> {
            // Half a chunk east of the Run area's edge: past the border, in the (default) one-chunk margin.
            RunArea area = startRun(helper);
            BlockPos middle = surface(helper, area);
            BlockPos leaked = new BlockPos(area.maxBlockX() + 8, middle.getY(), middle.getZ());
            ServerLevel level = level(helper);
            WorldEmc.learnFluid(server, Fluids.LAVA);
            level.setBlockAndUpdate(leaked, Blocks.LAVA.defaultBlockState());
            BigInteger before = WorldEmc.balance(server);

            PrestigeGameTests.runPrestigeAndChoose(helper);

            helper.assertTrue(level.getBlockState(leaked).isAir(),
                    "The lava source leaked into the margin should be swept, found " + level.getBlockState(leaked));
            // The GameTest datapack values lava at 1500 per 1000 mB, and a source block is 1000 mB.
            assertCredited(helper, before, 1500);
        });
        helper.succeed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "sweep_placed_entities", timeoutTicks = 400)
    public static void valueHoldingEntitiesPlacedDuringTheRunAreCreditedWithTheirContents(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        MinecraftServer server = helper.getLevel().getServer();
        helper.startSequence()
                .thenWaitUntil(() -> GameTests.assertEmcMapBuilt(helper))
                .thenExecute(() -> PrestigeGameTests.withWorldRestored(helper, () -> {
                    long cart = IEMCProxy.INSTANCE.getValue(Items.CHEST_MINECART);
                    long frame = IEMCProxy.INSTANCE.getValue(Items.ITEM_FRAME);
                    long stand = IEMCProxy.INSTANCE.getValue(Items.ARMOR_STAND);
                    long helmet = IEMCProxy.INSTANCE.getValue(Items.DIAMOND_HELMET);
                    helper.assertTrue(cart > 0 && frame > 0 && stand > 0 && helmet > 0,
                            "Chest minecarts, item frames, armor stands and diamond helmets need EMC values");
                    BlockPos pos = surface(helper, startRun(helper));
                    ServerLevel level = level(helper);
                    // Players placed and filled them, so they held them and what they hold: all known. (Unknown contents
                    // would stay, keeping their entity: PrestigeSweepContainerGameTests.)
                    learn(helper, Items.CHEST_MINECART, Items.ITEM_FRAME, Items.ARMOR_STAND, Items.DIAMOND, Items.DIAMOND_HELMET);
                    MinecartChest minecart = new MinecartChest(level, pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
                    minecart.setItem(0, new ItemStack(Items.DIAMOND, 2));
                    ItemFrame itemFrame = new ItemFrame(level, pos.east(2), Direction.UP);
                    itemFrame.setItem(new ItemStack(Items.DIAMOND), false);
                    ArmorStand armorStand = new ArmorStand(level, pos.getX() + 4.5, pos.getY(), pos.getZ() + 0.5);
                    armorStand.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.DIAMOND_HELMET));
                    for (Entity entity : new Entity[] {minecart, itemFrame, armorStand}) {
                        helper.assertTrue(level.addFreshEntity(entity), entity + " should spawn");
                    }
                    BigInteger before = WorldEmc.balance(server);

                    PrestigeGameTests.runPrestigeAndChoose(helper);

                    for (Entity entity : new Entity[] {minecart, itemFrame, armorStand}) {
                        helper.assertTrue(entity.isRemoved(), entity + " should be swept");
                    }
                    helper.assertTrue(level.getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(8)).isEmpty(),
                            "Sweeping the entities should drop nothing");
                    // ProjectE's default value for a diamond: 8192; two in the minecart and one in the frame.
                    assertCredited(helper, before, cart + 2 * 8192 + frame + 8192 + stand + helmet);
                }))
                .thenSucceed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "sweep_original_entities", timeoutTicks = 400)
    public static void entitiesPresentAtRunStartAreLeftAlone(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        MinecraftServer server = helper.getLevel().getServer();
        helper.startSequence()
                .thenWaitUntil(() -> GameTests.assertEmcMapBuilt(helper))
                .thenExecute(() -> PrestigeGameTests.withWorldRestored(helper, () -> {
                    long frame = IEMCProxy.INSTANCE.getValue(Items.ITEM_FRAME);
                    helper.assertTrue(frame > 0, "Item frames need an EMC value for this test to mean anything");
                    RunArea area = startRun(helper);
                    BlockPos pos = surface(helper, area);
                    ServerLevel level = level(helper);
                    MinecartChest original = new MinecartChest(level, pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
                    original.setItem(0, new ItemStack(Items.DIAMOND, 2));
                    ItemFrame originalFrame = new ItemFrame(level, pos.east(2), Direction.UP);
                    originalFrame.setItem(new ItemStack(Items.DIAMOND), false);
                    helper.assertTrue(level.addFreshEntity(original) && level.addFreshEntity(originalFrame),
                            "The original entities should spawn");
                    // As if they were there when the Run started (e.g. a mineshaft's chest minecart).
                    RunSnapshots.take(server, area);
                    // Control: the same item frame placed during the Run is swept.
                    learn(helper, Items.ITEM_FRAME);
                    ItemFrame placed = new ItemFrame(level, pos.east(4), Direction.UP);
                    placed.setItem(new ItemStack(Items.DIAMOND), false);
                    helper.assertTrue(level.addFreshEntity(placed), "The placed item frame should spawn");
                    // The entities present at Run start are saved with the snapshot.
                    RunRestartGameTests.simulateRestart(server);
                    BigInteger before = WorldEmc.balance(server);

                    PrestigeGameTests.runPrestigeAndChoose(helper);

                    try {
                        helper.assertFalse(original.isRemoved(), "The chest minecart present at Run start should be kept");
                        helper.assertTrue(original.getItem(0).is(Items.DIAMOND) && original.getItem(0).getCount() == 2,
                                "Its contents should be kept, found " + original.getItem(0));
                        helper.assertFalse(originalFrame.isRemoved(), "The item frame present at Run start should be kept");
                        helper.assertTrue(originalFrame.getItem().is(Items.DIAMOND), "Its item should be kept");
                        helper.assertTrue(placed.isRemoved(), "The item frame placed during the Run should be swept");
                        // ProjectE's default value for a diamond: 8192.
                        assertCredited(helper, before, frame + 8192);
                    } finally {
                        original.discard();
                        originalFrame.discard();
                    }
                }))
                .thenSucceed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "sweep_unknown", timeoutTicks = 400)
    public static void unknownBlocksItemsAndFluidsAreLeftInPlaceUncredited(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        MinecraftServer server = helper.getLevel().getServer();
        helper.startSequence()
                .thenWaitUntil(() -> GameTests.assertEmcMapBuilt(helper))
                .thenExecute(() -> PrestigeGameTests.withWorldRestored(helper, () -> {
                    long chestEmc = IEMCProxy.INSTANCE.getValue(Items.CHEST);
                    helper.assertTrue(chestEmc > 0, "Chests need an EMC value for this test to mean anything");
                    RunArea area = startRun(helper);
                    ServerLevel level = level(helper);
                    BlockPos middle = surface(helper, area);
                    BlockPos knownBlock = middle, unknownBlock = middle.east(2), unknownLava = middle.east(4);
                    // The chests are in the sweep margin, past the Run area the Prestige's Discovery scan reads, so
                    // their unknown contents stay unknown.
                    BlockPos keptChest = new BlockPos(area.maxBlockX() + 8, middle.getY(), middle.getZ());
                    BlockPos sweptChest = keptChest.south(2);
                    learn(helper, Items.DIAMOND_BLOCK, Items.CHEST, Items.DIAMOND);
                    // Nobody ever held an emerald, an emerald block or lava.
                    ItemStack emerald = new ItemStack(Items.EMERALD), emeraldBlock = new ItemStack(Items.EMERALD_BLOCK);
                    WorldEmc.forget(server, emerald);
                    WorldEmc.forget(server, emeraldBlock);
                    WorldEmc.forgetFluid(server, Fluids.LAVA);
                    try {
                        level.setBlockAndUpdate(knownBlock, Blocks.DIAMOND_BLOCK.defaultBlockState());
                        level.setBlockAndUpdate(unknownBlock, Blocks.EMERALD_BLOCK.defaultBlockState());
                        level.setBlockAndUpdate(unknownLava, Blocks.LAVA.defaultBlockState());
                        level.setBlockAndUpdate(keptChest, Blocks.CHEST.defaultBlockState());
                        level.setBlockAndUpdate(sweptChest, Blocks.CHEST.defaultBlockState());
                        PrestigeSweepInventoryGameTests.container(level, keptChest).setItem(0, new ItemStack(Items.DIAMOND, 2));
                        PrestigeSweepInventoryGameTests.container(level, keptChest).setItem(1, emerald.copyWithCount(3));
                        PrestigeSweepInventoryGameTests.container(level, sweptChest).setItem(0, new ItemStack(Items.DIAMOND));
                        BigInteger before = WorldEmc.balance(server);

                        PrestigeGameTests.runPrestigeAndChoose(helper);

                        helper.assertTrue(level.getBlockState(knownBlock).isAir(), "The known diamond block should be swept");
                        helper.assertTrue(level.getBlockState(sweptChest).isAir(), "The chest of known items should be swept");
                        helper.assertTrue(level.getBlockState(unknownBlock).is(Blocks.EMERALD_BLOCK),
                                "The unknown emerald block should be left, found " + level.getBlockState(unknownBlock));
                        helper.assertTrue(level.getFluidState(unknownLava).isSource(),
                                "The unknown lava source should be left, found " + level.getBlockState(unknownLava));
                        helper.assertTrue(level.getBlockState(keptChest).is(Blocks.CHEST),
                                "A chest holding an unknown item should be kept, found " + level.getBlockState(keptChest));
                        var kept = PrestigeSweepInventoryGameTests.container(level, keptChest);
                        helper.assertTrue(kept.getItem(0).isEmpty(), "Its known diamonds should be taken, found " + kept.getItem(0));
                        helper.assertTrue(kept.getItem(1).is(Items.EMERALD) && kept.getItem(1).getCount() == 3,
                                "Its unknown emeralds should stay where they are, found " + kept.getItem(1));
                        helper.assertFalse(WorldEmc.knows(server, emerald), "The sweep should not discover emeralds");
                        helper.assertFalse(WorldEmc.knows(server, emeraldBlock), "The sweep should not discover emerald blocks");
                        helper.assertFalse(WorldEmc.knowsFluid(server, Fluids.LAVA), "The sweep should not discover lava");
                        // ProjectE's default value for a diamond: 8192; the kept chest itself is not credited.
                        assertCredited(helper, before, diamondBlockEmc(helper) + chestEmc + 3 * 8192L);
                    } finally {
                        for (BlockPos pos : List.of(unknownBlock, unknownLava, keptChest)) {
                            level.removeBlockEntity(pos);
                            level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
                        }
                    }
                }))
                .thenSucceed();
    }

    /** Puts each item in the world's Knowledge, as a player holding it does: the sweep takes only what is known. */
    static void learn(GameTestHelper helper, ItemLike... items) {
        for (ItemLike item : items) WorldEmc.learn(helper.getLevel().getServer(), new ItemStack(item));
    }

    /** Prestiges to start a Run in a new Run area and returns it. */
    static RunArea startRun(GameTestHelper helper) {
        PrestigeGameTests.runPrestigeAndChoose(helper);
        return RunAreas.current(helper.getLevel().getServer()).orElseThrow(() -> new GameTestAssertException("No Run area"));
    }

    /** The first air block above the surface at the middle of the Run area. */
    static BlockPos surface(GameTestHelper helper, RunArea area) {
        return SpawnSearch.spawnPoint(level(helper), area);
    }

    static ServerLevel level(GameTestHelper helper) {
        return helper.getLevel().getServer().overworld();
    }

    /**
     * A diamond block's EMC: at least ProjectE's default, 9 diamonds at 8192. With GregTech loaded, GT's compressor is
     * the block's only recipe, and its machine time and EU add a little (VexedPanda/Mc-incremental#71).
     */
    static long diamondBlockEmc(GameTestHelper helper) {
        long emc = IEMCProxy.INSTANCE.getValue(Items.DIAMOND_BLOCK);
        helper.assertTrue(emc >= 73728 && emc < 73728 + 100, "A diamond block should be worth 9 diamonds (73728), plus at "
                + "most a little machine time, got " + emc);
        return emc;
    }

    static void assertCredited(GameTestHelper helper, BigInteger before, long emc) {
        BigInteger expected = before.add(BigInteger.valueOf(emc));
        BigInteger balance = WorldEmc.balance(helper.getLevel().getServer());
        helper.assertTrue(balance.equals(expected), "The sweep should credit " + emc + " EMC: balance should be "
                + expected + ", got " + balance + " (credited " + balance.subtract(before) + ")");
    }
}
