package io.github.vexedpanda.mcincremental.prestige.gametest;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import io.github.vexedpanda.mcincremental.prestige.controller.CandidateArea;
import io.github.vexedpanda.mcincremental.prestige.controller.CandidateAreas;
import io.github.vexedpanda.mcincremental.prestige.controller.CandidateSearch;
import io.github.vexedpanda.mcincremental.prestige.run.RunArea;
import io.github.vexedpanda.mcincremental.prestige.run.RunAreas;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * The candidate search (spec 2, VexedPanda/Mc-incremental#123): a resumable job across server ticks with one 30 s
 * budget, a live screen, and a background search after a cancel. These tests start a Prestige without running the
 * search to its end ({@link #startPrestige}), then let the server tick. Each has its own batch.
 */
@GameTestHolder(McIncrementalPrestige.MODID)
@PrefixGameTestTemplate(false)
public class CandidateSearchGameTests {
    /**
     * The GameTest server ticks as fast as it can, without waiting between ticks, while chunks generate on worker
     * threads at their own pace: a tick count says little about time. So tests that wait on the search allow any number
     * of ticks and wait on the wall clock instead ({@link #within}).
     */
    static final int SEARCH_TIMEOUT_TICKS = 100_000_000;
    /** How long a test waits for one step of the search (a Nether area can take seconds on the GameTest server). */
    private static final int WAIT_SECONDS = 60;

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "search_ticks", timeoutTicks = SEARCH_TIMEOUT_TICKS)
    public static void theSearchRunsAcrossTicksWhilePlayersAreHeld(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        Runnable restore = PrestigeGameTests.saveWorld(helper);
        int[] startTick = new int[1];
        helper.startSequence()
                .thenExecute(() -> {
                    startPrestige(helper);

                    helper.assertTrue(CandidateSearch.isSearching(server), "The Prestige should start a search");
                    helper.assertTrue(CandidateAreas.isOffered(server), "Players should be held from the start of the search");
                    helper.assertTrue(CandidateAreas.offered(server).isEmpty(),
                            "No area should be previewed in the Prestige's own tick, got " + CandidateAreas.offered(server));
                    startTick[0] = server.getTickCount();
                })
                .thenWaitUntil(within(helper, () -> helper.assertFalse(CandidateSearch.isSearching(server), "Still searching")))
                .thenExecute(() -> {
                    helper.assertTrue(CandidateAreas.offered(server).size() == 3,
                            "The search should offer 3 candidates, got " + CandidateAreas.offered(server));
                    int ticks = server.getTickCount() - startTick[0];
                    helper.assertTrue(ticks >= 3, "At most one area should be previewed per tick, but 3 took " + ticks + " ticks");
                })
                .thenExecute(restore)
                .thenSucceed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "search_choose", timeoutTicks = SEARCH_TIMEOUT_TICKS)
    public static void aCandidateCanBeChosenOnlyOnceShownAndAChoiceStopsTheSearch(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        MinecraftServer server = helper.getLevel().getServer();
        Runnable[] restore = new Runnable[2];
        int[] runs = new int[1];
        helper.startSequence()
                .thenWaitUntil(within(helper, () -> GameTests.assertEmcMapBuilt(helper)))
                .thenExecute(() -> {
                    restore[0] = PrestigeGameTests.saveWorld(helper);
                    // Nothing known, not even the test world's dirt: every candidate offers something new, so each is
                    // shown as soon as it is previewed.
                    restore[1] = GameTests.replaceKnowledge(server, List.of());
                    runs[0] = RunAreas.runNumber(server);
                    startPrestige(helper);

                    helper.assertTrue(CandidateAreaGameTests.choose(helper, 1) == 0,
                            "A candidate not found yet can't be chosen");
                    helper.assertTrue(CandidateAreas.isOffered(server) && CandidateSearch.isSearching(server),
                            "A refused choice should leave the search running");
                })
                .thenWaitUntil(within(helper, () -> helper.assertTrue(CandidateAreas.offeredSlots(server).get(0).isPresent(),
                        "Candidate 1 not shown yet")))
                .thenExecute(() -> {
                    helper.assertTrue(CandidateSearch.isSearching(server), "Precondition: the search is still running");
                    RunArea first = CandidateAreas.offeredSlots(server).get(0).orElseThrow().area();
                    helper.assertTrue(CandidateAreaGameTests.choose(helper, 3) == 0, "Candidate 3 isn't found yet");

                    helper.assertTrue(CandidateAreaGameTests.choose(helper, 1) == 1, "A shown candidate can be chosen mid-search");

                    helper.assertTrue(RunAreas.current(server).equals(Optional.of(first)) && RunAreas.runNumber(server) == runs[0] + 1,
                            "The Run should start in candidate 1's area " + first);
                    helper.assertFalse(CandidateSearch.isSearching(server) || CandidateSearch.isSearchingInBackground(server),
                            "Starting a Run should stop the search");
                    helper.assertTrue(CandidateAreas.parkedByDimension(server).isEmpty(), "A choice parks nothing");
                })
                .thenExecute(() -> {
                    restore[1].run();
                    restore[0].run();
                })
                .thenSucceed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "search_shown_per_dimension", timeoutTicks = SEARCH_TIMEOUT_TICKS)
    public static void aDimensionsCandidatesAreShownAsSoonAsItIsDone(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        MinecraftServer server = helper.getLevel().getServer();
        Runnable[] restore = new Runnable[2];
        helper.startSequence()
                .thenWaitUntil(within(helper, () -> GameTests.assertEmcMapBuilt(helper)))
                .thenExecute(() -> {
                    restore[0] = PrestigeGameTests.saveWorld(helper);
                    NetherRunGameTests.openNether(server);
                    // Only the test world's terrain known: Overworld candidates offer nothing new and nothing is new
                    // anywhere there, so its 3 are final as soon as they are previewed.
                    restore[1] = GameTests.replaceKnowledge(server, List.of(new ItemStack(Items.DIRT), new ItemStack(Items.GRASS_BLOCK)));
                    startPrestige(helper);
                })
                .thenWaitUntil(within(helper, () -> helper.assertTrue(
                        CandidateAreas.offeredByDimension(server).get(Level.OVERWORLD).size() == 3, "The Overworld's candidates aren't shown yet")))
                .thenExecute(() -> helper.assertTrue(CandidateSearch.previewed(server).get(Level.NETHER) < 3,
                        "The Overworld's candidates should show before the Nether's are all previewed, got " + CandidateSearch.previewed(server)))
                .thenExecute(() -> {
                    restore[1].run();
                    restore[0].run();
                })
                .thenSucceed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "search_shown_first_nothing_new", timeoutTicks = SEARCH_TIMEOUT_TICKS)
    public static void theCandidateTheBiasKeepsIsShownBeforeTheOthersAreReplaced(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        MinecraftServer server = helper.getLevel().getServer();
        Runnable[] restore = new Runnable[3];
        helper.startSequence()
                .thenWaitUntil(within(helper, () -> GameTests.assertEmcMapBuilt(helper)))
                .thenExecute(() -> {
                    restore[0] = PrestigeGameTests.saveWorld(helper);
                    // Clay (undiscovered) in the first area, the rest nothing new: the bias keeps candidate 2 (the
                    // first offering nothing new) and replaces candidate 3.
                    restore[1] = GameTests.replaceKnowledge(server, List.of(new ItemStack(Items.DIRT), new ItemStack(Items.GRASS_BLOCK)));
                    restore[2] = placeClayInFirstArea(server, 80);
                    startPrestige(helper);
                })
                .thenWaitUntil(within(helper, () -> helper.assertTrue(CandidateAreas.offeredSlots(server).get(1).isPresent(),
                        "Candidate 2 isn't shown yet")))
                .thenExecute(() -> helper.assertTrue(CandidateSearch.isSearching(server),
                        "Candidate 2 should show while the bias still replaces candidate 3"))
                .thenExecute(() -> {
                    restore[2].run();
                    restore[1].run();
                    restore[0].run();
                })
                .thenSucceed();
    }

    /**
     * Puts clay (undiscovered with only the test world's terrain known) underground in the centre chunk of the first
     * Overworld area a Prestige with this seed picks, then seeds the overworld's random so the next Prestige does.
     * @return what removes the clay
     */
    private static Runnable placeClayInFirstArea(MinecraftServer server, long seed) {
        return placeClay(server, seed, 0);
    }

    /**
     * {@link #placeClayInFirstArea} in each of the areas, by their index in the order a Prestige with this seed tries
     * them ({@link CandidateAreaGameTests#predictReRoll}: the 3 it offers first, then the bias's replacements).
     */
    private static Runnable placeClay(MinecraftServer server, long seed, int... indices) {
        List<RunArea> areas = CandidateAreaGameTests.predictReRoll(server, seed, Arrays.stream(indices).max().orElse(0) + 1);
        ServerLevel level = server.overworld();
        List<Runnable> undo = new ArrayList<>();
        for (int i : indices) {
            RunArea area = areas.get(i);
            BlockPos clayAt = new BlockPos(area.centre().getMiddleBlockX(), level.getMinBuildHeight() + 10, area.centre().getMiddleBlockZ());
            BlockState clayWas = level.getBlockState(clayAt);
            level.setBlock(clayAt, Blocks.CLAY.defaultBlockState(), 2);
            undo.add(() -> level.setBlock(clayAt, clayWas, 2));
        }
        level.getRandom().setSeed(seed);
        return () -> undo.forEach(Runnable::run);
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "search_budget", timeoutTicks = SEARCH_TIMEOUT_TICKS)
    public static void whenTheBudgetRunsOutEveryOpenDimensionStillOffersThree(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        MinecraftServer server = helper.getLevel().getServer();
        Runnable[] restore = new Runnable[3];
        long[] now = {0};
        helper.startSequence()
                .thenWaitUntil(within(helper, () -> GameTests.assertEmcMapBuilt(helper)))
                .thenExecute(() -> {
                    restore[0] = PrestigeGameTests.saveWorld(helper);
                    NetherRunGameTests.openNether(server);
                    // Only the test world's terrain known, and clay (undiscovered) in the Overworld's first area: the
                    // bias towards something new applies, and would replace candidates 2 and 3 (nothing new) by up to
                    // 6 more areas.
                    restore[1] = GameTests.replaceKnowledge(server, List.of(new ItemStack(Items.DIRT), new ItemStack(Items.GRASS_BLOCK)));
                    restore[2] = placeClayInFirstArea(server, 79);
                    // A fake clock: no search time passes until the test says so.
                    CandidateSearch.useClock(() -> now[0]);
                    startPrestige(helper);
                })
                .thenWaitUntil(within(helper, () -> helper.assertTrue(totalPreviewed(server) >= 1, "Nothing previewed yet")))
                .thenExecute(() -> helper.assertTrue(totalPreviewed(server) < 6, "Precondition: the search is far from done"))
                // A second per tick: the search counts at most a second for the gap between two ticks.
                .thenWaitUntil(within(helper, () -> {
                    now[0] += 1_000_000_000L;
                    helper.assertTrue(CandidateSearch.progress(server).budgetUsed() >= 1, "The budget isn't spent yet");
                }))
                .thenWaitUntil(within(helper, () -> helper.assertFalse(CandidateSearch.isSearching(server), "Still searching")))
                .thenExecute(() -> {
                    Map<ResourceKey<Level>, List<CandidateArea>> offered = CandidateAreas.offeredByDimension(server);
                    helper.assertTrue(List.copyOf(offered.keySet()).equals(List.of(Level.OVERWORLD, Level.NETHER)),
                            "Both open dimensions should offer candidates, got " + offered.keySet());
                    for (List<CandidateArea> candidates : offered.values()) {
                        helper.assertTrue(candidates.size() == 3, "Each open dimension should offer 3 candidates, got " + offered);
                        for (CandidateArea candidate : candidates) {
                            helper.assertTrue(candidate.preview().biome().isPresent(),
                                    "Every candidate offered after a timeout is previewed, got " + candidate);
                        }
                    }
                    // Past the budget, only the slots still empty are filled: no area is spent on the bias.
                    helper.assertTrue(totalPreviewed(server) == 6,
                            "After the budget ran out only the 6 slots should be previewed, got " + CandidateSearch.previewed(server));
                })
                .thenExecute(() -> {
                    restore[2].run();
                    restore[1].run();
                    restore[0].run();
                })
                .thenSucceed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "search_fallback_background", timeoutTicks = SEARCH_TIMEOUT_TICKS)
    public static void afterATimeoutAndACancelTheBackgroundReplacesAFallbackSlotWithOneThatMeetsTheRules(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        MinecraftServer server = helper.getLevel().getServer();
        Runnable[] restore = new Runnable[3];
        long[] now = {0};
        List<RunArea> tries = new ArrayList<>();
        List<CandidateArea> shown = new ArrayList<>();
        helper.startSequence()
                .thenWaitUntil(within(helper, () -> GameTests.assertEmcMapBuilt(helper)))
                .thenExecute(() -> {
                    restore[0] = PrestigeGameTests.saveWorld(helper);
                    // Only the test world's terrain known, clay (undiscovered) in the first area and in the bias's first
                    // replacement: candidate 3 (a second one offering nothing new) breaks the something-new rule until
                    // it is replaced by the 4th area tried.
                    restore[1] = GameTests.replaceKnowledge(server, List.of(new ItemStack(Items.DIRT), new ItemStack(Items.GRASS_BLOCK)));
                    tries.addAll(CandidateAreaGameTests.predictReRoll(server, 83, 4));
                    restore[2] = placeClay(server, 83, 0, 3);
                    CandidateSearch.useClock(() -> now[0]);
                    CandidateSearch.useServerBehind(() -> false);
                    startPrestige(helper);
                })
                // A second per tick: the foreground counts the gaps between ticks, so its budget runs out.
                .thenWaitUntil(within(helper, () -> {
                    now[0] += 1_000_000_000L;
                    helper.assertFalse(CandidateSearch.isSearching(server), "The foreground search hasn't timed out yet");
                }))
                .thenExecute(() -> {
                    shown.addAll(CandidateAreas.offered(server));
                    helper.assertTrue(shown.stream().map(CandidateArea::area).toList().equals(tries.subList(0, 3)),
                            "Precondition: the timeout came before any replacement, offering " + tries.subList(0, 3) + ", got " + shown);
                    helper.assertFalse(shown.get(2).preview().offersSomethingNew(),
                            "Precondition: candidate 3 is a fallback, a second one offering nothing new: " + shown.get(2));

                    helper.assertTrue(CandidateAreaGameTests.cancel(helper) == 1, "Cancel should work after the timeout");
                    helper.assertTrue(CandidateSearch.isSearchingInBackground(server),
                            "After a cancel, the background search should go on replacing the fallback slot");
                })
                .thenWaitUntil(within(helper, () -> {
                    now[0] += 1_000_000_000L;
                    helper.assertFalse(CandidateSearch.isSearchingInBackground(server), "Still searching in the background");
                }))
                .thenExecute(() -> {
                    List<Optional<CandidateArea>> parked = CandidateAreas.parkedByDimension(server).get(Level.OVERWORLD);
                    List<RunArea> areas = parked.stream().map(slot -> slot.orElseThrow().area()).toList();
                    helper.assertTrue(areas.equals(List.of(tries.get(0), tries.get(1), tries.get(3))),
                            "The background should replace fallback candidate 3 by the 4th area tried, "
                                    + List.of(tries.get(0), tries.get(1), tries.get(3)) + ", got " + areas);
                    helper.assertTrue(parked.get(2).orElseThrow().preview().offersSomethingNew(),
                            "The replacement should meet the something-new rule: " + parked.get(2));

                    startPrestige(helper);

                    helper.assertFalse(CandidateSearch.isSearching(server), "The next Prestige should need no search");
                    helper.assertTrue(CandidateAreas.offered(server).stream().map(CandidateArea::area).toList().equals(areas),
                            "The next Prestige should offer the updated parked candidates " + areas + ", got " + CandidateAreas.offered(server));
                })
                .thenExecute(() -> {
                    restore[2].run();
                    restore[1].run();
                    restore[0].run();
                })
                .thenSucceed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "search_background_work_time", timeoutTicks = SEARCH_TIMEOUT_TICKS)
    public static void theBackgroundCountsOnlyItsWorkAgainstTheBudgetNotTheGapsBetweenTicks(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        Runnable restore = PrestigeGameTests.saveWorld(helper);
        long[] now = {0};
        int[] backgroundTicks = {0};
        helper.startSequence()
                .thenExecute(() -> {
                    // A fake clock that stands still within a tick: the search's own work takes no time.
                    CandidateSearch.useClock(() -> now[0]);
                    CandidateSearch.useServerBehind(() -> false);
                    startPrestige(helper);
                })
                .thenWaitUntil(within(helper, () -> helper.assertTrue(totalPreviewed(server) >= 1, "Nothing previewed yet")))
                .thenExecute(() -> {
                    helper.assertTrue(totalPreviewed(server) < 3 && CandidateSearch.isSearching(server), "Precondition: the search is mid-way");
                    CandidateAreaGameTests.cancel(helper);
                })
                // A second passes between each two background ticks.
                .thenWaitUntil(within(helper, () -> {
                    now[0] += 1_000_000_000L;
                    backgroundTicks[0]++;
                    helper.assertFalse(CandidateSearch.isSearchingInBackground(server), "Still searching in the background");
                }))
                .thenExecute(() -> {
                    helper.assertTrue(backgroundTicks[0] >= 2, "Precondition: the background search spanned ticks, got " + backgroundTicks[0]);

                    startPrestige(helper);

                    float used = CandidateSearch.progress(server).budgetUsed();
                    helper.assertTrue(used == 0,
                            "The background should count only its work time (none on a still clock), not the "
                                    + backgroundTicks[0] + " s between its ticks; budget used: " + used);
                })
                .thenExecute(restore)
                .thenSucceed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "search_cancel", timeoutTicks = SEARCH_TIMEOUT_TICKS)
    public static void aCancelMidSearchParksWhatWasFoundAndTheBackgroundSearchFillsTheRest(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        Runnable restore = PrestigeGameTests.saveWorld(helper);
        int[] runs = new int[1];
        List<RunArea> parked = new ArrayList<>();
        helper.startSequence()
                .thenExecute(() -> {
                    CandidateSearch.useServerBehind(() -> false);
                    runs[0] = RunAreas.runNumber(server);
                    startPrestige(helper);
                })
                .thenWaitUntil(within(helper, () -> helper.assertTrue(totalPreviewed(server) >= 1, "Nothing previewed yet")))
                .thenExecute(() -> {
                    int found = totalPreviewed(server);
                    helper.assertTrue(found < 3 && CandidateSearch.isSearching(server), "Precondition: the search is mid-way");

                    helper.assertTrue(CandidateAreaGameTests.cancel(helper) == 1, "Cancel should work during the search");

                    helper.assertFalse(CandidateAreas.isOffered(server), "A cancel ends the choice: players are released");
                    helper.assertFalse(CandidateSearch.isSearching(server), "A cancel stops the foreground search");
                    helper.assertTrue(RunAreas.runNumber(server) == runs[0], "A cancel leaves the Run untouched");
                    List<Optional<CandidateArea>> slots = CandidateAreas.parkedByDimension(server).get(Level.OVERWORLD);
                    helper.assertTrue(slots != null && slots.stream().filter(Optional::isPresent).count() == found,
                            "The " + found + " candidates found so far should be parked, got " + slots);
                    helper.assertTrue(CandidateSearch.isSearchingInBackground(server), "The search should go on in the background");
                })
                .thenWaitUntil(within(helper, () -> helper.assertFalse(CandidateSearch.isSearchingInBackground(server), "Still searching in the background")))
                .thenExecute(() -> {
                    List<Optional<CandidateArea>> slots = CandidateAreas.parkedByDimension(server).get(Level.OVERWORLD);
                    helper.assertTrue(slots.size() == 3 && slots.stream().allMatch(Optional::isPresent),
                            "The background search should fill every parked slot, got " + slots);
                    slots.forEach(slot -> parked.add(slot.orElseThrow().area()));

                    startPrestige(helper);

                    helper.assertFalse(CandidateSearch.isSearching(server), "The next Prestige should need no search");
                    helper.assertTrue(CandidateAreas.offered(server).stream().map(CandidateArea::area).toList().equals(parked),
                            "The next Prestige should offer the parked candidates at once, " + parked + ", got " + CandidateAreas.offered(server));
                })
                .thenExecute(restore)
                .thenSucceed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "search_behind", timeoutTicks = SEARCH_TIMEOUT_TICKS)
    public static void theBackgroundSearchPausesWhileTheServerIsBehind(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        Runnable restore = PrestigeGameTests.saveWorld(helper);
        boolean[] behind = {false};
        int[] previewed = new int[1];
        helper.startSequence()
                .thenExecute(() -> {
                    CandidateSearch.useServerBehind(() -> behind[0]);
                    startPrestige(helper);
                })
                .thenWaitUntil(within(helper, () -> helper.assertTrue(totalPreviewed(server) >= 1, "Nothing previewed yet")))
                .thenExecute(() -> {
                    CandidateAreaGameTests.cancel(helper);
                    behind[0] = true;
                    previewed[0] = totalPreviewed(server);
                })
                // Long enough for the next area's chunks to generate.
                .thenWaitUntil(secondsPassed(3))
                .thenExecute(() -> {
                    helper.assertTrue(totalPreviewed(server) == previewed[0],
                            "While the server is behind, the background search should preview nothing: " + previewed[0]
                                    + " before, got " + CandidateSearch.previewed(server));
                    helper.assertTrue(CandidateSearch.isSearchingInBackground(server), "It should only pause");
                    behind[0] = false;
                })
                .thenWaitUntil(within(helper, () -> helper.assertFalse(CandidateSearch.isSearchingInBackground(server), "Still searching in the background")))
                .thenExecute(() -> helper.assertTrue(CandidateAreas.parkedByDimension(server).get(Level.OVERWORLD).stream().allMatch(Optional::isPresent),
                        "Once the server caught up, the background search should fill every slot"))
                .thenExecute(restore)
                .thenSucceed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "search_gate", timeoutTicks = SEARCH_TIMEOUT_TICKS)
    public static void aGateOpeningAfterACancelAddsItsDimensionToTheBackgroundSearch(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        Runnable restore = PrestigeGameTests.saveWorld(helper);
        List<CandidateArea> overworld = new ArrayList<>();
        helper.startSequence()
                .thenExecute(() -> {
                    CandidateSearch.useServerBehind(() -> false);
                    PrestigeGameTests.runPrestigeCommand(helper); // the whole search: the Nether's gate is closed
                    overworld.addAll(CandidateAreas.offered(server));
                    CandidateAreaGameTests.cancel(helper);

                    NetherRunGameTests.openNether(server);
                })
                .thenWaitUntil(within(helper, () -> {
                    List<Optional<CandidateArea>> nether = CandidateAreas.parkedByDimension(server).get(Level.NETHER);
                    helper.assertTrue(nether != null && nether.stream().allMatch(Optional::isPresent)
                            && !CandidateSearch.isSearchingInBackground(server), "The Nether isn't searched yet: " + nether);
                }))
                .thenExecute(() -> {
                    startPrestige(helper);

                    helper.assertFalse(CandidateSearch.isSearching(server), "The next Prestige should need no search");
                    Map<ResourceKey<Level>, List<CandidateArea>> offered = CandidateAreas.offeredByDimension(server);
                    helper.assertTrue(offered.get(Level.OVERWORLD).equals(overworld),
                            "The parked Overworld candidates should be offered again, " + overworld + ", got " + offered.get(Level.OVERWORLD));
                    helper.assertTrue(offered.get(Level.NETHER) != null && offered.get(Level.NETHER).size() == 3,
                            "The Nether, opened after the cancel, should offer 3 candidates, got " + offered);
                })
                .thenExecute(restore)
                .thenSucceed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "search_restart", timeoutTicks = SEARCH_TIMEOUT_TICKS)
    public static void aRestartMidSearchKeepsWhatWasFoundAndTheSearchGoesOn(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        MinecraftServer server = helper.getLevel().getServer();
        Runnable[] restore = new Runnable[2];
        RunArea[] first = new RunArea[1];
        helper.startSequence()
                .thenWaitUntil(within(helper, () -> GameTests.assertEmcMapBuilt(helper)))
                .thenExecute(() -> {
                    restore[0] = PrestigeGameTests.saveWorld(helper);
                    // Every candidate offers something new (the dirt), so each is shown as soon as it is previewed.
                    restore[1] = GameTests.replaceKnowledge(server, List.of());
                    startPrestige(helper);
                })
                .thenWaitUntil(within(helper, () -> helper.assertTrue(CandidateAreas.offeredSlots(server).get(0).isPresent(), "Candidate 1 not shown yet")))
                .thenExecute(() -> {
                    first[0] = CandidateAreas.offeredSlots(server).get(0).orElseThrow().area();
                    helper.assertTrue(CandidateSearch.isSearching(server), "Precondition: the search is mid-way");

                    RunRestartGameTests.simulateRestart(server);

                    helper.assertTrue(CandidateAreas.isOffered(server), "After a restart the world should still be choosing");
                    helper.assertTrue(CandidateAreas.offeredSlots(server).get(0).map(CandidateArea::area).equals(Optional.of(first[0])),
                            "Candidate 1 should survive the restart, got " + CandidateAreas.offeredSlots(server));
                })
                .thenWaitUntil(within(helper, () -> helper.assertTrue(CandidateAreas.offered(server).size() == 3 && !CandidateSearch.isSearching(server),
                        "The search hasn't finished after the restart: " + CandidateAreas.offeredSlots(server))))
                .thenExecute(() -> helper.assertTrue(CandidateAreas.offered(server).get(0).area().equals(first[0]),
                        "The search should go on from what it had found, keeping candidate 1 " + first[0]))
                .thenExecute(() -> {
                    restore[1].run();
                    restore[0].run();
                })
                .thenSucceed();
    }

    /**
     * {@code check} for {@code thenWaitUntil}, failing the test outright once it has kept failing for {@link
     * #WAIT_SECONDS} of wall-clock time since its first try.
     */
    private static Runnable within(GameTestHelper helper, Runnable check) {
        long[] deadline = {0};
        return () -> {
            if (deadline[0] == 0) deadline[0] = System.nanoTime() + WAIT_SECONDS * 1_000_000_000L;
            try {
                check.run();
            } catch (GameTestAssertException e) {
                // A sequence only retries a failed check: a task run at a tick fails the test.
                if (System.nanoTime() > deadline[0]) helper.runAfterDelay(1, () -> helper.fail("After " + WAIT_SECONDS + " s: " + e.getMessage()));
                throw e;
            }
        };
    }

    /** For {@code thenWaitUntil}: passes once {@code seconds} of wall-clock time have passed since its first try. */
    private static Runnable secondsPassed(int seconds) {
        long[] until = {0};
        return () -> {
            if (until[0] == 0) until[0] = System.nanoTime() + seconds * 1_000_000_000L;
            if (System.nanoTime() < until[0]) throw new GameTestAssertException("Waiting " + seconds + " s");
        };
    }

    private static int totalPreviewed(MinecraftServer server) {
        return CandidateSearch.previewed(server).values().stream().mapToInt(Integer::intValue).sum();
    }

    /** Runs {@code /prestige} as the server console and returns at once, with the search started and not run. */
    static void startPrestige(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "prestige");
    }
}
