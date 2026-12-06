package io.github.vexedpanda.mcincremental.prestige.run;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * Finds a Run area's spawn point: the safe spot nearest its middle, by its Run dimension's rules ({@link
 * RunDimensionRules#spawnFeet}, {@link RunDimensionRules#fallbackSpawn}). Server thread only.
 */
public final class SpawnSearch {
    /**
     * The highest feet position a spawn search tries in a dimension with a ceiling (the Nether's bedrock roof is at y
     * 123 to 127); the search goes down from here.
     */
    static final int CEILING_SPAWN_TOP = 120;

    private SpawnSearch() {}

    /**
     * The Run area's spawn point: the safe column ({@link #isSafeSpawn}) nearest the area's middle, searched in square
     * rings outward and never outside the area. A column's spot is its surface, or in a dimension with a ceiling (the
     * Nether) the highest safe spot below the ceiling, searching down from {@link #CEILING_SPAWN_TOP}. In the End the
     * surface is the highest solid island ground, and a void column has none (its surface is below the world). If the
     * whole area is unsafe (all sea, lava or void, possible once a rule was dropped), makes the middle safe: in the
     * Overworld a stone block to stand on and air above it; under a ceiling a 3x3 netherrack platform at mid height,
     * and in the End a 3x3 end stone platform ({@link EndRules}), each with air above it.
     * Loads (generating if needed) the chunks it searches; deterministic, so calling it again gives the same point.
     */
    public static BlockPos spawnPoint(ServerLevel level, RunArea area) {
        RunDimensionRules rules = RunDimensionRules.of(level);
        int mx = (int) Math.floor(area.middleX()), mz = (int) Math.floor(area.middleZ());
        int maxRing = Math.max(Math.max(mx - area.minBlockX(), area.maxBlockX() - mx),
                Math.max(mz - area.minBlockZ(), area.maxBlockZ() - mz));
        for (int ring = 0; ring <= maxRing; ring++) {
            for (int dx = -ring; dx <= ring; dx++) {
                for (int dz = -ring; dz <= ring; dz++) {
                    if (Math.abs(dx) != ring && Math.abs(dz) != ring) continue; // inside the ring: already checked
                    int x = mx + dx, z = mz + dz;
                    BlockPos feet = rules.spawnFeet(level, x, z);
                    if (feet != null && area.contains(feet) && isSafeSpawn(level, feet)) return feet;
                }
            }
        }
        return rules.fallbackSpawn(level, mx, mz);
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
    static BlockPos platform(ServerLevel level, BlockPos feet, BlockState floor) {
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

    /** The fallback under a ceiling: a 3x3 netherrack {@link #platform} at mid height, below {@link #searchTop}. */
    static BlockPos ceilingPlatform(ServerLevel level, int mx, int mz) {
        int y = Math.min(searchTop(level), level.getMinBuildHeight() + level.getLogicalHeight() / 2);
        return platform(level, new BlockPos(mx, y, mz), Blocks.NETHERRACK.defaultBlockState());
    }

    /** The highest safe feet spot in the column below the ceiling, searching down; null if there is none. */
    static BlockPos belowCeiling(ServerLevel level, int x, int z) {
        level.getChunk(SectionPos.blockToSectionCoord(x), SectionPos.blockToSectionCoord(z));
        BlockPos.MutableBlockPos feet = new BlockPos.MutableBlockPos(x, 0, z);
        for (int y = searchTop(level); y > level.getMinBuildHeight(); y--) {
            if (isSafeSpawn(level, feet.setY(y))) return feet.immutable();
        }
        return null;
    }

    /** Where searches under a ceiling start, going down: {@link #CEILING_SPAWN_TOP}, or lower in a shorter dimension. */
    static int searchTop(ServerLevel level) {
        return Math.min(CEILING_SPAWN_TOP, level.getMinBuildHeight() + level.getLogicalHeight() - 8);
    }

    /** The first block above the highest motion-blocking non-leaf block (fluids count as blocking). */
    static BlockPos surface(ServerLevel level, int x, int z) {
        level.getChunk(SectionPos.blockToSectionCoord(x), SectionPos.blockToSectionCoord(z));
        return new BlockPos(x, level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z), z);
    }
}
