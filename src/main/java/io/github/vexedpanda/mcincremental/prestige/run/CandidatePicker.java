package io.github.vexedpanda.mcincremental.prestige.run;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;

/**
 * Picks {@code count} Candidate areas one attempt at a time ({@link #attempt}), so it can stop between attempts
 * ({@link #advance}). If {@link #MAX_ATTEMPTS} attempts in a row fail the centre check, the area is picked without it,
 * with a warning. Made by {@link RunAreaSearch#picker}.
 */
public final class CandidatePicker {
    static final int MAX_ATTEMPTS = 1000;

    private final CandidatePlacement placement;
    private Predicate<ChunkPos> unsuitable;
    private final RandomSource random;
    private final int count;
    private final List<RunArea> picked = new ArrayList<>();
    /** The attempt for the area being picked, from 0. */
    private int attempt;
    /** Whether every attempt with the centre check failed for the area being picked. */
    private boolean ignoringCheck;

    CandidatePicker(CandidatePlacement placement, int count, Predicate<ChunkPos> unsuitable, RandomSource random) {
        this.placement = placement;
        this.unsuitable = unsuitable;
        this.random = random;
        this.count = count;
    }

    /**
     * Makes attempts until every area is picked, or until {@code stop} says so after an attempt (at least one is
     * made). @return whether every area is picked
     */
    public boolean advance(BooleanSupplier stop) {
        while (picked.size() < count) {
            if (attempt >= MAX_ATTEMPTS) {
                if (ignoringCheck) throw new IllegalStateException("No free Run area found after " + MAX_ATTEMPTS + " attempts");
                // E.g. the current area is deep in a huge ocean: better an ocean Run area (with a stone spawn
                // block) than no Prestige.
                McIncrementalPrestige.LOGGER.warn("Every candidate Run area in {} was unsuitable (ocean, lava sea or too "
                        + "little land); ignoring the check", placement.dimension.location());
                ignoringCheck = true;
                attempt = 0;
            }
            Optional<RunArea> area = attempt(ignoringCheck ? c -> false : unsuitable, attempt++);
            if (area.isPresent()) {
                placement.taken.add(area.get());
                picked.add(area.get());
                attempt = 0;
                ignoringCheck = false;
            }
            if (picked.size() < count && stop.getAsBoolean()) return false;
        }
        return true;
    }

    /** Drops the centre check for the attempts still to come (the candidate search's budget ran out). */
    public void dropCentreCheck() {
        unsuitable = c -> false;
    }

    /** The areas picked so far, in order. */
    public List<RunArea> picked() {
        return List.copyOf(picked);
    }

    /**
     * One attempt at an area (the {@code attempt}th for this area, from 0), drawing two random numbers: a grid-centred
     * area 1 to 2 minimum distances (further after every 100 failed attempts, if that ring is crowded) from the
     * placement's origin, in a random direction; empty unless the placement allows it ({@link CandidatePlacement#at}).
     */
    private Optional<RunArea> attempt(Predicate<ChunkPos> unsuitable, int attempt) {
        int minDistance = RunAreaConfig.MIN_DISTANCE_CHUNKS.get();
        double angle = random.nextDouble() * Mth.TWO_PI;
        // 1 to 2 minimum distances; after every 100 failed attempts reach further, as earlier areas can crowd the
        // ring around the current one.
        double distance = minDistance * (1 + random.nextDouble() * (1 + attempt / 100));
        int x = CandidatePlacement.snapToGrid(placement.origin.x + Math.cos(angle) * distance);
        int z = CandidatePlacement.snapToGrid(placement.origin.z + Math.sin(angle) * distance);
        return placement.at(x, z, unsuitable);
    }
}
