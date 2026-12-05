package io.github.vexedpanda.mcincremental.prestige.preview;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import io.github.vexedpanda.mcincremental.prestige.run.RunArea;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;

/**
 * Generates a Candidate area's chunks without blocking the server thread: a chunk ticket per chunk, at the level that
 * makes it a full (border) chunk, which neither ticks blocks nor entities. The chunk system generates them on its
 * worker threads while the server keeps ticking; {@link #ready} polls. Server thread only.
 *
 * <p>Generation must never be left in flight without its ticket: vanilla 1.21.1 can hang at "Saving worlds" when a
 * stop removes the ticket of a chunk still generating (docs/candidate-areas.md, "Stopping the server"). So {@link
 * #release} keeps the tickets of a load that isn't ready until it is ({@link #tickDraining}), and {@link #finishAll}, on
 * server stopping, waits for every such load before the stop removes any ticket.
 */
public final class AreaLoad {
    private static final TicketType<ChunkPos> TICKET =
            TicketType.create(McIncrementalPrestige.MODID + ":candidate_area", Comparator.comparingLong(ChunkPos::toLong));
    /** Ticket distance 0: the ticket's own chunk at the full-chunk level, so no neighbour is made full. */
    private static final int DISTANCE = 0;
    /** Released loads whose chunks weren't ready yet, keeping their tickets until they are. */
    private static final List<AreaLoad> DRAINING = new ArrayList<>();

    private final ServerLevel level;
    private final RunArea area;
    private final List<ChunkPos> chunks = new ArrayList<>();
    private boolean released;

    private AreaLoad(ServerLevel level, RunArea area) {
        this.level = level;
        this.area = area;
        ChunkPos c = area.centre();
        int r = area.radiusChunks();
        for (int x = c.x - r; x <= c.x + r; x++) {
            for (int z = c.z - r; z <= c.z + r; z++) chunks.add(new ChunkPos(x, z));
        }
    }

    /** Starts generating the area's chunks in {@code level} (if they aren't loaded yet) and keeps them loaded. */
    public static AreaLoad start(ServerLevel level, RunArea area) {
        AreaLoad load = new AreaLoad(level, area);
        for (ChunkPos pos : load.chunks) level.getChunkSource().addRegionTicket(TICKET, pos, DISTANCE, pos);
        return load;
    }

    public RunArea area() {
        return area;
    }

    /** Whether every chunk of the area is loaded in full. */
    public boolean ready() {
        for (ChunkPos pos : chunks) if (level.getChunkSource().getChunkNow(pos.x, pos.z) == null) return false;
        return true;
    }

    /**
     * Reads the area's preview ({@link CandidatePreviews#read(ServerLevel, RunArea, List)}), first waiting on the server
     * thread for any chunk not loaded yet (instant once {@link #ready}), then releases the load.
     */
    public CandidatePreview read() {
        try {
            List<ChunkAccess> loaded = new ArrayList<>();
            for (ChunkPos pos : chunks) loaded.add(level.getChunk(pos.x, pos.z, ChunkStatus.FULL, true));
            return CandidatePreviews.read(level, area, loaded);
        } catch (RuntimeException e) {
            McIncrementalPrestige.LOGGER.error("Couldn't generate the chunks of Candidate area {}", area, e);
            return CandidatePreview.biomeOnly(CandidatePreviews.sourceBiome(level, area));
        } finally {
            release();
        }
    }

    /** Lets the chunks unload (they are saved like any generated chunk), once they are loaded. */
    public void release() {
        if (released) return;
        released = true;
        if (ready()) removeTickets();
        else DRAINING.add(this);
    }

    private void removeTickets() {
        for (ChunkPos pos : chunks) level.getChunkSource().removeRegionTicket(TICKET, pos, DISTANCE, pos);
    }

    /** Every server tick: drops the tickets of released loads whose chunks are now loaded. */
    public static void tickDraining() {
        DRAINING.removeIf(load -> {
            if (!load.ready()) return false;
            load.removeTickets();
            return true;
        });
    }

    /**
     * On server stopping, before the stop removes chunk tickets: waits for every released load still generating, then
     * drops its tickets. Nothing is left in flight.
     */
    public static void finishAll() {
        for (AreaLoad load : DRAINING) {
            for (ChunkPos pos : load.chunks) load.level.getChunk(pos.x, pos.z, ChunkStatus.FULL, true);
            load.removeTickets();
        }
        DRAINING.clear();
    }
}
