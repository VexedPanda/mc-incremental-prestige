package io.github.vexedpanda.mcincremental.prestige.run;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;

import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;

/**
 * Where one pick of Candidate areas places them, fixed when the pick starts: the dimension's {@link #origin}, the
 * areas to keep the minimum distance from ({@link #taken}), the limit on centres and the dimension's rules. Checks one
 * proposed centre at a time ({@link #at}); draws no random numbers itself.
 */
final class CandidatePlacement {
    /**
     * Run area centres are GT ore-vein grid chunks: GT places one vein per layer on a 3-chunk grid, so a 3x3 area
     * centred on a grid chunk holds exactly one vein per layer (pack docs/pocs/poc-1.md).
     */
    static final int GRID_CHUNKS = 3;

    /**
     * Keeps Run areas well inside the vanilla world border limit (29,999,984 blocks), in Overworld coordinates: a
     * dimension's areas stay within this divided by its coordinate scale (about 3.75M blocks in the Nether), so the
     * overworld border's centre (the area's centre times the scale, {@link RunBorder#fit}) stays inside the limit.
     */
    private static final int MAX_CENTRE_CHUNK = 29_999_984 / 16 - 64;

    final ServerLevel level;
    final ResourceKey<Level> dimension;
    final RunDimensionRules rules;
    final ChunkPos origin;
    /** The dimension's earlier Run areas and the search's {@code alsoTaken} (copied now), plus each area placed since. */
    final List<RunArea> taken;
    private final int maxCentre;

    CandidatePlacement(RunAreaSearch search) {
        this.level = search.level();
        this.dimension = search.dimension();
        this.rules = RunDimensionRules.of(level);
        this.origin = origin(search.server(), level);
        this.taken = taken(search.server(), dimension, search.alsoTaken());
        this.maxCentre = maxCentreChunk(level);
    }

    /**
     * The area centred on chunk {@code x, z}, if it may be placed: within the centre limit, at least the minimum
     * distance from every {@link #taken} area, not {@linkplain RunDimensionRules#forbidden forbidden} and not {@code
     * unsuitable}, checked in that order.
     */
    Optional<RunArea> at(int x, int z, Predicate<ChunkPos> unsuitable) {
        if (Math.abs(x) > maxCentre || Math.abs(z) > maxCentre) return Optional.empty();
        int minDistance = RunAreaConfig.MIN_DISTANCE_CHUNKS.get();
        RunArea candidate = new RunArea(dimension, new ChunkPos(x, z), RunAreaConfig.RADIUS_CHUNKS.get());
        if (taken.stream().allMatch(old -> old.distanceChunks(candidate) >= minDistance)
                && !rules.forbidden(candidate) && !unsuitable.test(candidate.centre())) return Optional.of(candidate);
        return Optional.empty();
    }

    /**
     * Where a dimension's new areas are placed around: its last Run area's centre; before its first, the point matching
     * the last Overworld Run area (its centre divided by the dimension's coordinate scale, so the Nether starts from the
     * last Overworld area's centre / 8), or the overworld world spawn before any Overworld Run. Never another non-Overworld
     * dimension's area: an End Run doesn't move where the Nether starts, nor a Nether Run where the End starts. The
     * dimension's rules may move that point ({@link RunDimensionRules#firstOrigin}: the End's is pushed past its main
     * island).
     */
    static ChunkPos origin(MinecraftServer server, ServerLevel level) {
        List<RunArea> visited = RunAreas.visited(server);
        for (int i = visited.size() - 1; i >= 0; i--) {
            if (visited.get(i).dimension().equals(level.dimension())) return visited.get(i).centre();
        }
        double x, z;
        RunArea lastOverworld = null;
        for (int i = visited.size() - 1; i >= 0 && lastOverworld == null; i--) {
            if (visited.get(i).dimension().equals(Level.OVERWORLD)) lastOverworld = visited.get(i);
        }
        if (lastOverworld == null) {
            BlockPos spawn = server.overworld().getSharedSpawnPos();
            x = spawn.getX();
            z = spawn.getZ();
        } else {
            x = lastOverworld.middleX();
            z = lastOverworld.middleZ();
        }
        double factor = RunAreas.scale(server.overworld()) / RunAreas.scale(level);
        ChunkPos origin = new ChunkPos(SectionPos.blockToSectionCoord(Mth.floor(x * factor)),
                SectionPos.blockToSectionCoord(Mth.floor(z * factor)));
        return RunDimensionRules.of(level).firstOrigin(origin);
    }

    /** The dimension's earlier Run areas and {@code alsoTaken}: what new areas keep their distance from. */
    private static List<RunArea> taken(MinecraftServer server, ResourceKey<Level> dimension, List<RunArea> alsoTaken) {
        List<RunArea> taken = new ArrayList<>();
        for (RunArea area : RunAreas.visited(server)) if (area.dimension().equals(dimension)) taken.add(area);
        taken.addAll(alsoTaken);
        return taken;
    }

    private static int maxCentreChunk(ServerLevel level) {
        return (int) (MAX_CENTRE_CHUNK / Math.max(1.0, RunAreas.scale(level)));
    }

    static int snapToGrid(double chunk) {
        return GRID_CHUNKS * (int) Math.round(chunk / GRID_CHUNKS);
    }
}
