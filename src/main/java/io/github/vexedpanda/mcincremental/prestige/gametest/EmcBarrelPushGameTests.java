package io.github.vexedpanda.mcincremental.prestige.gametest;

import java.math.BigInteger;

import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import io.github.vexedpanda.mcincremental.prestige.barrel.EmcBarrelBlockEntity;
import io.github.vexedpanda.mcincremental.prestige.barrel.EmcBarrels;
import io.github.vexedpanda.mcincremental.prestige.emc.WorldEmc;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * The EMC barrel pushing its output into its neighbours on its own, every
 * {@link EmcBarrelBlockEntity#PUSH_INTERVAL_TICKS} ticks, with no pipe pulling and no player online. The barrel sits
 * in the middle of the 3×3×3 template, so all 6 of its neighbours are in the test's own space. The world balance is
 * global, so each test has its own batch, sets the balance across ticks (not with
 * {@link EmcBarrelGameTests#withBalance}, which can't span ticks) and, last, removes the barrel (a configured barrel left
 * standing would keep pushing during later batches) before restoring the balance.
 */
@GameTestHolder(McIncrementalPrestige.MODID)
@PrefixGameTestTemplate(false)
public class EmcBarrelPushGameTests {
    static final BlockPos BARREL = new BlockPos(1, 1, 1);
    /** Ticks for several pushes, to show nothing more moves. */
    static final int SEVERAL_PUSHES = 5 * EmcBarrelBlockEntity.PUSH_INTERVAL_TICKS;
    private static final BlockPos NORTH = new BlockPos(1, 1, 0), SOUTH = new BlockPos(1, 1, 2), EAST = new BlockPos(2, 1, 1),
            WEST = new BlockPos(0, 1, 1), ABOVE = new BlockPos(1, 2, 1);

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "emc_barrel_push_items", timeoutTicks = 400)
    public static void itemsArePushedIntoANeighbouringChestUntilTheBalanceRunsOut(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        BigInteger[] saved = new BigInteger[1];
        GameTests.rebuildEmcMap(helper);
        helper.startSequence()
                .thenWaitUntil(() -> GameTests.assertEmcMapBuilt(helper))
                .thenExecute(() -> {
                    helper.assertTrue(server.getPlayerList().getPlayerCount() == 0, "No player should be online");
                    helper.setBlock(NORTH, Blocks.CHEST);
                    helper.setBlock(BARREL, EmcBarrels.BLOCK.get());
                    WorldEmc.learn(server, new ItemStack(Items.GOLD_INGOT));
                    EmcBarrelGameTests.configure(helper, Items.GOLD_INGOT);
                    // ProjectE's default value for a gold ingot is 2048: pays for two, with 100 EMC over.
                    saved[0] = setBalance(server, BigInteger.valueOf(2 * 2048 + 100));
                })
                .thenWaitUntil(() -> helper.assertTrue(count(helper, NORTH, Items.GOLD_INGOT) == 2,
                        "The chest should get 2 gold, has " + count(helper, NORTH, Items.GOLD_INGOT)))
                .thenIdle(SEVERAL_PUSHES)
                .thenExecute(() -> {
                    int gold = count(helper, NORTH, Items.GOLD_INGOT);
                    BigInteger balance = WorldEmc.balance(server);
                    removeBarrelAndRestore(helper, server, saved[0]);
                    helper.assertTrue(gold == 2, "No more gold should be pushed once the balance is short, chest has " + gold);
                    helper.assertTrue(balance.equals(BigInteger.valueOf(100)), "Pushing 2 gold should debit exactly 4096, balance is "
                            + balance);
                })
                .thenSucceed();
    }

    /**
     * A push into an intake would net zero (the intake credits back exactly what the barrel debits) and a barrel refuses
     * every insert, so the balance can't show those two are skipped; it shows that neither they nor a full chest make or
     * lose EMC.
     */
    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "emc_barrel_push_refused", timeoutTicks = 400)
    public static void nothingIsPushedIntoAnIntakeAnotherBarrelOrAFullChest(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        BigInteger[] saved = new BigInteger[1];
        GameTests.rebuildEmcMap(helper);
        helper.startSequence()
                .thenWaitUntil(() -> GameTests.assertEmcMapBuilt(helper))
                .thenExecute(() -> {
                    EmcIntakeGameTests.placeIntake(helper, WEST);
                    helper.setBlock(EAST, EmcBarrels.BLOCK.get());
                    helper.setBlock(SOUTH, Blocks.CHEST);
                    ChestBlockEntity chest = (ChestBlockEntity) helper.getBlockEntity(SOUTH);
                    for (int slot = 0; slot < chest.getContainerSize(); slot++) chest.setItem(slot, new ItemStack(Items.DIRT, 64));
                    helper.setBlock(BARREL, EmcBarrels.BLOCK.get());
                    WorldEmc.learn(server, new ItemStack(Items.GOLD_INGOT));
                    EmcBarrelGameTests.configure(helper, Items.GOLD_INGOT);
                    saved[0] = setBalance(server, BigInteger.valueOf(1_000_000));
                })
                .thenIdle(SEVERAL_PUSHES)
                .thenExecute(() -> {
                    BigInteger balance = WorldEmc.balance(server);
                    int gold = count(helper, SOUTH, Items.GOLD_INGOT);
                    removeBarrelAndRestore(helper, server, saved[0]);
                    helper.setBlock(EAST, Blocks.AIR);
                    helper.assertTrue(balance.equals(BigInteger.valueOf(1_000_000)),
                            "Nothing should be pushed into an intake, a barrel or a full chest, balance is " + balance);
                    helper.assertTrue(gold == 0, "The full chest should get no gold, has " + gold);
                })
                .thenSucceed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "emc_barrel_push_fluid", timeoutTicks = 400)
    public static void fluidIsPushedIntoANeighbouringCauldronAtItsExactValue(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        BigInteger[] saved = new BigInteger[1];
        BigInteger[] before = new BigInteger[1];
        helper.startSequence()
                .thenExecute(() -> {
                    // NeoForge gives vanilla cauldrons a fluid handler that takes whole buckets only.
                    helper.setBlock(ABOVE, Blocks.CAULDRON);
                    helper.setBlock(BARREL, EmcBarrels.BLOCK.get());
                    WorldEmc.learnFluid(server, Fluids.LAVA);
                    EmcBarrelGameTests.configure(helper, Items.LAVA_BUCKET);
                    // Lava is worth 1500 per 1000 mB: 2000 EMC pays for one cauldron of it, with 500 EMC over.
                    saved[0] = setBalance(server, BigInteger.valueOf(2000));
                    before[0] = EmcBarrelFluidGameTests.milliBalance(server);
                })
                .thenWaitUntil(() -> helper.assertBlockPresent(Blocks.LAVA_CAULDRON, ABOVE))
                .thenIdle(SEVERAL_PUSHES)
                .thenExecute(() -> {
                    BigInteger delta = EmcBarrelFluidGameTests.milliBalance(server).subtract(before[0]);
                    removeBarrelAndRestore(helper, server, saved[0]);
                    helper.assertTrue(delta.equals(BigInteger.valueOf(-1_500_000)),
                            "Filling the cauldron with 1000 mB of lava should debit exactly 1500 EMC, debited " + delta + " thousandths");
                })
                .thenSucceed();
    }

    /** Water is a free fluid (listed at 0): the barrel pushes it with the world balance at 0, unlearned, debiting nothing. */
    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "emc_barrel_push_free_fluid", timeoutTicks = 400)
    public static void freeWaterIsPushedIntoACauldronWithNoEmcOrKnowledge(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        BigInteger[] saved = new BigInteger[1];
        BigInteger[] before = new BigInteger[1];
        helper.startSequence()
                .thenExecute(() -> {
                    helper.setBlock(ABOVE, Blocks.CAULDRON);
                    helper.setBlock(BARREL, EmcBarrels.BLOCK.get());
                    WorldEmc.forgetFluid(server, Fluids.WATER);
                    saved[0] = setBalance(server, BigInteger.ZERO);
                    before[0] = EmcBarrelFluidGameTests.milliBalance(server);
                    EmcBarrelGameTests.configure(helper, Items.WATER_BUCKET);
                })
                .thenWaitUntil(() -> helper.assertBlockPresent(Blocks.WATER_CAULDRON, ABOVE))
                .thenExecute(() -> {
                    BigInteger delta = EmcBarrelFluidGameTests.milliBalance(server).subtract(before[0]);
                    BigInteger balance = WorldEmc.balance(server);
                    removeBarrelAndRestore(helper, server, saved[0]);
                    helper.assertTrue(delta.signum() == 0 && balance.signum() == 0,
                            "Pushing free water should debit nothing, changed by " + delta + " thousandths, balance " + balance);
                })
                .thenSucceed();
    }

    /** Sets the world balance to exactly {@code balance} and returns the balance it replaced. */
    static BigInteger setBalance(MinecraftServer server, BigInteger balance) {
        BigInteger saved = WorldEmc.balance(server);
        WorldEmc.removeEmc(server, saved);
        WorldEmc.addEmc(server, balance);
        return saved;
    }

    /** Removes the barrel at {@link #BARREL}, so it stops pushing, then sets the balance back to {@code saved}. */
    static void removeBarrelAndRestore(GameTestHelper helper, MinecraftServer server, BigInteger saved) {
        helper.setBlock(BARREL, Blocks.AIR);
        setBalance(server, saved);
    }

    private static int count(GameTestHelper helper, BlockPos pos, Item item) {
        ChestBlockEntity chest = (ChestBlockEntity) helper.getBlockEntity(pos);
        int count = 0;
        for (int slot = 0; slot < chest.getContainerSize(); slot++) {
            if (chest.getItem(slot).is(item)) count += chest.getItem(slot).getCount();
        }
        return count;
    }
}
