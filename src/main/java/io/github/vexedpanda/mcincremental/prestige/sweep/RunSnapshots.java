package io.github.vexedpanda.mcincremental.prestige.sweep;

import java.util.Comparator;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Supplier;

import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import io.github.vexedpanda.mcincremental.prestige.run.RunArea;
import io.github.vexedpanda.mcincremental.prestige.run.RunAreaConfig;
import io.github.vexedpanda.mcincremental.prestige.run.RunAreas;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;

/**
 * The Run snapshot (ADR-0007): the Run area's blocks as they were at Run start, which the Prestige sweep diffs the
 * live world against. The world has at most one; each Run start overwrites it. Server thread only.
 */
public final class RunSnapshots {
    /** How long a Run start may wait for the Run area to generate and start ticking before giving up. */
    private static final long TICKING_TIMEOUT_NANOS = TimeUnit.SECONDS.toNanos(60);

    private static final TicketType<ChunkPos> TICKET = TicketType.create(McIncrementalPrestige.MODID + ":run_snapshot",
            Comparator.comparingLong(ChunkPos::toLong));

    private RunSnapshots() {}

    /** Whether the world's snapshot covers the chunk: its Run area plus the margin it was taken with. */
    public static boolean covers(MinecraftServer server, ChunkPos chunk) {
        return RunSnapshotData.get(server).chunks.containsKey(chunk.toLong());
    }

    /** The Run area the world's snapshot is of, if there is one. */
    public static Optional<RunArea> area(MinecraftServer server) {
        return Optional.ofNullable(RunSnapshotData.get(server).area);
    }

    /**
     * Snapshots the Run area, in its Run dimension, plus the sweep margin ({@link RunAreaConfig#SWEEP_MARGIN_CHUNKS}: fluids, explosions and
     * thrown items can reach past the world border, so the sweep can cover a margin, #31) as it is now, replacing the world's snapshot. Call it at Run
     * start, before any player arrives. Loads, generates and ticks the chunks first, blocking the server thread until
     * they are ticking: only then has worldgen post-processing (fence shapes, spring fluid ticks) run, so the snapshot
     * matches the world the players will find.
     */
    public static void take(MinecraftServer server, RunArea area) {
        ServerLevel level = RunAreas.level(server, area);
        int margin = RunAreaConfig.SWEEP_MARGIN_CHUNKS.get();
        int radius = area.radiusChunks() + margin;
        ChunkPos centre = area.centre();
        // Players (and the world border keeping them in) hold the area loaded from here on; the sweep loads it again
        // if it was unloaded.
        whileTicking(level, centre, radius, () -> {
            RunSnapshotData data = RunSnapshotData.get(server);
            data.chunks.clear();
            data.area = area;
            data.marginChunks = margin;
            data.minSection = level.getMinSection();
            for (int x = centre.x - radius; x <= centre.x + radius; x++) {
                for (int z = centre.z - radius; z <= centre.z + radius; z++) {
                    LevelChunk chunk = level.getChunk(x, z);
                    LevelChunkSection[] sections = chunk.getSections();
                    @SuppressWarnings("unchecked")
                    PalettedContainer<BlockState>[] copies = new PalettedContainer[sections.length];
                    for (int i = 0; i < sections.length; i++) copies[i] = sections[i].getStates().copy();
                    data.chunks.put(ChunkPos.asLong(x, z), copies);
                }
            }
            data.entities.clear();
            for (Entity entity : level.getAllEntities()) {
                if (!(entity instanceof Player) && area.containsChunk(entity.chunkPosition(), margin)) {
                    data.entities.add(entity.getUUID());
                }
            }
            data.setDirty();
            return null;
        });
    }

    /**
     * Runs {@code body} with every chunk within {@code radius} of {@code centre} loaded and ticking, blocking the server
     * thread until they are, then lets them go. Ticking chunks' entity sections are accessible, so the level's entity
     * getters ({@code getAllEntities}, box queries) see their entities, as long as these are in memory: entities of a
     * chunk that was unloaded load from disk asynchronously and are not waited for.
     */
    static <T> T whileTicking(ServerLevel level, ChunkPos centre, int radius, Supplier<T> body) {
        // A region ticket's level drops by one per chunk from its centre: distance radius + 1 puts the whole box at
        // block-ticking level, with one ring of full chunks around it as their neighbours.
        int distance = radius + 1;
        ServerChunkCache chunks = level.getChunkSource();
        chunks.addRegionTicket(TICKET, centre, distance, centre);
        try {
            waitUntilTicking(chunks, centre, radius);
            return body.get();
        } finally {
            chunks.removeRegionTicket(TICKET, centre, distance, centre);
        }
    }

    /** Drives chunk loading on the server thread, the way {@code ServerChunkCache.getChunk} waits for a chunk. */
    private static void waitUntilTicking(ServerChunkCache chunks, ChunkPos centre, int radius) {
        long deadline = System.nanoTime() + TICKING_TIMEOUT_NANOS;
        while (!allTicking(chunks, centre, radius)) {
            if (System.nanoTime() > deadline) {
                throw new IllegalStateException("Run area around chunk " + centre + " did not start ticking in time");
            }
            if (!chunks.pollTask()) LockSupport.parkNanos(100_000L);
        }
    }

    private static boolean allTicking(ServerChunkCache chunks, ChunkPos centre, int radius) {
        for (int x = centre.x - radius; x <= centre.x + radius; x++) {
            for (int z = centre.z - radius; z <= centre.z + radius; z++) {
                if (!chunks.isPositionTicking(ChunkPos.asLong(x, z))) return false;
            }
        }
        return true;
    }
}
