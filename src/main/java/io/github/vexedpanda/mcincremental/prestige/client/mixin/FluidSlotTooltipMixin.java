package io.github.vexedpanda.mcincremental.prestige.client.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import brachy.modularui.screen.RichTooltip;
import brachy.modularui.widgets.slot.FluidSlot;
import io.github.vexedpanda.mcincremental.prestige.client.FluidEmcTooltips;
import io.github.vexedpanda.mcincremental.prestige.client.FluidHazardTooltips;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.fluids.FluidStack;

/**
 * Adds the fluid hazard and EMC tooltip lines ({@link FluidHazardTooltips}, {@link FluidEmcTooltips}) to the fluid slots of ModularUI screens, which GregTech's
 * machine GUIs are (tanks, hatches, boilers, drums). ModularUI calls {@code FluidSlot.addAdditionalFluidInfo}, an empty
 * hook, after the slot's amount line when the slot holds a fluid; the amount is the slot's, in mB. Phantom slots
 * (filters) don't call it, so they get no lines.
 *
 * <p>Applied only with ModularUI installed ({@code FluidTooltipMixinPlugin}); {@code require = 0} keeps a changed
 * ModularUI from failing the game, only losing the lines ({@code FluidSlotHookGameTests} checks the hook is there).
 */
@Mixin(value = FluidSlot.class, remap = false)
public abstract class FluidSlotTooltipMixin {
    @Inject(method = "addAdditionalFluidInfo(Lbrachy/modularui/screen/RichTooltip;Lnet/neoforged/neoforge/fluids/FluidStack;)V",
            at = @At("HEAD"), require = 0)
    private void mcincremental_prestige$addFluidEmc(RichTooltip tooltip, FluidStack fluid, CallbackInfo ci) {
        if (fluid == null || fluid.isEmpty()) return;
        for (Component line : FluidHazardTooltips.lines(fluid.getFluid())) tooltip.addLine(line);
        for (Component line : FluidEmcTooltips.lines(fluid.getFluid(), fluid.getAmount())) tooltip.addLine(line);
    }
}
