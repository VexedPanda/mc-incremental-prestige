package io.github.vexedpanda.mcincremental.prestige.gametest;

import java.math.BigInteger;

import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import io.github.vexedpanda.mcincremental.prestige.emc.WorldEmc;
import io.github.vexedpanda.mcincremental.prestige.run.RunArea;
import io.github.vexedpanda.mcincremental.prestige.run.RunAreas;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * A player offline during a Prestige catches up on their next join, as if they had been there: their ender chest is
 * credited and emptied, they keep their inventory (uncredited, with no second starting tablet) and are moved into the
 * current Run area. Each test runs a Prestige, so each has its own batch.
 */
@GameTestHolder(McIncrementalPrestige.MODID)
@PrefixGameTestTemplate(false)
public class MissedPrestigeGameTests {
    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "missed_prestige", timeoutTicks = 400)
    public static void aPlayerAbsentDuringAPrestigeKeepsTheirInventoryAndIsCreditedTheirEnderChestAndMovedOnRejoin(
            GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        MinecraftServer server = helper.getLevel().getServer();
        helper.startSequence()
                .thenWaitUntil(() -> GameTests.assertEmcMapBuilt(helper))
                .thenExecute(() -> PrestigeGameTests.withWorldRestored(helper, () -> {
                    ServerPlayer player = GameTests.joinedPlayer(helper, "absentee");
                    // Still holding the tablet joining gave, so a second one would show.
                    player.getInventory().add(new ItemStack(Items.DIAMOND, 5));
                    player.getEnderChestInventory().addItem(new ItemStack(Items.GOLD_INGOT));
                    CompoundTag saved = leave(player);

                    PrestigeGameTests.runPrestigeAndChoose(helper);
                    BigInteger before = WorldEmc.balance(server);

                    ServerPlayer back = rejoin(helper, "absentee", saved);

                    // Only the ender chest's gold ingot, at 2048 (ProjectE default).
                    BigInteger credit = WorldEmc.balance(server).subtract(before);
                    helper.assertTrue(credit.equals(BigInteger.valueOf(2048)),
                            "Only the ender chest should be credited (2048), got " + credit);
                    helper.assertTrue(back.getEnderChestInventory().isEmpty(), "The ender chest should be emptied");
                    helper.assertTrue(back.getInventory().countItem(Items.DIAMOND) == 5, "The inventory should be kept");
                    PrestigeGameTests.assertHoldsOneTablet(helper, back);
                    RunArea area = RunAreas.current(server).orElseThrow(() -> new GameTestAssertException("No Run area"));
                    helper.assertTrue(area.contains(back.blockPosition()),
                            "The player at " + back.blockPosition() + " should be in the current Run area around " + area.centre());
                    back.discard();
                }))
                .thenSucceed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "missed_no_prestige", timeoutTicks = 400)
    public static void aPlayerPresentForEveryPrestigeIsUnaffectedOnRejoin(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        PrestigeGameTests.withWorldRestored(helper, () -> {
            ServerPlayer player = GameTests.joinedPlayer(helper, "regular");
            PrestigeGameTests.runPrestigeAndChoose(helper);
            player.getInventory().add(new ItemStack(Items.DIAMOND, 5));
            player.getEnderChestInventory().addItem(new ItemStack(Items.GOLD_INGOT));
            player.moveTo(player.getX() + 3, player.getY(), player.getZ());
            var position = player.blockPosition();
            BigInteger before = WorldEmc.balance(server);

            ServerPlayer back = rejoin(helper, "regular", leave(player));

            helper.assertTrue(WorldEmc.balance(server).equals(before), "Nothing should be credited, balance changed by "
                    + WorldEmc.balance(server).subtract(before));
            helper.assertTrue(back.getInventory().countItem(Items.DIAMOND) == 5, "The inventory should be kept");
            helper.assertTrue(back.getEnderChestInventory().countItem(Items.GOLD_INGOT) == 1, "The ender chest should be kept");
            helper.assertTrue(back.blockPosition().equals(position),
                    "The player should rejoin where they left, " + position + ", got " + back.blockPosition());
            back.discard();
        });
        helper.succeed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "missed_prestige_mid_choice", timeoutTicks = 400)
    public static void aPlayerAbsentDuringAPrestigeWhoJoinsMidChoiceIsCreditedTheirEnderChestThenMovedByTheChoice(
            GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        MinecraftServer server = helper.getLevel().getServer();
        helper.startSequence()
                .thenWaitUntil(() -> GameTests.assertEmcMapBuilt(helper))
                .thenExecute(() -> PrestigeGameTests.withWorldRestored(helper, () -> {
                    ServerPlayer player = GameTests.joinedPlayer(helper, "latecomer");
                    // Still holding the tablet joining gave, so a second one would show.
                    player.getInventory().add(new ItemStack(Items.DIAMOND, 5));
                    player.getEnderChestInventory().addItem(new ItemStack(Items.GOLD_INGOT));
                    CompoundTag saved = leave(player);

                    PrestigeGameTests.runPrestigeCommand(helper);
                    BigInteger before = WorldEmc.balance(server);

                    ServerPlayer back = rejoin(helper, "latecomer", saved);

                    // Only the ender chest's gold ingot, at 2048 (ProjectE default).
                    BigInteger credit = WorldEmc.balance(server).subtract(before);
                    helper.assertTrue(credit.equals(BigInteger.valueOf(2048)),
                            "Joining mid-choice should credit only the ender chest (2048), got " + credit);
                    helper.assertTrue(back.getEnderChestInventory().isEmpty(), "The ender chest should be emptied");
                    helper.assertTrue(back.getInventory().countItem(Items.DIAMOND) == 5, "The inventory should be kept");

                    CandidateAreaGameTests.choose(helper, 1);

                    PrestigeGameTests.assertHoldsOneTablet(helper, back);
                    helper.assertTrue(back.getInventory().countItem(Items.DIAMOND) == 5, "The inventory should still be kept");
                    RunArea area = RunAreas.current(server).orElseThrow(() -> new GameTestAssertException("No Run area"));
                    helper.assertTrue(area.contains(back.blockPosition()),
                            "The player at " + back.blockPosition() + " should be in the chosen Run area around " + area.centre());
                    back.discard();
                }))
                .thenSucceed();
    }

    /** The player logs out: saved, then removed from the world. */
    static CompoundTag leave(ServerPlayer player) {
        CompoundTag saved = player.saveWithoutId(new CompoundTag());
        player.discard();
        return saved;
    }

    /** The player logs back in: a new player entity loaded from their save joins. */
    static ServerPlayer rejoin(GameTestHelper helper, String name, CompoundTag saved) {
        ServerPlayer again = GameTests.newPlayer(helper, name);
        again.load(saved);
        return GameTests.join(helper, again);
    }
}
