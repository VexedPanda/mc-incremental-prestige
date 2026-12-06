package io.github.vexedpanda.mcincremental.prestige.gametest;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import io.github.vexedpanda.mcincremental.prestige.controller.CandidateArea;
import io.github.vexedpanda.mcincremental.prestige.controller.CandidateAreas;
import io.github.vexedpanda.mcincremental.prestige.controller.CandidateSearch;
import io.github.vexedpanda.mcincremental.prestige.controller.ClosedDimension;
import io.github.vexedpanda.mcincremental.prestige.emc.WorldEmc;
import io.github.vexedpanda.mcincremental.prestige.gate.DimensionGates;
import io.github.vexedpanda.mcincremental.prestige.network.CandidatesPayload;
import io.github.vexedpanda.mcincremental.prestige.run.RunArea;
import io.github.vexedpanda.mcincremental.prestige.run.RunAreaConfig;
import io.github.vexedpanda.mcincremental.prestige.run.CandidatePicker;
import io.github.vexedpanda.mcincremental.prestige.run.NetherRules;
import io.github.vexedpanda.mcincremental.prestige.run.RunAreaSearch;
import io.github.vexedpanda.mcincremental.prestige.run.SpawnSearch;
import io.github.vexedpanda.mcincremental.prestige.run.StructureSearch;
import io.github.vexedpanda.mcincremental.prestige.run.RunAreas;
import io.github.vexedpanda.mcincremental.prestige.sweep.RunSnapshots;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.StringTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.structure.BuiltinStructures;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.pieces.PiecesContainer;
import net.minecraft.world.level.levelgen.structure.structures.BuriedTreasurePieces;
import net.minecraft.world.level.portal.DimensionTransition;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Nether Runs (spec 2 slice 2, pack ADR-0008): Run areas carry their Run dimension, a Prestige offers Nether
 * candidates once the Nether's gate is open, and a Nether Run is confined, spawned, respawned, snapshotted and swept in
 * the Nether. The GameTest world's Overworld is superflat, but its Nether is the normal generated Nether (seed 0), so
 * these tests generate real Nether terrain (with no structures: the GameTest world generates none); the costly ones (a whole Nether Prestige) are kept few. Gate state, the
 * visited Run areas and Knowledge are shared by every test and persist, so each test sets what it needs and puts it
 * back. Each runs in its own batch.
 */
@GameTestHolder(McIncrementalPrestige.MODID)
@PrefixGameTestTemplate(false)
public class NetherRunGameTests {
    private static final ResourceLocation FORTRESS = ResourceLocation.withDefaultNamespace("fortress");

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "nether_saved_areas")
    public static void runAreasSavedBeforeRunDimensionsReadAsOverworldAreas(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        List<RunArea> visited = RunAreas.visited(server);
        try {
            // As an older version saved them: centres and radii, no dimensions.
            CompoundTag old = new CompoundTag();
            old.putLongArray("visited", new long[] {ChunkPos.asLong(3, 6), ChunkPos.asLong(-9, 12)});
            old.putIntArray("radii", new int[] {1, 2});
            RunAreas.loadState(server, old);
            List<RunArea> expected = List.of(new RunArea(Level.OVERWORLD, new ChunkPos(3, 6), 1),
                    new RunArea(Level.OVERWORLD, new ChunkPos(-9, 12), 2));
            helper.assertTrue(RunAreas.visited(server).equals(expected),
                    "Areas saved without a dimension should read as Overworld areas " + expected + ", got " + RunAreas.visited(server));

            List<RunArea> mixed = List.of(new RunArea(Level.OVERWORLD, new ChunkPos(3, 6), 1),
                    new RunArea(Level.NETHER, new ChunkPos(12, -3), 1));
            RunAreas.replaceVisited(server, mixed);
            RunAreas.loadState(server, RunAreas.saveState(server));
            helper.assertTrue(RunAreas.visited(server).equals(mixed),
                    "Areas should keep their dimension through a save and load, " + mixed + ", got " + RunAreas.visited(server));

            // A Candidate area saved mid-choice before Run dimensions.
            CompoundTag candidate = new CompoundTag();
            candidate.putLong("centre", ChunkPos.asLong(30, -60));
            candidate.putInt("radius", 1);
            CompoundTag preview = new CompoundTag();
            preview.put("veins", new ListTag());
            preview.put("ores", new ListTag());
            preview.put("structures", new ListTag());
            candidate.put("preview", preview);
            RunArea read = CandidateArea.CODEC.parse(NbtOps.INSTANCE, candidate).getOrThrow().area();
            helper.assertTrue(read.equals(new RunArea(Level.OVERWORLD, new ChunkPos(30, -60), 1)),
                    "A Candidate area saved without a dimension should read as an Overworld area, got " + read);
        } finally {
            RunAreas.replaceVisited(server, visited);
        }
        helper.succeed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "nether_choice", timeoutTicks = 1200)
    public static void aNetherChoiceConfinesSpawnsAndRespawnsThePlayersInTheNether(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        withNetherRunRestored(helper, () -> {
            ServerPlayer player = GameTests.joinedTravellingPlayer(helper, "netherling");
            try {
                // Blaze Powder known: no fortress bias, so this test only pays for 3 Nether areas.
                GameTests.withKnowledge(server, List.of(new ItemStack(Items.BLAZE_POWDER)), () -> {
                    CandidateAreaGameTests.reRoll(helper, 2201);

                    Map<ResourceKey<Level>, List<CandidateArea>> groups = CandidateAreas.offeredByDimension(server);
                    helper.assertTrue(List.copyOf(groups.keySet()).equals(List.of(Level.OVERWORLD, Level.NETHER)),
                            "With the Nether's gate open, the Overworld then the Nether should offer candidates, got " + groups.keySet());
                    helper.assertTrue(groups.get(Level.NETHER).size() == 3, "The Nether should offer 3 candidates, got " + groups.get(Level.NETHER));
                    RunArea area = groups.get(Level.NETHER).getFirst().area();
                    helper.assertTrue(area.dimension().equals(Level.NETHER), "A Nether candidate should be a Nether area, got " + area);
                    helper.assertTrue(CandidateAreas.offered(server).get(3).area().equals(area),
                            "The Nether's candidates should be numbered after the Overworld's 3");

                    CandidateAreaGameTests.choose(helper, 4);

                    ServerLevel nether = server.getLevel(Level.NETHER);
                    helper.assertTrue(RunAreas.current(server).equals(Optional.of(area)), "The Run should start in " + area);
                    helper.assertTrue(RunSnapshots.area(server).equals(Optional.of(area)),
                            "The Run snapshot should be of the Nether area, got " + RunSnapshots.area(server));
                    // The overworld border carries it: its centre is the Nether centre times 8.
                    WorldBorder overworld = server.overworld().getWorldBorder();
                    helper.assertTrue(overworld.getCenterX() == area.middleX() * 8 && overworld.getCenterZ() == area.middleZ() * 8
                                    && overworld.getSize() == 48,
                            "The overworld border should be centred on " + area.middleX() * 8 + "," + area.middleZ() * 8
                                    + " size 48, got " + overworld.getCenterX() + "," + overworld.getCenterZ() + " size " + overworld.getSize());
                    WorldBorder border = nether.getWorldBorder();
                    helper.assertTrue(border.isWithinBounds(area.minBlockX() + 0.5, area.minBlockZ() + 0.5)
                                    && border.isWithinBounds(area.maxBlockX() + 0.5, area.maxBlockZ() + 0.5),
                            "The Nether's border should hold the area " + area + ", got centre " + border.getCenterX() + ","
                                    + border.getCenterZ() + " size " + border.getSize());
                    helper.assertFalse(border.isWithinBounds(area.minBlockX() - 1.5, area.minBlockZ() + 0.5)
                                    || border.isWithinBounds(area.maxBlockX() + 1.5, area.maxBlockZ() + 0.5),
                            "The Nether's border should end at the area's edge, got size " + border.getSize());

                    BlockPos feet = player.blockPosition();
                    helper.assertTrue(player.level() == nether, "The player should be in the Nether, got " + player.level().dimension());
                    helper.assertTrue(area.contains(feet), "The player at " + feet + " should be in the Nether area " + area);
                    helper.assertTrue(feet.getY() <= 120, "The player should land below the Nether's roof, got " + feet);
                    assertSafe(helper, nether, feet);
                    helper.assertTrue(player.getRespawnDimension().equals(Level.NETHER) && feet.equals(player.getRespawnPosition())
                                    && player.isRespawnForced(),
                            "The player should respawn at the spawn point " + feet + " in the Nether, got "
                                    + player.getRespawnDimension().location() + " " + player.getRespawnPosition());
                    DimensionTransition respawn = player.findRespawnPositionAndUseSpawnBlock(true, DimensionTransition.DO_NOTHING);
                    helper.assertTrue(respawn.newLevel() == nether && BlockPos.containing(respawn.pos()).equals(feet),
                            "Dying should respawn the player at " + feet + " in the Nether, got " + respawn.newLevel().dimension().location()
                                    + " " + respawn.pos());
                });
            } finally {
                player.discard();
            }
        });
        helper.succeed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "nether_sweep", timeoutTicks = 1200)
    public static void aBlockPlacedInANetherRunAreaIsSweptInTheNether(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        MinecraftServer server = helper.getLevel().getServer();
        helper.startSequence()
                .thenWaitUntil(() -> GameTests.assertEmcMapBuilt(helper))
                .thenExecute(() -> withNetherRunRestored(helper, () -> GameTests.withKnowledge(server,
                        List.of(new ItemStack(Items.BLAZE_POWDER), new ItemStack(Items.DIAMOND_BLOCK)), () -> {
                    CandidateAreaGameTests.reRoll(helper, 2251);
                    CandidateAreaGameTests.choose(helper, 4);
                    RunArea area = RunAreas.current(server).orElseThrow();
                    helper.assertTrue(area.dimension().equals(Level.NETHER), "Candidate 4 should start a Nether Run, got " + area);
                    ServerLevel nether = server.getLevel(Level.NETHER);
                    BlockPos placed = SpawnSearch.spawnPoint(nether, area);
                    nether.setBlockAndUpdate(placed, Blocks.DIAMOND_BLOCK.defaultBlockState());
                    BigInteger before = WorldEmc.balance(server);

                    CandidateAreaGameTests.reRoll(helper, 2252);
                    CandidateAreaGameTests.choose(helper, 1);

                    helper.assertTrue(nether.getBlockState(placed).isAir(), "The diamond block in the Nether Run area should be swept");
                    PrestigeSweepGameTests.assertCredited(helper, before, PrestigeSweepGameTests.diamondBlockEmc(helper));
                })))
                .thenSucceed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "nether_spacing")
    public static void runAreasAreSpacedPerDimension(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        List<RunArea> visited = RunAreas.visited(server);
        int min = RunAreaConfig.MIN_DISTANCE_CHUNKS.get();
        try {
            // Overworld areas packed around the chunk numbers where the Nether starts: they mustn't crowd it.
            List<RunArea> overworld = new ArrayList<>();
            for (int i = -6; i <= 6; i++) {
                for (int j = -6; j <= 6; j++) overworld.add(new RunArea(Level.OVERWORLD, new ChunkPos(100 + 30 * i, -100 + 30 * j), 1));
            }
            // The last Overworld area, at chunk (800, -800): its centre, block (12808, -12792), / 8 is chunk (100, -100).
            overworld.add(new RunArea(Level.OVERWORLD, new ChunkPos(800, -800), 1));
            RunAreas.replaceVisited(server, overworld);
            List<RunArea> nether = RunAreas.candidates(server, Level.NETHER, 3, CandidateAreas.pickingRandom(server.overworld()), List.of());
            for (RunArea candidate : nether) {
                helper.assertTrue(candidate.dimension().equals(Level.NETHER), "A Nether candidate should be a Nether area, got " + candidate);
                int d = chebyshev(candidate.centre(), new ChunkPos(100, -100));
                helper.assertTrue(d <= 2 * min + 2, "Before any Nether Run, Nether candidates should be placed around the "
                        + "last Overworld area / 8, chunk (100, -100), ignoring Overworld areas; got " + candidate.centre() + ", " + d + " away");
            }

            // After an End Run and still no Nether Run, the Nether still starts from the last Overworld area / 8, never
            // from the End area / 8 (chunk (625, 625)); and the End, after a Nether Run with no End Run yet, from the
            // last Overworld area (800, -800), already past the main island, never from the Nether area x 8.
            List<RunArea> withEnd = new ArrayList<>(overworld);
            withEnd.add(new RunArea(Level.END, new ChunkPos(5000, 5000), 1));
            RunAreas.replaceVisited(server, withEnd);
            for (RunArea candidate : RunAreas.candidates(server, Level.NETHER, 3, CandidateAreas.pickingRandom(server.overworld()), List.of())) {
                int d = chebyshev(candidate.centre(), new ChunkPos(100, -100));
                helper.assertTrue(d <= 2 * min + 2, "After an End Run, Nether candidates should still start from the last "
                        + "Overworld area / 8, chunk (100, -100), not the End area; got " + candidate.centre() + ", " + d + " away");
            }
            List<RunArea> withNetherOnly = new ArrayList<>(overworld);
            withNetherOnly.add(new RunArea(Level.NETHER, new ChunkPos(-300, 600), 1));
            RunAreas.replaceVisited(server, withNetherOnly);
            for (RunArea candidate : RunAreas.candidates(server, Level.END, 3, c -> false)) {
                int d = chebyshev(candidate.centre(), new ChunkPos(800, -800));
                helper.assertTrue(d <= 2 * min + 2, "After a Nether Run, End candidates should start from the last Overworld "
                        + "area (800, -800), not the Nether area x 8; got " + candidate.centre() + ", " + d + " away");
            }

            // Once the Nether has had a Run, its areas keep away from it and start from it.
            RunArea earlier = new RunArea(Level.NETHER, new ChunkPos(-300, 600), 1);
            List<RunArea> withNether = new ArrayList<>(overworld);
            withNether.add(earlier);
            RunAreas.replaceVisited(server, withNether);
            for (RunArea candidate : RunAreas.candidates(server, Level.NETHER, 3, CandidateAreas.pickingRandom(server.overworld()), List.of())) {
                int d = candidate.distanceChunks(earlier);
                helper.assertTrue(d >= min && d <= 2 * min + 2,
                        "Nether candidates should be " + min + " to " + (2 * min + 2) + " chunks from the last Nether area "
                                + earlier.centre() + ", got " + candidate.centre() + ", " + d + " away");
            }
            // And the Overworld's start from the last Overworld area, not the Nether one.
            for (RunArea candidate : RunAreas.candidates(server, Level.OVERWORLD, 3, CandidateAreas.pickingRandom(server.overworld()), List.of())) {
                int d = chebyshev(candidate.centre(), new ChunkPos(800, -800));
                helper.assertTrue(candidate.dimension().equals(Level.OVERWORLD) && d >= min && d <= 2 * min + 2,
                        "Overworld candidates should be placed around the last Overworld area (800, -800), got " + candidate);
            }
        } finally {
            RunAreas.replaceVisited(server, visited);
        }
        helper.succeed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "nether_lava_seam")
    public static void netherCandidatesAreRepickedUntilTheirCentreIsNotALavaSea(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        // Stand in for lava seas: the first 5 centres checked are "lava".
        Set<ChunkPos> lava = new HashSet<>();
        List<RunArea> candidates = RunAreas.candidates(server, Level.NETHER, 3, c -> lava.contains(c) || lava.size() < 5 && lava.add(c));
        helper.assertTrue(lava.size() == 5, "The lava check should have rejected 5 centres, got " + lava.size());
        helper.assertTrue(candidates.size() == 3, "3 candidates should be found, got " + candidates);
        for (RunArea candidate : candidates) {
            helper.assertTrue(candidate.dimension().equals(Level.NETHER), "Candidate " + candidate + " should be in the Nether");
            helper.assertFalse(lava.contains(candidate.centre()), "Candidate " + candidate.centre() + " is centred on a fake lava sea");
        }
        // Every centre a lava sea: the check is dropped rather than offering nothing.
        List<RunArea> fallback = RunAreas.candidates(server, Level.NETHER, 1, c -> true);
        helper.assertTrue(fallback.size() == 1 && fallback.getFirst().dimension().equals(Level.NETHER),
                "With every centre unsuitable, a Nether area should still be found, got " + fallback);
        helper.succeed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "nether_picker_resumes", timeoutTicks = 1200)
    public static void aPickStoppedAfterEveryAttemptPicksTheSameAreasAsOneInOneGo(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        // The real Nether, with its real lava-sea rule: some attempts fail it, so the pick takes more than 3 attempts.
        List<RunArea> inOneGo = RunAreas.candidates(server, Level.NETHER, 3, RandomSource.create(4242), List.of());
        CandidatePicker picker = new RunAreaSearch(server, Level.NETHER, RandomSource.create(4242), List.of()).picker(3);
        int steps = 1;
        while (!picker.advance(() -> true)) steps++;
        helper.assertTrue(picker.picked().equals(inOneGo),
                "A pick stopped after every attempt should pick " + inOneGo + ", got " + picker.picked());
        helper.assertTrue(steps >= 3, "Precondition: the pick was spread over several steps, got " + steps);
        helper.succeed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "nether_lava_check", timeoutTicks = 1200)
    public static void aLavaSeaCentreIsOneWhoseGeneratedFloorIsLava(GameTestHelper helper) {
        ServerLevel nether = helper.getLevel().getServer().getLevel(Level.NETHER);
        ChunkPos sea = null, ground = null;
        // The check reads only the generator's noise, so searching is cheap; the generated chunk is the oracle.
        for (int i = 0; i < 400 && (sea == null || ground == null); i++) {
            ChunkPos chunk = new ChunkPos(6 * (i % 20) - 60, 6 * (i / 20) - 60);
            if (NetherRules.isLavaSeaCentred(nether, chunk)) {
                if (sea == null) sea = chunk;
            } else if (ground == null) {
                ground = chunk;
            }
        }
        helper.assertTrue(sea != null && ground != null, "The Nether should have both lava seas and ground, got " + sea + ", " + ground);
        BlockState seaFloor = floor(nether, sea);
        helper.assertTrue(seaFloor.is(Blocks.LAVA), "Chunk " + sea + " counts as a lava sea, so its generated floor should be lava, got " + seaFloor);
        BlockState groundFloor = floor(nether, ground);
        helper.assertTrue(groundFloor.getFluidState().isEmpty() && groundFloor.isSolid(),
                "Chunk " + ground + " doesn't count as a lava sea, so its generated floor should be solid, got " + groundFloor);
        helper.succeed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "nether_fortress", timeoutTicks = 2400)
    public static void whileBlazePowderIsUndiscoveredANetherCandidateHoldsAFortress(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        List<Runnable> undo = new ArrayList<>();
        int[] located = {0};
        StructureSearch.StructureLocator locator = fortressLocator(helper, located, undo);
        withNetherRunRestored(helper, () -> StructureSearch.withStructureLocator(locator, () -> {
            try {
                GameTests.withKnowledge(server, List.of(), () -> CandidateAreaGameTests.reRoll(helper, 2301));

                List<CandidateArea> nether = CandidateAreas.offeredByDimension(server).get(Level.NETHER);
                helper.assertTrue(nether != null && nether.size() == 3, "The Nether should offer 3 candidates, got " + nether);
                helper.assertTrue(located[0] > 0, "With Blaze Powder undiscovered, a fortress should be sought");
                helper.assertTrue(nether.stream().anyMatch(c -> c.preview().structures().contains(FORTRESS)),
                        "With Blaze Powder undiscovered, a Nether candidate should hold a fortress, got "
                                + nether.stream().map(c -> c.area().centre() + " " + c.preview().structures()).toList());

                located[0] = 0;
                GameTests.withKnowledge(server, List.of(new ItemStack(Items.BLAZE_POWDER)), () -> CandidateAreaGameTests.reRoll(helper, 2302));
                helper.assertTrue(located[0] == 0 && CandidateAreas.offeredByDimension(server).get(Level.NETHER).size() == 3,
                        "With Blaze Powder known, no fortress should be sought, got " + located[0] + " searches");
            } finally {
                undo.forEach(Runnable::run);
            }
        }));
        helper.succeed();
    }

    /**
     * The GameTest world generates no structures, so this stands in for the locator: it starts a fortress in the chunk
     * at the point asked about, as worldgen would (a start, and the chunk's reference to it), and finds it there,
     * counting its searches in {@code located} and adding what removes each start to {@code undo}.
     */
    private static StructureSearch.StructureLocator fortressLocator(GameTestHelper helper, int[] located, List<Runnable> undo) {
        Structure fortress = helper.getLevel().getServer().registryAccess().registryOrThrow(Registries.STRUCTURE)
                .getOrThrow(BuiltinStructures.FORTRESS);
        return (level, structures, from) -> {
            located[0]++;
            helper.assertTrue(level.dimension().equals(Level.NETHER) && structures.stream().anyMatch(h -> h.is(BuiltinStructures.FORTRESS)),
                    "Only Nether fortresses should be sought, got " + structures + " in " + level.dimension().location());
            ChunkPos chunk = new ChunkPos(from);
            ChunkAccess access = level.getChunk(chunk.x, chunk.z);
            Map<Structure, StructureStart> starts = new HashMap<>(access.getAllStarts());
            Map<Structure, LongSet> references = new HashMap<>(access.getAllReferences());
            BlockPos at = new BlockPos(chunk.getMiddleBlockX(), 64, chunk.getMiddleBlockZ());
            access.setStartForStructure(fortress, new StructureStart(fortress, chunk, 0,
                    new PiecesContainer(List.of(new BuriedTreasurePieces.BuriedTreasurePiece(at)))));
            access.addReferenceForStructure(fortress, chunk.toLong());
            undo.add(() -> {
                access.setAllStarts(starts);
                access.setAllReferences(references);
            });
            return Optional.of(chunk);
        };
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "nether_fortress_fresh", timeoutTicks = 2400)
    public static void theFortressBiasIsReadAgainWhenTheParkedSearchResumes(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        List<Runnable> undo = new ArrayList<>();
        int[] located = {0};
        StructureSearch.StructureLocator locator = fortressLocator(helper, located, undo);
        withNetherRunRestored(helper, () -> StructureSearch.withStructureLocator(locator, () -> {
            try {
                // Blaze Powder known when the search starts: no fortress sought. Cancelled at once, so the search is
                // parked with nothing previewed.
                GameTests.withKnowledge(server, List.of(new ItemStack(Items.BLAZE_POWDER)), () -> {
                    server.overworld().getRandom().setSeed(2303);
                    CandidateSearchGameTests.startPrestige(helper);
                    helper.assertTrue(CandidateAreaGameTests.cancel(helper) == 1, "Precondition: the Prestige is cancelled mid-search");
                    helper.assertTrue(CandidateSearch.isSearchingInBackground(server), "Precondition: the search is parked");
                });
                // Blaze Powder gone (forgotten) by the next Prestige: the resumed search seeks a fortress again.
                GameTests.withKnowledge(server, List.of(), () -> PrestigeGameTests.runPrestigeCommand(helper));

                List<CandidateArea> nether = CandidateAreas.offeredByDimension(server).get(Level.NETHER);
                helper.assertTrue(nether != null && nether.size() == 3, "The Nether should offer 3 candidates, got " + nether);
                helper.assertTrue(located[0] > 0, "With Blaze Powder no longer known when the parked search resumes, a fortress should be sought");
                helper.assertTrue(nether.stream().anyMatch(c -> c.preview().structures().contains(FORTRESS)),
                        "A resumed Nether candidate should hold a fortress, got "
                                + nether.stream().map(c -> c.area().centre() + " " + c.preview().structures()).toList());
            } finally {
                undo.forEach(Runnable::run);
            }
        }));
        helper.succeed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "nether_closed", timeoutTicks = 400)
    public static void withTheNethersGateClosedOnlyOverworldCandidatesAreOfferedBesideTheClosedGates(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        PrestigeGameTests.withWorldRestored(helper, () -> {
            // saveWorld closed every gate; latch Obsidian alone.
            DimensionGates.loadState(server, gates(List.of(), List.of("minecraft:obsidian")));
            List<Component> messages = new ArrayList<>();
            ServerPlayer player = GameTests.joinedRecordingPlayer(helper, "outsider", messages);
            try {
                PrestigeGameTests.runPrestigeCommand(helper);

                helper.assertTrue(List.copyOf(CandidateAreas.offeredByDimension(server).keySet()).equals(List.of(Level.OVERWORLD)),
                        "Only the Overworld should offer candidates, got " + CandidateAreas.offeredByDimension(server).keySet());
                helper.assertTrue(CandidateAreas.offered(server).size() == 3, "3 candidates should be offered");
                List<ClosedDimension> expected = List.of(
                        new ClosedDimension(Level.NETHER, List.of(requirement("obsidian", true), requirement("flint_and_steel", false))),
                        new ClosedDimension(Level.END, List.of(requirement("ender_eye", false), requirement("blaze_powder", false),
                                requirement("ender_pearl", false))));
                CandidatesPayload payload = CandidatesPayload.offered(server);
                helper.assertTrue(payload.closed().equals(expected),
                        "The screen should show the Nether and the End closed, with Obsidian alone known, got " + payload.closed());
                List<Component> closedLines = messages.stream().filter(m -> m.getContents() instanceof TranslatableContents t
                        && t.getKey().equals(CandidateAreas.CLOSED_KEY)).toList();
                helper.assertTrue(closedLines.size() == 2, "Chat should list the 2 closed dimensions, got " + messages);
                Object[] args = ((TranslatableContents) closedLines.getFirst().getContents()).getArgs();
                helper.assertTrue(args[0] instanceof Component name && name.getContents() instanceof TranslatableContents t
                                && t.getKey().equals(CandidateAreas.DIMENSION_NAME_KEY_PREFIX + "minecraft.the_nether"),
                        "The first closed line should name the Nether, got " + args[0]);
                List<String> marks = ((Component) args[1]).getSiblings().stream()
                        .filter(c -> c.getContents() instanceof TranslatableContents)
                        .map(c -> ((TranslatableContents) c.getContents()).getKey() + " " + c.getString())
                        .toList();
                helper.assertTrue(marks.size() == 2 && marks.get(0).startsWith(CandidateAreas.KNOWN_KEY + " ")
                                && marks.get(0).contains("Obsidian") && marks.get(1).startsWith(CandidateAreas.MISSING_KEY + " ")
                                && marks.get(1).contains("Flint and Steel"),
                        "The Nether's closed line should mark Obsidian known and Flint and Steel missing, got " + marks);
            } finally {
                player.discard();
            }
        });
        CandidateAreas.withdraw(server);
        helper.assertTrue(CandidatesPayload.offered(server).closed().isEmpty() && CandidatesPayload.offered(server).rows().isEmpty(),
                "With nothing offered, the payload should be empty (it closes the screen)");
        helper.succeed();
    }

    // ---- Helpers ----

    /** Gate state (as {@link DimensionGates#loadState} reads it) with these dimensions open and items latched. */
    static CompoundTag gates(List<String> open, List<String> latched) {
        CompoundTag tag = new CompoundTag();
        ListTag openList = new ListTag();
        for (String id : open) openList.add(StringTag.valueOf(id));
        ListTag latchedList = new ListTag();
        for (String id : latched) latchedList.add(StringTag.valueOf(id));
        tag.put("open", openList);
        tag.put("latched", latchedList);
        return tag;
    }

    /** Opens the Nether's gate (the End's stays closed), for a test inside {@link PrestigeGameTests#saveWorld}. */
    static void openNether(MinecraftServer server) {
        DimensionGates.loadState(server, gates(List.of("minecraft:the_nether"), List.of("minecraft:obsidian", "minecraft:flint_and_steel")));
    }

    /**
     * Runs {@code body} with the Nether's gate open and one Overworld Run area visited, at chunk (2000, 2000), so with a
     * seeded re-roll ({@link CandidateAreaGameTests#reRoll}) a test always gets the same Nether areas (around chunk
     * (250, 250)), whatever earlier tests left; then puts the world back: border, spawn and gates ({@link
     * PrestigeGameTests#withWorldRestored}) and the visited Run areas, so no later test inherits a Nether Run.
     */
    private static void withNetherRunRestored(GameTestHelper helper, Runnable body) {
        MinecraftServer server = helper.getLevel().getServer();
        List<RunArea> visited = RunAreas.visited(server);
        try {
            PrestigeGameTests.withWorldRestored(helper, () -> {
                RunAreas.replaceVisited(server, List.of(new RunArea(Level.OVERWORLD, new ChunkPos(2000, 2000), 1)));
                openNether(server);
                body.run();
            });
        } finally {
            RunAreas.replaceVisited(server, visited);
        }
    }

    private static ClosedDimension.Requirement requirement(String item, boolean known) {
        return new ClosedDimension.Requirement(ResourceLocation.withDefaultNamespace(item), known);
    }

    private static int chebyshev(ChunkPos a, ChunkPos b) {
        return Math.max(Math.abs(a.x - b.x), Math.abs(a.z - b.z));
    }

    /** The chunk's middle column in the generated world: going down from y 120, the first block under air. */
    private static BlockState floor(ServerLevel level, ChunkPos chunk) {
        ChunkAccess generated = level.getChunk(chunk.x, chunk.z, ChunkStatus.FULL, true);
        boolean underAir = false;
        for (int y = 120; y > level.getMinBuildHeight(); y--) {
            BlockState state = generated.getBlockState(new BlockPos(chunk.getMiddleBlockX(), y, chunk.getMiddleBlockZ()));
            if (state.isAir()) underAir = true;
            else if (underAir) return state;
        }
        return Blocks.AIR.defaultBlockState();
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
}
