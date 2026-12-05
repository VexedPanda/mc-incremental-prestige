package io.github.vexedpanda.mcincremental.prestige.gate;

import java.util.List;
import java.util.Optional;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.Level;

/**
 * A Run dimension's Dimension gate (pack {@code GLOSSARY.md}, ADR-0008): what the world's Knowledge must hold before
 * the dimension can be picked for a Run.
 *
 * @param dimension     the Run dimension it opens
 * @param requirements  the items Knowledge must hold, each latched the first time it does
 * @param after         a gate that must already be open before this one can open
 * @param advancement   its advancement, with one criterion per requirement ({@link #criterion})
 * @param runsAvailable whether Runs in this dimension are implemented yet; until they are, the announcement says they
 *                      arrive in a later update (spec 2 slices 2 and 3 switch this on)
 */
public record DimensionGate(ResourceKey<Level> dimension, List<Item> requirements, Optional<ResourceKey<Level>> after,
                            ResourceLocation advancement, boolean runsAvailable) {
    /** The advancement criterion for a requirement: the item's id path, e.g. {@code flint_and_steel}. */
    public static String criterion(Item item) {
        return BuiltInRegistries.ITEM.getKey(item).getPath();
    }
}
