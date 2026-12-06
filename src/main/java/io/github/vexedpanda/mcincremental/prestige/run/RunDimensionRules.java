package io.github.vexedpanda.mcincremental.prestige.run;

import java.util.Optional;
import java.util.function.Predicate;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.resources.ResourceKey;

/**
 * One Run dimension's rules for its Run areas: which Candidate area centres to re-pick ({@link #unsuitable}), which
 * areas never to pick ({@link #forbidden}), where its first areas are placed around ({@link #firstOrigin}), how its
 * spawn point is found ({@link #spawnFeet}, {@link #fallbackSpawn}), whether its Runs use the world spawn ({@link
 * #usesWorldSpawn}) and which structure its candidates lean towards ({@link #structureBias}).
 *
 * <p>The Overworld, the Nether and the End each have their own ({@link OverworldRules}, {@link NetherRules}, {@link
 * EndRules}); any other (modded) dimension gets these defaults: no centre check, no hard rule, no world spawn, and a
 * spawn found by its dimension type (below the ceiling if it has one, else on the surface). The ceiling choice is the
 * dimension type's, not the dimension's: the Nether's spawn search uses it too.
 */
public abstract class RunDimensionRules {
    /** A modded Run dimension's rules: the defaults. */
    private static final RunDimensionRules OTHER = new RunDimensionRules() {};

    RunDimensionRules() {}

    /** The rules of {@code level}'s dimension (the level as resolved, so the overworld for a missing dimension). */
    public static RunDimensionRules of(ServerLevel level) {
        if (level.dimension().equals(Level.OVERWORLD)) return OverworldRules.INSTANCE;
        if (level.dimension().equals(Level.NETHER)) return NetherRules.INSTANCE;
        if (level.dimension().equals(Level.END)) return EndRules.INSTANCE;
        return OTHER;
    }

    /**
     * Whether the area meets its dimension's rules for Candidate areas: the hard rule ({@link #forbidden}: the End's
     * main island) and the centre check ({@link #unsuitable}: ocean, lava sea, too little land). False for an area a
     * fallback picked without them.
     */
    public static boolean meetsRules(MinecraftServer server, RunArea area) {
        ServerLevel level = RunAreas.level(server, area);
        RunDimensionRules rules = of(level);
        return !rules.forbidden(area) && !rules.unsuitable(level).test(area.centre());
    }

    /**
     * The dimension's rule for centres to re-pick, or none: dropped by the pick's fallback and the candidate search's
     * timeout. Reads its settings when called.
     */
    public Predicate<ChunkPos> unsuitable(ServerLevel level) {
        return c -> false;
    }

    /** The dimension's hard rule for areas, never dropped (unlike {@link #unsuitable}). */
    public boolean forbidden(RunArea area) {
        return false;
    }

    /**
     * Where the dimension's first areas are placed around, given the point matching the world's last Overworld Run
     * area (or the overworld world spawn), already divided by the coordinate scale.
     */
    ChunkPos firstOrigin(ChunkPos matching) {
        return matching;
    }

    /**
     * The feet spot of the column at {@code x, z} the spawn search tries, or null if it has none: under a ceiling the
     * highest safe spot below it, otherwise the surface.
     */
    BlockPos spawnFeet(ServerLevel level, int x, int z) {
        return level.dimensionType().hasCeiling() ? SpawnSearch.belowCeiling(level, x, z) : SpawnSearch.surface(level, x, z);
    }

    /**
     * Makes the area's middle column safe when no column is: under a ceiling a 3x3 netherrack platform at mid height,
     * otherwise a stone block to stand on at the surface, each with air above. @return the feet spot
     */
    BlockPos fallbackSpawn(ServerLevel level, int mx, int mz) {
        if (level.dimensionType().hasCeiling()) return SpawnSearch.ceilingPlatform(level, mx, mz);
        BlockPos feet = SpawnSearch.surface(level, mx, mz);
        level.setBlockAndUpdate(feet.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(feet, Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(feet.above(), Blocks.AIR.defaultBlockState());
        return feet;
    }

    /**
     * Whether the dimension's Runs move the world spawn to their spawn point and respawn players there (the
     * Overworld); otherwise the world spawn stays and each player's respawn point is forced to the spawn point.
     */
    public boolean usesWorldSpawn() {
        return false;
    }

    /** The structure the dimension's candidates lean towards, when the Knowledge calls for it; none by default. */
    public Optional<ResourceKey<Structure>> structureBias() {
        return Optional.empty();
    }
}
