package io.github.vexedpanda.mcincremental.prestige.run;

import java.util.function.Predicate;

import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biome;

/**
 * The Overworld's Run area rules: no ocean centre if {@link RunAreaConfig#AVOID_OCEANS} is on, and its Runs use the
 * world spawn. Its spawn search is the default one (the surface, a stone block if no column is safe).
 */
public final class OverworldRules extends RunDimensionRules {
    static final OverworldRules INSTANCE = new OverworldRules();

    private OverworldRules() {}

    @Override
    public Predicate<ChunkPos> unsuitable(ServerLevel level) {
        return RunAreaConfig.AVOID_OCEANS.get() ? c -> isOceanCentred(level, c) : c -> false;
    }

    @Override
    public boolean usesWorldSpawn() {
        return true;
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

    /** Ocean and deep ocean biomes, by the vanilla tags (modded oceans tag themselves too). */
    public static boolean isOcean(Holder<Biome> biome) {
        return biome.is(BiomeTags.IS_OCEAN) || biome.is(BiomeTags.IS_DEEP_OCEAN);
    }
}
