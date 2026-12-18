package io.github.vexedpanda.mcincremental.prestige.client.mixin;

import java.util.List;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

import dev.emi.emi.api.render.EmiTooltipComponents;
import dev.emi.emi.api.stack.FluidEmiStack;
import io.github.vexedpanda.mcincremental.prestige.client.FluidEmcTooltips;
import io.github.vexedpanda.mcincremental.prestige.client.FluidHazardTooltips;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.material.Fluid;

/**
 * Adds the fluid hazard and EMC tooltip lines ({@link FluidHazardTooltips}, {@link FluidEmcTooltips}) to every fluid EMI shows (its index, recipes, favourites,
 * the recipe tree), just above the mod name line: they are added to the tooltip as it is handed to {@code
 * EmiTooltipComponents.appendModName}. The amount is EMI's, in mB on NeoForge (0 for an index entry: no "Stack EMC").
 *
 * <p>GregTech adds its own fluid lines in {@code FluidEmiStack.getTooltip} too, at the earlier {@code
 * EmiPort.getFluidRegistry()} call, so its lines always come before these whatever the mixin priorities.
 *
 * <p>Applied only with EMI installed ({@code FluidTooltipMixinPlugin}); {@code require = 0} keeps a changed EMI from
 * failing the game, only losing the lines.
 */
@Mixin(value = FluidEmiStack.class, remap = false)
public abstract class FluidEmiStackTooltipMixin {
    @ModifyArg(method = "getTooltip()Ljava/util/List;", at = @At(value = "INVOKE",
            target = "Ldev/emi/emi/api/render/EmiTooltipComponents;appendModName(Ljava/util/List;Ljava/lang/String;)V"),
            index = 0, require = 0)
    private List<ClientTooltipComponent> mcincremental_prestige$addFluidEmc(List<ClientTooltipComponent> tooltip) {
        FluidEmiStack self = (FluidEmiStack) (Object) this;
        if (self.getKey() instanceof Fluid fluid) {
            for (Component line : FluidHazardTooltips.lines(fluid)) tooltip.add(EmiTooltipComponents.of(line));
            for (Component line : FluidEmcTooltips.lines(fluid, self.getAmount())) tooltip.add(EmiTooltipComponents.of(line));
        }
        return tooltip;
    }
}
