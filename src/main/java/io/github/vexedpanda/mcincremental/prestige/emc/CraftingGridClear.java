package io.github.vexedpanda.mcincremental.prestige.emc;

import moze_intel.projecte.api.proxy.IEMCProxy;
import moze_intel.projecte.gameObjs.container.TransmutationContainer;
import moze_intel.projecte.gameObjs.container.slots.transmutation.SlotConsume;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.CraftingContainer;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

/**
 * Clearing the crafting grid of a Crafting Transmutation Tablet (the third-party mod that adds a 3x3 grid to ProjectE's
 * Transmutation Tablet, whose X button clears it): every grid stack with an EMC value is converted to EMC as if the
 * player had put it in the tablet's learn slot, so it is learned and its EMC added; the stacks left in the grid (no
 * EMC) are then returned to the player's inventory by the mod itself. See {@code CraftingTabletClearMixin}.
 *
 * <p>The conversion is ProjectE's own: the stack goes through the menu's learn slot ({@link SlotConsume}), with that
 * slot's rules for what it accepts (damaged and enchanted items included) and its value for the stack. ProjectE adds
 * the EMC and Knowledge to the player's own data, which {@link WorldEmc} reads back into the world's balance and
 * Knowledge, as for any Transmutation Tablet use.
 *
 * <p>The X button also clears the grid on the client, at once, before the server does, so the client takes the same
 * stacks out of its grid (without crediting anything): otherwise it would put them in its copy of the inventory, and
 * the server, whose inventory didn't change, would never correct it.
 *
 * <p>Uses no Crafting Transmutation Tablet types: its grid is the menu's only {@link CraftingContainer}, so nothing
 * happens in a plain Transmutation Tablet.
 */
public final class CraftingGridClear {
    private CraftingGridClear() {}

    /**
     * Converts every grid stack with an EMC value to EMC through the learn slot, leaving the rest in the grid. On the
     * client, only takes those stacks out of the grid.
     */
    public static void convertValuable(TransmutationContainer menu, Player player) {
        boolean client = player.level().isClientSide();
        Slot learn = learnSlot(menu);
        if (learn == null) return;
        for (Slot slot : menu.slots) {
            if (!(slot.container instanceof CraftingContainer grid)) continue;
            ItemStack stack = slot.getItem();
            if (stack.isEmpty() || !IEMCProxy.INSTANCE.hasValue(stack) || !learn.mayPlace(stack)) continue;
            // Credit first, then take it out of the grid: if ProjectE throws, the stack stays in the grid.
            if (!client) learn.set(stack.copy());
            grid.removeItemNoUpdate(slot.getContainerSlot());
        }
    }

    private static Slot learnSlot(TransmutationContainer menu) {
        for (Slot slot : menu.slots) if (slot instanceof SlotConsume) return slot;
        return null;
    }
}
