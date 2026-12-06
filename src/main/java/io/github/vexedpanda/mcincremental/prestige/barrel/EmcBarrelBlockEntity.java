package io.github.vexedpanda.mcincremental.prestige.barrel;

import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import io.github.vexedpanda.mcincremental.prestige.emc.FluidEmc;
import io.github.vexedpanda.mcincremental.prestige.emc.ItemEmc;
import io.github.vexedpanda.mcincremental.prestige.emc.WorldEmc;
import io.github.vexedpanda.mcincremental.prestige.intake.EmcIntakeBlockEntity;
import moze_intel.projecte.api.ItemInfo;
import moze_intel.projecte.api.proxy.IEMCProxy;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.ItemHandlerHelper;
import org.jetbrains.annotations.Nullable;

/**
 * An EMC barrel: linked to the world's EMC balance and Knowledge (ADR-0004, no owner), configured to hand out one
 * learned item or one learned (or free) fluid (configuring one clears the other). It only outputs; the EMC intake is
 * the way in.
 * It stores no items, fluid or EMC itself; the capabilities registered in {@link EmcBarrels} do all the work against
 * {@link WorldEmc}, so it works with no player online. Besides being drained by pipes and machines, it pushes its output
 * into its neighbours every {@link #PUSH_INTERVAL_TICKS} ticks ({@link #pushToNeighbours()}), like a GT machine's
 * auto-output, since GT pipes and machines don't pull.
 */
public class EmcBarrelBlockEntity extends BlockEntity {
    /**
     * How often, in ticks, the barrel pushes its output into its neighbours. Each push sends up to a stack of the item
     * (or as much of the fluid as the neighbour takes) per side, so 4 ticks moves up to 5 stacks a second per side.
     */
    public static final int PUSH_INTERVAL_TICKS = 4;
    private static final String ITEM_KEY = "item";
    private static final String FLUID_KEY = "fluid";

    private final EmcBarrelItemHandler itemHandler = new EmcBarrelItemHandler(this);
    private final EmcBarrelFluidHandler fluidHandler = new EmcBarrelFluidHandler(this);
    /** The configured item (persistent components only, as Knowledge holds it), or null when unconfigured. */
    private @Nullable ItemInfo item;
    /** The configured fluid (a source fluid), or null. */
    private @Nullable Fluid fluid;

    public EmcBarrelBlockEntity(BlockPos pos, BlockState state) {
        super(EmcBarrels.BLOCK_ENTITY.get(), pos, state);
    }

    /** The item handler pipes and machines use; see {@link EmcBarrelItemHandler}. */
    public IItemHandler itemHandler() {
        return itemHandler;
    }

    /** The fluid handler pipes and machines use; see {@link EmcBarrelFluidHandler}. */
    public IFluidHandler fluidHandler() {
        return fluidHandler;
    }

    /** The configured item, or null. */
    public @Nullable ItemInfo configuredItem() {
        return item;
    }

    /**
     * Configures the barrel to hand out {@code stack}'s item, if the world knows it and it has an EMC value.
     *
     * @return whether the barrel is now configured to it
     */
    public boolean configure(ItemStack stack) {
        MinecraftServer server = server();
        if (server == null || stack.isEmpty() || !IEMCProxy.INSTANCE.hasValue(stack) || !WorldEmc.knows(server, stack)) {
            return false;
        }
        item = IEMCProxy.INSTANCE.getPersistentInfo(ItemInfo.fromStack(stack));
        fluid = null;
        setChanged();
        return true;
    }

    /** The configured fluid, or null. */
    public @Nullable Fluid configuredFluid() {
        return fluid;
    }

    /**
     * Configures the barrel to hand out {@code fluid} (its source), if the world knows it and it has an EMC value
     * ({@link FluidEmc}), or if it is a free fluid ({@link FluidEmc#isFree}, such as water), which needs no Knowledge:
     * it can't be discovered, since the EMC intake refuses it.
     *
     * @return whether the barrel is now configured to it
     */
    public boolean configureFluid(Fluid fluid) {
        MinecraftServer server = server();
        if (server == null) return false;
        if (!FluidEmc.isFree(fluid) && !(FluidEmc.hasValue(fluid) && WorldEmc.knowsFluid(server, fluid))) return false;
        this.fluid = FluidEmc.source(fluid);
        item = null;
        setChanged();
        return true;
    }

    /** Every {@link #PUSH_INTERVAL_TICKS} ticks, pushes the barrel's output into its neighbours. */
    static void serverTick(Level level, BlockPos pos, BlockState state, EmcBarrelBlockEntity barrel) {
        if (level.getGameTime() % PUSH_INTERVAL_TICKS == 0) barrel.pushToNeighbours();
    }

    /**
     * Pushes the configured output into the block on each side: as much of the configured fluid as the neighbour's
     * fluid handler takes, or up to a stack of the configured item into its item handler, as far as the world balance
     * pays. It goes through the barrel's own handlers, so the EMC debited is exactly what a pipe draining the barrel
     * would pay. Never pushes into another EMC barrel or an EMC intake (it would only churn EMC), and skips unloaded
     * neighbours. Does nothing when unconfigured or on the client.
     */
    public void pushToNeighbours() {
        if (level == null || server() == null || (item == null && fluid == null)) return;
        for (Direction side : Direction.values()) {
            BlockPos neighbour = worldPosition.relative(side);
            if (!level.isLoaded(neighbour)) continue;
            BlockEntity other = level.getBlockEntity(neighbour);
            if (other instanceof EmcBarrelBlockEntity || other instanceof EmcIntakeBlockEntity) continue;
            if (fluid != null) {
                IFluidHandler target = level.getCapability(Capabilities.FluidHandler.BLOCK, neighbour, side.getOpposite());
                if (target != null) pushFluid(target);
            } else {
                IItemHandler target = level.getCapability(Capabilities.ItemHandler.BLOCK, neighbour, side.getOpposite());
                if (target != null) pushItem(target);
            }
        }
    }

    private void pushFluid(IFluidHandler target) {
        FluidStack offered = fluidHandler.drain(Integer.MAX_VALUE, FluidAction.SIMULATE);
        if (offered.isEmpty()) return;
        int accepted = target.fill(offered, FluidAction.SIMULATE);
        if (accepted <= 0) return;
        FluidStack drained = fluidHandler.drain(accepted, FluidAction.EXECUTE);
        if (drained.isEmpty()) return;
        int filled = target.fill(drained, FluidAction.EXECUTE);
        // A neighbour that takes less than it promised: refund the rest, so no EMC is lost.
        if (filled < drained.getAmount()) WorldEmc.addFluidEmc(server(), drained.getFluid(), drained.getAmount() - filled);
    }

    private void pushItem(IItemHandler target) {
        ItemStack offered = itemHandler.extractItem(0, Integer.MAX_VALUE, true);
        if (offered.isEmpty()) return;
        int accepted = offered.getCount() - ItemHandlerHelper.insertItemStacked(target, offered, true).getCount();
        if (accepted <= 0) return;
        ItemStack extracted = itemHandler.extractItem(0, accepted, false);
        if (extracted.isEmpty()) return;
        ItemStack rest = ItemHandlerHelper.insertItemStacked(target, extracted, false);
        // A neighbour that takes less than it promised: refund the rest, so no EMC is lost.
        if (!rest.isEmpty()) WorldEmc.addEmc(server(), ItemEmc.stackValue(rest));
    }

    /** The server whose world balance this barrel uses; null on the client or before the barrel is in a level. */
    @Nullable MinecraftServer server() {
        return level == null || level.isClientSide() ? null : level.getServer();
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        if (fluid != null) tag.putString(FLUID_KEY, BuiltInRegistries.FLUID.getKey(fluid).toString());
        if (item == null) return;
        ItemInfo.CODEC.encodeStart(RegistryOps.create(NbtOps.INSTANCE, registries), item)
                .resultOrPartial(e -> McIncrementalPrestige.LOGGER.error("Can't save EMC barrel item: {}", e))
                .ifPresent(t -> tag.put(ITEM_KEY, t));
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        item = null;
        fluid = null;
        if (tag.contains(FLUID_KEY)) {
            ResourceLocation id = ResourceLocation.tryParse(tag.getString(FLUID_KEY));
            fluid = id == null ? null : BuiltInRegistries.FLUID.getOptional(id).filter(f -> f != Fluids.EMPTY).orElse(null);
        }
        if (!tag.contains(ITEM_KEY)) return;
        ItemInfo.CODEC.parse(RegistryOps.create(NbtOps.INSTANCE, registries), tag.get(ITEM_KEY))
                .resultOrPartial(e -> McIncrementalPrestige.LOGGER.error("Can't load EMC barrel item: {}", e))
                .ifPresent(info -> item = info);
    }
}
