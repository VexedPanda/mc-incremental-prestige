package io.github.vexedpanda.mcincremental.prestige.run;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseSettings;

/**
 * The End's Run area rules: at least {@link #END_MIN_LAND_SHARE} land (user story 21, read from the terrain noise),
 * never on the main island ({@link #isOnEndMainIsland}, a hard rule), its first areas placed past the main island
 * ({@link #pastEndMainIsland}), and an end stone platform when no column is safe to spawn on.
 */
public final class EndRules extends RunDimensionRules {
    static final EndRules INSTANCE = new EndRules();

    /**
     * The End's main island zone, in chunks from 0,0: vanilla gives every chunk with x² + z² ≤ this² the main island's
     * biome ({@code TheEndBiomeSource}) and grows outer islands only beyond it (the end island density), so 1024 blocks.
     * End Run areas lie wholly outside it: never on the dragon's island or its fight area.
     */
    public static final int END_MAIN_ISLAND_CHUNKS = 64;
    /** The least share of an End Run area's columns that must hold ground (any block), user story 21. */
    public static final double END_MIN_LAND_SHARE = 0.25;
    /** The feet height of the End's fallback platform, about where the outer islands' tops are. */
    private static final int END_PLATFORM_Y = 64;
    /**
     * Blocks between the columns {@link #endLandShare} samples, along x and z: the End's noise cell width, so a 3x3
     * area is read at 36 columns instead of 2304 (islands are dozens of blocks across).
     */
    private static final int END_LAND_SAMPLE_STEP = 8;
    /** Blocks between the heights {@link #hasGround} reads the End's density at: its noise cell height. */
    private static final int END_LAND_Y_STEP = 4;

    private EndRules() {}

    @Override
    public Predicate<ChunkPos> unsuitable(ServerLevel level) {
        return c -> isEndMostlyVoid(level, c);
    }

    @Override
    public boolean forbidden(RunArea area) {
        return isOnEndMainIsland(area);
    }

    @Override
    ChunkPos firstOrigin(ChunkPos matching) {
        return pastEndMainIsland(matching);
    }

    /** A 3x3 end stone platform at y {@link #END_PLATFORM_Y}: in the void, a stone block at the surface would be below the world. */
    @Override
    BlockPos fallbackSpawn(ServerLevel level, int mx, int mz) {
        if (level.dimensionType().hasCeiling()) return super.fallbackSpawn(level, mx, mz);
        return SpawnSearch.platform(level, new BlockPos(mx, END_PLATFORM_Y, mz), Blocks.END_STONE.defaultBlockState());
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
}
