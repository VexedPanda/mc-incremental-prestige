package io.github.vexedpanda.mcincremental.prestige.emc;

import java.math.BigInteger;
import java.util.Map;

import com.gregtechceu.gtceu.api.multiblock.util.AutobuildHelper;

import it.unimi.dsi.fastutil.objects.Object2IntArrayMap;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/**
 * The GregTech Terminal's auto-build pays from the world's EMC balance: sneak-using a Terminal on an unformed
 * multiblock controller (survival) places the missing structure blocks, each taken from the player's inventory, then
 * from a linked AE2 network, as GregTech does; a block found in neither is bought from the balance at its EMC price,
 * if it is learned and the balance can pay, and placed. A block that isn't placed (the player may not build there) is
 * refunded rather than handed over. The player is told what the balance paid for, beside GregTech's own lists of
 * placed and missing blocks. Hooked into GregTech's {@code AutobuildHelper.autobuild} by {@code AutobuildHelperMixin}.
 * Server thread only.
 */
public final class TerminalEmc {
    private TerminalEmc() {}

    /**
     * One more {@code item} from the player's inventory. GregTech takes a block only from the first inventory slot
     * holding it; this takes the rest, so the inventory is used up before any EMC is spent.
     *
     * @return whether one was taken
     */
    public static boolean takeFromInventory(ServerPlayer player, Item item) {
        int slot = player.getInventory().findSlotMatchingItem(new ItemStack(item));
        if (slot == -1) return false;
        player.getInventory().getItem(slot).shrink(1);
        return true;
    }

    /**
     * Buys one {@code item} from the world's EMC balance, if it is learned, has an EMC price and the balance can pay.
     *
     * @return the EMC paid, or {@code null} if nothing was paid
     */
    public static BigInteger pay(ServerPlayer player, Item item) {
        ItemStack stack = new ItemStack(item);
        if (stack.isEmpty()) return null;
        BigInteger price = ItemEmc.stackValue(stack);
        // A worthless block would otherwise be free: removeEmc of 0 always succeeds.
        if (price.signum() <= 0 || !WorldEmc.knows(player.server, stack)) return null;
        return WorldEmc.removeEmc(player.server, price) ? price : null;
    }

    /** Gives back what {@link #pay} took for a block that wasn't placed. */
    public static void refund(ServerPlayer player, BigInteger paid) {
        WorldEmc.addEmc(player.server, paid);
    }

    /** What one auto-build bought from the balance, for its chat report. */
    public static final class Purchases {
        private final Map<Item, Integer> blocks = new Object2IntArrayMap<>();
        private BigInteger total = BigInteger.ZERO;

        public void placed(Item item, BigInteger paid) {
            blocks.merge(item, 1, Integer::sum);
            total = total.add(paid);
        }

        /** Tells the player which blocks the balance paid for and the total, in GregTech's block-list format. */
        public void report(ServerPlayer player) {
            if (blocks.isEmpty()) return;
            AutobuildHelper.printBlockList(Component.translatable("mcincremental_prestige.terminal.emc_blocks", total.toString())
                    .withStyle(ChatFormatting.LIGHT_PURPLE), blocks, player);
        }
    }
}
