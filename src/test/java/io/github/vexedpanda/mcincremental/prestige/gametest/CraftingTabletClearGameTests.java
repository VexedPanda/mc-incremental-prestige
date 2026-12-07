package io.github.vexedpanda.mcincremental.prestige.gametest;

import java.math.BigInteger;
import java.util.List;

import dev.craftingtransmutationtablet.CraftingTransmutationTablet;
import dev.craftingtransmutationtablet.inventory.CraftingTabletMenuExtension;
import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import io.github.vexedpanda.mcincremental.prestige.emc.WorldEmc;
import moze_intel.projecte.api.proxy.IEMCProxy;
import moze_intel.projecte.gameObjs.container.TransmutationContainer;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Crafting Transmutation Tablet's clear (X) button: grid stacks with an EMC value are converted to EMC as if put in the
 * tablet's learn slot (learned, and their value added to the world's balance); the rest go back to the inventory.
 * Drives the mod's own clear, {@code ctt$clearCrafting}, which its X button's server handler calls. The world's
 * balance is global, so this test has its own batch.
 */
@GameTestHolder(McIncrementalPrestige.MODID)
@PrefixGameTestTemplate(false)
public class CraftingTabletClearGameTests {
    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "crafting_tablet_clear", timeoutTicks = 400)
    public static void clearingTheGridConvertsValuableStacksToEmcAndReturnsTheRest(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        helper.startSequence()
                .thenWaitUntil(() -> GameTests.assertEmcMapBuilt(helper))
                .thenExecute(() -> {
                    MinecraftServer server = helper.getLevel().getServer();
                    ItemStack glowstone = new ItemStack(Items.GLOWSTONE_DUST, 5);
                    ItemStack sword = new ItemStack(Items.IRON_SWORD);
                    sword.setDamageValue(sword.getMaxDamage() / 2);
                    ItemStack barrier = new ItemStack(Items.BARRIER, 3);
                    helper.assertTrue(IEMCProxy.INSTANCE.hasValue(glowstone) && IEMCProxy.INSTANCE.hasValue(sword),
                            "Precondition: glowstone dust and a damaged iron sword should have EMC values");
                    helper.assertFalse(IEMCProxy.INSTANCE.hasValue(barrier), "Precondition: a barrier should have no EMC value");
                    BigInteger expected = BigInteger.valueOf(IEMCProxy.INSTANCE.getSellValue(glowstone) * glowstone.getCount()
                            + IEMCProxy.INSTANCE.getSellValue(sword));
                    boolean knewGlowstone = WorldEmc.forget(server, glowstone);
                    boolean knewSword = WorldEmc.forget(server, sword);

                    // Payloads ProjectE sends the player (its EMC and Knowledge syncs) are dropped, not thrown.
                    ServerPlayer player = GameTests.joinedTravellingPlayer(helper, "clearer");
                    Inventory inventory = player.getInventory();
                    inventory.clearContent();
                    player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(CraftingTransmutationTablet.CRAFTING_TABLET.get()));
                    TransmutationContainer menu = new TransmutationContainer(0, inventory, InteractionHand.MAIN_HAND, inventory.selected);
                    CraftingTabletMenuExtension tablet = (CraftingTabletMenuExtension) menu;
                    helper.assertTrue(tablet.ctt$isCraftingTablet(), "Precondition: the menu should have the crafting grid");
                    int start = tablet.ctt$getCraftingInputStartSlot();
                    List<ItemStack> grid = List.of(glowstone, barrier, sword);
                    for (int i = 0; i < grid.size(); i++) menu.getSlot(start + i).set(grid.get(i).copy());
                    BigInteger before = WorldEmc.balance(server);

                    try {
                        tablet.ctt$clearCrafting(player);

                        BigInteger gained = WorldEmc.balance(server).subtract(before);
                        helper.assertTrue(gained.equals(expected),
                                "Clearing should add the valuable stacks' EMC, " + expected + ", to the world balance; it added " + gained);
                        helper.assertTrue(WorldEmc.knows(server, glowstone), "Clearing should teach the world glowstone dust");
                        helper.assertTrue(WorldEmc.knows(server, sword), "Clearing should teach the world the iron sword");
                        helper.assertTrue(count(inventory, Items.BARRIER) == 3,
                                "The valueless barriers should be back in the inventory, found " + count(inventory, Items.BARRIER));
                        helper.assertTrue(count(inventory, Items.GLOWSTONE_DUST) == 0 && count(inventory, Items.IRON_SWORD) == 0,
                                "The valuable stacks should be converted, not returned");
                        for (int i = 0; i < 9; i++) {
                            helper.assertTrue(menu.getSlot(start + i).getItem().isEmpty(), "The grid should be empty, slot " + i + " isn't");
                        }
                    } finally {
                        player.discard();
                        // Put the world's Knowledge and balance back as they were.
                        restore(server, glowstone, knewGlowstone);
                        restore(server, sword, knewSword);
                        BigInteger added = WorldEmc.balance(server).subtract(before);
                        if (added.signum() > 0) WorldEmc.removeEmc(server, added);
                    }
                })
                .thenSucceed();
    }

    private static void restore(MinecraftServer server, ItemStack stack, boolean known) {
        if (known) WorldEmc.learn(server, stack);
        else WorldEmc.forget(server, stack);
    }

    private static int count(Inventory inventory, Item item) {
        int n = 0;
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            ItemStack stack = inventory.getItem(i);
            if (stack.is(item)) n += stack.getCount();
        }
        return n;
    }
}
