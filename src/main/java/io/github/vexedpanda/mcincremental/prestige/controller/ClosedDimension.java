package io.github.vexedpanda.mcincremental.prestige.controller;

import java.util.List;

import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;

/**
 * A Run dimension a Prestige can't offer yet because its Dimension gate is closed, shown greyed out beside the
 * Candidate areas with each item its gate needs and whether the world's Knowledge has held it (latched).
 */
public record ClosedDimension(ResourceKey<Level> dimension, List<Requirement> requirements) {
    public ClosedDimension {
        requirements = List.copyOf(requirements);
    }

    /** One item the gate needs (its item id) and whether it has been latched. */
    public record Requirement(ResourceLocation item, boolean known) {}
}
