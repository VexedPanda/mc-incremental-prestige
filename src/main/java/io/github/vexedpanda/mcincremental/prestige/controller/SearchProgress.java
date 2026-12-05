package io.github.vexedpanda.mcincremental.prestige.controller;

import java.util.List;

import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

/**
 * How far the candidate search ({@link CandidateSearch}) has got, for the Candidate selection screen: whether it is
 * running in the foreground, the share of {@link CandidateSearch#SEARCH_BUDGET} used (0 to 1), and a status per Run
 * dimension being searched, in numbering order.
 */
public record SearchProgress(boolean searching, float budgetUsed, List<DimensionStatus> dimensions) {
    /** No search running: nothing to show. */
    public static final SearchProgress NONE = new SearchProgress(false, 0, List.of());

    public SearchProgress {
        dimensions = List.copyOf(dimensions);
    }

    /**
     * One dimension's search: how many areas it has previewed so far, and whether it is done (all its slots filled
     * and shown).
     */
    public record DimensionStatus(ResourceKey<Level> dimension, int previewed, boolean done) {}
}
