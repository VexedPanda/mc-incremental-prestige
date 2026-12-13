package io.github.vexedpanda.mcincremental.prestige.gametest;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import io.github.vexedpanda.mcincremental.prestige.Config;
import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import io.github.vexedpanda.mcincremental.prestige.emc.ItemEmc;
import io.github.vexedpanda.mcincremental.prestige.emc.WorldEmc;
import io.github.vexedpanda.mcincremental.prestige.run.StartingItems;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Starting items: what every player is given at the start of every Run and on every join if they lack one. */
@GameTestHolder(McIncrementalPrestige.MODID)
@PrefixGameTestTemplate(false)
public class StartingItemsGameTests {
    static final ResourceLocation TABLET_ID = ResourceLocation.fromNamespaceAndPath("projecte", "transmutation_tablet");

    // The world's balance is global: each test that reads or changes it has its own batch.

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "starting_items_free", timeoutTicks = 400)
    public static void aPlayersFirstTabletIsFree(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        helper.startSequence()
                .thenWaitUntil(() -> GameTests.assertEmcMapBuilt(helper))
                .thenExecute(() -> {
                    MinecraftServer server = helper.getLevel().getServer();
                    BigInteger before = WorldEmc.balance(server);
                    List<Component> messages = new ArrayList<>();
                    ServerPlayer player = GameTests.joinedRecordingPlayer(helper, "newcomer", messages);
                    helper.assertTrue(count(player, tablet()) == 1, "A new player should hold one tablet, got " + count(player, tablet()));
                    helper.assertTrue(WorldEmc.balance(server).equals(before),
                            "The first tablet should be free: balance " + before + " became " + WorldEmc.balance(server));
                    helper.assertTrue(args(messages, StartingItems.BOUGHT_KEY) == null && args(messages, StartingItems.BOUGHT_SHORT_KEY) == null,
                            "A free tablet needs no message, got " + messages);
                    player.discard();
                })
                .thenSucceed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "starting_items_bought", timeoutTicks = 400)
    public static void aReturningPlayerWhoNoLongerHoldsATabletBuysOneOnJoin(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        helper.startSequence()
                .thenWaitUntil(() -> GameTests.assertEmcMapBuilt(helper))
                .thenExecute(() -> {
                    MinecraftServer server = helper.getLevel().getServer();
                    BigInteger cost = tabletCost(helper);
                    BigInteger saved = EmcBarrelPushGameTests.setBalance(server, cost.add(BigInteger.TEN));
                    try {
                        ServerPlayer player = GameTests.joinedPlayer(helper, "loser");
                        player.getInventory().clearContent();
                        List<Component> messages = new ArrayList<>();
                        player = rejoin(helper, player, messages);
                        helper.assertTrue(count(player, tablet()) == 1,
                                "A returning player without a tablet should get one, got " + count(player, tablet()));
                        helper.assertTrue(WorldEmc.balance(server).equals(BigInteger.TEN),
                                "The tablet should cost " + cost + ", leaving 10, got " + WorldEmc.balance(server));
                        Object[] args = args(messages, StartingItems.BOUGHT_KEY);
                        helper.assertTrue(args != null && List.of(args).equals(List.of(tablet().getDescription().getString(), cost.toString(), "10")),
                                "The player should be told the tablet, its cost and the balance left, got " + messages);
                        player.discard();
                    } finally {
                        EmcBarrelPushGameTests.setBalance(server, saved);
                    }
                })
                .thenSucceed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "starting_items_cant_afford", timeoutTicks = 400)
    public static void whenTheBalanceCantPayAReturningPlayerGetsATabletForAllOfIt(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        helper.startSequence()
                .thenWaitUntil(() -> GameTests.assertEmcMapBuilt(helper))
                .thenExecute(() -> {
                    MinecraftServer server = helper.getLevel().getServer();
                    BigInteger cost = tabletCost(helper);
                    BigInteger short_ = cost.subtract(BigInteger.ONE);
                    BigInteger saved = EmcBarrelPushGameTests.setBalance(server, short_);
                    try {
                        ServerPlayer player = GameTests.joinedPlayer(helper, "broke");
                        player.getInventory().clearContent();
                        List<Component> messages = new ArrayList<>();
                        player = rejoin(helper, player, messages);
                        helper.assertTrue(count(player, tablet()) == 1,
                                "The tablet should be given even when the balance can't pay, got " + count(player, tablet()));
                        helper.assertTrue(WorldEmc.balance(server).signum() == 0,
                                "The balance should drop to 0, got " + WorldEmc.balance(server));
                        Object[] args = args(messages, StartingItems.BOUGHT_SHORT_KEY);
                        helper.assertTrue(args != null && List.of(args).equals(
                                        List.of(tablet().getDescription().getString(), short_.toString(), cost.toString())),
                                "The player should be told the tablet, what was paid and its cost, got " + messages);
                        player.discard();
                    } finally {
                        EmcBarrelPushGameTests.setBalance(server, saved);
                    }
                })
                .thenSucceed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE)
    public static void aReturningPlayerHoldingATabletDoesNotGetASecond(GameTestHelper helper) {
        ServerPlayer player = GameTests.joinedPlayer(helper, "keeper");
        // In the offhand, which counts as holding it.
        player.getInventory().clearContent();
        player.getInventory().offhand.set(0, new ItemStack(tablet()));
        player = rejoin(helper, player);
        helper.assertTrue(count(player, tablet()) == 1, "Rejoining should not give a second tablet, got " + count(player, tablet()));
        player.discard();
        helper.succeed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE)
    public static void aNewPlayerAlreadyHoldingATabletIsNotGivenASecond(GameTestHelper helper) {
        ServerPlayer player = GameTests.newPlayer(helper, "holder");
        player.getInventory().add(new ItemStack(tablet()));
        GameTests.join(helper, player);
        helper.assertTrue(count(player, tablet()) == 1, "Should still hold one tablet, got " + count(player, tablet()));
        player.discard();
        helper.succeed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "starting_items_substitute")
    public static void aPlayerHoldingASubstituteIsNotGivenTheStartingItem(GameTestHelper helper) {
        List<? extends String> saved = Config.STARTING_ITEM_SUBSTITUTES.get();
        try {
            // A stick stands in for the Pack's substitute (the Overhaul's Portable Transmutation Crafting Table), an optional mod.
            Config.STARTING_ITEM_SUBSTITUTES.set(List.of(TABLET_ID + "=minecraft:stick"));
            ServerPlayer player = GameTests.joinedPlayer(helper, "crafter");
            player.getInventory().clearContent();
            player.getInventory().add(new ItemStack(Items.STICK));
            player = rejoin(helper, player);
            helper.assertTrue(count(player, tablet()) == 0,
                    "A player holding a substitute should not get a tablet, got " + count(player, tablet()));
            player.discard();
        } finally {
            Config.STARTING_ITEM_SUBSTITUTES.set(saved);
        }
        helper.succeed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "starting_items_substitute_data")
    public static void aPlayerHoldingASubstituteWithDataIsNotGivenTheStartingItem(GameTestHelper helper) {
        List<? extends String> saved = Config.STARTING_ITEM_SUBSTITUTES.get();
        try {
            // An upgraded Portable Transmutation Crafting Table carries a data component: a stick with custom data stands in.
            Config.STARTING_ITEM_SUBSTITUTES.set(List.of(TABLET_ID + "=minecraft:stick"));
            ServerPlayer player = GameTests.joinedPlayer(helper, "usedcrafter");
            player.getInventory().clearContent();
            player.getInventory().add(withCustomData(Items.STICK));
            player = rejoin(helper, player);
            helper.assertTrue(count(player, tablet()) == 0,
                    "A player holding a substitute with data should not get a tablet, got " + count(player, tablet()));
            player.discard();
        } finally {
            Config.STARTING_ITEM_SUBSTITUTES.set(saved);
        }
        helper.succeed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE)
    public static void aPlayerHoldingATabletWithDataIsNotGivenASecond(GameTestHelper helper) {
        ServerPlayer player = GameTests.joinedPlayer(helper, "datatablet");
        player.getInventory().clearContent();
        player.getInventory().add(withCustomData(tablet()));
        player = rejoin(helper, player);
        helper.assertTrue(count(player, tablet()) == 1, "Should still hold one tablet, got " + count(player, tablet()));
        player.discard();
        helper.succeed();
    }

    private static ItemStack withCustomData(Item item) {
        ItemStack stack = new ItemStack(item);
        CompoundTag tag = new CompoundTag();
        tag.putInt("used", 1);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        return stack;
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE)
    public static void theStartingItemsAreConfigurable(GameTestHelper helper) {
        List<? extends String> saved = Config.STARTING_ITEMS.get();
        try {
            Config.STARTING_ITEMS.set(List.of(TABLET_ID.toString(), "minecraft:bread"));
            ServerPlayer player = GameTests.joinedPlayer(helper, "configured");
            helper.assertTrue(count(player, tablet()) == 1 && count(player, Items.BREAD) == 1,
                    "Should hold one tablet and one bread, got " + count(player, tablet()) + " and " + count(player, Items.BREAD));
            player.discard();
        } finally {
            Config.STARTING_ITEMS.set(saved);
        }
        helper.succeed();
    }

    /** What a real rejoin does: the player is saved, leaves, and a new player entity is loaded from the save. */
    static ServerPlayer rejoin(GameTestHelper helper, ServerPlayer player) {
        return rejoin(helper, player, null);
    }

    /** {@link #rejoin}, recording the rejoined player's messages in {@code messages} unless it is null. Same account. */
    static ServerPlayer rejoin(GameTestHelper helper, ServerPlayer player, List<Component> messages) {
        CompoundTag saved = player.saveWithoutId(new CompoundTag());
        player.discard();
        ServerPlayer again = GameTests.newPlayerFor(helper, player.getScoreboardName(), player.getUUID(), messages);
        again.load(saved);
        return GameTests.join(helper, again);
    }

    /** The tablet's EMC value, which a replacement costs; the tests that buy one need it to be worth something. */
    static BigInteger tabletCost(GameTestHelper helper) {
        BigInteger cost = ItemEmc.stackValue(new ItemStack(tablet()));
        if (cost.signum() <= 0) throw new GameTestAssertException("The Transmutation Tablet should have an EMC value, got " + cost);
        return cost;
    }

    /** The arguments of the last message with this translation key, as strings; null if none was sent. */
    static Object[] args(List<Component> messages, String key) {
        Object[] found = null;
        for (Component message : messages) {
            if (message.getContents() instanceof TranslatableContents t && t.getKey().equals(key)) {
                found = Arrays.stream(t.getArgs()).map(arg -> arg instanceof Component c ? c.getString() : String.valueOf(arg)).toArray();
            }
        }
        return found;
    }

    static Item tablet() {
        return BuiltInRegistries.ITEM.get(TABLET_ID);
    }

    static int count(ServerPlayer player, Item item) {
        return player.getInventory().countItem(item);
    }
}
