package io.github.vexedpanda.mcincremental.prestige.sweep;

import java.math.BigInteger;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import javax.annotation.Nullable;

import io.github.vexedpanda.mcincremental.prestige.discovery.Discovery;
import io.github.vexedpanda.mcincremental.prestige.emc.FluidEmc;
import io.github.vexedpanda.mcincremental.prestige.emc.ItemEmc;
import io.github.vexedpanda.mcincremental.prestige.emc.WorldEmc;
import moze_intel.projecte.api.ItemInfo;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.material.Fluid;

/**
 * EMC owed to the world for things a Prestige takes away: whole EMC for items and blocks (ProjectE's value), and fluid
 * amounts, which {@link #creditTo} pays through {@link WorldEmc#addFluidEmc} so fractions of an EMC are kept exactly.
 * Collect everything first, then credit once; crediting also discovers every item and fluid collected (pack ADR-0009).
 *
 * <p>A {@linkplain #learnedOnly learned-only} credit (the Prestige sweep's) takes only what the world's Knowledge
 * already holds: {@link #addItem} and {@link #addFluid} ignore anything else, and callers use {@link #accepts} and
 * {@link #acceptsFluid} to leave it where it is. An unfiltered credit ({@code new EmcCredit()}) accepts everything.
 * Server thread only.
 */
public final class EmcCredit {
    /** The server whose Knowledge filters this credit; null for an unfiltered credit. */
    @Nullable
    private final MinecraftServer learnedOn;
    private BigInteger emc = BigInteger.ZERO;
    /** mB by source fluid; only fluids with an EMC value. */
    private final Map<Fluid, Long> fluids = new LinkedHashMap<>();
    /** Each distinct item collected, for Discovery. */
    private final Set<ItemInfo> items = new LinkedHashSet<>();

    /** An unfiltered credit: accepts everything. */
    public EmcCredit() {
        this(null);
    }

    private EmcCredit(@Nullable MinecraftServer learnedOn) {
        this.learnedOn = learnedOn;
    }

    /**
     * A credit that accepts only what {@code server}'s Knowledge holds ({@link WorldEmc#knows},
     * {@link WorldEmc#knowsFluid}): the Prestige sweep's, since anything a player held is already known.
     */
    public static EmcCredit learnedOnly(MinecraftServer server) {
        return new EmcCredit(server);
    }

    /** Whether this credit takes the stack: always if unfiltered, else only a non-empty known one. */
    public boolean accepts(ItemStack stack) {
        if (learnedOn == null) return true;
        return !stack.isEmpty() && WorldEmc.knows(learnedOn, stack);
    }

    /** Whether this credit takes the fluid: always if unfiltered, else only a known one. */
    public boolean acceptsFluid(Fluid fluid) {
        return learnedOn == null || WorldEmc.knowsFluid(learnedOn, fluid);
    }

    /** Adds an amount of whole EMC. */
    public void addEmc(long amount) {
        if (amount < 0) throw new IllegalArgumentException("Negative EMC: " + amount);
        emc = emc.add(BigInteger.valueOf(amount));
    }

    /** Adds an amount of whole EMC. */
    public void addEmc(BigInteger amount) {
        if (amount.signum() < 0) throw new IllegalArgumentException("Negative EMC: " + amount);
        emc = emc.add(amount);
    }

    /**
     * Adds a stack's full EMC value (its ProjectE value times its count); a stack with no value, or one this credit
     * doesn't {@linkplain #accepts accept}, adds nothing.
     */
    public void addItem(ItemStack stack) {
        if (stack.isEmpty() || !accepts(stack)) return;
        emc = emc.add(ItemEmc.stackValue(stack));
        items.add(ItemInfo.fromStack(stack));
    }

    /**
     * Adds something converted at {@code value} whole EMC (a placed block), whose item form is {@code form}; nothing if
     * this credit doesn't {@linkplain #accepts accept} the form.
     */
    public void addItem(ItemStack form, BigInteger value) {
        if (!accepts(form)) return;
        addEmc(value);
        if (!form.isEmpty()) items.add(ItemInfo.fromStack(form));
    }

    /** Adds {@code mB} of a fluid at its {@link FluidEmc} value; a fluid with no value, or not accepted, is ignored. */
    public void addFluid(Fluid fluid, long mB) {
        if (mB <= 0 || !FluidEmc.hasValue(fluid) || !acceptsFluid(fluid)) return;
        fluids.merge(FluidEmc.source(fluid), mB, Long::sum);
    }

    /**
     * Adds every stack in the container this credit {@linkplain #accepts accepts} at full value and empties those
     * slots; anything else stays in the container.
     */
    public void addAndClear(Container container) {
        for (int i = 0; i < container.getContainerSize(); i++) {
            ItemStack stack = container.getItem(i);
            if (stack.isEmpty() || !accepts(stack)) continue;
            addItem(stack);
            container.setItem(i, ItemStack.EMPTY);
        }
    }

    /** The whole EMC collected, not counting fluids. */
    public BigInteger emc() {
        return emc;
    }

    /**
     * Credits everything collected to the world's balance, and discovers it. A learned-only credit holds nothing new
     * to discover; an unfiltered one ({@code MissedPrestige}'s ender chest conversion) can.
     */
    public void creditTo(MinecraftServer server) {
        WorldEmc.addEmc(server, emc);
        fluids.forEach((fluid, mB) -> WorldEmc.addFluidEmc(server, fluid, mB));
        Discovery.discoverAll(server, items.stream().map(ItemInfo::createStack).toList(), fluids.keySet());
    }

    @Override
    public String toString() {
        if (fluids.isEmpty()) return emc + " EMC";
        StringBuilder out = new StringBuilder().append(emc).append(" EMC and");
        fluids.forEach((fluid, mB) -> out.append(' ').append(mB).append(" mB of ").append(BuiltInRegistries.FLUID.getKey(fluid)));
        return out.toString();
    }
}
