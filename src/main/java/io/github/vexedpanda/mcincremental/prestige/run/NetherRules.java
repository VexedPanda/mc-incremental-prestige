package io.github.vexedpanda.mcincremental.prestige.run;

import java.util.Optional;
import java.util.function.Predicate;

import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.NoiseColumn;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BuiltinStructures;
import net.minecraft.world.level.levelgen.structure.Structure;

/**
 * The Nether's Run area rules: no lava-sea centre (always on, no setting), and its candidates lean towards a Nether
 * fortress (ADR-0008: the End's Dimension gate needs Blaze Powder). Its spawn search is the default one, which under
 * the Nether's ceiling searches below it (a netherrack platform if no column is safe).
 */
public final class NetherRules extends RunDimensionRules {
    static final NetherRules INSTANCE = new NetherRules();

    private NetherRules() {}

    @Override
    public Predicate<ChunkPos> unsuitable(ServerLevel level) {
        return c -> isLavaSeaCentred(level, c);
    }

    @Override
    public Optional<ResourceKey<Structure>> structureBias() {
        return Optional.of(BuiltinStructures.FORTRESS);
    }

    /**
     * Whether the chunk's middle column is a lava sea: going down from {@link SpawnSearch#CEILING_SPAWN_TOP}, the first
     * block under air is lava. Read from the generator's base terrain (noise and fluid levels, no carvers or features):
     * doesn't load or generate the chunk, so rejecting a candidate is cheap.
     */
    public static boolean isLavaSeaCentred(ServerLevel level, ChunkPos chunk) {
        ServerChunkCache chunks = level.getChunkSource();
        NoiseColumn column = chunks.getGenerator().getBaseColumn(chunk.getMiddleBlockX(), chunk.getMiddleBlockZ(),
                level, chunks.randomState());
        boolean underAir = false;
        for (int y = SpawnSearch.searchTop(level); y > level.getMinBuildHeight(); y--) {
            BlockState state = column.getBlock(y);
            if (state.isAir()) {
                underAir = true;
            } else if (underAir) {
                return state.getFluidState().is(FluidTags.LAVA);
            }
        }
        return false;
    }
}
