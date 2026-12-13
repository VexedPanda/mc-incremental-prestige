package io.github.vexedpanda.mcincremental.prestige.run;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import io.github.vexedpanda.mcincremental.prestige.Config;
import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import io.github.vexedpanda.mcincremental.prestige.emc.ItemEmc;
import io.github.vexedpanda.mcincremental.prestige.emc.WorldEmc;
import net.minecraft.network.chat.Component;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;

/**
 * Starting items ({@link Config#STARTING_ITEMS}): at the start of every Run, and on every join (first join, rejoin,
 * respawn, dimension change), every player is given any they don't hold. Players keep their inventory through a
 * Prestige, so it is always a top-up. Only the inventory, armour and offhand count, not the ender chest (kept through
 * a Prestige too) or the inside of a container item: one stashed there is topped up again. Each player's first top-up
 * is free; after that, a replacement is bought from the world's EMC balance at its EMC value, and the player is told
 * what it cost. One left in the Run area is credited by the Prestige sweep and bought back by the top-up that follows,
 * so the round trip costs nothing; one burnt or put in an EMC intake was already credited. If the balance can't pay, the
 * item is still given, for all the balance there is (it drops to 0), and the player is told so. A player holding one of an
 * item's substitutes ({@link Config#STARTING_ITEM_SUBSTITUTES}, by default ProjectE Transmutation Table Overhaul's
 * Portable Transmutation Crafting Table for the Transmutation Tablet) counts as holding it. Server thread only.
 */
@EventBusSubscriber(modid = McIncrementalPrestige.MODID)
public final class StartingItems {
    private StartingItems() {}

    /** On every join, {@link #topUp}. */
    @SubscribeEvent
    static void onPlayerJoin(EntityJoinLevelEvent event) {
        if (event.getLevel().isClientSide() || !(event.getEntity() instanceof ServerPlayer player)
                || player instanceof FakePlayer) return;
        topUp(player);
    }

    /**
     * Gives the starting items the player doesn't hold anywhere in their inventory, armour or offhand. For a join, the
     * start of a Run chosen from Candidate areas and a player catching up on a missed Prestige.
     */
    public static void topUp(ServerPlayer player) {
        MinecraftServer server = player.getServer();
        StartingItemsData data = StartingItemsData.get(server);
        boolean free = !data.hadFreeItems(player.getUUID());
        for (Item item : configured()) {
            ItemStack stack = new ItemStack(item);
            if (holds(player, item)) continue;
            BigInteger cost = ItemEmc.stackValue(stack);
            if (free || cost.signum() == 0) {
                player.getInventory().placeItemBackInInventory(stack);
            } else if (WorldEmc.removeEmc(server, cost)) {
                Component name = stack.getHoverName(); // giving the stack empties it
                player.getInventory().placeItemBackInInventory(stack);
                player.sendSystemMessage(Component.translatable(BOUGHT_KEY, name, cost.toString(),
                        WorldEmc.balance(server).toString()));
            } else {
                // The balance can't pay: the player still gets one, for all the balance there is.
                BigInteger paid = WorldEmc.balance(server);
                WorldEmc.removeEmc(server, paid);
                Component name = stack.getHoverName();
                player.getInventory().placeItemBackInInventory(stack);
                player.sendSystemMessage(Component.translatable(BOUGHT_SHORT_KEY, name, paid.toString(), cost.toString()));
            }
        }
        data.markFreeItemsGiven(player.getUUID());
    }

    /** Sent when a replacement is bought: the item, its cost and the balance left. */
    public static final String BOUGHT_KEY = McIncrementalPrestige.MODID + ".starting_items.bought";
    /** Sent when the balance couldn't pay for a replacement, so it took all of it: the item, what was paid, its cost. */
    public static final String BOUGHT_SHORT_KEY = McIncrementalPrestige.MODID + ".starting_items.bought_short";

    /**
     * Whether the player holds the item, or one of its substitutes, anywhere in their inventory, armour or offhand. Only
     * the item counts, not its data components: an upgraded Portable Transmutation Crafting Table carries TTO Tweaks'
     * {@code projecte_tto_tweaks:upgrades} component.
     */
    private static boolean holds(ServerPlayer player, Item item) {
        if (player.getInventory().contains(stack -> stack.is(item))) return true;
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(item);
        for (String pair : Config.STARTING_ITEM_SUBSTITUTES.get()) {
            String[] parts = pair.split("=", -1);
            if (parts.length != 2 || !id.equals(ResourceLocation.tryParse(parts[0]))) continue;
            Optional<Item> substitute = Optional.ofNullable(ResourceLocation.tryParse(parts[1]))
                    .flatMap(BuiltInRegistries.ITEM::getOptional);
            // A substitute from a mod that isn't installed is simply never held.
            if (substitute.isPresent() && player.getInventory().contains(stack -> stack.is(substitute.get()))) return true;
        }
        return false;
    }

    private static List<Item> configured() {
        List<Item> items = new ArrayList<>();
        for (String id : Config.STARTING_ITEMS.get()) {
            Optional<Item> item = Optional.ofNullable(ResourceLocation.tryParse(id))
                    .flatMap(BuiltInRegistries.ITEM::getOptional);
            if (item.isPresent()) items.add(item.get());
            else McIncrementalPrestige.LOGGER.warn("Unknown starting item {}, skipping it", id);
        }
        return items;
    }
}
