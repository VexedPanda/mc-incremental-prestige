package io.github.vexedpanda.mcincremental.prestige.gametest;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import io.github.vexedpanda.mcincremental.prestige.controller.CandidateArea;
import io.github.vexedpanda.mcincremental.prestige.controller.CandidateAreas;
import io.github.vexedpanda.mcincremental.prestige.emc.WorldEmc;
import io.github.vexedpanda.mcincremental.prestige.gate.DimensionGates;
import io.github.vexedpanda.mcincremental.prestige.network.CandidatesPayload;
import io.github.vexedpanda.mcincremental.prestige.run.RunArea;
import io.github.vexedpanda.mcincremental.prestige.run.RunAreaConfig;
import io.github.vexedpanda.mcincremental.prestige.run.EndRules;
import io.github.vexedpanda.mcincremental.prestige.run.RunAreaSearch;
import io.github.vexedpanda.mcincremental.prestige.run.SpawnSearch;
import io.github.vexedpanda.mcincremental.prestige.run.RunAreas;
import io.github.vexedpanda.mcincremental.prestige.run.RunDimensionLock;
import io.github.vexedpanda.mcincremental.prestige.sweep.RunSnapshots;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.TheEndGatewayBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.portal.DimensionTransition;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * End Runs (spec 2 slice 3, pack ADR-0008): a Prestige offers End candidates once the End's gate is open, only on the
 * outer islands and holding land, and an End Run is confined, spawned, respawned and swept in the End, with its exit
 * portal shut. The GameTest world's End is the normal generated End (seed 0, no structures). Gate state, the visited
 * Run areas and Knowledge are shared by every test and persist, so each test sets what it needs and puts it back. Each
 * runs in its own batch.
 */
@GameTestHolder(McIncrementalPrestige.MODID)
@PrefixGameTestTemplate(false)
public class EndRunGameTests {
    /** Vanilla's main End island zone: chunks with x² + z² ≤ 4096 (TheEndBiomeSource, the end island density). */
    private static final long MAIN_ISLAND_CHUNKS_SQUARED = 64 * 64;

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "end_outer_islands")
    public static void endCandidatesAreNeverOnTheMainIsland(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        List<RunArea> visited = RunAreas.visited(server);
        int savedMin = RunAreaConfig.MIN_DISTANCE_CHUNKS.get();
        // A short spacing, so areas placed around an unpushed start would land on the main island.
        int min = 16;
        RunAreaConfig.MIN_DISTANCE_CHUNKS.set(min);
        try {
            // The last Overworld area at 0,0: before any End Run, End areas start from it (scale 1), right on the
            // dragon's island, so the start must be pushed out past the outer-island boundary.
            RunAreas.replaceVisited(server, List.of(new RunArea(Level.OVERWORLD, new ChunkPos(0, 0), 1)));
            List<RunArea> picked = new ArrayList<>();
            picked.addAll(RunAreas.candidates(server, Level.END, 6, c -> false));
            // Every centre "unsuitable" (the land rule failing everywhere): the fallback drops the land rule, never
            // the outer-island one.
            picked.addAll(RunAreas.candidates(server, Level.END, 3, c -> true));
            // Once the budget is spent: distance only, still never the main island.
            picked.addAll(new RunAreaSearch(server, Level.END, CandidateAreas.pickingRandom(server.overworld()), List.of()).plainCandidates(3));
            // Also from a start just inside the boundary.
            RunAreas.replaceVisited(server, List.of(new RunArea(Level.OVERWORLD, new ChunkPos(30, -20), 1)));
            picked.addAll(RunAreas.candidates(server, Level.END, 6, c -> false));
            for (RunArea area : picked) {
                helper.assertTrue(area.dimension().equals(Level.END), "An End candidate should be an End area, got " + area);
                for (int x = area.centre().x - area.radiusChunks(); x <= area.centre().x + area.radiusChunks(); x++) {
                    for (int z = area.centre().z - area.radiusChunks(); z <= area.centre().z + area.radiusChunks(); z++) {
                        helper.assertTrue((long) x * x + (long) z * z > MAIN_ISLAND_CHUNKS_SQUARED,
                                "End candidate " + area.centre() + " reaches chunk " + x + "," + z + ", inside the main island zone");
                    }
                }
                double distance = Math.sqrt((double) area.centre().x * area.centre().x + (double) area.centre().z * area.centre().z);
                helper.assertTrue(distance <= 64 + 4 * min,
                        "End candidates should start from just past the outer-island boundary, got " + area.centre() + ", " + distance + " chunks out");
            }
        } finally {
            RunAreaConfig.MIN_DISTANCE_CHUNKS.set(savedMin);
            RunAreas.replaceVisited(server, visited);
        }
        helper.succeed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "end_land_seam")
    public static void endCandidatesAreRepickedUntilTheyHoldEnoughLandWithAFallback(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        // Stand in for void areas: the first 5 centres checked hold too little land.
        Set<ChunkPos> voids = new HashSet<>();
        List<RunArea> candidates = RunAreas.candidates(server, Level.END, 3, c -> voids.contains(c) || voids.size() < 5 && voids.add(c));
        helper.assertTrue(voids.size() == 5, "The land check should have rejected 5 centres, got " + voids.size());
        helper.assertTrue(candidates.size() == 3, "3 candidates should be found, got " + candidates);
        for (RunArea candidate : candidates) {
            helper.assertTrue(candidate.dimension().equals(Level.END), "Candidate " + candidate + " should be in the End");
            helper.assertFalse(voids.contains(candidate.centre()), "Candidate " + candidate.centre() + " is a fake void area");
        }
        // Every area void: the land rule is dropped rather than offering nothing (the outer-island one stays).
        List<RunArea> fallback = RunAreas.candidates(server, Level.END, 1, c -> true);
        helper.assertTrue(fallback.size() == 1 && fallback.getFirst().dimension().equals(Level.END)
                        && !EndRules.isOnEndMainIsland(fallback.getFirst()),
                "With every area unsuitable, an outer-island End area should still be found, got " + fallback);
        helper.succeed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "end_land_check", timeoutTicks = 1200)
    public static void theLandCheckAgreesWithTheGeneratedEnd(GameTestHelper helper) {
        ServerLevel end = helper.getLevel().getServer().getLevel(Level.END);
        int radius = RunAreaConfig.RADIUS_CHUNKS.get();
        RunArea land = null, empty = null;
        long nanos = 0;
        int checked = 0;
        // Outer-island areas on a grid; the check reads only the generator's noise, so searching is cheap, and the
        // generated chunks are the oracle. Clear cases only: mostly land, and no land at all.
        for (int i = 0; i < 400 && (land == null || empty == null); i++) {
            RunArea area = new RunArea(Level.END, new ChunkPos(90 + 3 * (i % 20), -30 + 3 * (i / 20)), radius);
            long start = System.nanoTime();
            double share = EndRules.endLandShare(end, area);
            nanos += System.nanoTime() - start;
            checked++;
            if (share >= 0.5 && land == null) land = area;
            if (share == 0 && empty == null) empty = area;
        }
        McIncrementalPrestige.LOGGER.info("End land check: {} areas in {} ms", checked, nanos / 1_000_000);
        helper.assertTrue(land != null && empty != null, "The outer End should have both land and void areas, got " + land + ", " + empty);
        double landShare = generatedLandShare(end, land);
        helper.assertTrue(landShare >= EndRules.END_MIN_LAND_SHARE,
                "Area " + land.centre() + " counts as mostly land, so its generated columns should be at least 25% land, got " + landShare);
        double emptyShare = generatedLandShare(end, empty);
        helper.assertTrue(emptyShare < EndRules.END_MIN_LAND_SHARE,
                "Area " + empty.centre() + " counts as void, so its generated columns should be under 25% land, got " + emptyShare);
        helper.succeed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "end_land_rule", timeoutTicks = 1200)
    public static void endCandidatesHoldAtLeastAQuarterLand(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel end = server.getLevel(Level.END);
        List<RunArea> visited = RunAreas.visited(server);
        try {
            RunAreas.replaceVisited(server, List.of(new RunArea(Level.OVERWORLD, new ChunkPos(0, 0), 1)));
            // Seeded, so every run checks the same 12 areas.
            double least = 1;
            for (long seed = 3301; seed <= 3304; seed++) {
                for (RunArea area : RunAreas.candidates(server, Level.END, 3, RandomSource.create(seed), List.of())) {
                    double share = generatedLandShare(end, area);
                    least = Math.min(least, share);
                    helper.assertTrue(share >= EndRules.END_MIN_LAND_SHARE - 0.03,
                            "End candidate " + area.centre() + " should hold at least 25% land, got " + share);
                }
            }
            McIncrementalPrestige.LOGGER.info("End land rule: least generated land share of 12 candidates {}", least);
        } finally {
            RunAreas.replaceVisited(server, visited);
        }
        helper.succeed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "end_choice", timeoutTicks = 1200)
    public static void anEndChoiceConfinesSpawnsAndRespawnsThePlayersOnEndLand(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        withEndOpenRestored(helper, () -> {
            ServerPlayer player = GameTests.joinedTravellingPlayer(helper, "ender");
            try {
                // Blaze Powder known: no fortress bias in the Nether.
                GameTests.withKnowledge(server, List.of(new ItemStack(Items.BLAZE_POWDER)), () -> {
                    CandidateAreaGameTests.reRoll(helper, 3201);

                    Map<ResourceKey<Level>, List<CandidateArea>> groups = CandidateAreas.offeredByDimension(server);
                    helper.assertTrue(List.copyOf(groups.keySet()).equals(List.of(Level.OVERWORLD, Level.NETHER, Level.END)),
                            "With both gates open, the Overworld, the Nether then the End should offer candidates, got " + groups.keySet());
                    helper.assertTrue(groups.get(Level.END).size() == 3, "The End should offer 3 candidates, got " + groups.get(Level.END));
                    RunArea area = groups.get(Level.END).getFirst().area();
                    helper.assertTrue(area.dimension().equals(Level.END) && !EndRules.isOnEndMainIsland(area),
                            "An End candidate should be an outer-island End area, got " + area);
                    helper.assertTrue(CandidateAreas.offered(server).get(6).area().equals(area),
                            "The End's candidates should be numbered 7-9, after the Nether's");
                    for (CandidateArea candidate : groups.get(Level.END)) {
                        helper.assertTrue(candidate.preview().biome().isPresent(), "An End preview should read a biome, got " + candidate.preview());
                    }

                    CandidatesPayload payload = CandidatesPayload.offered(server);
                    helper.assertTrue(payload.rows().stream().map(CandidatesPayload.Row::dimension).toList()
                                    .equals(List.of(Level.OVERWORLD, Level.NETHER, Level.END))
                                    && payload.rows().stream().allMatch(r -> r.slots().size() == 3 && r.slots().stream().allMatch(Optional::isPresent))
                                    && payload.closed().isEmpty(),
                            "The screen should show three full rows, the End's last, and nothing closed, got " + payload);

                    CandidateAreaGameTests.choose(helper, 7);

                    ServerLevel end = server.getLevel(Level.END);
                    helper.assertTrue(RunAreas.current(server).equals(Optional.of(area)), "The Run should start in " + area);
                    helper.assertTrue(RunSnapshots.area(server).equals(Optional.of(area)),
                            "The Run snapshot should be of the End area, got " + RunSnapshots.area(server));
                    // The End's coordinate scale is 1: the overworld border is centred on the area itself.
                    WorldBorder overworld = server.overworld().getWorldBorder();
                    helper.assertTrue(overworld.getCenterX() == area.middleX() && overworld.getCenterZ() == area.middleZ()
                                    && overworld.getSize() == 48,
                            "The overworld border should be centred on " + area.middleX() + "," + area.middleZ() + " size 48, got "
                                    + overworld.getCenterX() + "," + overworld.getCenterZ() + " size " + overworld.getSize());
                    WorldBorder border = end.getWorldBorder();
                    helper.assertTrue(border.isWithinBounds(area.minBlockX() + 0.5, area.minBlockZ() + 0.5)
                                    && border.isWithinBounds(area.maxBlockX() + 0.5, area.maxBlockZ() + 0.5)
                                    && !border.isWithinBounds(area.minBlockX() - 1.5, area.minBlockZ() + 0.5),
                            "The End's border should hold exactly the area " + area + ", got centre " + border.getCenterX() + ","
                                    + border.getCenterZ() + " size " + border.getSize());

                    BlockPos feet = player.blockPosition();
                    helper.assertTrue(player.level() == end, "The player should be in the End, got " + player.level().dimension());
                    helper.assertTrue(area.contains(feet), "The player at " + feet + " should be in the End area " + area);
                    assertSafe(helper, end, feet);
                    helper.assertTrue(player.getRespawnDimension().equals(Level.END) && feet.equals(player.getRespawnPosition())
                                    && player.isRespawnForced(),
                            "The player should respawn at the spawn point " + feet + " in the End, got "
                                    + player.getRespawnDimension().location() + " " + player.getRespawnPosition());
                    DimensionTransition respawn = player.findRespawnPositionAndUseSpawnBlock(true, DimensionTransition.DO_NOTHING);
                    helper.assertTrue(respawn.newLevel() == end && BlockPos.containing(respawn.pos()).equals(feet),
                            "Dying should respawn the player at " + feet + " in the End, got " + respawn.newLevel().dimension().location()
                                    + " " + respawn.pos());
                });
            } finally {
                player.discard();
            }
        });
        helper.succeed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "end_platform", timeoutTicks = 1200)
    public static void anEndAreaWithNoLandGetsAnEndStonePlatform(GameTestHelper helper) {
        ServerLevel end = helper.getLevel().getServer().getLevel(Level.END);
        int radius = RunAreaConfig.RADIUS_CHUNKS.get();
        // An outer-island area whose generated chunks hold no block at all (the land rule dropped, or the void found).
        RunArea empty = null;
        for (int i = 0; i < 400 && empty == null; i++) {
            RunArea area = new RunArea(Level.END, new ChunkPos(-120 - 3 * (i % 20), 90 + 3 * (i / 20)), radius);
            if (EndRules.endLandShare(end, area) == 0 && generatedLandShare(end, area) == 0) empty = area;
        }
        helper.assertTrue(empty != null, "The outer End should have an area with no land");
        BlockPos feet = SpawnSearch.spawnPoint(end, empty);
        try {
            helper.assertTrue(empty.contains(feet) && feet.getY() == 64,
                    "With no land, the spawn should be a platform at y 64 in the area " + empty + ", got " + feet);
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    BlockPos column = feet.offset(dx, 0, dz);
                    helper.assertTrue(end.getBlockState(column.below()).is(Blocks.END_STONE),
                            "The platform should be 3x3 end stone, got " + end.getBlockState(column.below()) + " at " + column.below());
                }
            }
            assertSafe(helper, end, feet);
            helper.assertTrue(SpawnSearch.spawnPoint(end, empty).equals(feet), "Finding the spawn again should give the same platform");
        } finally {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) end.setBlockAndUpdate(feet.offset(dx, -1, dz), Blocks.AIR.defaultBlockState());
            }
        }
        helper.succeed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "end_sweep", timeoutTicks = 1200)
    public static void aBlockPlacedInAnEndRunAreaIsSweptInTheEnd(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        MinecraftServer server = helper.getLevel().getServer();
        helper.startSequence()
                .thenWaitUntil(() -> GameTests.assertEmcMapBuilt(helper))
                .thenExecute(() -> withEndOpenRestored(helper, () -> GameTests.withKnowledge(server,
                        List.of(new ItemStack(Items.BLAZE_POWDER), new ItemStack(Items.DIAMOND_BLOCK)), () -> {
                    CandidateAreaGameTests.reRoll(helper, 3251);
                    CandidateAreaGameTests.choose(helper, 7);
                    RunArea area = RunAreas.current(server).orElseThrow();
                    helper.assertTrue(area.dimension().equals(Level.END), "Candidate 7 should start an End Run, got " + area);
                    ServerLevel end = server.getLevel(Level.END);
                    BlockPos placed = SpawnSearch.spawnPoint(end, area);
                    end.setBlockAndUpdate(placed, Blocks.DIAMOND_BLOCK.defaultBlockState());
                    BigInteger before = WorldEmc.balance(server);

                    CandidateAreaGameTests.reRoll(helper, 3252);
                    CandidateAreaGameTests.choose(helper, 1);

                    helper.assertTrue(end.getBlockState(placed).isAir(), "The diamond block in the End Run area should be swept");
                    PrestigeSweepGameTests.assertCredited(helper, before, PrestigeSweepGameTests.diamondBlockEmc(helper));
                })))
                .thenSucceed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "end_exit_portal", timeoutTicks = 400)
    public static void theExitPortalDuringARunNeitherLeavesTheEndNorRollsTheCredits(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel end = server.getLevel(Level.END);
        RunArea area = new RunArea(Level.END, new ChunkPos(200, 0), 1);
        withRun(server, area, () -> {
            List<Component> messages = new ArrayList<>();
            ServerPlayer player = GameTests.joinedRecordingTravellingPlayer(helper, "dragonslayer", messages);
            BlockPos portal = new BlockPos(area.minBlockX() + 4, 64, area.minBlockZ() + 4);
            try {
                player.teleportTo(end, portal.getX() + 0.5, portal.getY(), portal.getZ() + 0.5, 0, 0);
                helper.assertTrue(player.level() == end, "Setup: the player should be in the End");
                end.setBlock(portal, Blocks.END_PORTAL.defaultBlockState(), Block.UPDATE_CLIENTS);
                // A player who has never seen the credits: vanilla rolls them and takes the player out of the End.
                player.seenCredits = false;

                end.getBlockState(portal).entityInside(end, portal, player);

                helper.assertFalse(player.isRemoved(), "The player should not leave the End through the exit portal during a Run");
                helper.assertFalse(player.wonGame, "The credits should not roll during a Run");
                helper.assertTrue(player.level() == end && player.blockPosition().equals(portal),
                        "The player should stay put at " + portal + " in the End, got " + player.blockPosition() + " in "
                                + player.level().dimension().location());
                helper.assertTrue(messages.stream().anyMatch(EndRunGameTests::isPortalBlocked),
                        "The player should be told portals do nothing during a Run, got " + messages);

                // Having seen the credits, vanilla takes the portal path (to the respawn point), which stays shut too.
                messages.clear();
                player.seenCredits = true;
                end.getBlockState(portal).entityInside(end, portal, player);
                player.baseTick();
                helper.assertTrue(!player.isRemoved() && player.level() == end && player.blockPosition().equals(portal),
                        "A player who has seen the credits should stay put too, got " + player.blockPosition() + " in "
                                + player.level().dimension().location());
                helper.assertTrue(messages.stream().anyMatch(EndRunGameTests::isPortalBlocked),
                        "The player should be told portals do nothing during a Run, got " + messages);
            } finally {
                end.setBlock(portal, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                player.discard();
            }
        });
        helper.succeed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "end_exit_portal_without_run", timeoutTicks = 400)
    public static void withoutARunTheExitPortalRollsTheCredits(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel end = server.getLevel(Level.END);
        List<RunArea> visited = RunAreas.visited(server);
        RunAreas.replaceVisited(server, List.of());
        ServerPlayer player = GameTests.joinedTravellingPlayer(helper, "first_dragon");
        BlockPos portal = new BlockPos(3204, 64, 4);
        try {
            player.teleportTo(end, portal.getX() + 0.5, portal.getY(), portal.getZ() + 0.5, 0, 0);
            end.setBlock(portal, Blocks.END_PORTAL.defaultBlockState(), Block.UPDATE_CLIENTS);
            player.seenCredits = false;

            end.getBlockState(portal).entityInside(end, portal, player);

            helper.assertTrue(player.wonGame, "Control: with no Run, the exit portal should roll the credits");
        } finally {
            end.setBlock(portal, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            player.discard();
            RunAreas.replaceVisited(server, visited);
        }
        helper.succeed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "end_gateway", timeoutTicks = 400)
    public static void anEndGatewayDuringARunMovesNothing(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel end = server.getLevel(Level.END);
        RunArea area = new RunArea(Level.END, new ChunkPos(200, 30), 1);
        withRun(server, area, () -> {
            BlockPos gateway = new BlockPos(area.minBlockX() + 4, 64, area.minBlockZ() + 4);
            end.setBlock(gateway, Blocks.END_GATEWAY.defaultBlockState(), Block.UPDATE_CLIENTS);
            // An exit set, as a gateway built by the dragon fight has, so its destination needs no island search.
            ((TheEndGatewayBlockEntity) end.getBlockEntity(gateway)).setExitPosition(gateway.offset(40, 0, 0), true);
            Pig pig = EntityType.PIG.create(end);
            try {
                pig.setNoAi(true);
                pig.moveTo(gateway.getX() + 0.5, gateway.getY(), gateway.getZ() + 0.5);
                end.addFreshEntity(pig);

                end.getBlockState(gateway).entityInside(end, gateway, pig);
                pig.baseTick();

                helper.assertTrue(!pig.isRemoved() && pig.blockPosition().equals(gateway),
                        "An End gateway should not move the pig during a Run, got " + pig.blockPosition());
            } finally {
                pig.discard();
                end.setBlock(gateway, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            }
        });
        helper.succeed();
    }

    // ---- Helpers ----

    /** Opens the Nether's and the End's gates, for a test inside {@link PrestigeGameTests#saveWorld}. */
    static void openEnd(MinecraftServer server) {
        DimensionGates.loadState(server, NetherRunGameTests.gates(List.of("minecraft:the_nether", "minecraft:the_end"),
                List.of("minecraft:obsidian", "minecraft:flint_and_steel", "minecraft:ender_eye", "minecraft:blaze_powder",
                        "minecraft:ender_pearl")));
    }

    /**
     * Runs {@code body} with both gates open and one Overworld Run area visited, at chunk (2000, 2000), so a seeded
     * re-roll always gets the same areas, whatever earlier tests left; then puts the world back (border, spawn, gates,
     * the visited Run areas).
     */
    static void withEndOpenRestored(GameTestHelper helper, Runnable body) {
        MinecraftServer server = helper.getLevel().getServer();
        List<RunArea> visited = RunAreas.visited(server);
        try {
            PrestigeGameTests.withWorldRestored(helper, () -> {
                RunAreas.replaceVisited(server, List.of(new RunArea(Level.OVERWORLD, new ChunkPos(2000, 2000), 1)));
                openEnd(server);
                body.run();
            });
        } finally {
            RunAreas.replaceVisited(server, visited);
        }
    }

    /** Runs {@code body} with {@code area} as the world's current Run area (moving nothing), then puts the record back. */
    private static void withRun(MinecraftServer server, RunArea area, Runnable body) {
        List<RunArea> visited = RunAreas.visited(server);
        List<RunArea> withRun = new ArrayList<>(visited);
        withRun.add(area);
        RunAreas.replaceVisited(server, withRun);
        try {
            body.run();
        } finally {
            RunAreas.replaceVisited(server, visited);
        }
    }

    private static boolean isPortalBlocked(Component message) {
        return message.getContents() instanceof TranslatableContents t && t.getKey().equals(RunDimensionLock.BLOCKED_KEY);
    }

    /** A safe spawn: solid, dry block below; air at feet and head. */
    private static void assertSafe(GameTestHelper helper, ServerLevel level, BlockPos feet) {
        BlockState below = level.getBlockState(feet.below());
        helper.assertTrue(below.isFaceSturdy(level, feet.below(), Direction.UP) && below.getFluidState().isEmpty(),
                "Block below spawn " + feet + " should be solid and dry, got " + below);
        for (BlockPos pos : new BlockPos[] {feet, feet.above()}) {
            BlockState state = level.getBlockState(pos);
            helper.assertTrue(state.isAir(), "Spawn " + feet + " should have air at " + pos + ", got " + state);
        }
    }

    /** The share of the area's columns holding any non-air block, in the generated End. */
    static double generatedLandShare(ServerLevel level, RunArea area) {
        int land = 0, columns = 0;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int x = area.minBlockX(); x <= area.maxBlockX(); x++) {
            for (int z = area.minBlockZ(); z <= area.maxBlockZ(); z++) {
                ChunkAccess chunk = level.getChunk(SectionPos.blockToSectionCoord(x), SectionPos.blockToSectionCoord(z), ChunkStatus.FULL, true);
                columns++;
                for (int y = level.getMinBuildHeight(); y < level.getMaxBuildHeight(); y++) {
                    if (!chunk.getBlockState(pos.set(x, y, z)).isAir()) {
                        land++;
                        break;
                    }
                }
            }
        }
        return (double) land / columns;
    }
}
