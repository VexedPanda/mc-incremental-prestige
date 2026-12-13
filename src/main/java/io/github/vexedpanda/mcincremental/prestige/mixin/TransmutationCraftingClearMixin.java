package io.github.vexedpanda.mcincremental.prestige.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import io.github.vexedpanda.mcincremental.prestige.emc.CraftingGridClear;
import moze_intel.projecte.gameObjs.container.TransmutationContainer;
import net.minecraft.world.entity.player.Player;

/**
 * The clear (✕) button of ProjectE Transmutation Table Overhaul's Transmutation Crafting Table (placed or portable)
 * converts the grid's valuable real stacks to EMC ({@link CraftingGridClear}) before the Overhaul empties the grid
 * (dropping its EMC placeholders, returning what is left to the inventory). The button reaches the server as a vanilla
 * menu button click, which the Overhaul's menu handles in {@code clearGrid(Player)}, on the server only.
 *
 * <p>The Overhaul is optional: without it the target class doesn't exist and, being {@link Pseudo}, this mixin is
 * skipped; {@code require = 0} keeps a renamed method from failing the game. The Overhaul's menu extends ProjectE's
 * {@link TransmutationContainer}.
 */
@Pseudo
@Mixin(targets = "com.transtableoverhaul.crafting.TransmutationCraftingMenu", remap = false)
public abstract class TransmutationCraftingClearMixin {
    @Inject(method = "clearGrid(Lnet/minecraft/world/entity/player/Player;)V", at = @At("HEAD"), require = 0)
    private void mcincremental_prestige$convertValuableToEmc(Player player, CallbackInfo ci) {
        CraftingGridClear.convertValuable((TransmutationContainer) (Object) this, player);
    }
}
