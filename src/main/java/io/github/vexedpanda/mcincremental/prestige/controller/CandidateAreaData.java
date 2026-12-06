package io.github.vexedpanda.mcincremental.prestige.controller;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.IntStream;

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
 * a choice), and the candidate search's saved progress. Saved with the overworld, so a restart mid-choice or mid-search
 * keeps them.
 *
 * <p>Each group is {@link CandidateAreas#COUNT} slots, numbered through the groups in order; a slot is null until the
 * candidate search fills it ({@link CandidateSearch}).
 *
 * <p>NBT: {@code groups}, a list (in group order) of {@code {dimension: "minecraft:overworld", candidates: [{centre:
 * <chunk pos long>, radius: <int>, preview: {...}}], slots: [0, 2]}} ({@link CandidateArea#CODEC}): the filled slots'
 * candidates and their slot numbers ({@code slots} optional: older versions saved full groups, slots 0, 1, 2). Older
 * versions also saved {@code converted}, a list of player UUIDs, which is ignored. {@code parked} (same shape as {@code
 * groups}) and {@code parked_run} hold the candidates of a cancelled Prestige and the Run number they were offered in;
 * {@code searching} (same shape) the foreground search's candidates while it runs, shown or not; {@code search_ms} the
 * search time it has used, as the foreground counts it (gaps between ticks included), and {@code search_work_ms}
 * (optional, {@code search_ms} if absent) the time it has spent working, which the background counts.
 */
final class CandidateAreaData extends SavedData {
    private static final String NAME = McIncrementalPrestige.MODID + "_candidate_areas";
    private static final Factory<CandidateAreaData> FACTORY = new Factory<>(CandidateAreaData::new, CandidateAreaData::load, null);

    /** One dimension's filled slots, in slot order. */
    private record Group(ResourceKey<Level> dimension, List<CandidateArea> candidates, Optional<List<Integer>> slots) {
        static final Codec<Group> CODEC = RecordCodecBuilder.create(i -> i.group(
                Level.RESOURCE_KEY_CODEC.fieldOf("dimension").forGetter(Group::dimension),
                CandidateArea.CODEC.listOf().fieldOf("candidates").forGetter(Group::candidates),
                Codec.INT.listOf().optionalFieldOf("slots").forGetter(Group::slots))
                .apply(i, Group::new));

        static Group of(ResourceKey<Level> dimension, List<CandidateArea> slots) {
            List<CandidateArea> filled = new ArrayList<>();
            List<Integer> numbers = new ArrayList<>();
            for (int i = 0; i < slots.size(); i++) {
                if (slots.get(i) == null) continue;
                filled.add(slots.get(i));
                numbers.add(i);
            }
            return new Group(dimension, filled, Optional.of(numbers));
        }

        /** The group's slots, at least {@link CandidateAreas#COUNT}, null where unfilled. */
        List<CandidateArea> toSlots() {
            List<Integer> numbers = slots.orElseGet(() -> IntStream.range(0, candidates.size()).boxed().toList());
            int size = Math.max(CandidateAreas.COUNT, numbers.stream().mapToInt(n -> n + 1).max().orElse(0));
            List<CandidateArea> out = new ArrayList<>(Collections.nCopies(size, null));
            for (int i = 0; i < candidates.size() && i < numbers.size(); i++) out.set(numbers.get(i), candidates.get(i));
            return out;
        }
    }

    /**
     * The candidates per dimension, in group order: the slots players can choose (shown and settled, null until then).
     * Numbering runs through the groups in this order (1 first). Empty when no choice is pending; a row per offered
     * dimension, possibly with every slot null, while the search runs.
     */
    final Map<ResourceKey<Level>, List<CandidateArea>> groups = new LinkedHashMap<>();
    /**
     * The candidates of a cancelled Prestige, all that its search found, kept so the next Prestige in the same Run
     * offers them again; empty when there are none. Grouped like {@link #groups}.
     */
    final Map<ResourceKey<Level>, List<CandidateArea>> parked = new LinkedHashMap<>();
    /** The Run number {@link #parked} was offered in. */
    int parkedRun;
    /** Everything the foreground search has found while it runs, settled or not; empty otherwise. */
    final Map<ResourceKey<Level>, List<CandidateArea>> searching = new LinkedHashMap<>();
    /** The search time the search of {@link #searching} or {@link #parked} has used, in milliseconds. */
    long searchMillis;
    /** The time the same search has spent working (no gaps between ticks), in milliseconds. */
    long searchWorkMillis;

    static CandidateAreaData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(FACTORY, NAME);
    }

    /** Every slot on offer, numbered through the groups in order (index 0 is number 1), null where unfilled. */
    List<CandidateArea> numbered() {
        List<CandidateArea> all = new ArrayList<>();
        groups.values().forEach(all::addAll);
        return all;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        tag.put("groups", encode(groups));
        if (!parked.isEmpty()) {
            tag.put("parked", encode(parked));
            tag.putInt("parked_run", parkedRun);
        }
        if (!searching.isEmpty()) tag.put("searching", encode(searching));
        tag.putLong("search_ms", searchMillis);
        tag.putLong("search_work_ms", searchWorkMillis);
        return tag;
    }

    private static net.minecraft.nbt.Tag encode(Map<ResourceKey<Level>, List<CandidateArea>> groups) {
        List<Group> list = groups.entrySet().stream().map(e -> Group.of(e.getKey(), e.getValue())).toList();
        return Group.CODEC.listOf().encodeStart(NbtOps.INSTANCE, list).getOrThrow();
    }

    private static void decode(CompoundTag tag, String key, Map<ResourceKey<Level>, List<CandidateArea>> into) {
        if (tag.contains(key)) Group.CODEC.listOf().parse(NbtOps.INSTANCE, tag.get(key))
                .resultOrPartial(error -> McIncrementalPrestige.LOGGER.error("Unreadable Candidate areas ({}): {}", key, error))
                .ifPresent(list -> list.forEach(g -> into.put(g.dimension(), g.toSlots())));
    }

    private static CandidateAreaData load(CompoundTag tag, HolderLookup.Provider registries) {
        CandidateAreaData data = new CandidateAreaData();
        decode(tag, "groups", data.groups);
        decode(tag, "parked", data.parked);
        decode(tag, "searching", data.searching);
        data.parkedRun = tag.getInt("parked_run");
        data.searchMillis = tag.getLong("search_ms");
        data.searchWorkMillis = tag.contains("search_work_ms") ? tag.getLong("search_work_ms") : data.searchMillis;
        return data;
    }
}
