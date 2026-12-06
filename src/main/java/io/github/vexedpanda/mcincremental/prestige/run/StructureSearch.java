package io.github.vexedpanda.mcincremental.prestige.run;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;

import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderSet;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.structure.Structure;

/**
 * Places a Candidate area on a located structure start (the candidate search's fortress bias). Server thread only.
 */
public final class StructureSearch {
    /** Attempts to place an area on a located structure ({@link #nearStructure}). */
    private static final int MAX_STRUCTURE_ATTEMPTS = 24;
    /** How far {@link #nearStructure} looks around each attempt, in the structure's placement regions. */
    private static final int STRUCTURE_SEARCH_REGIONS = 2;

    private StructureSearch() {}

    /**
     * One Candidate area in the search's dimension holding the start of one of {@code structures} (the fortress bias),
     * picked like {@link RunAreaSearch#candidates(int)}, then moved to the GT grid chunk nearest the closest such
     * structure start found around the picked point. The start chunk is then in the 3x3 area, so the structure is in
     * its preview. The dimension's centre check applies only if some attempt passes it. Empty if no free area holds
     * such a start (the structures don't generate in the dimension, or every one near is taken).
     */
    public static Optional<RunArea> nearStructure(RunAreaSearch search, HolderSet<Structure> structures) {
        CandidatePlacement placement = new CandidatePlacement(search);
        ServerLevel level = placement.level;
        ChunkPos origin = placement.origin;
        Predicate<ChunkPos> unsuitable = placement.rules.unsuitable(level);
        int minDistance = RunAreaConfig.MIN_DISTANCE_CHUNKS.get();
        // The structure start each attempt located (empty: none near its point); the attempts without the centre check
        // retry the same starts.
        List<Optional<ChunkPos>> located = new ArrayList<>();
        for (Predicate<ChunkPos> check : List.of(unsuitable, c -> false)) {
            for (int attempt = 0; attempt < MAX_STRUCTURE_ATTEMPTS; attempt++) {
                if (located.size() <= attempt) {
                    // 1 to 2 minimum distances from the origin, reaching one further every 4 attempts: the nearest ring
                    // is often crowded by the candidates already picked.
                    double angle = search.random().nextDouble() * Mth.TWO_PI;
                    double distance = minDistance * (1 + search.random().nextDouble() * (1 + attempt / 4));
                    BlockPos from = new BlockPos(SectionPos.sectionToBlockCoord((int) Math.round(origin.x + Math.cos(angle) * distance)),
                            0, SectionPos.sectionToBlockCoord((int) Math.round(origin.z + Math.sin(angle) * distance)));
                    located.add(structureLocator.locate(level, structures, from));
                }
                if (located.get(attempt).isEmpty()) continue;
                ChunkPos start = located.get(attempt).get();
                Optional<RunArea> candidate = placement.at(CandidatePlacement.snapToGrid(start.x),
                        CandidatePlacement.snapToGrid(start.z), check);
                if (candidate.isPresent()) return candidate;
            }
        }
        McIncrementalPrestige.LOGGER.info("No free Run area on a structure start in {}: located {}",
                search.dimension().location(), located);
        return Optional.empty();
    }

    /** Finds the start chunk of the structure start nearest a block position, if any is near. */
    @FunctionalInterface
    public interface StructureLocator {
        Optional<ChunkPos> locate(ServerLevel level, HolderSet<Structure> structures, BlockPos from);
    }

    /**
     * The real locator: vanilla's {@code /locate} search ({@code ChunkGenerator.findNearestMapStructure}) within {@link
     * #STRUCTURE_SEARCH_REGIONS} placement regions, which reads structure placement and checks each possible start,
     * loading a chunk only to its structure starts when the check can't decide (no terrain is generated).
     */
    private static final StructureLocator VANILLA_LOCATOR = (level, structures, from) -> {
        var found = level.getChunkSource().getGenerator().findNearestMapStructure(level, structures, from, STRUCTURE_SEARCH_REGIONS, false);
        return found == null ? Optional.empty() : Optional.of(new ChunkPos(found.getFirst()));
    };

    private static StructureLocator structureLocator = VANILLA_LOCATOR;

    /**
     * Runs {@code body} with {@link #nearStructure} locating structures with {@code locator} (tests: the GameTest world
     * generates no structures), then puts the real locator back.
     */
    public static void withStructureLocator(StructureLocator locator, Runnable body) {
        structureLocator = locator;
        try {
            body.run();
        } finally {
            structureLocator = VANILLA_LOCATOR;
        }
    }
}
