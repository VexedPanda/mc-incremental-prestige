package io.github.vexedpanda.mcincremental.prestige.gametest;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import io.github.vexedpanda.mcincremental.prestige.gate.DimensionGates;
import net.minecraft.nbt.CompoundTag;
import io.github.vexedpanda.mcincremental.prestige.controller.CandidateAreas;
import io.github.vexedpanda.mcincremental.prestige.controller.CandidateSearch;
import io.github.vexedpanda.mcincremental.prestige.controller.PrestigeItem;
import io.github.vexedpanda.mcincremental.prestige.controller.PrestigeItems;
import io.github.vexedpanda.mcincremental.prestige.emc.WorldEmc;
import moze_intel.projecte.api.ItemInfo;
import moze_intel.projecte.api.proxy.IEMCProxy;
import io.github.vexedpanda.mcincremental.prestige.run.RunArea;
import io.github.vexedpanda.mcincremental.prestige.run.RunAreas;
import io.github.vexedpanda.mcincremental.prestige.run.StartingItems;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Prestige: item, command, inventories kept, new Run area and world border. A Prestige moves every player in the world
 * and the world border, so each test that runs one has its own batch (batches run one after another).
 */
@GameTestHolder(McIncrementalPrestige.MODID)
@PrefixGameTestTemplate(false)
public class PrestigeGameTests {
    @GameTest(template = GameTests.EMPTY_TEMPLATE)
    public static void prestigeItemIsCraftedFromOneDirtSandOrCobblestone(GameTestHelper helper) {
        for (Item input : new Item[] {Items.DIRT, Items.SAND, Items.COBBLESTONE}) {
            ItemStack result = craft(helper, input);
            helper.assertTrue(result.is(PrestigeItems.PRESTIGE.get()),
                    "One " + input + " should craft the Prestige item, got " + result);
        }
        helper.assertFalse(craft(helper, Items.STONE).is(PrestigeItems.PRESTIGE.get()),
                "Stone should not craft the Prestige item");
        helper.succeed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "prestige_keep", timeoutTicks = 400)
    public static void prestigeKeepsInventoryKnowledgeAndEmc(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        MinecraftServer server = helper.getLevel().getServer();
        helper.startSequence()
                .thenWaitUntil(() -> GameTests.assertEmcMapBuilt(helper))
                .thenExecute(() -> withWorldRestored(helper, () -> {
                    WorldEmc.addEmc(server, 4096);
                    WorldEmc.learn(server, ItemInfo.fromItem(Items.GOLD_INGOT));
                    BigInteger balance = WorldEmc.balance(server);
                    Set<ItemInfo> knowledge = WorldEmc.knowledge(server);

                    ServerPlayer player = GameTests.joinedPlayer(helper, "prestiger");
                    player.getInventory().add(new ItemStack(Items.DIAMOND, 5));
                    player.getInventory().armor.set(0, new ItemStack(Items.IRON_BOOTS));
                    player.getInventory().offhand.set(0, new ItemStack(Items.TORCH));
                    player.containerMenu.setCarried(new ItemStack(Items.STICK));

                    runPrestigeAndChoose(helper);

                    helper.assertTrue(player.getInventory().countItem(Items.DIAMOND) == 5, "The diamonds should be kept");
                    helper.assertTrue(player.getInventory().armor.get(0).is(Items.IRON_BOOTS), "The boots should be kept");
                    helper.assertTrue(player.getInventory().offhand.get(0).is(Items.TORCH), "The offhand should be kept");
                    helper.assertTrue(player.containerMenu.getCarried().is(Items.STICK), "The carried stack should be kept");
                    assertHoldsOneTablet(helper, player);
                    // Nothing in the Run area or the ender chest, and the inventory is not credited.
                    helper.assertTrue(WorldEmc.balance(server).equals(balance),
                            "EMC balance should be kept unchanged: " + balance + ", got " + WorldEmc.balance(server));
                    helper.assertTrue(WorldEmc.knowledge(server).containsAll(knowledge), "Knowledge should be kept");
                    helper.assertTrue(WorldEmcGameTests.knowledge(player).getEmc().equals(WorldEmc.balance(server)),
                            "The player should still see the world balance");
                    player.discard();
                }))
                .thenSucceed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "prestige_keep_inventory", timeoutTicks = 400)
    public static void prestigeKeepsAnOnlinePlayersWholeInventoryAndCreditsOnlyTheirEnderChest(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        MinecraftServer server = helper.getLevel().getServer();
        helper.startSequence()
                .thenWaitUntil(() -> GameTests.assertEmcMapBuilt(helper))
                .thenExecute(() -> withWorldRestored(helper, () -> {
                    ServerPlayer player = GameTests.joinedPlayer(helper, "keeper");
                    try {
                        player.getInventory().add(new ItemStack(Items.DIAMOND, 5));
                        player.getInventory().armor.set(3, new ItemStack(Items.GOLDEN_HELMET));
                        player.getInventory().offhand.set(0, new ItemStack(Items.GOLD_INGOT));
                        player.inventoryMenu.getCraftSlots().setItem(0, new ItemStack(Items.IRON_INGOT, 3));
                        player.containerMenu.setCarried(new ItemStack(Items.DIAMOND));
                        player.getEnderChestInventory().setItem(0, new ItemStack(Items.GOLD_INGOT));
                        helper.assertTrue(player.getInventory().countItem(StartingItemsGameTests.tablet()) == 1,
                                "The player should hold the starting tablet before the Prestige");
                        BigInteger before = WorldEmc.balance(server);

                        runPrestigeAndChoose(helper);

                        // Only the ender chest's gold ingot, at 2048 (ProjectE default).
                        BigInteger credit = WorldEmc.balance(server).subtract(before);
                        helper.assertTrue(credit.equals(BigInteger.valueOf(2048)),
                                "Only the ender chest should be credited (2048), got " + credit);
                        helper.assertTrue(player.getEnderChestInventory().isEmpty(), "The ender chest should be emptied");
                        helper.assertTrue(player.getInventory().countItem(Items.DIAMOND) == 5, "The diamonds should be kept");
                        helper.assertTrue(player.getInventory().armor.get(3).is(Items.GOLDEN_HELMET), "The helmet should be kept");
                        helper.assertTrue(player.getInventory().offhand.get(0).is(Items.GOLD_INGOT), "The offhand should be kept");
                        ItemStack grid = player.inventoryMenu.getCraftSlots().getItem(0);
                        helper.assertTrue(grid.is(Items.IRON_INGOT) && grid.getCount() == 3,
                                "The crafting grid should be kept, got " + grid);
                        helper.assertTrue(player.containerMenu.getCarried().is(Items.DIAMOND), "The carried stack should be kept");
                        assertHoldsOneTablet(helper, player);
                    } finally {
                        player.discard();
                    }
                }))
                .thenSucceed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "prestige_keep_open_menu", timeoutTicks = 400)
    public static void prestigeLeavesAnOpenMenuAlone(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        MinecraftServer server = helper.getLevel().getServer();
        helper.startSequence()
                .thenWaitUntil(() -> GameTests.assertEmcMapBuilt(helper))
                .thenExecute(() -> withWorldRestored(helper, () -> {
                    ServerPlayer player = GameTests.joinedPlayer(helper, "crafter");
                    try {
                        BlockPos table = helper.absolutePos(new BlockPos(2, 1, 2));
                        helper.getLevel().setBlockAndUpdate(table, Blocks.CRAFTING_TABLE.defaultBlockState());
                        player.openMenu(new SimpleMenuProvider((id, inventory, p) -> new CraftingMenu(id, inventory,
                                ContainerLevelAccess.create(helper.getLevel(), table)), Component.literal("Crafting")));
                        AbstractContainerMenu menu = player.containerMenu;
                        helper.assertTrue(menu instanceof CraftingMenu, "A crafting table menu should be open, got " + menu);
                        // Slot 0 is the result; 1 to 9 are the grid.
                        menu.getSlot(1).set(new ItemStack(Items.IRON_INGOT, 2));
                        menu.setCarried(new ItemStack(Items.GOLD_INGOT));
                        BigInteger before = WorldEmc.balance(server);

                        runPrestigeAndChoose(helper);

                        // Checked straight away: vanilla closes the now out-of-reach menu on the player's next tick,
                        // handing the grid and cursor back into the inventory, which is kept too.
                        BigInteger credit = WorldEmc.balance(server).subtract(before);
                        helper.assertTrue(credit.signum() == 0, "Nothing should be credited, got " + credit);
                        helper.assertTrue(player.containerMenu == menu, "The menu should still be open");
                        ItemStack grid = menu.getSlot(1).getItem();
                        helper.assertTrue(grid.is(Items.IRON_INGOT) && grid.getCount() == 2,
                                "The open crafting grid should be kept, got " + grid);
                        helper.assertTrue(menu.getCarried().is(Items.GOLD_INGOT), "The carried stack should be kept");
                        assertHoldsOneTablet(helper, player);
                    } finally {
                        player.discard();
                    }
                }))
                .thenSucceed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "prestige_area", timeoutTicks = 400)
    public static void prestigeMovesEveryoneToANewFarRunAreaOnTheGtGrid(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        withWorldRestored(helper, () -> {
            ServerPlayer a = GameTests.joinedPlayer(helper, "a");
            ServerPlayer b = GameTests.joinedPlayer(helper, "b");
            // Two Prestiges, so the second must also avoid the area the first chose.
            for (int i = 0; i < 2; i++) {
                List<RunArea> earlier = RunAreas.visited(server);
                runPrestigeAndChoose(helper);
                RunArea area = RunAreas.current(server).orElseThrow(() -> new GameTestAssertException("No Run area"));
                ChunkPos c = area.centre();

                helper.assertTrue(Math.floorMod(c.x, 3) == 0 && Math.floorMod(c.z, 3) == 0,
                        "Run area should be centred on a GT grid chunk (x and z multiples of 3), got " + c);
                helper.assertTrue(RunAreas.visited(server).equals(append(earlier, area)),
                        "The new Run area should be recorded as visited after the earlier ones");
                for (RunArea old : earlier) {
                    // "Far": more than 1000 blocks between centres, so the 3x3 areas and their surroundings never overlap.
                    int blocks = 16 * Math.max(Math.abs(old.centre().x - c.x), Math.abs(old.centre().z - c.z));
                    helper.assertTrue(blocks >= 1000, "New Run area " + c + " is only " + blocks
                            + " blocks from earlier Run area " + old.centre());
                }
                for (ServerPlayer p : new ServerPlayer[] {a, b}) {
                    helper.assertTrue(p.level() == server.overworld(), p.getScoreboardName() + " should be in the overworld");
                    int x = p.getBlockX(), z = p.getBlockZ();
                    // A 3x3-chunk area centred on chunk c spans chunks c-1 to c+1.
                    helper.assertTrue(x >= (c.x - 1) * 16 && x < (c.x + 2) * 16 && z >= (c.z - 1) * 16 && z < (c.z + 2) * 16,
                            p.getScoreboardName() + " at " + p.blockPosition() + " should be in the Run area around chunk " + c);
                }
            }
            a.discard();
            b.discard();
        });
        helper.succeed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "prestige_border", timeoutTicks = 400)
    public static void prestigeFitsTheWorldBorderToTheNewRunArea(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        withWorldRestored(helper, () -> {
            runPrestigeAndChoose(helper);
            ChunkPos c = RunAreas.current(server).orElseThrow(() -> new GameTestAssertException("No Run area")).centre();
            WorldBorder border = server.overworld().getWorldBorder();
            // 3x3 chunks = 48 blocks; the centre chunk's middle is the area's middle.
            helper.assertTrue(border.getCenterX() == c.x * 16 + 8 && border.getCenterZ() == c.z * 16 + 8,
                    "Border centre should be " + (c.x * 16 + 8) + "," + (c.z * 16 + 8) + ", got "
                            + border.getCenterX() + "," + border.getCenterZ());
            helper.assertTrue(border.getSize() == 48, "Border size should be 48, got " + border.getSize());
        });
        helper.succeed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "prestige_item_unconfirmed", timeoutTicks = 400)
    public static void plainUsesOfThePrestigeItemOnlyAskForConfirmation(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        withWorldRestored(helper, () -> {
            List<Component> messages = new ArrayList<>();
            ServerPlayer player = GameTests.joinedRecordingPlayer(helper, "hesitant", messages);
            ItemStack item = holdPrestigeItem(player);
            player.getInventory().add(new ItemStack(Items.COBBLESTONE, 10));
            int runs = RunAreas.visited(server).size();

            useItem(player, item, true);
            helper.assertTrue(RunAreas.visited(server).size() == runs, "A sneak-use with nothing to confirm should not Prestige");
            useItem(player, item, false);
            useItem(player, item, false);
            helper.assertTrue(RunAreas.visited(server).size() == runs && CandidateAreas.offered(server).isEmpty(),
                    "Plain uses (as from a held use button) should not Prestige");
            helper.assertTrue(player.getInventory().contains(new ItemStack(Items.COBBLESTONE)), "Inventory should be kept");
            helper.assertTrue(args(messages, CONFIRM_KEY) != null, "The player should be asked to confirm, got " + messages);
            player.discard();
        });
        helper.succeed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "prestige_item", timeoutTicks = 400)
    public static void usingThePrestigeItemThenSneakUsingItRunsAPrestige(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        withWorldRestored(helper, () -> {
            ServerPlayer player = GameTests.joinedPlayer(helper, "user");
            ItemStack item = holdPrestigeItem(player);
            player.getInventory().add(new ItemStack(Items.COBBLESTONE, 10));
            int runs = RunAreas.visited(server).size();

            useItem(player, item, false);
            useItem(player, item, true);
            CandidateSearch.finishNow(server);

            helper.assertTrue(CandidateAreas.offered(server).size() == 3, "The confirming sneak-use should offer candidates");
            CandidateAreaGameTests.choose(helper, 1);
            helper.assertTrue(RunAreas.visited(server).size() == runs + 1, "Choosing should start a new Run area");
            RunArea area = RunAreas.current(server).orElseThrow();
            helper.assertTrue(area.contains(player.blockPosition()), "The player should be in the new Run area");
            assertHoldsOneTablet(helper, player);
            helper.assertTrue(player.getInventory().countItem(Items.COBBLESTONE) == 10, "The cobblestone should be kept");
            helper.assertTrue(player.getInventory().countItem(PrestigeItems.PRESTIGE.get()) == 1,
                    "The Prestige item should be kept");
            player.discard();
        });
        helper.succeed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "prestige_starting_items", timeoutTicks = 600)
    public static void afterPrestigeEveryPlayerKeepsTheirItemsAndHoldsExactlyOneTablet(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        GameTests.rebuildEmcMap(helper);
        helper.startSequence()
                .thenWaitUntil(() -> GameTests.assertEmcMapBuilt(helper))
                .thenExecute(() -> withWorldRestored(helper, () -> {
                    // a still holds the tablet joining gave; b has lost theirs, so the choice buys b a new one.
                    BigInteger cost = StartingItemsGameTests.tabletCost(helper);
                    BigInteger saved = EmcBarrelPushGameTests.setBalance(server, cost);
                    try {
                        List<Component> bMessages = new ArrayList<>();
                        ServerPlayer a = GameTests.joinedPlayer(helper, "a");
                        ServerPlayer b = GameTests.joinedRecordingPlayer(helper, "b", bMessages);
                        a.getInventory().add(new ItemStack(Items.DIAMOND, 5));
                        b.getInventory().clearContent();
                        b.getInventory().add(new ItemStack(Items.COBBLESTONE, 10));

                        runPrestigeAndChoose(helper);

                        for (ServerPlayer p : new ServerPlayer[] {a, b}) assertHoldsOneTablet(helper, p);
                        helper.assertTrue(a.getInventory().countItem(Items.DIAMOND) == 5, "a's diamonds should be kept");
                        helper.assertTrue(b.getInventory().countItem(Items.COBBLESTONE) == 10, "b's cobblestone should be kept");
                        Object[] bought = StartingItemsGameTests.args(bMessages, StartingItems.BOUGHT_KEY);
                        helper.assertTrue(bought != null && bought[1].equals(cost.toString()),
                                "b should be told the tablet cost " + cost + ", got " + bMessages);
                        Object[] summary = args(bMessages, SUMMARY_KEY);
                        helper.assertTrue(summary != null && summary[1].equals(WorldEmc.balance(server).toString()),
                                "The summary should show the balance after the purchase, got " + bMessages);
                        a.discard();
                        b.discard();
                    } finally {
                        EmcBarrelPushGameTests.setBalance(server, saved);
                    }
                }))
                .thenSucceed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "prestige_item_expired", timeoutTicks = 400)
    public static void aSneakUseAfterTheConfirmationWindowDoesNotPrestige(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        List<Component> messages = new ArrayList<>();
        ServerPlayer player = GameTests.joinedRecordingPlayer(helper, "slow", messages);
        ItemStack item = holdPrestigeItem(player);
        int runs = RunAreas.visited(server).size();
        helper.startSequence()
                .thenExecute(() -> useItem(player, item, false))
                .thenIdle(PrestigeItem.CONFIRM_TICKS + 1)
                .thenExecute(() -> withWorldRestored(helper, () -> {
                    messages.clear();
                    useItem(player, item, true);
                    helper.assertTrue(RunAreas.visited(server).size() == runs,
                            "A sneak-use after the confirmation window should not start a new Run area");
                    helper.assertTrue(args(messages, CONFIRM_KEY) != null, "The player should be asked again, got " + messages);
                    player.discard();
                }))
                .thenSucceed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "prestige_summary", timeoutTicks = 400)
    public static void afterAPrestigeEveryPlayerSeesTheEmcGainedAndTheNewBalance(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        withWorldRestored(helper, () -> {
            WorldEmc.addEmc(server, 4096);
            BigInteger before = WorldEmc.balance(server);
            List<Component> aMessages = new ArrayList<>(), bMessages = new ArrayList<>();
            ServerPlayer a = GameTests.joinedRecordingPlayer(helper, "a", aMessages);
            ServerPlayer b = GameTests.joinedRecordingPlayer(helper, "b", bMessages);

            runPrestigeCommand(helper);
            for (List<Component> messages : List.of(aMessages, bMessages)) {
                helper.assertTrue(args(messages, SUMMARY_KEY) == null,
                        "Nothing is swept at the offer, so no summary should be sent yet, got " + messages);
            }
            helper.assertTrue(CandidateAreaGameTests.choose(helper, 1) == 1, "Choosing candidate 1 should start a Run");

            BigInteger after = WorldEmc.balance(server);
            // The gain is whatever the Prestige sweep credited.
            List<String> expected = List.of(after.subtract(before).toString(), after.toString());
            for (List<Component> messages : List.of(aMessages, bMessages)) {
                Object[] args = args(messages, SUMMARY_KEY);
                helper.assertTrue(args != null, "Every player should get the Prestige summary, got " + messages);
                helper.assertTrue(List.of(args).equals(expected),
                        "Summary should show EMC gained then the new balance " + expected + ", got " + List.of(args));
            }
            a.discard();
            b.discard();
        });
        helper.succeed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "prestige_sweep_on_choice", timeoutTicks = 400)
    public static void nothingIsSweptConvertedOrCreditedUntilACandidateIsChosen(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        MinecraftServer server = helper.getLevel().getServer();
        helper.startSequence()
                .thenWaitUntil(() -> GameTests.assertEmcMapBuilt(helper))
                .thenExecute(() -> withWorldRestored(helper, () -> {
                    List<Component> messages = new ArrayList<>();
                    ServerPlayer player = GameTests.joinedRecordingPlayer(helper, "patient", messages);
                    try {
                        RunArea area = PrestigeSweepGameTests.startRun(helper);
                        ServerLevel level = server.overworld();
                        BlockPos pos = PrestigeSweepGameTests.surface(helper, area).east(2);
                        PrestigeSweepGameTests.learn(helper, Items.DIAMOND_BLOCK, Items.GOLD_INGOT);
                        level.setBlockAndUpdate(pos, Blocks.DIAMOND_BLOCK.defaultBlockState());
                        player.getEnderChestInventory().setItem(0, new ItemStack(Items.GOLD_INGOT, 3));
                        BigInteger before = WorldEmc.balance(server);
                        messages.clear();

                        runPrestigeCommand(helper);

                        helper.assertTrue(CandidateAreas.offered(server).size() == 3, "The Prestige should offer 3 candidates");
                        helper.assertTrue(level.getBlockState(pos).is(Blocks.DIAMOND_BLOCK),
                                "Nothing should be swept before the choice, found " + level.getBlockState(pos));
                        helper.assertTrue(player.getEnderChestInventory().countItem(Items.GOLD_INGOT) == 3,
                                "The ender chest should not be converted before the choice");
                        helper.assertTrue(WorldEmc.balance(server).equals(before),
                                "Nothing should be credited before the choice: " + before + ", got " + WorldEmc.balance(server));
                        helper.assertTrue(args(messages, SUMMARY_KEY) == null, "No summary before the choice, got " + messages);

                        helper.assertTrue(CandidateAreaGameTests.choose(helper, 1) == 1, "Choosing candidate 1 should start a Run");

                        helper.assertTrue(level.getBlockState(pos).isAir(),
                                "The choice should sweep the diamond block, found " + level.getBlockState(pos));
                        helper.assertTrue(player.getEnderChestInventory().isEmpty(), "The choice should convert the ender chest");
                        long gold = 3 * IEMCProxy.INSTANCE.getValue(Items.GOLD_INGOT);
                        PrestigeSweepGameTests.assertCredited(helper, before, PrestigeSweepGameTests.diamondBlockEmc(helper) + gold);
                        helper.assertTrue(args(messages, SUMMARY_KEY) != null, "The summary should be sent at the choice, got " + messages);
                    } finally {
                        player.discard();
                    }
                }))
                .thenSucceed();
    }

    /** Main inventory, armour and offhand hold exactly one Transmutation Tablet: a Prestige never adds a duplicate. */
    static void assertHoldsOneTablet(GameTestHelper helper, ServerPlayer player) {
        int tablets = player.getInventory().countItem(StartingItemsGameTests.tablet());
        helper.assertTrue(tablets == 1, player.getScoreboardName() + " should hold exactly one Transmutation Tablet, got " + tablets);
    }

    private static final String CONFIRM_KEY = "item.mcincremental_prestige.prestige.confirm";
    private static final String SUMMARY_KEY = "mcincremental_prestige.prestige.summary";

    /** The arguments of the last message with this translation key, as strings; null if there is none. */
    private static Object[] args(List<Component> messages, String key) {
        Object[] found = null;
        for (Component message : messages) {
            if (message.getContents() instanceof TranslatableContents t && t.getKey().equals(key)) {
                found = java.util.Arrays.stream(t.getArgs())
                        .map(arg -> arg instanceof Component c ? c.getString() : String.valueOf(arg)).toArray();
            }
        }
        return found;
    }

    private static ItemStack holdPrestigeItem(ServerPlayer player) {
        ItemStack item = new ItemStack(PrestigeItems.PRESTIGE.get());
        // Keep what was in that hand (the starting tablet): a lost one would be bought back at the Prestige.
        ItemStack held = player.getMainHandItem();
        player.setItemInHand(InteractionHand.MAIN_HAND, item);
        if (!held.isEmpty()) player.getInventory().add(held);
        return item;
    }

    private static void useItem(ServerPlayer player, ItemStack item, boolean sneaking) {
        player.setShiftKeyDown(sneaking);
        player.gameMode.useItem(player, player.serverLevel(), item, InteractionHand.MAIN_HAND);
    }

    private static <T> List<T> append(List<T> list, T item) {
        List<T> out = new ArrayList<>(list);
        out.add(item);
        return out;
    }

    /**
     * Runs {@code /prestige} as the server console, then the candidate search to its end within this tick ({@link
     * CandidateSearch#finishNow}): offers Candidate areas (sweeping nothing), or re-rolls them.
     */
    static void runPrestigeCommand(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "prestige");
        CandidateSearch.finishNow(server);
    }

    /** A whole Prestige: {@code /prestige}, then {@code /prestige choose 1}, which sweeps and starts a new Run. */
    static void runPrestigeAndChoose(GameTestHelper helper) {
        runPrestigeCommand(helper);
        helper.assertTrue(CandidateAreaGameTests.choose(helper, 1) == 1, "Choosing candidate 1 should start a Run");
    }

    /**
     * A Prestige moves the world border and world spawn and can leave Candidate areas offered, which are shared by
     * every test and persist in the test world between runs: put them back whatever happens.
     */
    static void withWorldRestored(GameTestHelper helper, Runnable body) {
        Runnable restore = saveWorld(helper);
        try {
            body.run();
        } finally {
            restore.run();
        }
    }

    /**
     * Saves the world border and world spawn, for a test that Prestiges across several steps; run the result whatever
     * happens. {@link #withWorldRestored} does this for one step. Candidate areas left offered (by this test, or by
     * an earlier run's test that failed mid-choice) are withdrawn now and again on restore, so a {@code /prestige}
     * offers fresh candidates instead of re-rolling. Every Dimension gate is closed and pinned ({@link
     * DimensionGates#pinned}: discovering their items opens nothing) until the restore, which puts the gate state back, so a Prestige offers only Overworld candidates whatever an earlier test (or an earlier run in
     * the persistent test world) opened; a Nether test opens the Nether's gate itself ({@link
     * NetherRunGameTests#openNether}).
     */
    static Runnable saveWorld(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        CandidateAreas.withdraw(server);
        CandidateSearch.resetSeams();
        CompoundTag gates = DimensionGates.saveState(server);
        DimensionGates.loadState(server, new CompoundTag());
        DimensionGates.Pin pin = DimensionGates.pinned();
        ServerLevel level = server.overworld();
        WorldBorder border = level.getWorldBorder();
        double x = border.getCenterX(), z = border.getCenterZ(), size = border.getSize();
        BlockPos spawn = level.getSharedSpawnPos();
        float spawnAngle = level.getSharedSpawnAngle();
        return () -> {
            CandidateAreas.withdraw(server);
            CandidateSearch.resetSeams();
            pin.close();
            DimensionGates.loadState(server, gates);
            border.setCenter(x, z);
            border.setSize(size);
            level.setDefaultSpawnPos(spawn, spawnAngle);
            RunAreas.loadSpawnChunks(level);
        };
    }

    private static ItemStack craft(GameTestHelper helper, Item input) {
        var level = helper.getLevel();
        CraftingInput grid = CraftingInput.of(1, 1, List.of(new ItemStack(input)));
        return level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, grid, level)
                .map(r -> r.value().assemble(grid, level.registryAccess()))
                .orElse(ItemStack.EMPTY);
    }
}
