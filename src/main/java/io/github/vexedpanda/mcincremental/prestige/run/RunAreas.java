package io.github.vexedpanda.mcincremental.prestige.run;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.QuartPos;
import net.minecraft.core.SectionPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ChunkLevel;
import net.minecraft.server.level.FullChunkStatus;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BiomeTags;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.NoiseColumn;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseSettings;
import net.minecraft.world.level.levelgen.structure.Structure;

/**
 * The Run area manager: chooses the world's Run areas, remembers every one used, and owns the world border and world
 * spawn. A Run area lies in one Run dimension (pack ADR-0008), whose level spawns, confines and respawns the players;
 * the saved data stays on the overworld. Server thread only.
 */
public final class RunAreas {
    /**
     * Run area centres are GT ore-vein grid chunks: GT places one vein per layer on a 3-chunk grid, so a 3x3 area
     * centred on a grid chunk holds exactly one vein per layer (pack docs/pocs/poc-1.md).
     */
    public static final int GRID_CHUNKS = 3;

    /**
     * Keeps Run areas well inside the vanilla world border limit (29,999,984 blocks), in Overworld coordinates: a
     * dimension's areas stay within this divided by its coordinate scale (about 3.75M blocks in the Nether), so the
     * overworld border's centre (the area's centre times the scale, {@link #beginRun}) stays inside the limit.
     */
    private static final int MAX_CENTRE_CHUNK = 29_999_984 / 16 - 64;
    private static final int MAX_ATTEMPTS = 1000;
    /** Attempts to place an area on a located structure ({@link #nearStructure}). */
    private static final int MAX_STRUCTURE_ATTEMPTS = 24;
    /** How far {@link #nearStructure} looks around each attempt, in the structure's placement regions. */
    private static final int STRUCTURE_SEARCH_REGIONS = 2;
    /**
     * The highest feet position a spawn search tries in a dimension with a ceiling (the Nether's bedrock roof is at y
     * 123 to 127); the search goes down from here.
     */
    private static final int CEILING_SPAWN_TOP = 120;
    /** The feet height of the End's fallback platform, about where the outer islands' tops are. */
    private static final int END_PLATFORM_Y = 64;
    /**
     * The End's main island zone, in chunks from 0,0: vanilla gives every chunk with x² + z² ≤ this² the main island's
     * biome ({@code TheEndBiomeSource}) and grows outer islands only beyond it (the end island density), so 1024 blocks.
     * End Run areas lie wholly outside it: never on the dragon's island or its fight area.
     */
    public static final int END_MAIN_ISLAND_CHUNKS = 64;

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
     * {@code alsoTaken} (areas already tried for this choice). Picking {@code a} then {@code b} areas this way, with
     * the first {@code a} in {@code alsoTaken} the second time, gives the same areas as picking {@code a + b} at once.
     */
    public static List<RunArea> candidates(MinecraftServer server, int count, RandomSource random, List<RunArea> alsoTaken) {
        return candidates(server, Level.OVERWORLD, count, random, alsoTaken);
    }

    /**
     * {@link #candidates(MinecraftServer, int, RandomSource, List)} in {@code dimension}: spaced from that dimension's
     * earlier Run areas only, starting from its last one (or, before its first, from the point matching the world's
     * last Overworld Run area, {@link #origin}), and skipping the dimension's unsuitable centres: ocean in the Overworld ({@link
     * RunAreaConfig#AVOID_OCEANS}), a lava sea in the Nether ({@link #isLavaSeaCentred}, always on), too little land in
     * the End ({@link #isEndMostlyVoid}). End areas also never reach the main island ({@link #isOnEndMainIsland}), a
     * rule never dropped.
     */
    public static List<RunArea> candidates(MinecraftServer server, ResourceKey<Level> dimension, int count,
            RandomSource random, List<RunArea> alsoTaken) {
        return candidates(server, dimension, count, unsuitable(level(server, dimension)), random, alsoTaken);
    }

    /**
     * {@link #candidates(MinecraftServer, ResourceKey, int, RandomSource, List)} with the centre check given, picking
     * with the dimension's level random. Public for tests.
     */
    public static List<RunArea> candidates(MinecraftServer server, ResourceKey<Level> dimension, int count,
            Predicate<ChunkPos> unsuitable) {
        return candidates(server, dimension, count, unsuitable, server.overworld().getRandom(), List.of());
    }

    /**
     * {@link #candidates(MinecraftServer, ResourceKey, int, RandomSource, List)} keeping only the distance rules: no
     * ocean, lava-sea or land check (the End's main island stays excluded). For the candidate search once its budget is
     * spent.
     */
    public static List<RunArea> plainCandidates(MinecraftServer server, ResourceKey<Level> dimension, int count,
            RandomSource random, List<RunArea> alsoTaken) {
        return candidates(server, dimension, count, c -> false, random, alsoTaken);
    }

    /** The dimension's rule for centres to re-pick, or none. */
    private static Predicate<ChunkPos> unsuitable(ServerLevel level) {
        if (level.dimension().equals(Level.OVERWORLD)) {
            return RunAreaConfig.AVOID_OCEANS.get() ? c -> isOceanCentred(level, c) : c -> false;
        }
        if (level.dimension().equals(Level.NETHER)) {
            return c -> isLavaSeaCentred(level, c);
        }
        if (level.dimension().equals(Level.END)) return c -> isEndMostlyVoid(level, c);
        return c -> false;
    }

    /**
     * The dimension's hard rule for areas, never dropped (unlike {@link #unsuitable}, which the fallback and the
     * candidate search's timeout drop): in the End, an area reaching into the main island zone ({@link
     * #isOnEndMainIsland}).
     */
    private static Predicate<RunArea> forbidden(ServerLevel level) {
        return level.dimension().equals(Level.END) ? RunAreas::isOnEndMainIsland : area -> false;
    }

    /**
     * Whether any chunk of the area is in the End's main island zone ({@link #END_MAIN_ISLAND_CHUNKS}): the dragon's
     * island and the void ring around it, where vanilla grows no outer islands.
     */
    public static boolean isOnEndMainIsland(RunArea area) {
        // The area's chunk nearest 0,0.
        long x = Math.max(0, Math.abs(area.centre().x) - area.radiusChunks());
        long z = Math.max(0, Math.abs(area.centre().z) - area.radiusChunks());
        return x * x + z * z <= (long) END_MAIN_ISLAND_CHUNKS * END_MAIN_ISLAND_CHUNKS;
    }

    private static List<RunArea> candidates(MinecraftServer server, ResourceKey<Level> dimension, int count,
            Predicate<ChunkPos> unsuitable, RandomSource random, List<RunArea> alsoTaken) {
        Picker picker = new Picker(server, dimension, count, unsuitable, random, alsoTaken);
        picker.advance(() -> false);
        return picker.picked();
    }

    /**
     * A resumable {@link #candidates(MinecraftServer, ResourceKey, int, RandomSource, List)}: picks the same areas with
     * the same random draws, but can stop between attempts and go on later ({@link #advance}), so the candidate search's
     * background can spread one pick over several short steps.
     */
    public static Picker picker(MinecraftServer server, ResourceKey<Level> dimension, int count, RandomSource random,
            List<RunArea> alsoTaken) {
        return new Picker(server, dimension, count, unsuitable(level(server, dimension)), random, alsoTaken);
    }

    /** {@link #picker} keeping only the distance rules, as {@link #plainCandidates}. */
    public static Picker plainPicker(MinecraftServer server, ResourceKey<Level> dimension, int count, RandomSource random,
            List<RunArea> alsoTaken) {
        return new Picker(server, dimension, count, c -> false, random, alsoTaken);
    }

    /**
     * Whether the area meets its dimension's rules for Candidate areas: the centre check ({@link #unsuitable}: ocean,
     * lava sea, too little land) and the End's main island. False for an area a fallback picked without them.
     */
    public static boolean meetsRules(MinecraftServer server, RunArea area) {
        ServerLevel level = level(server, area);
        return !forbidden(level).test(area) && !unsuitable(level).test(area.centre());
    }

    /**
     * Picks {@code count} areas one attempt at a time ({@link #attempt}), so it can stop between attempts. If {@link
     * #MAX_ATTEMPTS} attempts in a row fail the centre check, the area is picked without it, with a warning.
     */
    public static final class Picker {
        private final ResourceKey<Level> dimension;
        private final ChunkPos origin;
        private final List<RunArea> taken;
        private final Predicate<RunArea> forbidden;
        private Predicate<ChunkPos> unsuitable;
        private final int maxCentre;
        private final RandomSource random;
        private final int count;
        private final List<RunArea> picked = new ArrayList<>();
        /** The attempt for the area being picked, from 0. */
        private int attempt;
        /** Whether every attempt with the centre check failed for the area being picked. */
        private boolean ignoringCheck;

        private Picker(MinecraftServer server, ResourceKey<Level> dimension, int count, Predicate<ChunkPos> unsuitable,
                RandomSource random, List<RunArea> alsoTaken) {
            ServerLevel level = level(server, dimension);
            this.dimension = dimension;
            this.origin = origin(server, level);
            this.taken = taken(server, dimension, alsoTaken);
            this.forbidden = forbidden(level);
            this.unsuitable = unsuitable;
            this.maxCentre = maxCentreChunk(level);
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
                            + "little land); ignoring the check", dimension.location());
                    ignoringCheck = true;
                    attempt = 0;
                }
                Optional<RunArea> area = attempt(random, dimension, origin, taken, forbidden,
                        ignoringCheck ? c -> false : unsuitable, maxCentre, attempt++);
                if (area.isPresent()) {
                    taken.add(area.get());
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
    }

    /**
     * One Candidate area in {@code dimension} holding the start of one of {@code structures} (the fortress bias), picked
     * like {@link #candidates(MinecraftServer, ResourceKey, int, RandomSource, List)}, then moved to the GT grid chunk
     * nearest the closest such structure start found around the picked point. The start chunk is then in the 3x3 area,
     * so the structure is in its preview. The dimension's centre check applies only if some attempt passes it. Empty if
     * no free area holds such a start (the structures don't generate in the dimension, or every one near is taken).
     */
    public static Optional<RunArea> nearStructure(MinecraftServer server, ResourceKey<Level> dimension, RandomSource random,
            List<RunArea> alsoTaken, HolderSet<Structure> structures) {
        ServerLevel level = level(server, dimension);
        ChunkPos origin = origin(server, level);
        List<RunArea> taken = taken(server, dimension, alsoTaken);
        int maxCentre = maxCentreChunk(level);
        Predicate<RunArea> forbidden = forbidden(level);
        Predicate<ChunkPos> unsuitable = unsuitable(level);
        int minDistance = RunAreaConfig.MIN_DISTANCE_CHUNKS.get();
        // The structure start each attempt located (empty: none near its point); the attempts without the centre check
        // retry the same starts.
        List<Optional<ChunkPos>> located = new ArrayList<>();
        for (Predicate<ChunkPos> check : List.of(unsuitable, c -> false)) {
            for (int attempt = 0; attempt < MAX_STRUCTURE_ATTEMPTS; attempt++) {
                if (located.size() <= attempt) {
                    // 1 to 2 minimum distances from the origin, reaching one further every 4 attempts: the nearest ring
                    // is often crowded by the candidates already picked.
                    double angle = random.nextDouble() * Mth.TWO_PI;
                    double distance = minDistance * (1 + random.nextDouble() * (1 + attempt / 4));
                    BlockPos from = new BlockPos(SectionPos.sectionToBlockCoord((int) Math.round(origin.x + Math.cos(angle) * distance)),
                            0, SectionPos.sectionToBlockCoord((int) Math.round(origin.z + Math.sin(angle) * distance)));
                    located.add(structureLocator.locate(level, structures, from));
                }
                if (located.get(attempt).isEmpty()) continue;
                ChunkPos start = located.get(attempt).get();
                int x = snapToGrid(start.x), z = snapToGrid(start.z);
                if (Math.abs(x) > maxCentre || Math.abs(z) > maxCentre) continue;
                RunArea candidate = new RunArea(dimension, new ChunkPos(x, z), RunAreaConfig.RADIUS_CHUNKS.get());
                if (taken.stream().allMatch(old -> old.distanceChunks(candidate) >= minDistance)
                        && !forbidden.test(candidate) && !check.test(candidate.centre())) return Optional.of(candidate);
            }
        }
        McIncrementalPrestige.LOGGER.info("No free Run area on a structure start in {}: located {}", dimension.location(), located);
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

    /**
     * Where a dimension's new areas are placed around: its last Run area's centre; before its first, the point matching
     * the last Overworld Run area (its centre divided by the dimension's coordinate scale, so the Nether starts from the
     * last Overworld area's centre / 8), or the overworld world spawn before any Overworld Run. Never another non-Overworld
     * dimension's area: an End Run doesn't move where the Nether starts, nor a Nether Run where the End starts. The End's
     * point is pushed past its main island ({@link #pastEndMainIsland}).
     */
    static ChunkPos origin(MinecraftServer server, ServerLevel level) {
        List<RunArea> visited = RunAreaData.get(server).visited;
        for (int i = visited.size() - 1; i >= 0; i--) {
            if (visited.get(i).dimension().equals(level.dimension())) return visited.get(i).centre();
        }
        double x, z;
        RunArea lastOverworld = null;
        for (int i = visited.size() - 1; i >= 0 && lastOverworld == null; i--) {
            if (visited.get(i).dimension().equals(Level.OVERWORLD)) lastOverworld = visited.get(i);
        }
        if (lastOverworld == null) {
            BlockPos spawn = server.overworld().getSharedSpawnPos();
            x = spawn.getX();
            z = spawn.getZ();
        } else {
            x = lastOverworld.middleX();
            z = lastOverworld.middleZ();
        }
        double factor = scale(server.overworld()) / scale(level);
        ChunkPos origin = new ChunkPos(SectionPos.blockToSectionCoord(Mth.floor(x * factor)),
                SectionPos.blockToSectionCoord(Mth.floor(z * factor)));
        return level.dimension().equals(Level.END) ? pastEndMainIsland(origin) : origin;
    }

    /**
     * {@code origin} pushed straight out from 0,0 to just past the End's main island zone if it is inside it (along +x
     * from 0,0 itself), so the End's first areas are placed around the outer islands nearest the matching point.
     */
    private static ChunkPos pastEndMainIsland(ChunkPos origin) {
        double distance = Math.sqrt((double) origin.x * origin.x + (double) origin.z * origin.z);
        int edge = END_MAIN_ISLAND_CHUNKS + RunAreaConfig.RADIUS_CHUNKS.get() + 1;
        if (distance >= edge) return origin;
        if (distance == 0) return new ChunkPos(edge, 0);
        return new ChunkPos(awayFromZero(origin.x * edge / distance), awayFromZero(origin.z * edge / distance));
    }

    private static int awayFromZero(double value) {
        return (int) (Math.signum(value) * Math.ceil(Math.abs(value)));
    }

    /** The dimension's earlier Run areas and {@code alsoTaken}: what new areas keep their distance from. */
    private static List<RunArea> taken(MinecraftServer server, ResourceKey<Level> dimension, List<RunArea> alsoTaken) {
        List<RunArea> taken = new ArrayList<>();
        for (RunArea area : RunAreaData.get(server).visited) if (area.dimension().equals(dimension)) taken.add(area);
        taken.addAll(alsoTaken);
        return taken;
    }

    /** The dimension's coordinate scale: 8 in the Nether, 1 in the Overworld and End. */
    public static double scale(ServerLevel level) {
        return level.dimensionType().coordinateScale();
    }

    private static int maxCentreChunk(ServerLevel level) {
        return (int) (MAX_CENTRE_CHUNK / Math.max(1.0, scale(level)));
    }

    /**
     * Starts a Run in {@code area} (from {@link #candidates}): records it as current and fits the world border to it.
     * In the Overworld, also moves the world spawn to its safe spawn point, waiting for the new spawn chunks ({@link
     * #loadSpawnChunks}); in another dimension the world spawn stays (it is the overworld's) and the area's spawn
     * point is found now, before the Run snapshot, so a fallback platform is part of the snapshot. Doesn't move any
     * player: call {@link #teleport} for each.
     *
     * <p>The border set is always the overworld's, centred on the area's centre times the Run dimension's coordinate
     * scale: vanilla copies the overworld border to the other dimensions (dividing the centre by their scale), saves it
     * and sends it to clients, while a border set on another level directly is neither saved nor synced.
     */
    public static RunArea beginRun(MinecraftServer server, RunArea area) {
        RunAreaData data = RunAreaData.get(server);
        ServerLevel level = level(server, area);
        data.visited.add(area);
        data.setDirty();

        double scale = scale(level);
        WorldBorder border = server.overworld().getWorldBorder();
        border.setCenter(area.middleX() * scale, area.middleZ() * scale);
        border.setSize(area.sizeBlocks());
        if (!level.dimension().equals(Level.OVERWORLD)) {
            McIncrementalPrestige.LOGGER.info("Run area {} in {}: spawn point {}", area.centre(),
                    area.dimension().location(), spawnPoint(level, area));
            return area;
        }
        level.setDefaultSpawnPos(spawnPoint(level, area), 0);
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
     * Whether the chunk's middle is in an ocean biome, read from the biome source: doesn't load or generate the
     * chunk, so rejecting a candidate is cheap.
     */
    public static boolean isOceanCentred(ServerLevel level, ChunkPos chunk) {
        int y = level.getSeaLevel();
        Holder<Biome> biome = level.getUncachedNoiseBiome(
                QuartPos.fromBlock(chunk.getMiddleBlockX()), QuartPos.fromBlock(y), QuartPos.fromBlock(chunk.getMiddleBlockZ()));
        return isOcean(biome);
    }

    /**
     * Whether the chunk's middle column is a lava sea: going down from {@link #CEILING_SPAWN_TOP}, the first block
     * under air is lava. Read from the generator's base terrain (noise and fluid levels, no carvers or features):
     * doesn't load or generate the chunk, so rejecting a candidate is cheap.
     */
    public static boolean isLavaSeaCentred(ServerLevel level, ChunkPos chunk) {
        ServerChunkCache chunks = level.getChunkSource();
        NoiseColumn column = chunks.getGenerator().getBaseColumn(chunk.getMiddleBlockX(), chunk.getMiddleBlockZ(),
                level, chunks.randomState());
        boolean underAir = false;
        for (int y = spawnSearchTop(level); y > level.getMinBuildHeight(); y--) {
            BlockState state = column.getBlock(y);
            if (state.isAir()) {
                underAir = true;
            } else if (underAir) {
                return state.getFluidState().is(FluidTags.LAVA);
            }
        }
        return false;
    }

    /** The least share of an End Run area's columns that must hold ground (any block), user story 21. */
    public static final double END_MIN_LAND_SHARE = 0.25;
    /**
     * Blocks between the columns {@link #endLandShare} samples, along x and z: the End's noise cell width, so a 3x3
     * area is read at 36 columns instead of 2304 (islands are dozens of blocks across).
     */
    private static final int END_LAND_SAMPLE_STEP = 8;
    /** Blocks between the heights {@link #hasGround} reads the End's density at: its noise cell height. */
    private static final int END_LAND_Y_STEP = 4;

    /**
     * Whether the End area centred on {@code chunk} (with the configured radius) holds less than {@link
     * #END_MIN_LAND_SHARE} land ({@link #endLandShare}), stopping as soon as the answer is known.
     */
    public static boolean isEndMostlyVoid(ServerLevel level, ChunkPos chunk) {
        List<BlockPos> columns = endLandColumns(new RunArea(level.dimension(), chunk, RunAreaConfig.RADIUS_CHUNKS.get()));
        int needed = (int) Math.ceil(END_MIN_LAND_SHARE * columns.size());
        int land = 0, left = columns.size();
        for (BlockPos column : columns) {
            if (hasGround(level, column)) land++;
            left--;
            if (land >= needed) return false;
            if (land + left < needed) return true;
        }
        return true;
    }

    /**
     * The share of the area's columns that hold ground (any non-air block), sampled every {@link
     * #END_LAND_SAMPLE_STEP} blocks and read from the generator's base terrain ({@code getBaseColumn}: noise only, no
     * features such as chorus or end cities, nothing generated), so checking a candidate is cheap.
     */
    public static double endLandShare(ServerLevel level, RunArea area) {
        List<BlockPos> columns = endLandColumns(area);
        return (double) columns.stream().filter(c -> hasGround(level, c)).count() / columns.size();
    }

    /** The columns {@link #endLandShare} samples: every {@link #END_LAND_SAMPLE_STEP} blocks, y 0. */
    private static List<BlockPos> endLandColumns(RunArea area) {
        List<BlockPos> columns = new ArrayList<>();
        for (int x = area.minBlockX() + END_LAND_SAMPLE_STEP / 2; x <= area.maxBlockX(); x += END_LAND_SAMPLE_STEP) {
            for (int z = area.minBlockZ() + END_LAND_SAMPLE_STEP / 2; z <= area.maxBlockZ(); z += END_LAND_SAMPLE_STEP) {
                columns.add(new BlockPos(x, 0, z));
            }
        }
        return columns;
    }

    /**
     * Whether the End's terrain noise puts any block in the column: its final density is positive at some y, read
     * every {@link #END_LAND_Y_STEP} blocks through the generator's noise height. A point read of the density skips
     * the cell interpolation worldgen does and computes nothing else ({@code getBaseColumn} builds a whole noise
     * column, about 2 ms in the End, as its island function is recomputed at every cell corner).
     */
    private static boolean hasGround(ServerLevel level, BlockPos column) {
        ServerChunkCache chunks = level.getChunkSource();
        DensityFunction density = chunks.randomState().router().finalDensity();
        int minY = level.getMinBuildHeight(), maxY = level.getMaxBuildHeight();
        if (chunks.getGenerator() instanceof NoiseBasedChunkGenerator noise) {
            NoiseSettings settings = noise.generatorSettings().value().noiseSettings();
            minY = settings.minY();
            maxY = settings.minY() + settings.height();
        }
        for (int y = minY; y < maxY; y += END_LAND_Y_STEP) {
            if (density.compute(new DensityFunction.SinglePointContext(column.getX(), y, column.getZ())) > 0) return true;
        }
        return false;
    }

    /** Ocean and deep ocean biomes, by the vanilla tags (modded oceans tag themselves too). */
    public static boolean isOcean(Holder<Biome> biome) {
        return biome.is(BiomeTags.IS_OCEAN) || biome.is(BiomeTags.IS_DEEP_OCEAN);
    }

    /**
     * Moves a player to the Run area's spawn point, in its Run dimension, and makes them respawn there: a bed or anchor
     * respawn point from an earlier Run is forgotten. In the Overworld the spawn point is the world spawn while it is
     * still safe and in the area, and the player respawns at the world spawn; in another dimension it is found again
     * ({@link #spawnPoint}, deterministic) and the player's respawn point is forced to it there. Works from any
     * dimension, even from inside a portal ({@link RunDimensionLock}).
     */
    public static void teleport(ServerPlayer player, RunArea area) {
        ServerLevel level = level(player.getServer(), area);
        BlockPos spawn;
        if (level.dimension().equals(Level.OVERWORLD)) {
            spawn = level.getSharedSpawnPos();
            if (!area.contains(spawn) || !isSafeSpawn(level, spawn)) {
                // Not this area's spawn, or the world changed under it since beginRun (e.g. a spring flowed once the
                // area started ticking): find a safe one again and keep the world spawn in step.
                spawn = spawnPoint(level, area);
                level.setDefaultSpawnPos(spawn, 0);
            }
            player.setRespawnPosition(Level.OVERWORLD, null, 0, false, false);
        } else {
            spawn = spawnPoint(level, area);
            // Forced: respawn here with no bed or anchor, rather than at the overworld's world spawn.
            player.setRespawnPosition(level.dimension(), spawn, 0, true, false);
        }
        // Not a portal trip, even for a player standing in a portal: RunDimensionLock stops only portal trips.
        player.portalProcess = null;
        player.teleportTo(level, spawn.getX() + 0.5, spawn.getY(), spawn.getZ() + 0.5, player.getYRot(), player.getXRot());
        player.resetFallDistance();
    }

    /**
     * The Run area's spawn point: the safe column ({@link #isSafeSpawn}) nearest the area's middle, searched in square
     * rings outward and never outside the area. A column's spot is its surface, or in a dimension with a ceiling (the
     * Nether) the highest safe spot below the ceiling, searching down from {@link #CEILING_SPAWN_TOP}. In the End the
     * surface is the highest solid island ground, and a void column has none (its surface is below the world). If the
     * whole area is unsafe (all sea, lava or void, possible once a rule was dropped), makes the middle safe: in the
     * Overworld a stone block to stand on and air above it; under a ceiling a 3x3 netherrack platform at mid height,
     * and in the End a 3x3 end stone platform at y {@link #END_PLATFORM_Y}, each with air above it.
     * Loads (generating if needed) the chunks it searches; deterministic, so calling it again gives the same point.
     */
    public static BlockPos spawnPoint(ServerLevel level, RunArea area) {
        int mx = (int) Math.floor(area.middleX()), mz = (int) Math.floor(area.middleZ());
        int maxRing = Math.max(Math.max(mx - area.minBlockX(), area.maxBlockX() - mx),
                Math.max(mz - area.minBlockZ(), area.maxBlockZ() - mz));
        for (int ring = 0; ring <= maxRing; ring++) {
            for (int dx = -ring; dx <= ring; dx++) {
                for (int dz = -ring; dz <= ring; dz++) {
                    if (Math.abs(dx) != ring && Math.abs(dz) != ring) continue; // inside the ring: already checked
                    int x = mx + dx, z = mz + dz;
                    BlockPos feet = level.dimensionType().hasCeiling() ? belowCeiling(level, x, z) : surface(level, x, z);
                    if (feet != null && area.contains(feet) && isSafeSpawn(level, feet)) return feet;
                }
            }
        }
        if (level.dimensionType().hasCeiling()) {
            int y = Math.min(spawnSearchTop(level), level.getMinBuildHeight() + level.getLogicalHeight() / 2);
            return platform(level, new BlockPos(mx, y, mz), Blocks.NETHERRACK.defaultBlockState());
        }
        if (level.dimension().equals(Level.END)) {
            // The void: a stone block at the surface would be below the world.
            return platform(level, new BlockPos(mx, END_PLATFORM_Y, mz), Blocks.END_STONE.defaultBlockState());
        }
        BlockPos feet = surface(level, mx, mz);
        level.setBlockAndUpdate(feet.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(feet, Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(feet.above(), Blocks.AIR.defaultBlockState());
        return feet;
    }

    /**
     * Whether a player can stand at {@code feet}: the block below is solid on top, dry and harmless, and feet and
     * head are free (air, or a plant you walk through), dry and not burning.
     */
    public static boolean isSafeSpawn(ServerLevel level, BlockPos feet) {
        BlockState below = level.getBlockState(feet.below());
        if (!below.isFaceSturdy(level, feet.below(), Direction.UP) || !below.getFluidState().isEmpty()
                || below.is(Blocks.MAGMA_BLOCK) || below.is(BlockTags.CAMPFIRES)) return false;
        return isFree(level, feet) && isFree(level, feet.above());
    }

    private static boolean isFree(ServerLevel level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        if (state.isAir()) return true;
        return state.canBeReplaced() && state.getFluidState().isEmpty() && !state.is(BlockTags.FIRE)
                && state.getCollisionShape(level, pos).isEmpty() && !state.is(Blocks.POWDER_SNOW);
    }

    /** A 3x3 platform of {@code floor} under {@code feet}, with two blocks of air above: the feet spot. */
    private static BlockPos platform(ServerLevel level, BlockPos feet, BlockState floor) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                BlockPos column = feet.offset(dx, 0, dz);
                level.setBlockAndUpdate(column.below(), floor);
                level.setBlockAndUpdate(column, Blocks.AIR.defaultBlockState());
                level.setBlockAndUpdate(column.above(), Blocks.AIR.defaultBlockState());
            }
        }
        return feet;
    }

    /** The highest safe feet spot in the column below the ceiling, searching down; null if there is none. */
    private static BlockPos belowCeiling(ServerLevel level, int x, int z) {
        level.getChunk(SectionPos.blockToSectionCoord(x), SectionPos.blockToSectionCoord(z));
        BlockPos.MutableBlockPos feet = new BlockPos.MutableBlockPos(x, 0, z);
        for (int y = spawnSearchTop(level); y > level.getMinBuildHeight(); y--) {
            if (isSafeSpawn(level, feet.setY(y))) return feet.immutable();
        }
        return null;
    }

    /** Where searches under a ceiling start, going down: {@link #CEILING_SPAWN_TOP}, or lower in a shorter dimension. */
    private static int spawnSearchTop(ServerLevel level) {
        return Math.min(CEILING_SPAWN_TOP, level.getMinBuildHeight() + level.getLogicalHeight() - 8);
    }

    /** The first block above the highest motion-blocking non-leaf block (fluids count as blocking). */
    private static BlockPos surface(ServerLevel level, int x, int z) {
        level.getChunk(SectionPos.blockToSectionCoord(x), SectionPos.blockToSectionCoord(z));
        return new BlockPos(x, level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z), z);
    }

    /**
     * One attempt at an area (the {@code attempt}th for this area, from 0), drawing two random numbers: a grid-centred
     * area 1 to 2 minimum distances (further after every 100 failed attempts, if that ring is crowded) from {@code
     * origin} ({@link #origin}), in a random direction; empty unless it is at least the minimum distance from every
     * {@code taken} area (earlier Run areas and the candidates already picked), not {@code forbidden} and not {@code
     * unsuitable}.
     */
    private static Optional<RunArea> attempt(RandomSource random, ResourceKey<Level> dimension, ChunkPos origin,
            List<RunArea> taken, Predicate<RunArea> forbidden, Predicate<ChunkPos> unsuitable, int maxCentre, int attempt) {
        int minDistance = RunAreaConfig.MIN_DISTANCE_CHUNKS.get();
        double angle = random.nextDouble() * Mth.TWO_PI;
        // 1 to 2 minimum distances; after every 100 failed attempts reach further, as earlier areas can crowd the
        // ring around the current one.
        double distance = minDistance * (1 + random.nextDouble() * (1 + attempt / 100));
        int x = snapToGrid(origin.x + Math.cos(angle) * distance);
        int z = snapToGrid(origin.z + Math.sin(angle) * distance);
        if (Math.abs(x) > maxCentre || Math.abs(z) > maxCentre) return Optional.empty();
        RunArea candidate = new RunArea(dimension, new ChunkPos(x, z), RunAreaConfig.RADIUS_CHUNKS.get());
        if (taken.stream().allMatch(old -> old.distanceChunks(candidate) >= minDistance)
                && !forbidden.test(candidate) && !unsuitable.test(candidate.centre())) return Optional.of(candidate);
        return Optional.empty();
    }

    private static int snapToGrid(double chunk) {
        return GRID_CHUNKS * (int) Math.round(chunk / GRID_CHUNKS);
    }
}
