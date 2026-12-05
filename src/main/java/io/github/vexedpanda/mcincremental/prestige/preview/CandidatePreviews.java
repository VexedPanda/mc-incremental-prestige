package io.github.vexedpanda.mcincremental.prestige.preview;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import io.github.vexedpanda.mcincremental.prestige.preview.gt.GtOres;
import io.github.vexedpanda.mcincremental.prestige.run.RunArea;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.common.Tags;

/**
 * Reads a Candidate area's preview from its real blocks: generates the area's chunks (they are written to disk like
 * any other generated chunk), in the area's own level, then reads the biome at the middle, the GT ore veins and ores, the
 * structures whose starts overlap the area and the blocks in it. Server thread only.
 */
public final class CandidatePreviews {
    private static final boolean GREGTECH_LOADED = ModList.get().isLoaded("gtceu");

    private CandidatePreviews() {}

    /**
     * Generates the area's chunks in {@code level} (if they aren't yet) and reads its preview from them. Never throws:
     * if the chunks can't be read, the preview has only the biome from the biome source, so a Prestige still offers
     * the area.
     */
    public static CandidatePreview read(ServerLevel level, RunArea area) {
        List<ChunkAccess> chunks;
        try {
            chunks = generate(level, area);
        } catch (RuntimeException e) {
            McIncrementalPrestige.LOGGER.error("Couldn't generate the chunks of Candidate area {}", area, e);
            return CandidatePreview.biomeOnly(sourceBiome(level, area));
        }
        return read(level, area, chunks);
    }

    /**
     * Reads the area's preview from its chunks, already generated in full ({@link AreaLoad}). Never throws, like {@link
     * #read(ServerLevel, RunArea)}.
     */
    public static CandidatePreview read(ServerLevel level, RunArea area, List<ChunkAccess> chunks) {
        try {
            List<OreVein> veins = List.of();
            List<ResourceLocation> ores = List.of();
            if (GREGTECH_LOADED) {
                GtOres.Found found = GtOres.find(level, area, chunks);
                veins = found.veins();
                ores = found.ores();
            }
            return new CandidatePreview(biome(level, area), veins, ores, structures(level, chunks), blocks(chunks),
                    List.of(), List.of());
        } catch (RuntimeException e) {
            McIncrementalPrestige.LOGGER.error("Couldn't read the preview of Candidate area {}", area, e);
            return CandidatePreview.biomeOnly(sourceBiome(level, area));
        }
    }

    /** Every chunk of the area, generated in full. */
    private static List<ChunkAccess> generate(ServerLevel level, RunArea area) {
        List<ChunkAccess> chunks = new ArrayList<>();
        ChunkPos c = area.centre();
        int r = area.radiusChunks();
        for (int x = c.x - r; x <= c.x + r; x++) {
            for (int z = c.z - r; z <= c.z + r; z++) {
                chunks.add(level.getChunk(x, z, ChunkStatus.FULL, true));
            }
        }
        return chunks;
    }

    /**
     * The biome at the area's middle column, on the surface, from the generated chunk. Under a ceiling (the Nether),
     * where the surface is the bedrock roof, at the first air above a block going down from {@link #CEILING_TOP}
     * instead (mid height if there is none).
     */
    private static Optional<ResourceLocation> biome(ServerLevel level, RunArea area) {
        int x = (int) Math.floor(area.middleX()), z = (int) Math.floor(area.middleZ());
        if (!level.dimensionType().hasCeiling()) {
            return key(level.getBiome(new BlockPos(x, level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z), z)));
        }
        int top = Math.min(CEILING_TOP, level.getMinBuildHeight() + level.getLogicalHeight() - 8);
        int found = level.getMinBuildHeight() + level.getLogicalHeight() / 2;
        for (int y = top; y > level.getMinBuildHeight(); y--) {
            if (level.getBlockState(new BlockPos(x, y, z)).isAir() && !level.getBlockState(new BlockPos(x, y - 1, z)).isAir()) {
                found = y;
                break;
            }
        }
        return key(level.getBiome(new BlockPos(x, found, z)));
    }

    /** Where the biome search under a ceiling starts, going down (the Nether's roof is at y 123 to 127). */
    private static final int CEILING_TOP = 120;

    /** The biome at the area's middle at sea level, from the biome source: generates nothing. */
    public static Optional<ResourceLocation> sourceBiome(ServerLevel level, RunArea area) {
        return key(level.getUncachedNoiseBiome(QuartPos.fromBlock((int) Math.floor(area.middleX())),
                QuartPos.fromBlock(level.getSeaLevel()), QuartPos.fromBlock((int) Math.floor(area.middleZ()))));
    }

    private static Optional<ResourceLocation> key(Holder<Biome> biome) {
        return biome.unwrapKey().map(ResourceKey::location);
    }

    /**
     * The item ids of every block in the area's chunks, sorted: blocks with no item form (air, water, ...) and ores
     * ({@code c:ores}, shown as GT veins and ores, and worth no EMC in ProjectE) are left out. Sections with only air
     * are skipped, and a run of the same state is checked once.
     */
    private static List<ResourceLocation> blocks(List<ChunkAccess> chunks) {
        Set<Block> found = new HashSet<>();
        for (ChunkAccess chunk : chunks) {
            for (LevelChunkSection section : chunk.getSections()) {
                if (section.hasOnlyAir()) continue;
                BlockState previous = null;
                for (int y = 0; y < 16; y++) {
                    for (int z = 0; z < 16; z++) {
                        for (int x = 0; x < 16; x++) {
                            BlockState state = section.getBlockState(x, y, z);
                            if (state == previous) continue;
                            previous = state;
                            found.add(state.getBlock());
                        }
                    }
                }
            }
        }
        TreeSet<ResourceLocation> items = new TreeSet<>();
        for (Block block : found) {
            if (block.defaultBlockState().is(Tags.Blocks.ORES)) continue;
            Item item = block.asItem();
            if (item != Items.AIR) items.add(BuiltInRegistries.ITEM.getKey(item));
        }
        return List.copyOf(items);
    }

    /**
     * The structures whose starts overlap the area: worldgen gives a chunk a reference to a structure start only when
     * the start is valid and its bounding box covers the chunk, so the references in the area's chunks are exactly
     * those structures, including ones started in chunks outside the area. Loads no other chunk.
     */
    private static List<ResourceLocation> structures(ServerLevel level, List<ChunkAccess> chunks) {
        Registry<Structure> registry = level.registryAccess().registryOrThrow(Registries.STRUCTURE);
        TreeSet<ResourceLocation> found = new TreeSet<>();
        for (ChunkAccess chunk : chunks) {
            for (Map.Entry<Structure, LongSet> references : chunk.getAllReferences().entrySet()) {
                ResourceLocation id = registry.getKey(references.getKey());
                if (id != null && !references.getValue().isEmpty()) found.add(id);
            }
        }
        return List.copyOf(found);
    }
}
