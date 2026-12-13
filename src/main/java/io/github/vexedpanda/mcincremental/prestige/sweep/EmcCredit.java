package io.github.vexedpanda.mcincremental.prestige.sweep;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import javax.annotation.Nullable;

import io.github.vexedpanda.mcincremental.prestige.discovery.Discovery;
import io.github.vexedpanda.mcincremental.prestige.emc.FluidEmc;
import io.github.vexedpanda.mcincremental.prestige.emc.ItemEmc;
import io.github.vexedpanda.mcincremental.prestige.emc.WorldEmc;
import moze_intel.projecte.api.ItemInfo;
import net.minecraft.core.NonNullList;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.BundleContents;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.material.Fluid;

/**
 * EMC owed to the world for things a Prestige takes away: whole EMC for items and blocks (ProjectE's value), and fluid
 * amounts, which {@link #creditTo} pays through {@link WorldEmc#addFluidEmc} so fractions of an EMC are kept exactly.
 * Collect everything first, then credit once; crediting also discovers every item and fluid collected (pack ADR-0009).
 *
 * <p>A {@linkplain #learnedOnly learned-only} credit (the Prestige sweep's) takes only what the world's Knowledge
 * already holds: {@link #addItem} and {@link #addFluid} ignore anything else, and callers use {@link #accepts} and
 * {@link #acceptsFluid} to leave it where it is. An unfiltered credit ({@code new EmcCredit()}) accepts everything.
 *
 * <p>Converting stacks ({@link #take}, {@link #addAndClear}) never destroys an item: a container item (a shulker box's
 * {@code container} contents, a bundle's {@code bundle_contents}, nested to any depth) is unpacked and each content
 * taken on its own, rather than trusting ProjectE's single value for the filled stack (which is 0 if any content is
 * worthless, and which Knowledge can't filter, as it keys on the empty container). Whatever can't be taken (unknown, or
 * worthless) is a leftover and stays where it is; a container holding leftovers stays too, holding only them, and is
 * credited at its own empty value only once it is empty. Server thread only.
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
     * Adds a stack's full EMC value (its ProjectE value times its count) as one item, without unpacking it; a stack with
     * no value, or one this credit doesn't {@linkplain #accepts accept}, adds nothing. For something already gone (a GT
     * recipe's consumed inputs); stacks still in the world go through {@link #take}, which never loses a leftover.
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
     * {@linkplain #take Takes} every stack in the container, leaving only the leftovers in its slots: unknown and
     * worthless items, and container items still holding some.
     */
    public void addAndClear(Container container) {
        for (int i = 0; i < container.getContainerSize(); i++) {
            ItemStack stack = container.getItem(i);
            if (stack.isEmpty()) continue;
            ItemStack left = take(stack);
            if (!ItemStack.matches(left, stack)) container.setItem(i, left);
        }
    }

    /**
     * Credits everything this credit can take from {@code stack} and returns the leftover that must stay where the stack
     * was (empty when all of it was taken); {@code stack} itself is not changed.
     *
     * <ul>
     *   <li>A stack this credit doesn't {@linkplain #accepts accept} is left whole.
     *   <li>A container item is unpacked: each content is taken the same way (recursively), and the container itself
     *       is credited at its own value (its contents left out) only once nothing is left in it. Otherwise the leftover
     *       is the container holding only what couldn't be taken, in the same slots.
     *   <li>Any other stack is credited at its full value ({@link ItemEmc#stackValue}), or left whole if that is 0:
     *       nothing is ever taken for nothing.
     * </ul>
     * Each item taken is recorded for Discovery on its own, contents included.
     */
    public ItemStack take(ItemStack stack) {
        return take(stack, BigInteger.ONE, true);
    }

    /** What {@link #take} would leave of {@code stack}, without crediting anything. */
    public ItemStack leftover(ItemStack stack) {
        return take(stack, BigInteger.ONE, false);
    }

    /**
     * @param times how many of {@code stack} there are per stack the caller holds (a content of a stack of several
     *     container items is there once per container item)
     * @param execute whether to credit; false only works out the leftover
     */
    private ItemStack take(ItemStack stack, BigInteger times, boolean execute) {
        if (stack.isEmpty()) return ItemStack.EMPTY;
        ItemStack empty = withoutContents(stack);
        if (!accepts(empty)) return stack.copy();
        List<ItemStack> contents = contents(stack);
        if (contents != null) {
            BigInteger each = times.multiply(BigInteger.valueOf(stack.getCount()));
            List<ItemStack> left = new ArrayList<>(contents.size());
            boolean leftovers = false;
            for (ItemStack content : contents) {
                ItemStack rest = take(content, each, execute);
                leftovers |= !rest.isEmpty();
                left.add(rest);
            }
            if (leftovers) return withContents(stack, left);
        }
        BigInteger value = ItemEmc.stackValue(empty);
        if (value.signum() <= 0) return empty;
        if (execute) {
            emc = emc.add(value.multiply(times));
            items.add(ItemInfo.fromStack(empty));
        }
        return ItemStack.EMPTY;
    }

    /** A container item's contents, one entry per slot (empty slots included); null if the stack holds no contents. */
    @Nullable
    private static List<ItemStack> contents(ItemStack stack) {
        ItemContainerContents container = stack.get(DataComponents.CONTAINER);
        if (container != null && container.nonEmptyStream().findAny().isPresent()) {
            NonNullList<ItemStack> slots = NonNullList.withSize(container.getSlots(), ItemStack.EMPTY);
            container.copyInto(slots);
            return slots;
        }
        BundleContents bundle = stack.get(DataComponents.BUNDLE_CONTENTS);
        if (bundle != null && !bundle.isEmpty()) return bundle.itemCopyStream().toList();
        return null;
    }

    /** A copy of the stack with its contents (if any) removed: the container item on its own. */
    private static ItemStack withoutContents(ItemStack stack) {
        ItemStack empty = stack.copy();
        empty.remove(DataComponents.CONTAINER);
        empty.remove(DataComponents.BUNDLE_CONTENTS);
        return empty;
    }

    /** A copy of the container stack holding {@code contents} (same slots) instead of what it held. */
    private static ItemStack withContents(ItemStack stack, List<ItemStack> contents) {
        ItemStack copy = stack.copy();
        if (copy.has(DataComponents.CONTAINER)) {
            copy.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(contents));
        } else {
            copy.set(DataComponents.BUNDLE_CONTENTS, new BundleContents(contents.stream().filter(s -> !s.isEmpty()).toList()));
        }
        return copy;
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
