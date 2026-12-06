package io.github.vexedpanda.mcincremental.prestige.run;

import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;

import net.minecraft.core.HolderSet;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.structure.Structure;

/**
 * What a search for Candidate areas in one Run dimension works from: the dimension, the random it picks with, and the
 * areas already tried for this choice ({@code alsoTaken}), which new areas keep their distance from as well as from
 * the dimension's earlier Run areas. {@code alsoTaken} may be a live list: each pick copies it when it starts.
 *
 * <p>Areas are spaced from the dimension's earlier Run areas only, placed around its last one (or, before its first,
 * around the point matching the world's last Overworld Run area, {@link CandidatePlacement#origin}), and skip the
 * dimension's unsuitable centres ({@link RunDimensionRules#unsuitable}: ocean in the Overworld if {@link
 * RunAreaConfig#AVOID_OCEANS} is on, a lava sea in the Nether, too little land in the End). End areas also never reach
 * the main island ({@link EndRules#isOnEndMainIsland}), a rule never dropped. Picking {@code a} then {@code b} areas,
 * with the first {@code a} in {@code alsoTaken} the second time, gives the same areas as picking {@code a + b} at once.
 */
public record RunAreaSearch(MinecraftServer server, ResourceKey<Level> dimension, RandomSource random,
        List<RunArea> alsoTaken) {
    /** Picks {@code count} Candidate areas by the dimension's rules. Records and moves nothing. */
    public List<RunArea> candidates(int count) {
        return candidates(count, unsuitable());
    }

    /** {@link #candidates(int)} with the centre check given: areas whose centre chunk is {@code unsuitable} are re-picked. */
    public List<RunArea> candidates(int count, Predicate<ChunkPos> unsuitable) {
        CandidatePicker picker = new CandidatePicker(new CandidatePlacement(this), count, unsuitable, random);
        picker.advance(() -> false);
        return picker.picked();
    }

    /**
     * {@link #candidates(int)} keeping only the distance rules: no ocean, lava-sea or land check (the End's main
     * island stays excluded). For the candidate search once its budget is spent.
     */
    public List<RunArea> plainCandidates(int count) {
        return candidates(count, c -> false);
    }

    /**
     * A resumable {@link #candidates(int)}: picks the same areas with the same random draws, but can stop between
     * attempts and go on later ({@link CandidatePicker#advance}), so the candidate search's background can spread one
     * pick over several short steps.
     */
    public CandidatePicker picker(int count) {
        return new CandidatePicker(new CandidatePlacement(this), count, unsuitable(), random);
    }

    /** {@link #picker} keeping only the distance rules, as {@link #plainCandidates}. */
    public CandidatePicker plainPicker(int count) {
        return new CandidatePicker(new CandidatePlacement(this), count, c -> false, random);
    }

    /** One Candidate area holding the start of one of {@code structures}: {@link StructureSearch#nearStructure}. */
    public Optional<RunArea> nearStructure(HolderSet<Structure> structures) {
        return StructureSearch.nearStructure(this, structures);
    }

    /** The level of the dimension; the overworld if it doesn't exist. */
    ServerLevel level() {
        return RunAreas.level(server, dimension);
    }

    /** The dimension's centre check, read now. */
    private Predicate<ChunkPos> unsuitable() {
        ServerLevel level = level();
        return RunDimensionRules.of(level).unsuitable(level);
    }
}
