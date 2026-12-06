package io.github.vexedpanda.mcincremental.prestige.run;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

/** The players who have had their free starting items ({@link StartingItems}), saved with the overworld. */
final class StartingItemsData extends SavedData {
    private static final String NAME = McIncrementalPrestige.MODID + "_starting_items";
    private static final Factory<StartingItemsData> FACTORY = new Factory<>(StartingItemsData::new, StartingItemsData::load, null);

    private final Set<UUID> given = new HashSet<>();

    static StartingItemsData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(FACTORY, NAME);
    }

    boolean hadFreeItems(UUID player) {
        return given.contains(player);
    }

    void markFreeItemsGiven(UUID player) {
        if (given.add(player)) setDirty();
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        ListTag list = new ListTag();
        for (UUID uuid : given) list.add(NbtUtils.createUUID(uuid));
        tag.put("given", list);
        return tag;
    }

    private static StartingItemsData load(CompoundTag tag, HolderLookup.Provider registries) {
        StartingItemsData data = new StartingItemsData();
        for (Tag uuid : tag.getList("given", Tag.TAG_INT_ARRAY)) data.given.add(NbtUtils.loadUUID(uuid));
        return data;
    }
}
