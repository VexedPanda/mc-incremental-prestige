package io.github.vexedpanda.mcincremental.prestige.gate;

import java.util.LinkedHashSet;
import java.util.Set;

import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

/**
 * The world's latched Dimension gate state, saved with the overworld: every requirement Knowledge has ever held, and
 * every gate that has opened. Only ever grows (outside tests). {@link DimensionGates} is the API.
 */
final class DimensionGateData extends SavedData {
    static final String NAME = McIncrementalPrestige.MODID + "_dimension_gates";
    private static final Factory<DimensionGateData> FACTORY = new Factory<>(DimensionGateData::new, DimensionGateData::load, null);

    /** Requirement items, by id, that the world's Knowledge has held. */
    final Set<ResourceLocation> latched = new LinkedHashSet<>();
    /** Dimensions, by id, whose gate has opened. */
    final Set<ResourceLocation> open = new LinkedHashSet<>();

    static DimensionGateData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(FACTORY, NAME);
    }

    /** Replaces the saved state with {@code data} (tests). */
    static void set(MinecraftServer server, DimensionGateData data) {
        server.overworld().getDataStorage().set(NAME, data);
        data.setDirty();
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        tag.put("latched", toList(latched));
        tag.put("open", toList(open));
        return tag;
    }

    static DimensionGateData load(CompoundTag tag, HolderLookup.Provider registries) {
        DimensionGateData data = new DimensionGateData();
        fromList(tag.getList("latched", Tag.TAG_STRING), data.latched);
        fromList(tag.getList("open", Tag.TAG_STRING), data.open);
        return data;
    }

    private static ListTag toList(Set<ResourceLocation> ids) {
        ListTag list = new ListTag();
        for (ResourceLocation id : ids) list.add(StringTag.valueOf(id.toString()));
        return list;
    }

    private static void fromList(ListTag list, Set<ResourceLocation> into) {
        for (Tag entry : list) {
            ResourceLocation id = ResourceLocation.tryParse(entry.getAsString());
            if (id != null) into.add(id);
        }
    }
}
