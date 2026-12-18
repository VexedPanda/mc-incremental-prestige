package io.github.vexedpanda.mcincremental.prestige.gametest;

import static io.github.vexedpanda.mcincremental.prestige.gametest.PrestigeSweepGameTests.level;
import static io.github.vexedpanda.mcincremental.prestige.gametest.PrestigeSweepGameTests.startRun;
import static io.github.vexedpanda.mcincremental.prestige.gametest.PrestigeSweepGameTests.surface;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;

import com.gregtechceu.gtceu.api.machine.MetaMachine;
import com.gregtechceu.gtceu.api.machine.multiblock.MultiblockControllerMachine;

import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import io.github.vexedpanda.mcincremental.prestige.emc.WorldEmc;
import moze_intel.projecte.api.proxy.IEMCProxy;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * The GregTech Terminal's auto-build pays from the world's EMC balance (TerminalEmc, AutobuildHelperMixin): a coke oven
 * controller (3x3x3 of 25 coke oven bricks around a hollow centre) is placed unformed in a Run area, and a survival
 * player sneak-uses a Terminal on it, through GregTech's own Terminal code.
 */
@GameTestHolder(McIncrementalPrestige.MODID)
@PrefixGameTestTemplate(false)
public class GregTechTerminalEmcGameTests {
    private static final int BRICKS = 25;

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "terminal_emc_learned", timeoutTicks = 1200)
    public static void learnedBlocksMissingFromTheInventoryArePaidFromEmc(GameTestHelper helper) {
        withCokeOven(helper, true, (level, controller, player, messages) -> {
            long brick = brickEmc(helper);
            BigInteger before = WorldEmc.balance(level.getServer());

            useTerminal(player, controller, true);

            assertBricks(helper, level, controller, BRICKS);
            assertCharged(helper, before, BRICKS * brick);
            MultiblockControllerMachine oven = (MultiblockControllerMachine) MetaMachine.getMachine(level, controller);
            helper.assertTrue(oven.isFormed(), "The coke oven should form: " + oven.getDefaultPatternState().getErrors());
            helper.assertTrue(messages.stream().anyMatch(GregTechTerminalEmcGameTests::isEmcReport),
                    "The player should be told what the EMC balance paid for, got " + messages);
        });
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "terminal_emc_inventory_first", timeoutTicks = 1200)
    public static void theInventoryIsUsedUpBeforeEmc(GameTestHelper helper) {
        withCokeOven(helper, true, (level, controller, player, messages) -> {
            long brick = brickEmc(helper);
            // Two stacks: GregTech itself only takes from the first slot holding the block.
            player.getInventory().setItem(3, new ItemStack(bricks(), 10));
            player.getInventory().setItem(7, new ItemStack(bricks(), 10));
            BigInteger before = WorldEmc.balance(level.getServer());

            useTerminal(player, controller, true);

            assertBricks(helper, level, controller, BRICKS);
            helper.assertTrue(player.getInventory().countItem(bricks()) == 0, "Every brick in the inventory should be used, "
                    + player.getInventory().countItem(bricks()) + " left");
            assertCharged(helper, before, (BRICKS - 20) * brick);
        });
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "terminal_emc_unlearned", timeoutTicks = 1200)
    public static void unlearnedBlocksAreNotPaidFromEmc(GameTestHelper helper) {
        withCokeOven(helper, false, (level, controller, player, messages) -> {
            brickEmc(helper);
            BigInteger before = WorldEmc.balance(level.getServer());

            useTerminal(player, controller, true);

            assertBricks(helper, level, controller, 0);
            assertCharged(helper, before, 0);
        });
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "terminal_emc_balance_runs_out", timeoutTicks = 1200)
    public static void onlyWhatTheBalanceCanPayForIsPlaced(GameTestHelper helper) {
        withCokeOven(helper, true, (level, controller, player, messages) -> {
            long brick = brickEmc(helper);
            MinecraftServer server = level.getServer();
            BigInteger saved = WorldEmc.balance(server);
            WorldEmc.removeEmc(server, saved);
            WorldEmc.addEmc(server, 3 * brick + brick / 2);
            try {
                useTerminal(player, controller, true);

                assertBricks(helper, level, controller, 3);
                BigInteger left = WorldEmc.balance(server);
                helper.assertTrue(left.equals(BigInteger.valueOf(brick / 2)), "3 bricks should be bought, leaving "
                        + brick / 2 + " EMC, got " + left);
            } finally {
                WorldEmc.removeEmc(server, WorldEmc.balance(server));
                WorldEmc.addEmc(server, saved);
            }
        });
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "terminal_emc_not_placed", timeoutTicks = 1200)
    public static void blocksThatCantBePlacedAreNotCharged(GameTestHelper helper) {
        withCokeOven(helper, true, (level, controller, player, messages) -> {
            brickEmc(helper);
            // An adventure-mode player may not build, so GregTech's placement fails for every block.
            player.setGameMode(GameType.ADVENTURE);
            BigInteger before = WorldEmc.balance(level.getServer());

            useTerminal(player, controller, false);

            assertBricks(helper, level, controller, 0);
            assertCharged(helper, before, 0);
            helper.assertTrue(player.getInventory().countItem(bricks()) == 0,
                    "A block that wasn't placed shouldn't be handed over, found "
                            + player.getInventory().countItem(bricks()) + " in the inventory");
        });
    }

    private interface OvenTest {
        void run(ServerLevel level, BlockPos controller, ServerPlayer player, List<Component> messages);
    }

    /**
     * Starts a Run, places an unformed coke oven controller (one block up, so its bottom layer is in the air) and a
     * survival player with an empty inventory, with the world's balance holding enough for the whole structure and
     * coke oven bricks learned or not, then runs {@code body}.
     */
    private static void withCokeOven(GameTestHelper helper, boolean learnBricks, OvenTest body) {
        GameTests.rebuildEmcMap(helper);
        MinecraftServer server = helper.getLevel().getServer();
        helper.startSequence()
                .thenWaitUntil(() -> GameTests.assertEmcMapBuilt(helper))
                .thenExecute(() -> PrestigeGameTests.withWorldRestored(helper, () -> {
                    List<ItemStack> known = learnBricks ? List.of(new ItemStack(bricks())) : List.of();
                    GameTests.withKnowledge(server, known, () -> {
                        ServerLevel level = level(helper);
                        BlockPos controller = surface(helper, startRun(helper)).above();
                        level.setBlockAndUpdate(controller, gt("coke_oven").defaultBlockState());
                        MetaMachine.getMachine(level, controller).setFrontFacing(Direction.NORTH);
                        List<Component> messages = new ArrayList<>();
                        ServerPlayer player = GameTests.joinedRecordingPlayer(helper, "terminal", messages);
                        try {
                            player.setGameMode(GameType.SURVIVAL);
                            player.getInventory().clearContent();
                            player.moveTo(Vec3.atCenterOf(controller.north(2)));
                            WorldEmc.addEmc(server, BRICKS * brickEmc(helper));
                            body.run(level, controller, player, messages);
                        } finally {
                            player.discard();
                            clear(level, controller);
                        }
                    });
                }))
                .thenSucceed();
    }

    /**
     * Loads the controller into a Terminal (use), then auto-builds (sneak-use), as a player would. {@code asPlayer}
     * goes through the held stack, as the game does; otherwise the Terminal item is called directly, past vanilla's
     * adventure-mode check, so GregTech's own placement is what refuses.
     */
    private static void useTerminal(ServerPlayer player, BlockPos controller, boolean asPlayer) {
        ItemStack terminal = new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath("gtceu", "terminal")));
        player.setItemInHand(InteractionHand.MAIN_HAND, terminal);
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(controller), Direction.NORTH, controller, false);
        player.setShiftKeyDown(false);
        terminal.onItemUseFirst(new UseOnContext(player, InteractionHand.MAIN_HAND, hit));
        player.setShiftKeyDown(true);
        UseOnContext build = new UseOnContext(player, InteractionHand.MAIN_HAND, hit);
        if (asPlayer) terminal.useOn(build);
        else terminal.getItem().useOn(build);
        player.setShiftKeyDown(false);
    }

    private static void assertBricks(GameTestHelper helper, ServerLevel level, BlockPos controller, int expected) {
        int found = 0;
        for (BlockPos pos : BlockPos.betweenClosed(controller.offset(-2, -2, -2), controller.offset(2, 2, 2))) {
            if (level.getBlockState(pos).is(gt("coke_oven_bricks"))) found++;
        }
        helper.assertTrue(found == expected, "Expected " + expected + " coke oven bricks placed, found " + found);
    }

    private static void assertCharged(GameTestHelper helper, BigInteger before, long emc) {
        BigInteger balance = WorldEmc.balance(helper.getLevel().getServer());
        helper.assertTrue(balance.equals(before.subtract(BigInteger.valueOf(emc))), "The auto-build should cost " + emc
                + " EMC, cost " + before.subtract(balance));
    }

    private static boolean isEmcReport(Component message) {
        return message.getContents() instanceof TranslatableContents t
                && t.getKey().equals("mcincremental_prestige.terminal.emc_blocks");
    }

    private static void clear(ServerLevel level, BlockPos controller) {
        for (BlockPos pos : BlockPos.betweenClosed(controller.offset(-2, -1, -2), controller.offset(2, 2, 2))) {
            level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
        }
    }

    /** A coke oven brick's EMC price; GregTech's recipes value it (it isn't pinned). */
    private static long brickEmc(GameTestHelper helper) {
        long emc = IEMCProxy.INSTANCE.getValue(bricks());
        helper.assertTrue(emc > 0, "Coke oven bricks need EMC for this test to mean anything, got " + emc);
        return emc;
    }

    private static Item bricks() {
        return gt("coke_oven_bricks").asItem();
    }

    private static Block gt(String id) {
        Block block = BuiltInRegistries.BLOCK.get(ResourceLocation.fromNamespaceAndPath("gtceu", id));
        if (block == Blocks.AIR) throw new IllegalStateException("No GregTech block gtceu:" + id);
        return block;
    }
}
