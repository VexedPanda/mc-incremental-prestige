package io.github.vexedpanda.mcincremental.prestige.emc;

import moze_intel.projecte.api.proxy.IEMCProxy;
import moze_intel.projecte.gameObjs.container.TransmutationContainer;
import moze_intel.projecte.gameObjs.container.slots.transmutation.SlotConsume;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.CraftingContainer;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

/**
 * Clearing the crafting grid of ProjectE Transmutation Table Overhaul's Transmutation Crafting Table (the placed table or
 * the portable one, ProjectE's transmutation menu plus a 3x3 grid, whose ✕ button clears it): every real grid stack with
 * an EMC value is converted to EMC as if the player had put it in the table's learn slot, so it is learned and its EMC
 * added; the Overhaul then empties the grid itself, returning the stacks left (no EMC) to the player's inventory. See
 * {@code TransmutationCraftingClearMixin}.
 *
 * <p>EMC placeholders are never credited: the Overhaul can fill a grid slot with a one-item stand-in for a learned
 * resource, paid for with EMC each craft rather than used up. It is a real stack in the grid, but not the player's, so
 * crediting it would create EMC from nothing. Its slot refuses pickup ({@link Slot#mayPickup}), which is how this tells
 * it apart from a real stack, with no Overhaul types: a slot the player can't take from is left alone.
 *
 * <p>The conversion is ProjectE's own: the stack goes through the menu's learn slot ({@link SlotConsume}), with that
 * slot's rules for what it accepts (damaged and enchanted items included) and its value for the stack. ProjectE adds
 * the EMC and Knowledge to the player's own data, which {@link WorldEmc} reads back into the world's balance and
 * Knowledge, as for any Transmutation Tablet use.
 *
 * <p>The grid is the menu's only {@link CraftingContainer}, so nothing happens in a plain Transmutation Table or Tablet.
 */
public final class CraftingGridClear {
    private CraftingGridClear() {}

    /**
     * Converts every real grid stack with an EMC value to EMC through the learn slot, taking it out of the grid and
     * leaving the rest (placeholders included). Server only: does nothing on the client.
     */
    public static void convertValuable(TransmutationContainer menu, Player player) {
        if (player.level().isClientSide()) return;
        Slot learn = learnSlot(menu);
        if (learn == null) return;
        for (Slot slot : menu.slots) {
            if (!(slot.container instanceof CraftingContainer grid)) continue;
            // A placeholder (or anything else the player can't take out) isn't theirs to convert.
            if (!slot.mayPickup(player)) continue;
            ItemStack stack = slot.getItem();
            if (stack.isEmpty() || !IEMCProxy.INSTANCE.hasValue(stack) || !learn.mayPlace(stack)) continue;
            // Credit first, then take it out of the grid: if ProjectE throws, the stack stays in the grid.
            learn.set(stack.copy());
            grid.removeItemNoUpdate(slot.getContainerSlot());
        }
    }

    private static Slot learnSlot(TransmutationContainer menu) {
        for (Slot slot : menu.slots) if (slot instanceof SlotConsume) return slot;
        return null;
    }
}
