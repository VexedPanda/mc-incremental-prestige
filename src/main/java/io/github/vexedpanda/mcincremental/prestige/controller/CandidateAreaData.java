package io.github.vexedpanda.mcincremental.prestige.controller;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.SavedData;

/**
 * The world's choosing state: the Candidate areas offered by the pending Prestige, grouped by dimension (none outside
 * a choice). Saved with the overworld, so a restart mid-choice keeps them.
 *
 * <p>NBT: {@code groups}, a list (in group order) of {@code {dimension: "minecraft:overworld", candidates: [{centre:
 * <chunk pos long>, radius: <int>, preview: {...}}]}} ({@link CandidateArea#CODEC}). Older versions also saved
 * {@code converted}, a list of player UUIDs, which is ignored. {@code parked} (same shape as {@code groups}) and {@code
 * parked_run} hold the candidates of a cancelled Prestige and the Run number they were offered in.
 */
final class CandidateAreaData extends SavedData {
    private static final String NAME = McIncrementalPrestige.MODID + "_candidate_areas";
    private static final Factory<CandidateAreaData> FACTORY = new Factory<>(CandidateAreaData::new, CandidateAreaData::load, null);

    /** One dimension's candidates, in the order they are numbered. */
    private record Group(ResourceKey<Level> dimension, List<CandidateArea> candidates) {
        static final Codec<Group> CODEC = RecordCodecBuilder.create(i -> i.group(
                Level.RESOURCE_KEY_CODEC.fieldOf("dimension").forGetter(Group::dimension),
                CandidateArea.CODEC.listOf().fieldOf("candidates").forGetter(Group::candidates))
                .apply(i, Group::new));
    }

    /**
     * The candidates per dimension, in group order; numbering runs through the groups in this order (1 first). Empty
     * when no choice is pending.
     */
    final Map<ResourceKey<Level>, List<CandidateArea>> groups = new LinkedHashMap<>();
    /**
     * The candidates of a cancelled Prestige, kept so the next Prestige in the same Run offers them again; empty when
     * there are none. Grouped like {@link #groups}.
     */
    final Map<ResourceKey<Level>, List<CandidateArea>> parked = new LinkedHashMap<>();
    /** The Run number {@link #parked} was offered in. */
    int parkedRun;

    static CandidateAreaData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(FACTORY, NAME);
    }

    /** Every candidate on offer, numbered through the groups in order. */
    List<CandidateArea> numbered() {
        List<CandidateArea> all = new ArrayList<>();
        groups.values().forEach(all::addAll);
        return all;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        List<Group> list = groups.entrySet().stream().map(e -> new Group(e.getKey(), e.getValue())).toList();
        tag.put("groups", Group.CODEC.listOf().encodeStart(NbtOps.INSTANCE, list).getOrThrow());
        if (!parked.isEmpty()) {
            List<Group> parkedList = parked.entrySet().stream().map(e -> new Group(e.getKey(), e.getValue())).toList();
            tag.put("parked", Group.CODEC.listOf().encodeStart(NbtOps.INSTANCE, parkedList).getOrThrow());
            tag.putInt("parked_run", parkedRun);
        }
        return tag;
    }

    private static CandidateAreaData load(CompoundTag tag, HolderLookup.Provider registries) {
        CandidateAreaData data = new CandidateAreaData();
        if (tag.contains("groups")) Group.CODEC.listOf().parse(NbtOps.INSTANCE, tag.get("groups"))
                .resultOrPartial(error -> McIncrementalPrestige.LOGGER.error("Unreadable Candidate areas: {}", error))
                .ifPresent(list -> list.forEach(g -> data.groups.put(g.dimension(), List.copyOf(g.candidates()))));
        if (tag.contains("parked")) Group.CODEC.listOf().parse(NbtOps.INSTANCE, tag.get("parked"))
                .resultOrPartial(error -> McIncrementalPrestige.LOGGER.error("Unreadable parked Candidate areas: {}", error))
                .ifPresent(list -> list.forEach(g -> data.parked.put(g.dimension(), List.copyOf(g.candidates()))));
        data.parkedRun = tag.getInt("parked_run");
        return data;
    }
}
