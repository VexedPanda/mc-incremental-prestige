package io.github.vexedpanda.mcincremental.prestige.run;

import java.util.ArrayList;
import java.util.List;

import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.SavedData;

/**
 * Every Run area the world has used, oldest first; the last is the current one. Saved with the overworld.
 *
 * <p>NBT: {@code visited} (centre chunk longs), {@code radii} and {@code dimensions} (dimension ids), index by index.
 * Worlds saved before Run dimensions have no {@code dimensions}: their areas are all in the Overworld.
 */
final class RunAreaData extends SavedData {
    private static final String NAME = McIncrementalPrestige.MODID + "_run_areas";
    private static final Factory<RunAreaData> FACTORY = new Factory<>(RunAreaData::new, RunAreaData::load, null);

    final List<RunArea> visited = new ArrayList<>();

    static RunAreaData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(FACTORY, NAME);
    }

    /** Replaces the world's record with {@code data}, as a restart loading it would (tests). */
    static void set(MinecraftServer server, RunAreaData data) {
        server.overworld().getDataStorage().set(NAME, data);
        data.setDirty();
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        tag.putLongArray("visited", visited.stream().mapToLong(a -> a.centre().toLong()).toArray());
        tag.putIntArray("radii", visited.stream().mapToInt(RunArea::radiusChunks).toArray());
        ListTag dimensions = new ListTag();
        for (RunArea area : visited) dimensions.add(StringTag.valueOf(area.dimension().location().toString()));
        tag.put("dimensions", dimensions);
        return tag;
    }

    static RunAreaData load(CompoundTag tag, HolderLookup.Provider registries) {
        RunAreaData data = new RunAreaData();
        long[] centres = tag.getLongArray("visited");
        int[] radii = tag.getIntArray("radii");
        ListTag dimensions = tag.getList("dimensions", Tag.TAG_STRING);
        // Worlds saved before the radius was configurable have no radii: their areas were all radius 1. Worlds saved
        // before Run dimensions have no dimensions: their areas were all in the Overworld.
        for (int i = 0; i < centres.length; i++) {
            data.visited.add(new RunArea(i < dimensions.size() ? dimension(dimensions.getString(i)) : Level.OVERWORLD,
                    new ChunkPos(centres[i]), i < radii.length ? radii[i] : 1));
        }
        return data;
    }

    /** A saved dimension id, or the Overworld if it can't be read. */
    static ResourceKey<Level> dimension(String id) {
        ResourceLocation location = ResourceLocation.tryParse(id);
        return location == null ? Level.OVERWORLD : ResourceKey.create(Registries.DIMENSION, location);
    }
}
