package io.github.vexedpanda.mcincremental.prestige.controller;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

import javax.annotation.Nullable;

import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import io.github.vexedpanda.mcincremental.prestige.emc.WorldEmc;
import io.github.vexedpanda.mcincremental.prestige.gate.DimensionGates;
import io.github.vexedpanda.mcincremental.prestige.preview.AreaLoad;
import io.github.vexedpanda.mcincremental.prestige.preview.CandidatePreview;
import io.github.vexedpanda.mcincremental.prestige.preview.NewBlocks;
import io.github.vexedpanda.mcincremental.prestige.preview.NewOres;
import io.github.vexedpanda.mcincremental.prestige.run.RunArea;
import io.github.vexedpanda.mcincremental.prestige.run.RunAreas;
import net.minecraft.core.HolderSet;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.structure.BuiltinStructures;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * The candidate search (spec 2, VexedPanda/Mc-incremental#123): picks and previews a Prestige's Candidate areas as a
 * resumable job, one area at a time across server ticks, so the server keeps ticking while players are held still
 * ({@link ChoosingFreeze}). The world has at most one job, in memory; what it has found is saved in {@link
 * CandidateAreaData}.
 *
 * <ul>
 *   <li><b>Slots:</b> every open Run dimension has {@link CandidateAreas#COUNT} slots, numbered through the dimensions
 *       in order. Breadth-first: every dimension's slots are filled before any dimension spends areas on the bias
 *       towards something new or a fortress ({@link DimensionSearch}). Each dimension picks with its own random, forked
 *       from the overworld's at the start (the Overworld's is {@link CandidateAreas#pickingRandom}), so another
 *       dimension's work can't change which areas it picks.</li>
 *   <li><b>Shown once settled:</b> players see, and can choose, a slot only once nothing will replace it: its
 *       dimension is done, or it offers something new and isn't the slot the fortress bias would replace last.</li>
 *   <li><b>Ticks:</b> each area's chunks are generated without blocking ({@link AreaLoad}); at most one area is
 *       previewed per tick, within {@link #FOREGROUND_SLICE_NANOS} of work (one area's work may exceed it).</li>
 *   <li><b>Budget:</b> one {@link #SEARCH_BUDGET} of search time for the whole search, every dimension, foreground and
 *       background: the time between the ticks it works in (at most {@link #MAX_GAP_NANOS} per gap, so a paused
 *       singleplayer game doesn't spend it) and the time it works. Once spent, the search stops refining: each dimension's unfilled slots are filled with the areas
 *       already picked for them, or plain areas that only keep their distance (no ocean, lava or land rule), and previewed,
 *       so every open dimension still offers {@link CandidateAreas#COUNT}, slightly past the budget if need be.</li>
 *   <li><b>Cancel:</b> parks the job ({@link #park}): it goes on in the background, at most {@link
 *       #BACKGROUND_SLICE_NANOS} of work per tick and paused while the server is behind (average tick over {@link
 *       #BEHIND_TICK_NANOS}), silent to players, until every slot is done or the budget is spent. A dimension whose
 *       gate opens meanwhile is added. The next Prestige in the same Run brings it back to the foreground.</li>
 *   <li><b>Restart:</b> the job isn't saved, only what it found. After a restart, the first server tick starts a new
 *       job from what was saved (the foreground search's candidates while choosing, or the parked ones), with the
 *       search time already used; a dimension whose slots were all filled is taken as done.</li>
 * </ul>
 *
 * Server thread only.
 */
@EventBusSubscriber(modid = McIncrementalPrestige.MODID)
public final class CandidateSearch {
    /** The whole search's time budget: every candidate in every open dimension, foreground and background. */
    public static final Duration SEARCH_BUDGET = Duration.ofSeconds(30);
    /** Work per tick in the foreground, while players wait: as much as keeps the server responsive. */
    static final long FOREGROUND_SLICE_NANOS = Duration.ofMillis(40).toNanos();
    /** Work per tick in the background, after a cancel: a few milliseconds. */
    static final long BACKGROUND_SLICE_NANOS = Duration.ofMillis(3).toNanos();
    /** The background search pauses while the server's average tick takes longer than this (under 20 TPS). */
    public static final long BEHIND_TICK_NANOS = Duration.ofMillis(50).toNanos();
    /** The most search time counted for the gap between two ticks. */
    static final long MAX_GAP_NANOS = Duration.ofSeconds(1).toNanos();
    /** Ticks between two progress updates to the players' screens during the foreground search. */
    static final int PROGRESS_INTERVAL_TICKS = 10;

    private static final LongSupplier SYSTEM_CLOCK = System::nanoTime;
    private static LongSupplier clock = SYSTEM_CLOCK;
    /** Whether the server is behind; null: its average tick time is over {@link #BEHIND_TICK_NANOS}. */
    @Nullable
    private static BooleanSupplier serverBehind;

    /** The world's search job, if any. */
    @Nullable
    private static CandidateSearch job;

    private final int run;
    /** Forks the random of a dimension added later (its gate opened). */
    private final RandomSource seeder;
    private final Map<ResourceKey<Level>, DimensionSearch> dimensions = new LinkedHashMap<>();
    /** Whether players are waiting on it (a Prestige is choosing); false once parked by a cancel. */
    private boolean foreground;
    /** Whether the finished foreground search has been announced to the players. */
    private boolean announced;
    private long usedNanos;
    private long lastTickNanos;
    private int ticksSinceProgress;
    /** The area whose chunks are generating, and the slot it is for. */
    @Nullable
    private InFlight inFlight;

    private record Planned(int slot, RunArea area) {}

    private record InFlight(ResourceKey<Level> dimension, int slot, AreaLoad load) {}

    private CandidateSearch(MinecraftServer server, List<ResourceKey<Level>> dimensions, boolean foreground, long usedNanos) {
        this.run = RunAreas.runNumber(server);
        RandomSource overworld = server.overworld().getRandom();
        for (ResourceKey<Level> dimension : dimensions) {
            // The Overworld's first: the random CandidateAreas.pickingRandom forks, so tests can predict its areas.
            this.dimensions.put(dimension, new DimensionSearch(server, dimension, RandomSource.create(overworld.nextLong())));
        }
        this.seeder = RandomSource.create(overworld.nextLong());
        this.foreground = foreground;
        this.usedNanos = usedNanos;
        this.lastTickNanos = clock.getAsLong();
    }

    // ---- Lifecycle, from CandidateAreas and Prestige ----

    /** Starts a fresh search in every dimension a Prestige offers, in the foreground, replacing any job. */
    static void startFresh(MinecraftServer server) {
        drop();
        CandidateAreaData data = CandidateAreaData.get(server);
        data.parked.clear();
        data.searchMillis = 0;
        job = new CandidateSearch(server, CandidateAreas.offeredDimensions(server), true, 0);
        McIncrementalPrestige.LOGGER.info("Candidate search: started in {}", job.dimensions.keySet());
        job.publish(server);
        job.finishIfDone(server);
    }

    /**
     * Brings the parked search of the current Run back to the foreground, if there is one (a job, or parked candidates
     * saved before a restart), with its candidates' new-ore and undiscovered-block marks read again from the Knowledge
     * as it stands now, and any dimension whose gate opened since added. It goes on where it stopped, within what is
     * left of the budget.
     *
     * @return false, doing nothing, when the current Run has no parked search
     */
    static boolean resumeParked(MinecraftServer server) {
        CandidateAreaData data = CandidateAreaData.get(server);
        if (job != null && (job.foreground || job.run != RunAreas.runNumber(server))) drop();
        if (job == null && !data.parked.isEmpty() && data.parkedRun == RunAreas.runNumber(server)) {
            job = seeded(server, data.parked, false, data.searchMillis);
        }
        if (job == null) return false;
        job.foreground = true;
        job.announced = false;
        job.lastTickNanos = clock.getAsLong();
        job.dimensions.values().forEach(d -> d.remark(server));
        job.addOpenedDimensions(server);
        data.parked.clear();
        McIncrementalPrestige.LOGGER.info("Candidate search: the parked search of Run {} is offered again", job.run);
        job.publish(server);
        job.finishIfDone(server);
        return true;
    }

    /** Parks the search of a cancelled Prestige: it goes on in the background. Players are released by the caller. */
    static void park(MinecraftServer server) {
        CandidateAreaData data = CandidateAreaData.get(server);
        if (job == null || job.run != RunAreas.runNumber(server)) {
            // The world was choosing from candidates saved before a restart: they are the whole search.
            drop();
            job = seeded(server, data.searching.isEmpty() ? data.groups : data.searching, false, data.searchMillis);
        }
        job.accountGap();
        job.foreground = false;
        data.groups.clear();
        data.searching.clear();
        data.parkedRun = job.run;
        job.publish(server);
        McIncrementalPrestige.LOGGER.info(job.finished() ? "Candidate search: parked, complete"
                : "Candidate search: parked, going on in the background ({} ms of {} used)",
                job.usedNanos / 1_000_000, SEARCH_BUDGET.toMillis());
    }

    /** Stops any search job, leaving its saved candidates as they are. A choice and a re-roll stop it. */
    static void drop() {
        if (job != null && job.inFlight != null) job.inFlight.load().release();
        job = null;
    }

    /** Whether a Prestige's candidate search is running with players waiting on it. */
    public static boolean isSearching(MinecraftServer server) {
        return job != null && job.foreground && !job.finished();
    }

    /** Whether a parked search is still working in the background. For tests and the server console. */
    public static boolean isSearchingInBackground(MinecraftServer server) {
        return job != null && !job.foreground && !job.finished();
    }

    /** The search's progress for the players' screens; {@link SearchProgress#NONE} unless it runs in the foreground. */
    public static SearchProgress progress(MinecraftServer server) {
        if (job == null || !job.foreground) return SearchProgress.NONE;
        return job.progressNow();
    }

    /**
     * Every area the search has previewed so far, per dimension, including any in the background: for tests and the
     * server console.
     */
    public static Map<ResourceKey<Level>, Integer> previewed(MinecraftServer server) {
        Map<ResourceKey<Level>, Integer> out = new LinkedHashMap<>();
        if (job != null) job.dimensions.forEach((dimension, d) -> out.put(dimension, d.previewed));
        return out;
    }

    /**
     * Runs the foreground search to its end in this call, generating chunks on the server thread: for GameTests that
     * Prestige and check the offer within one tick, as the search did before it worked across ticks. Does nothing
     * when no search runs in the foreground.
     */
    public static void finishNow(MinecraftServer server) {
        if (job == null || !job.foreground) return;
        job.accountGap();
        while (job.step(server, true) != Step.DONE) {
            job.accountWork();
        }
        job.accountWork();
        job.finishIfDone(server);
    }

    // ---- Test seams ----

    /** Measures search time with {@code nanos} instead of {@link System#nanoTime}: tests fake the clock. */
    public static void useClock(LongSupplier nanos) {
        clock = nanos;
        if (job != null) job.lastTickNanos = nanos.getAsLong();
    }

    /** Takes whether the server is behind from {@code behind} instead of its average tick time. */
    public static void useServerBehind(BooleanSupplier behind) {
        serverBehind = behind;
    }

    /** Forgets the job, as a server stop does (only what it found is saved): for tests that simulate a restart. */
    public static void forget() {
        drop();
    }

    /** Puts the real clock and tick-time check back. */
    public static void resetSeams() {
        useClock(SYSTEM_CLOCK);
        serverBehind = null;
    }

    // ---- Ticking ----

    @SubscribeEvent
    static void onServerTick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        AreaLoad.tickDraining();
        if (job == null) job = resumeAfterRestart(server);
        if (job == null) return;
        if (job.run != RunAreas.runNumber(server)) {
            drop();
            return;
        }
        try {
            job.tick(server);
        } catch (RuntimeException e) {
            // E.g. no free Run area left: better a cancelled Prestige than players held forever, or a crash.
            McIncrementalPrestige.LOGGER.error("Candidate search failed: the Prestige is cancelled", e);
            if (job != null && job.foreground) Prestige.cancel(server);
            CandidateAreas.withdraw(server);
        }
    }

    @SubscribeEvent
    static void onServerStopping(ServerStoppingEvent event) {
        drop();
        AreaLoad.finishAll();
    }

    /**
     * After a restart, a job for what the last one saved: the foreground search of a pending choice, or the parked
     * search of a cancelled Prestige in the current Run, if either has slots left to fill.
     */
    @Nullable
    private static CandidateSearch resumeAfterRestart(MinecraftServer server) {
        CandidateAreaData data = CandidateAreaData.get(server);
        if (!data.groups.isEmpty() && !data.searching.isEmpty()) {
            McIncrementalPrestige.LOGGER.info("Candidate search: resuming the search of the pending choice");
            return seeded(server, data.searching, true, data.searchMillis);
        }
        if (data.groups.isEmpty() && !data.parked.isEmpty() && data.parkedRun == RunAreas.runNumber(server)
                && (hasHole(data.parked) || !List.copyOf(data.parked.keySet()).containsAll(CandidateAreas.offeredDimensions(server)))) {
            McIncrementalPrestige.LOGGER.info("Candidate search: resuming the parked search in the background");
            return seeded(server, data.parked, false, data.searchMillis);
        }
        return null;
    }

    private static boolean hasHole(Map<ResourceKey<Level>, List<CandidateArea>> slots) {
        return slots.values().stream().anyMatch(list -> list.contains(null));
    }

    /** A job holding the saved candidates; a dimension whose slots are all filled is done. */
    private static CandidateSearch seeded(MinecraftServer server, Map<ResourceKey<Level>, List<CandidateArea>> slots,
            boolean foreground, long usedMillis) {
        CandidateSearch seeded = new CandidateSearch(server, List.copyOf(slots.keySet()), foreground, usedMillis * 1_000_000);
        slots.forEach((dimension, candidates) -> seeded.dimensions.get(dimension).seed(candidates));
        return seeded;
    }

    private void tick(MinecraftServer server) {
        long now = clock.getAsLong();
        if (addOpenedDimensions(server)) publish(server);
        if (finished() || !foreground && isServerBehind(server)) {
            lastTickNanos = now;
            finishIfDone(server);
            return;
        }
        accountGap();
        long slice = foreground ? FOREGROUND_SLICE_NANOS : BACKGROUND_SLICE_NANOS;
        boolean previewed = false;
        while (true) {
            Step step = step(server, false);
            if (step == Step.WAITING || step == Step.DONE) break;
            if (step == Step.PREVIEWED) previewed = true;
            // One area previewed per tick: the next one's chunks generate until the next tick.
            else if (previewed) break;
            if (clock.getAsLong() - now >= slice) break;
        }
        long work = accountWork();
        if (!foreground && work > BACKGROUND_SLICE_NANOS) {
            McIncrementalPrestige.LOGGER.info("Candidate search (background): one step took {} ms of the tick", work / 1_000_000);
        }
        if (!finishIfDone(server) && foreground && ++ticksSinceProgress >= PROGRESS_INTERVAL_TICKS) {
            ticksSinceProgress = 0;
            PrestigeSummary.sendProgress(server);
        }
    }

    private static boolean isServerBehind(MinecraftServer server) {
        return serverBehind != null ? serverBehind.getAsBoolean() : server.getAverageTickTimeNanos() > BEHIND_TICK_NANOS;
    }

    /**
     * Adds the time since the search last worked, between ticks: at most {@link #MAX_GAP_NANOS}, so a server that
     * stopped ticking (a paused singleplayer game) doesn't spend the budget.
     */
    private void accountGap() {
        long now = clock.getAsLong();
        usedNanos += Math.min(now - lastTickNanos, MAX_GAP_NANOS);
        lastTickNanos = now;
    }

    /** Adds the time the search has just worked. @return that time */
    private long accountWork() {
        long now = clock.getAsLong();
        long work = now - lastTickNanos;
        usedNanos += work;
        lastTickNanos = now;
        return work;
    }

    private boolean timedOut() {
        return usedNanos >= SEARCH_BUDGET.toNanos();
    }

    /** Whether every slot of every dimension is filled and done. */
    private boolean finished() {
        return inFlight == null && dimensions.values().stream().allMatch(DimensionSearch::finished);
    }

    /**
     * Once the foreground search is finished, offers its candidates: every slot shown, and the players told in chat
     * and on their screens. @return whether it is finished
     */
    private boolean finishIfDone(MinecraftServer server) {
        if (!finished()) return false;
        if (foreground && !announced) {
            announced = true;
            publish(server);
            McIncrementalPrestige.LOGGER.info("Candidate search: offered in {} after {} ms of search, {} areas previewed",
                    dimensions.keySet(), usedNanos / 1_000_000, dimensions.values().stream().mapToInt(d -> d.previewed).sum());
            PrestigeSummary.announce(server);
        } else if (!foreground && !announced) {
            announced = true;
            McIncrementalPrestige.LOGGER.info("Candidate search: the parked search finished in the background after {} ms of search",
                    usedNanos / 1_000_000);
        }
        return true;
    }

    /** Adds every dimension a Prestige now offers that the search lacks (its gate opened). @return whether any was */
    private boolean addOpenedDimensions(MinecraftServer server) {
        List<ResourceKey<Level>> open = CandidateAreas.offeredDimensions(server);
        if (dimensions.keySet().containsAll(open)) return false;
        Map<ResourceKey<Level>, DimensionSearch> ordered = new LinkedHashMap<>();
        for (ResourceKey<Level> dimension : DimensionGates.RUN_DIMENSIONS) {
            DimensionSearch existing = dimensions.get(dimension);
            if (existing != null) ordered.put(dimension, existing);
            else if (open.contains(dimension)) {
                ordered.put(dimension, new DimensionSearch(server, dimension, RandomSource.create(seeder.nextLong())));
                McIncrementalPrestige.LOGGER.info("Candidate search: added {}, whose gate opened", dimension.location());
            }
        }
        dimensions.clear();
        dimensions.putAll(ordered);
        announced = false;
        return true;
    }

    private enum Step { REQUESTED, PREVIEWED, WAITING, DONE }

    /**
     * One unit of work: previews the area in flight once its chunks are loaded (with {@code blocking}, generating them
     * now), or picks the next area and starts loading its chunks.
     */
    private Step step(MinecraftServer server, boolean blocking) {
        if (inFlight != null) {
            if (!blocking && !inFlight.load().ready()) return Step.WAITING;
            InFlight done = inFlight;
            inFlight = null;
            CandidatePreview preview = done.load().read();
            DimensionSearch dimension = dimensions.get(done.dimension());
            if (dimension != null) dimension.fill(server, done.slot(), done.load().area(), preview, timedOut());
            if (!foreground) {
                McIncrementalPrestige.LOGGER.info("Candidate search (background): previewed {} for slot {} of {}",
                        done.load().area().centre(), done.slot() + 1, done.dimension().location());
            }
            publish(server);
            return Step.PREVIEWED;
        }
        boolean timedOut = timedOut();
        // Breadth-first: every dimension's unfilled slots before any dimension refines.
        for (DimensionSearch dimension : dimensions.values()) {
            Optional<Planned> next = dimension.nextForUnfilled(server, timedOut);
            if (next.isPresent()) return request(server, dimension, next.get());
        }
        for (DimensionSearch dimension : dimensions.values()) {
            if (timedOut) dimension.done = true;
            if (dimension.done) continue;
            Optional<Planned> next = dimension.nextRefinement(server);
            if (next.isPresent()) return request(server, dimension, next.get());
            dimension.done = true;
        }
        return Step.DONE;
    }

    private Step request(MinecraftServer server, DimensionSearch dimension, Planned planned) {
        inFlight = new InFlight(dimension.dimension, planned.slot(),
                AreaLoad.start(RunAreas.level(server, dimension.dimension), planned.area()));
        return Step.REQUESTED;
    }

    /**
     * Saves the search's state: in the foreground, the slots players can choose ({@code groups}: shown once settled)
     * and everything found ({@code searching}, for a restart); parked, everything found ({@code parked}).
     */
    private void publish(MinecraftServer server) {
        CandidateAreaData data = CandidateAreaData.get(server);
        data.searchMillis = usedNanos / 1_000_000;
        Map<ResourceKey<Level>, List<CandidateArea>> shown = new LinkedHashMap<>();
        Map<ResourceKey<Level>, List<CandidateArea>> all = new LinkedHashMap<>();
        dimensions.forEach((dimension, d) -> {
            shown.put(dimension, d.shown());
            all.put(dimension, Arrays.asList(d.slots.clone()));
        });
        if (foreground) {
            List<CandidateArea> before = data.numbered();
            data.groups.clear();
            data.groups.putAll(shown);
            data.searching.clear();
            if (!finished()) data.searching.putAll(all);
            PrestigeSummary.sendChanges(server, before, data.numbered(), before.size() != data.numbered().size());
        } else {
            data.parked.clear();
            data.parked.putAll(all);
        }
        data.setDirty();
    }

    private SearchProgress progressNow() {
        List<SearchProgress.DimensionStatus> statuses = new ArrayList<>();
        dimensions.forEach((dimension, d) -> statuses.add(new SearchProgress.DimensionStatus(dimension, d.previewed, d.finished())));
        float used = Math.min(1f, (float) usedNanos / SEARCH_BUDGET.toNanos());
        return new SearchProgress(!finished(), used, statuses);
    }

    /**
     * One dimension's search: its {@link CandidateAreas#COUNT} slots, filled first with areas picked by the Run-area
     * rules, then, biased towards something new (#79), every candidate offering nothing new after the first is
     * replaced by a freshly picked area, until at most one offers nothing new or {@link CandidateAreas#MAX_EXTRA_AREAS}
     * more areas have been tried. The rule is waived when no ore of the dimension is new anywhere ({@link
     * NewOres#anyLeft}) and none of the first areas has an undiscovered block. Biased towards a Nether fortress
     * (ADR-0008, the End's gate needs Blaze Powder): while the world's Knowledge lacks Blaze Powder, one Nether
     * candidate without a fortress (one offering nothing new if there is one, else the last) is replaced, within the
     * same extra areas, by an area placed on a located fortress start ({@link RunAreas#nearStructure}), until a
     * candidate's preview lists a fortress. Replacements are planned in batches and previewed before the rules are
     * checked again.
     */
    private static final class DimensionSearch {
        final ResourceKey<Level> dimension;
        final RandomSource random;
        final CandidateArea[] slots = new CandidateArea[CandidateAreas.COUNT];
        final List<RunArea> tried = new ArrayList<>();
        final Deque<Planned> queue = new ArrayDeque<>();
        NewOres newOres;
        Optional<HolderSet<Structure>> fortress;
        /** Whether the bias towards something new applies; decided once the first slots are filled. */
        @Nullable
        Boolean biased;
        /** Whether nothing more will change its slots once they are filled. */
        boolean done;
        int previewed;

        DimensionSearch(MinecraftServer server, ResourceKey<Level> dimension, RandomSource random) {
            this.dimension = dimension;
            this.random = random;
            ServerLevel level = RunAreas.level(server, dimension);
            this.newOres = NewOres.of(level);
            this.fortress = fortressBias(server, level);
        }

        /** Fills the slots with saved candidates; a dimension whose slots are all filled is done. */
        void seed(List<CandidateArea> candidates) {
            for (int i = 0; i < slots.length && i < candidates.size(); i++) {
                slots[i] = candidates.get(i);
                if (slots[i] != null) tried.add(slots[i].area());
            }
            done = Arrays.stream(slots).allMatch(c -> c != null);
        }

        /** Reads the new-ore and undiscovered-block marks of every filled slot again from the Knowledge as it is now. */
        void remark(MinecraftServer server) {
            newOres = NewOres.of(RunAreas.level(server, dimension));
            for (int i = 0; i < slots.length; i++) {
                if (slots[i] != null) slots[i] = new CandidateArea(slots[i].area(), mark(server, slots[i].preview()));
            }
        }

        CandidatePreview mark(MinecraftServer server, CandidatePreview preview) {
            return NewBlocks.mark(server, newOres.mark(preview));
        }

        /**
         * Fills the slot with a previewed area. Once every slot is filled and nothing more is planned, the dimension is
         * done straight away if the rules hold (or the budget is spent), so its candidates show without waiting for
         * other dimensions.
         */
        void fill(MinecraftServer server, int slot, RunArea area, CandidatePreview preview, boolean timedOut) {
            slots[slot] = new CandidateArea(area, mark(server, preview));
            previewed++;
            if (!hasUnfilled() && queue.isEmpty() && (timedOut || !wantsReplacements())) done = true;
        }

        /**
         * Whether the bias towards something new or a fortress wants a candidate replaced, with extra areas left to
         * try. Decides whether the bias towards something new applies on first use (all slots filled).
         */
        boolean wantsReplacements() {
            if (biased == null) {
                biased = newOres.anyLeft() || Arrays.stream(slots).anyMatch(c -> !c.preview().newBlocks().isEmpty());
            }
            boolean replace = biased && !surplusNothingNew().isEmpty();
            int budget = CandidateAreas.COUNT + CandidateAreas.MAX_EXTRA_AREAS - tried.size();
            return budget > 0 && (replace || seekingFortress());
        }

        boolean seekingFortress() {
            return fortress.isPresent() && Arrays.stream(slots).noneMatch(CandidateSearch::hasFortress);
        }

        boolean finished() {
            return done && Arrays.stream(slots).allMatch(c -> c != null);
        }

        boolean hasUnfilled() {
            return Arrays.stream(slots).anyMatch(c -> c == null);
        }

        /**
         * The slots players may see and choose, null until settled, that is once nothing will replace them: once the
         * dimension is done; or, except for the slot the fortress bias replaces as a last resort (the last), a
         * candidate offering something new; or, with no fortress sought, one offering nothing new that the bias towards
         * something new keeps (the first such, every slot before it filled, or any once the bias is waived). Only
         * surplus candidates offering nothing new and fortress targets are ever replaced.
         */
        List<CandidateArea> shown() {
            boolean seekingFortress = seekingFortress();
            boolean waived = Boolean.FALSE.equals(biased);
            List<CandidateArea> shown = new ArrayList<>();
            boolean prefixNew = true;
            for (int i = 0; i < slots.length; i++) {
                CandidateArea c = slots[i];
                boolean settled = false;
                if (c != null && finished()) settled = true;
                else if (c != null && !(seekingFortress && i == slots.length - 1)) {
                    settled = c.preview().offersSomethingNew() || !seekingFortress && (waived || prefixNew);
                }
                shown.add(settled ? c : null);
                prefixNew &= c != null && c.preview().offersSomethingNew();
            }
            return shown;
        }

        /**
         * The next area for an unfilled slot: those already picked first, else areas picked now for every unfilled
         * slot, by the Run-area rules, or once the budget is spent ({@code timedOut}) keeping only their distance.
         */
        Optional<Planned> nextForUnfilled(MinecraftServer server, boolean timedOut) {
            if (!hasUnfilled()) return Optional.empty();
            for (Planned planned : queue) {
                if (slots[planned.slot()] == null) {
                    queue.remove(planned);
                    return Optional.of(planned);
                }
            }
            List<Integer> open = new ArrayList<>();
            for (int i = 0; i < slots.length; i++) if (slots[i] == null) open.add(i);
            List<RunArea> areas = timedOut
                    ? RunAreas.plainCandidates(server, dimension, open.size(), random, tried)
                    : RunAreas.candidates(server, dimension, open.size(), random, tried);
            tried.addAll(areas);
            for (int i = 0; i < open.size(); i++) queue.add(new Planned(open.get(i), areas.get(i)));
            Planned first = queue.stream().filter(p -> slots[p.slot()] == null).findFirst().orElseThrow();
            queue.remove(first);
            return Optional.of(first);
        }

        /** The next replacement the bias wants, planning a batch when none is planned; empty when the rules hold. */
        Optional<Planned> nextRefinement(MinecraftServer server) {
            if (!queue.isEmpty()) return Optional.of(queue.poll());
            if (biased == null) {
                biased = newOres.anyLeft() || Arrays.stream(slots).anyMatch(c -> !c.preview().newBlocks().isEmpty());
            }
            List<Integer> replace = biased ? surplusNothingNew() : new ArrayList<>();
            boolean seekFortress = fortress.isPresent() && Arrays.stream(slots).noneMatch(CandidateSearch::hasFortress);
            int budget = CandidateAreas.COUNT + CandidateAreas.MAX_EXTRA_AREAS - tried.size();
            if (budget <= 0 || replace.isEmpty() && !seekFortress) return Optional.empty();
            if (seekFortress) {
                Optional<RunArea> near = RunAreas.nearStructure(server, dimension, random, tried, fortress.get());
                if (near.isPresent()) {
                    // In place of a surplus candidate offering nothing new if there is one, so both rules gain.
                    int slot = replace.isEmpty() ? lastNothingNewOrLast() : replace.removeFirst();
                    tried.add(near.get());
                    queue.add(new Planned(slot, near.get()));
                    budget--;
                } else {
                    McIncrementalPrestige.LOGGER.warn("Candidate areas: no free area with a {} found in {}",
                            FORTRESS.location(), dimension.location());
                    fortress = Optional.empty();
                }
            }
            int extra = Math.min(replace.size(), budget);
            if (extra > 0) {
                List<RunArea> more = RunAreas.candidates(server, dimension, extra, random, tried);
                tried.addAll(more);
                for (int i = 0; i < extra; i++) queue.add(new Planned(replace.get(i), more.get(i)));
            }
            // Nothing planned: the fortress was given up, so the rules are checked again.
            return queue.isEmpty() ? nextRefinement(server) : Optional.of(queue.poll());
        }

        /** The positions of the candidates offering nothing new, except the first such one. */
        private List<Integer> surplusNothingNew() {
            List<Integer> surplus = new ArrayList<>();
            boolean first = true;
            for (int i = 0; i < slots.length; i++) {
                if (slots[i].preview().offersSomethingNew()) continue;
                if (first) first = false;
                else surplus.add(i);
            }
            return surplus;
        }

        /** The last candidate offering nothing new, or the last candidate if they all offer something. */
        private int lastNothingNewOrLast() {
            for (int i = slots.length - 1; i >= 0; i--) if (!slots[i].preview().offersSomethingNew()) return i;
            return slots.length - 1;
        }
    }

    /** The Nether fortress structure. */
    private static final ResourceKey<Structure> FORTRESS = BuiltinStructures.FORTRESS;

    /** The fortress to seek in {@code level}: in the Nether, while Knowledge lacks Blaze Powder; otherwise none. */
    private static Optional<HolderSet<Structure>> fortressBias(MinecraftServer server, ServerLevel level) {
        if (!level.dimension().equals(Level.NETHER) || WorldEmc.knows(server, new ItemStack(Items.BLAZE_POWDER))) {
            return Optional.empty();
        }
        return level.registryAccess().registryOrThrow(Registries.STRUCTURE).getHolder(FORTRESS).map(HolderSet::direct);
    }

    private static boolean hasFortress(@Nullable CandidateArea candidate) {
        return candidate != null && candidate.preview().structures().contains(FORTRESS.location());
    }
}
