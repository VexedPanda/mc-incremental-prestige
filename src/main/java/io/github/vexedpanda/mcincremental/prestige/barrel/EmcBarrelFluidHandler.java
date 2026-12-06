package io.github.vexedpanda.mcincremental.prestige.barrel;

import io.github.vexedpanda.mcincremental.prestige.emc.FluidEmc;
import io.github.vexedpanda.mcincremental.prestige.emc.WorldEmc;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.material.Fluid;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;

/**
 * What pipes and machines see of an EMC barrel's fluid side; the fluid twin of {@link EmcBarrelItemHandler}. One tank
 * holding the configured fluid, as many mB as the world's balance pays for. Draining debits the fluid's EMC value
 * from the world balance, exactly (fractions of an EMC come from the world's fractional EMC, see {@link WorldEmc}). It
 * only outputs: every fill is refused. A free fluid ({@link FluidEmc#isFree}, such as water) needs no Knowledge and no
 * EMC: the tank shows {@link Integer#MAX_VALUE} mB of it whatever the balance, and draining debits nothing. The
 * barrel's own push into its neighbours ({@link EmcBarrelBlockEntity#pushToNeighbours()}) drains through it too.
 */
final class EmcBarrelFluidHandler implements IFluidHandler {
    private final EmcBarrelBlockEntity barrel;

    EmcBarrelFluidHandler(EmcBarrelBlockEntity barrel) {
        this.barrel = barrel;
    }

    @Override
    public int getTanks() {
        return 1;
    }

    @Override
    public FluidStack getFluidInTank(int tank) {
        return available(Integer.MAX_VALUE);
    }

    @Override
    public int getTankCapacity(int tank) {
        return Integer.MAX_VALUE;
    }

    @Override
    public boolean isFluidValid(int tank, FluidStack stack) {
        return false;
    }

    /** The barrel only outputs: no fluid goes in (the EMC intake converts fluids into EMC). */
    @Override
    public int fill(FluidStack resource, FluidAction action) {
        return 0;
    }

    @Override
    public FluidStack drain(FluidStack resource, FluidAction action) {
        if (resource.isEmpty() || !FluidStack.isSameFluidSameComponents(resource, available(1))) return FluidStack.EMPTY;
        return drain(resource.getAmount(), action);
    }

    @Override
    public FluidStack drain(int maxDrain, FluidAction action) {
        FluidStack out = available(maxDrain);
        if (out.isEmpty() || action.simulate() || FluidEmc.isFree(out.getFluid())) return out;
        // Can't fail: available() just checked the balance, on the server thread.
        if (!WorldEmc.removeFluidEmc(barrel.server(), out.getFluid(), out.getAmount())) return FluidStack.EMPTY;
        return out;
    }

    /**
     * Up to {@code max} mB of the configured fluid, as many as the world balance pays for (all {@code max} of a free
     * fluid); empty when unconfigured, no longer known (a free fluid needs no Knowledge), worthless, or the balance
     * can't pay for one mB.
     */
    private FluidStack available(int max) {
        MinecraftServer server = barrel.server();
        Fluid fluid = barrel.configuredFluid();
        if (server == null || fluid == null || max <= 0) return FluidStack.EMPTY;
        if (FluidEmc.isFree(fluid)) return new FluidStack(fluid, max);
        if (!WorldEmc.knowsFluid(server, fluid)) return FluidStack.EMPTY;
        long amount = Math.min(max, WorldEmc.affordableMb(server, fluid));
        return amount <= 0 ? FluidStack.EMPTY : new FluidStack(fluid, (int) amount);
    }
}
