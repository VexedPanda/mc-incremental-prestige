package io.github.vexedpanda.mcincremental.prestige.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import io.github.vexedpanda.mcincremental.prestige.emc.CraftingGridClear;
import moze_intel.projecte.gameObjs.container.TransmutationContainer;
import net.minecraft.world.entity.player.Player;

/**
 * Crafting Transmutation Tablet's clear (X) button converts the grid's valuable stacks to EMC ({@link
 * CraftingGridClear}) before the mod returns what is left to the inventory. The button's server handler calls {@code
 * ctt$clearCrafting(Player)}, a method that mod's own mixin adds to ProjectE's {@link TransmutationContainer}.
 *
 * <p>That mod is optional: without it the method doesn't exist and, with {@code require = 0}, this injects nothing.
 * Injecting into a method another mixin added needs a higher priority than that mixin's (its config sets none, so
 * 1000), so that it is applied after it.
 */
@Mixin(value = TransmutationContainer.class, priority = 1100)
public abstract class CraftingTabletClearMixin {
    @Inject(method = "ctt$clearCrafting(Lnet/minecraft/world/entity/player/Player;)V", at = @At("HEAD"), require = 0,
            remap = false)
    private void mcincremental_prestige$convertValuableToEmc(Player player, CallbackInfo ci) {
        CraftingGridClear.convertValuable((TransmutationContainer) (Object) this, player);
    }
}
