package io.github.vexedpanda.mcincremental.prestige.gametest;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import com.transtableoverhaul.crafting.TransmutationCraftingMenu;
import com.transtableoverhaul.registry.ModRegistries;
import io.github.vexedpanda.mcincremental.prestige.Config;
import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import io.github.vexedpanda.mcincremental.prestige.emc.WorldEmc;
import moze_intel.projecte.api.proxy.IEMCProxy;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * The clear (✕) button of ProjectE Transmutation Table Overhaul's Transmutation Crafting Table, portable and placed:
 * real grid stacks with an EMC value are converted to EMC as if put in the table's learn slot (learned, and their value
 * added to the world's balance); the rest go back to the inventory; EMC placeholders just disappear, crediting nothing.
 * Presses the button as the client's click does, through the menu's {@code clickMenuButton}. The world's balance is
 * global, so each test has its own batch.
 */
@GameTestHolder(McIncrementalPrestige.MODID)
@PrefixGameTestTemplate(false)
public class TransmutationCraftingClearGameTests {
    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "portable_crafting_table_clear", timeoutTicks = 400)
    public static void clearingThePortableTablesGridConvertsValuableStacksToEmcAndReturnsTheRest(GameTestHelper helper) {
        clearConvertsValuableStacks(helper, "portableclearer", true,
                inventory -> new TransmutationCraftingMenu(0, inventory, InteractionHand.MAIN_HAND, inventory.selected));
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "placed_crafting_table_clear", timeoutTicks = 400)
    public static void clearingThePlacedTablesGridConvertsValuableStacksToEmcAndReturnsTheRest(GameTestHelper helper) {
        clearConvertsValuableStacks(helper, "placedclearer", false,
                inventory -> new TransmutationCraftingMenu(0, inventory, ContainerLevelAccess.NULL));
    }

    /** The default starting-item substitute names the Overhaul's portable table, so a typo can't silently disable it. */
    @GameTest(template = GameTests.EMPTY_TEMPLATE)
    public static void theDefaultStartingItemSubstituteIsThePortableTable(GameTestHelper helper) {
        List<Item> substitutes = new ArrayList<>();
        for (String pair : Config.STARTING_ITEM_SUBSTITUTES.getDefault()) {
            String[] parts = pair.split("=", -1);
            if (!"projecte:transmutation_tablet".equals(parts[0])) continue;
            BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse(parts[1])).ifPresent(substitutes::add);
        }
        helper.assertTrue(substitutes.contains(ModRegistries.PORTABLE_CRAFTING_TABLE.get()),
                "The Transmutation Tablet's default substitutes should include the portable table, got " + substitutes);
        helper.succeed();
    }

    private static void clearConvertsValuableStacks(GameTestHelper helper, String name, boolean portable,
            Function<Inventory, TransmutationCraftingMenu> open) {
        GameTests.rebuildEmcMap(helper);
        helper.startSequence()
                .thenWaitUntil(() -> GameTests.assertEmcMapBuilt(helper))
                .thenExecute(() -> {
                    MinecraftServer server = helper.getLevel().getServer();
                    ItemStack glowstone = new ItemStack(Items.GLOWSTONE_DUST, 5);
                    ItemStack sword = new ItemStack(Items.IRON_SWORD);
                    sword.setDamageValue(sword.getMaxDamage() / 2);
                    ItemStack barrier = new ItemStack(Items.BARRIER, 3);
                    ItemStack redstone = new ItemStack(Items.REDSTONE);
                    helper.assertTrue(IEMCProxy.INSTANCE.hasValue(glowstone) && IEMCProxy.INSTANCE.hasValue(sword)
                            && IEMCProxy.INSTANCE.hasValue(redstone),
                            "Precondition: glowstone dust, redstone and a damaged iron sword should have EMC values");
                    helper.assertFalse(IEMCProxy.INSTANCE.hasValue(barrier), "Precondition: a barrier should have no EMC value");
                    BigInteger expected = BigInteger.valueOf(IEMCProxy.INSTANCE.getSellValue(glowstone) * glowstone.getCount()
                            + IEMCProxy.INSTANCE.getSellValue(sword));
                    boolean knewGlowstone = WorldEmc.forget(server, glowstone);
                    boolean knewSword = WorldEmc.forget(server, sword);

                    // Payloads ProjectE sends the player (its EMC and Knowledge syncs) are dropped, not thrown.
                    ServerPlayer player = GameTests.joinedTravellingPlayer(helper, name);
                    // Redstone is learned, so the grid can hold an EMC placeholder of it.
                    boolean learnedRedstone = WorldEmc.learn(server, redstone);
                    Inventory inventory = player.getInventory();
                    inventory.clearContent();
                    if (portable) {
                        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(ModRegistries.PORTABLE_CRAFTING_TABLE.get()));
                    }
                    TransmutationCraftingMenu menu = open.apply(inventory);
                    List<Slot> grid = new ArrayList<>();
                    for (Slot slot : menu.slots) if (menu.isCraftingGrid(slot.container)) grid.add(slot);
                    helper.assertTrue(grid.size() == TransmutationCraftingMenu.GRID_SIZE,
                            "Precondition: the menu should have a 3x3 crafting grid, found " + grid.size() + " slots");
                    BigInteger before = WorldEmc.balance(server);

                    try {
                        // The placeholder goes in through the menu's own fill (EMI/JEI recipe transfer), in grid slot 3;
                        // filling first, as it returns stacks that don't fit the recipe.
                        menu.fillGrid(player, List.of(List.of(), List.of(), List.of(), List.of(redstone)), false);
                        helper.assertTrue(menu.isPlaceholder(3) && grid.get(3).getItem().is(Items.REDSTONE),
                                "Precondition: grid slot 3 should hold a redstone placeholder");
                        List<ItemStack> real = List.of(glowstone, barrier, sword);
                        for (int i = 0; i < real.size(); i++) grid.get(i).set(real.get(i).copy());

                        menu.clickMenuButton(player, TransmutationCraftingMenu.BUTTON_CLEAR_GRID);

                        BigInteger gained = WorldEmc.balance(server).subtract(before);
                        helper.assertTrue(gained.equals(expected), "Clearing should add the real valuable stacks' EMC, "
                                + expected + ", to the world balance (nothing for the placeholder); it added " + gained);
                        helper.assertTrue(WorldEmc.knows(server, glowstone), "Clearing should teach the world glowstone dust");
                        helper.assertTrue(WorldEmc.knows(server, sword), "Clearing should teach the world the iron sword");
                        helper.assertTrue(count(inventory, Items.BARRIER) == 3,
                                "The valueless barriers should be back in the inventory, found " + count(inventory, Items.BARRIER));
                        helper.assertTrue(count(inventory, Items.GLOWSTONE_DUST) == 0 && count(inventory, Items.IRON_SWORD) == 0,
                                "The valuable stacks should be converted, not returned");
                        helper.assertTrue(count(inventory, Items.REDSTONE) == 0,
                                "The placeholder should disappear, not be returned as an item");
                        for (int i = 0; i < grid.size(); i++) {
                            helper.assertTrue(grid.get(i).getItem().isEmpty(), "The grid should be empty, slot " + i + " isn't");
                            helper.assertFalse(menu.isPlaceholder(i), "No grid slot should be a placeholder, slot " + i + " is");
                        }
                    } finally {
                        player.discard();
                        // Put the world's Knowledge and balance back as they were.
                        restore(server, glowstone, knewGlowstone);
                        restore(server, sword, knewSword);
                        if (learnedRedstone) WorldEmc.forget(server, redstone);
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
