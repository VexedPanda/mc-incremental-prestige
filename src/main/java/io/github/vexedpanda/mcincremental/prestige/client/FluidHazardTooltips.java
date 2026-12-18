package io.github.vexedpanda.mcincremental.prestige.client;

import java.util.ArrayList;
import java.util.List;

import com.gregtechceu.gtceu.api.data.chemical.material.Material;
import com.gregtechceu.gtceu.utils.GTUtil;

import io.github.vexedpanda.mcincremental.prestige.hazard.FluidHazards;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.material.Fluid;

/**
 * The GregTech hazard lines for a fluid ({@link FluidHazards}), exactly as GT writes them on a hazardous item: a red
 * "HAZARDOUS, hold Shift" line, or with Shift held the condition, what causes it and what protects from it. Used by
 * the EMI and ModularUI fluid tooltip mixins ({@code client.mixin}). Client thread only.
 */
public final class FluidHazardTooltips {
    private FluidHazardTooltips() {}

    public static List<Component> lines(Fluid fluid) {
        Material material = FluidHazards.hazardousMaterial(fluid);
        if (material == null) return List.of();
        List<Component> lines = new ArrayList<>();
        GTUtil.appendHazardTooltips(material, lines);
        return lines;
    }
}
