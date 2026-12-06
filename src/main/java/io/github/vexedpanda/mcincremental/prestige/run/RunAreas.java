package io.github.vexedpanda.mcincremental.prestige.run;

import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;

import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ChunkLevel;
import net.minecraft.server.level.FullChunkStatus;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.status.ChunkStatus;

/**
 * The Run area manager: remembers every Run area the world has used, starts Runs ({@link #beginRun}) and moves players
 * into them ({@link #teleport}). A Run area lies in one Run dimension (pack ADR-0008), whose level spawns, confines and
 * respawns the players; the saved data stays on the overworld. Picking Candidate areas is {@link RunAreaSearch}'s, by
 * each dimension's {@link RunDimensionRules}; the spawn point is {@link SpawnSearch}'s and the world border {@link
 * RunBorder}'s. Server thread only.
 */
public final class RunAreas {
    private RunAreas() {}

    /** The world's current Run area, if a Run has started. */
    public static Optional<RunArea> current(MinecraftServer server) {
        List<RunArea> visited = RunAreaData.get(server).visited;
        return visited.isEmpty() ? Optional.empty() : Optional.of(visited.getLast());
    }

    /**
     * The world's Run number: how many Runs it has started, so 0 before the first Run. Each Run start adds one Run
     * area to the record, so the record's length is the counter.
     */
    public static int runNumber(MinecraftServer server) {
        return RunAreaData.get(server).visited.size();
    }

    /** Every Run area the world has used, oldest first, including the current one. */
    public static List<RunArea> visited(MinecraftServer server) {
        return List.copyOf(RunAreaData.get(server).visited);
    }

    /**
     * Replaces the record of every Run area the world has used. For GameTests, which empty it to act on a world with
     * no Run yet and put it back afterwards; moves nothing.
     */
    public static void replaceVisited(MinecraftServer server, List<RunArea> visited) {
        RunAreaData data = RunAreaData.get(server);
        data.visited.clear();
        data.visited.addAll(visited);
        data.setDirty();
    }

    /** The world's Run areas as saved (tests: save it to put it back, or to read it back as a restart would). */
    public static CompoundTag saveState(MinecraftServer server) {
        return RunAreaData.get(server).save(new CompoundTag(), server.registryAccess());
    }

    /** Replaces the world's Run areas with ones loaded from {@code tag}, as a restart would (tests). Moves nothing. */
    public static void loadState(MinecraftServer server, CompoundTag tag) {
        RunAreaData.set(server, RunAreaData.load(tag, server.registryAccess()));
    }

    /** The level of the Run area's dimension; the overworld if the dimension no longer exists. */
    public static ServerLevel level(MinecraftServer server, RunArea area) {
        return level(server, area.dimension());
    }

    /** The level of {@code dimension}; the overworld if the dimension doesn't exist. */
    public static ServerLevel level(MinecraftServer server, ResourceKey<Level> dimension) {
        ServerLevel level = server.getLevel(dimension);
        if (level != null) return level;
        McIncrementalPrestige.LOGGER.warn("No level for Run dimension {}; using the overworld", dimension.location());
        return server.overworld();
    }

    /**
     * Picks {@code count} Overworld Candidate areas for the next Run: each far from every earlier Overworld area and from
     * the others and, if {@link RunAreaConfig#AVOID_OCEANS} is on, not centred in an ocean. Records and moves nothing.
     */
    public static List<RunArea> candidates(MinecraftServer server, int count) {
        return candidates(server, count, server.overworld().getRandom(), List.of());
    }

    /**
     * {@link #candidates(MinecraftServer, int)} with the centre check given: areas whose centre chunk is
     * {@code unsuitable} are re-picked. Public for tests (the GameTest world is superflat, with no oceans).
     */
    public static List<RunArea> candidates(MinecraftServer server, int count, Predicate<ChunkPos> unsuitable) {
        return candidates(server, Level.OVERWORLD, count, unsuitable);
    }

    /**
     * {@link #candidates(MinecraftServer, int)} picking with {@code random}, and also keeping the minimum distance from
     * {@code alsoTaken} (areas already tried for this choice): {@link RunAreaSearch#candidates(int)}.
     */
    public static List<RunArea> candidates(MinecraftServer server, int count, RandomSource random, List<RunArea> alsoTaken) {
        return candidates(server, Level.OVERWORLD, count, random, alsoTaken);
    }

    /** {@link #candidates(MinecraftServer, int, RandomSource, List)} in {@code dimension}, by its rules. */
    public static List<RunArea> candidates(MinecraftServer server, ResourceKey<Level> dimension, int count,
            RandomSource random, List<RunArea> alsoTaken) {
        return new RunAreaSearch(server, dimension, random, alsoTaken).candidates(count);
    }

    /**
     * {@link #candidates(MinecraftServer, ResourceKey, int, RandomSource, List)} with the centre check given, picking
     * with the overworld's level random. Public for tests.
     */
    public static List<RunArea> candidates(MinecraftServer server, ResourceKey<Level> dimension, int count,
            Predicate<ChunkPos> unsuitable) {
        return new RunAreaSearch(server, dimension, server.overworld().getRandom(), List.of()).candidates(count, unsuitable);
    }

    /** The dimension's coordinate scale: 8 in the Nether, 1 in the Overworld and End. */
    public static double scale(ServerLevel level) {
        return level.dimensionType().coordinateScale();
    }

    /**
     * Starts a Run in {@code area} (from {@link #candidates}): records it as current and fits the world border to it
     * ({@link RunBorder#fit}). In a dimension whose Runs use the world spawn (the Overworld), also moves the world spawn
     * to its safe spawn point, waiting for the new spawn chunks ({@link #loadSpawnChunks}); in another dimension the
     * world spawn stays (it is the overworld's) and the area's spawn point is found now, before the Run snapshot, so a
     * fallback platform is part of the snapshot. Doesn't move any player: call {@link #teleport} for each.
     */
    public static RunArea beginRun(MinecraftServer server, RunArea area) {
        RunAreaData data = RunAreaData.get(server);
        ServerLevel level = level(server, area);
        data.visited.add(area);
        data.setDirty();

        RunBorder.fit(server, level, area);
        if (!RunDimensionRules.of(level).usesWorldSpawn()) {
            McIncrementalPrestige.LOGGER.info("Run area {} in {}: spawn point {}", area.centre(),
                    area.dimension().location(), SpawnSearch.spawnPoint(level, area));
            return area;
        }
        level.setDefaultSpawnPos(SpawnSearch.spawnPoint(level, area), 0);
        long start = System.nanoTime();
        int loaded = loadSpawnChunks(level);
        McIncrementalPrestige.LOGGER.info("Spawn chunks of Run area {} loaded in {} ms ({} chunk requests)",
                area.centre(), (System.nanoTime() - start) / 1_000_000, loaded);
        return area;
    }

    /**
     * Loads the chunks the world spawn's ticket keeps, each to the status the ticket gives it, waiting for them, and
     * returns how many it requested. {@code setDefaultSpawnPos} only moves the ticket, so the new spawn chunks would
     * otherwise load in the background. If a {@code /stop} comes while such a load is in flight, vanilla's stop hangs:
     * it removes the tickets, which cancels the load, then ticks the chunk maps with no time limit, and a chunk still
     * claimed by the cancelled load is re-queued forever before the load's last step can run (#77, #84; pack-side
     * notes in docs/candidate-areas.md, "Stopping the server").
     */
    public static int loadSpawnChunks(ServerLevel level) {
        ChunkPos centre = new ChunkPos(level.getSharedSpawnPos());
        // As setDefaultSpawnPos: a START ticket at distance spawnChunkRadius + 1 from full.
        int ticketLevel = ChunkLevel.byStatus(FullChunkStatus.FULL) - (level.getGameRules().getInt(GameRules.RULE_SPAWN_CHUNK_RADIUS) + 1);
        int count = 0;
        for (int d = 0; ; d++) {
            ChunkStatus status = ChunkLevel.generationStatus(ticketLevel + d);
            if (status == null) return count;
            for (int dx = -d; dx <= d; dx++) {
                for (int dz = -d; dz <= d; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != d) continue;
                    level.getChunk(centre.x + dx, centre.z + dz, status, true);
                    count++;
                }
            }
        }
    }

    /**
     * Moves a player to the Run area's spawn point, in its Run dimension, and makes them respawn there: a bed or anchor
     * respawn point from an earlier Run is forgotten. Where Runs use the world spawn (the Overworld) the spawn point is
     * the world spawn while it is still safe and in the area, and the player respawns at the world spawn; in another
     * dimension it is found again ({@link SpawnSearch#spawnPoint}, deterministic) and the player's respawn point is
     * forced to it there. Works from any dimension, even from inside a portal ({@link RunDimensionLock}).
     */
    public static void teleport(ServerPlayer player, RunArea area) {
        ServerLevel level = level(player.getServer(), area);
        BlockPos spawn;
        if (RunDimensionRules.of(level).usesWorldSpawn()) {
            spawn = level.getSharedSpawnPos();
            if (!area.contains(spawn) || !SpawnSearch.isSafeSpawn(level, spawn)) {
                // Not this area's spawn, or the world changed under it since beginRun (e.g. a spring flowed once the
                // area started ticking): find a safe one again and keep the world spawn in step.
                spawn = SpawnSearch.spawnPoint(level, area);
                level.setDefaultSpawnPos(spawn, 0);
            }
            player.setRespawnPosition(Level.OVERWORLD, null, 0, false, false);
        } else {
            spawn = SpawnSearch.spawnPoint(level, area);
            // Forced: respawn here with no bed or anchor, rather than at the overworld's world spawn.
            player.setRespawnPosition(level.dimension(), spawn, 0, true, false);
        }
        // Not a portal trip, even for a player standing in a portal: RunDimensionLock stops only portal trips.
        player.portalProcess = null;
        player.teleportTo(level, spawn.getX() + 0.5, spawn.getY(), spawn.getZ() + 0.5, player.getYRot(), player.getXRot());
        player.resetFallDistance();
    }
}
