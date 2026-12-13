package io.github.vexedpanda.mcincremental.prestige.sweep;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import javax.annotation.Nullable;

import io.github.vexedpanda.mcincremental.prestige.emc.FluidEmc;
import io.github.vexedpanda.mcincremental.prestige.emc.ItemEmc;
import io.github.vexedpanda.mcincremental.prestige.run.RunArea;
import io.github.vexedpanda.mcincremental.prestige.run.RunAreas;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.decoration.GlowItemFrame;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.vehicle.ContainerEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.material.FluidState;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidType;
import net.neoforged.neoforge.items.IItemHandler;

/**
 * The Prestige sweep (ADR-0007, mod {@code docs/prestige-sweep.md}): diffs the Run area against the world's Run
 * snapshot and turns everything the players placed or changed into EMC at full value, removing it. Untouched natural
 * blocks are kept, and a position whose Block is the same as at Run start counts as unchanged whatever its state (crop
 * age, fence connections, leaf distance, redstone power). Changes the world makes by itself ({@link NaturalChanges}) count
 * as unchanged too, so they are not credited.
 *
 * <p>Only what the world's Knowledge already holds is swept ({@link EmcCredit#learnedOnly}): anything a player held is
 * known (pickup, the inventory scan), so an unknown block, item, fluid or entity was never the players' and is left
 * exactly where it is, uncredited. The sweep therefore never discovers anything. Server thread only.
 */
public final class PrestigeSweep {
    /** No neighbour updates (no cascades, no popping attached blocks) and no drops. */
    private static final int REMOVE_FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;

    private PrestigeSweep() {}

    /**
     * Sweeps the Run area the world's snapshot is of, in its Run dimension, then discards the snapshot, so a Run is swept at most once. Does
     * nothing when there is no snapshot. Doesn't credit anything: the caller credits the returned {@link EmcCredit}.
     *
     * <p>Runs in phases, each finishing before the next starts, so a multiblock is credited whole: nothing is removed
     * (which could drop, void or break-trigger a neighbour's contents) until every inventory has been drained.
     * <ol>
     *   <li>collect: every position whose Block differs from the snapshot, other than by a natural change, and which of
     *       them are known: a block whose item form is in Knowledge, or a known fluid source with EMC (an unknown block
     *       or fluid is left alone, block entity and all);
     *   <li>drain: every block entity's item and fluid handlers in the swept area, changed or not, and the handlers of
     *       changed blocks with no block entity (a lava cauldron), taking only what the credit takes (known, valued
     *       items, container items unpacked: {@link EmcCredit#take}); a known changed block still holding a leftover
     *       (an unknown or worthless item, or unknown contents with EMC) is kept, so nothing is destroyed;
     *   <li>value: every known changed position with EMC, a block entity or a known fluid source with EMC;
     *   <li>remove: those positions, with no drops and no neighbour updates;
     *   <li>fluid sources: known changed positions still holding a known valued fluid source (e.g. leaked into the
     *       margin);
     *   <li>entities: known dropped items, and known value-holding entities that weren't there at Run start (kept if
     *       they still hold a leftover).
     * </ol>
     *
     * @return the EMC value of everything swept, items and fluids
     */
    public static EmcCredit sweep(MinecraftServer server) {
        EmcCredit credit = EmcCredit.learnedOnly(server);
        RunSnapshotData snapshot = RunSnapshotData.get(server);
        RunArea area = snapshot.area;
        if (area == null) return credit;
        // The snapshot's own dimension, which is the old Run's: leftovers in other dimensions aren't swept.
        ServerLevel level = RunAreas.level(server, area);

        List<BlockPos> changed = changedPositions(level, snapshot, area);
        Set<BlockPos> known = new HashSet<>();
        for (BlockPos pos : changed) {
            if (isKnown(level, pos, credit)) known.add(pos);
        }
        Set<BlockPos> holdingUnknown = new HashSet<>();
        for (BlockEntity blockEntity : blockEntities(level, snapshot, area)) {
            BlockPos pos = blockEntity.getBlockPos();
            if (SweptContents.drain(level, pos, blockEntity, known.contains(pos), credit)) holdingUnknown.add(pos);
        }
        for (BlockPos pos : changed) {
            if (level.getBlockEntity(pos) == null && SweptContents.drain(level, pos, null, known.contains(pos), credit)) {
                holdingUnknown.add(pos);
            }
        }
        known.removeAll(holdingUnknown);
        List<BlockPos> swept = new ArrayList<>();
        for (BlockPos pos : changed) {
            if (!known.contains(pos)) continue;
            BlockState state = level.getBlockState(pos);
            BlockEntity blockEntity = level.getBlockEntity(pos);
            ItemStack form = form(level, pos, state);
            BigInteger value = form.isEmpty() ? BigInteger.ZERO : value(level, pos, state, blockEntity);
            FluidState fluid = state.getFluidState();
            boolean valuedSource = fluid.isSource() && FluidEmc.hasValue(fluid.getType());
            if (value.signum() <= 0 && blockEntity == null && !valuedSource) continue;
            credit.addItem(form, value);
            if (valuedSource) credit.addFluid(fluid.getType(), FluidType.BUCKET_VOLUME);
            swept.add(pos);
        }
        for (BlockPos pos : swept) remove(level, pos);
        sweepFluidSources(level, changed, holdingUnknown, credit);
        sweepEntities(level, snapshot, area, credit);
        snapshot.clear();
        return credit;
    }

    /**
     * Whether the sweep may take the changed position: its block's item form is in Knowledge, or, for a block with no
     * item form (a fluid block), it holds a known fluid source with EMC. A position holding an unknown fluid source with
     * EMC is never known, whatever the block.
     */
    private static boolean isKnown(ServerLevel level, BlockPos pos, EmcCredit credit) {
        BlockState state = level.getBlockState(pos);
        FluidState fluid = state.getFluidState();
        boolean valuedSource = fluid.isSource() && FluidEmc.hasValue(fluid.getType());
        if (valuedSource && !credit.acceptsFluid(fluid.getType())) return false;
        ItemStack form = form(level, pos, state);
        return form.isEmpty() ? valuedSource : credit.accepts(form);
    }

    /** A block's item form: its item, else its pick-block stack (a lava cauldron's is a cauldron); empty if it has none. */
    private static ItemStack form(ServerLevel level, BlockPos pos, BlockState state) {
        ItemStack form = new ItemStack(state.getBlock().asItem());
        return form.isEmpty() ? state.getBlock().getCloneItemStack(level, pos, state) : form;
    }

    /** Every block entity in the swept chunks, in any order; a copy, so removing them while iterating is safe. */
    private static List<BlockEntity> blockEntities(ServerLevel level, RunSnapshotData snapshot, RunArea area) {
        List<BlockEntity> found = new ArrayList<>();
        int radius = sweptRadius(snapshot, area);
        ChunkPos centre = area.centre();
        for (int cx = centre.x - radius; cx <= centre.x + radius; cx++) {
            for (int cz = centre.z - radius; cz <= centre.z + radius; cz++) {
                if (!snapshot.chunks.containsKey(ChunkPos.asLong(cx, cz))) continue;
                found.addAll(level.getChunk(cx, cz).getBlockEntities().values());
            }
        }
        return found;
    }

    private static int sweptRadius(RunSnapshotData snapshot, RunArea area) {
        return area.radiusChunks() + snapshot.marginChunks;
    }

    /**
     * Credits and removes the known changed positions ({@link #isKnown}) still holding a fluid source with an EMC value
     * ({@link FluidEmc}), such as lava leaked into the margin. Runs after the remove phase, reading the live world, so a
     * position an earlier phase already swept (now air) is never credited twice. The value phase already takes every
     * changed valued source it sees, so this only catches a source that appeared since (a neighbour's removal can't
     * create one: removal sends no updates). Blocks kept for their unknown contents stay. A source block is 1000 mB.
     */
    private static void sweepFluidSources(ServerLevel level, List<BlockPos> changed, Set<BlockPos> holdingUnknown,
                                          EmcCredit credit) {
        for (BlockPos pos : changed) {
            FluidState fluid = level.getFluidState(pos);
            if (!fluid.isSource() || !FluidEmc.hasValue(fluid.getType())) continue;
            if (holdingUnknown.contains(pos) || !isKnown(level, pos, credit)) continue;
            credit.addFluid(fluid.getType(), FluidType.BUCKET_VOLUME);
            remove(level, pos);
        }
    }

    /**
     * Credits and removes entities in the swept chunks (entities phase, #31): every dropped item, whenever it appeared,
     * and every other entity holding value (item form plus contents) whose item form {@code credit} accepts and that
     * wasn't there at Run start, such as a chest minecart, item frame or armor stand placed during the Run. What
     * {@code credit} won't {@linkplain EmcCredit#take take} is a leftover and stays: an unknown dropped item (a mob's drop,
     * a drowned's trident) or a worthless one is left alone, and so is what's left of a dropped container item. An
     * entity is emptied of what the credit takes, then removed and credited at its item form only if nothing is left in
     * it and its form is worth something; otherwise it is kept, holding its leftovers, as a block is.
     */
    private static void sweepEntities(ServerLevel level, RunSnapshotData snapshot, RunArea area, EmcCredit credit) {
        // Entities are only seen in accessible chunks: hold the swept chunks ticking while collecting them.
        List<Entity> inBox = RunSnapshots.whileTicking(level, area.centre(), area.radiusChunks() + snapshot.marginChunks, () -> {
            List<Entity> found = new ArrayList<>();
            for (Entity entity : level.getAllEntities()) {
                if (area.containsChunk(entity.chunkPosition(), snapshot.marginChunks)) found.add(entity);
            }
            return found;
        });
        for (Entity entity : inBox) {
            if (entity.isRemoved()) continue;
            if (entity instanceof ItemEntity item) {
                ItemStack left = credit.take(item.getItem());
                if (left.isEmpty()) {
                    entity.discard();
                } else if (!ItemStack.matches(left, item.getItem())) {
                    item.setItem(left);
                }
                continue;
            }
            if (snapshot.entities.contains(entity.getUUID()) || !isSweepable(entity)) continue;
            ItemStack form = form(entity);
            if (!credit.accepts(form)) continue;
            boolean formValued = ItemEmc.stackValue(form).signum() > 0;
            if (!formValued && !holdsTakeable(entity, credit)) continue;
            if (drain(entity, credit) || !formValued) continue;
            // Discarding a container entity spills its contents: it is empty now, but make sure.
            if (entity instanceof Container container) container.clearContent();
            credit.addItem(form);
            entity.discard();
        }
    }

    /** Whether the entity holds anything {@code credit} would take (part of). */
    private static boolean holdsTakeable(Entity entity, EmcCredit credit) {
        for (ItemStack stack : contents(entity)) {
            if (!stack.isEmpty() && !ItemStack.matches(credit.leftover(stack), stack)) return true;
        }
        return false;
    }

    /**
     * Takes what {@code credit} will of everything the entity holds, leaving the leftovers in place.
     *
     * @return whether the entity still holds a leftover, so it must be kept
     */
    private static boolean drain(Entity entity, EmcCredit credit) {
        if (entity instanceof ItemFrame frame) {
            ItemStack left = credit.take(frame.getItem());
            if (!ItemStack.matches(left, frame.getItem())) frame.setItem(left, false);
            return !left.isEmpty();
        }
        if (entity instanceof Container container) {
            credit.addAndClear(container);
            return !container.isEmpty();
        }
        if (entity instanceof ArmorStand stand) {
            boolean leftovers = false;
            for (EquipmentSlot slot : EquipmentSlot.values()) {
                ItemStack held = stand.getItemBySlot(slot);
                ItemStack left = credit.take(held);
                if (!ItemStack.matches(left, held)) stand.setItemSlot(slot, left);
                leftovers |= !left.isEmpty();
            }
            return leftovers;
        }
        IItemHandler items = entity.getCapability(Capabilities.ItemHandler.ENTITY);
        if (items == null) return false;
        for (int slot = 0; slot < items.getSlots(); slot++) SweptContents.drainSlot(items, slot, credit);
        return SweptContents.holdsLeftovers(items, credit);
    }

    /** Everything the entity holds, in the places {@link #drain} reads. */
    private static List<ItemStack> contents(Entity entity) {
        List<ItemStack> held = new ArrayList<>();
        if (entity instanceof ItemFrame frame) {
            held.add(frame.getItem());
        } else if (entity instanceof Container container) {
            for (int slot = 0; slot < container.getContainerSize(); slot++) held.add(container.getItem(slot));
        } else if (entity instanceof ArmorStand stand) {
            for (EquipmentSlot slot : EquipmentSlot.values()) held.add(stand.getItemBySlot(slot));
        } else {
            IItemHandler items = entity.getCapability(Capabilities.ItemHandler.ENTITY);
            if (items != null) {
                for (int slot = 0; slot < items.getSlots(); slot++) held.add(items.getStackInSlot(slot));
            }
        }
        return held;
    }

    /**
     * Whether a non-item entity may be swept: not a player or mob (an armor stand is a decoration), and not a container
     * entity with an unrolled loot table (reading or removing it would roll the loot).
     */
    private static boolean isSweepable(Entity entity) {
        if (entity instanceof LivingEntity && !(entity instanceof ArmorStand)) return false;
        return !(entity instanceof ContainerEntity container && container.getLootTable() != null);
    }

    /** An entity's item form; empty if it has none. */
    private static ItemStack form(Entity entity) {
        // An item frame's pick result is its framed item when it has one.
        if (entity instanceof ItemFrame frame) return new ItemStack(frame instanceof GlowItemFrame ? Items.GLOW_ITEM_FRAME : Items.ITEM_FRAME);
        ItemStack form = entity.getPickResult();
        return form == null ? ItemStack.EMPTY : form;
    }

    /**
     * Removes a block without drops or neighbour updates. The block entity goes first, so containers can't spill their
     * (already drained) contents in {@code onRemove}.
     */
    private static void remove(ServerLevel level, BlockPos pos) {
        level.removeBlockEntity(pos);
        level.setBlock(pos, Blocks.AIR.defaultBlockState(), REMOVE_FLAGS);
    }

    /**
     * Every non-air position whose Block differs from the snapshot's, in the swept chunks, except changes the world
     * makes by itself ({@link NaturalChanges}: grass spreading, snow, mushrooms, lava meeting water).
     */
    private static List<BlockPos> changedPositions(ServerLevel level, RunSnapshotData snapshot, RunArea area) {
        List<BlockPos> changed = new ArrayList<>();
        int radius = sweptRadius(snapshot, area);
        ChunkPos centre = area.centre();
        for (int cx = centre.x - radius; cx <= centre.x + radius; cx++) {
            for (int cz = centre.z - radius; cz <= centre.z + radius; cz++) {
                PalettedContainer<BlockState>[] was = snapshot.chunks.get(ChunkPos.asLong(cx, cz));
                if (was == null) continue;
                LevelChunk chunk = level.getChunk(cx, cz);
                LevelChunkSection[] sections = chunk.getSections();
                for (int i = 0; i < sections.length; i++) {
                    int sectionY = level.getMinSection() + i;
                    int snapshotIndex = sectionY - snapshot.minSection;
                    if (snapshotIndex < 0 || snapshotIndex >= was.length) continue;
                    LevelChunkSection live = sections[i];
                    if (live.hasOnlyAir()) continue; // nothing to sweep: whatever was there is gone
                    PalettedContainer<BlockState> old = was[snapshotIndex];
                    for (int y = 0; y < 16; y++) {
                        for (int z = 0; z < 16; z++) {
                            for (int x = 0; x < 16; x++) {
                                BlockState now = live.getBlockState(x, y, z);
                                if (now.isAir()) continue;
                                BlockState then = old.get(x, y, z);
                                if (now.getBlock() == then.getBlock() || NaturalChanges.isNatural(then, now)) continue;
                                changed.add(new BlockPos(SectionPos.sectionToBlockCoord(cx, x),
                                        SectionPos.sectionToBlockCoord(sectionY, y), SectionPos.sectionToBlockCoord(cz, z)));
                            }
                        }
                    }
                }
            }
        }
        return changed;
    }

    /**
     * A block's full EMC value through ProjectE: its item form first (which includes values set on the item, e.g.
     * hand-made GT EMC), then its pick-block stack, then its drops.
     */
    static BigInteger value(ServerLevel level, BlockPos pos, BlockState state, @Nullable BlockEntity blockEntity) {
        BigInteger value = ItemEmc.stackValue(new ItemStack(state.getBlock().asItem()));
        if (value.signum() > 0) return value;
        value = ItemEmc.stackValue(state.getBlock().getCloneItemStack(level, pos, state));
        if (value.signum() > 0) return value;
        BigInteger drops = BigInteger.ZERO;
        for (ItemStack drop : Block.getDrops(state, level, pos, blockEntity)) drops = drops.add(ItemEmc.stackValue(drop));
        return drops;
    }
}
