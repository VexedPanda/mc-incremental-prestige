package io.github.vexedpanda.mcincremental.prestige.hazard;

import org.jetbrains.annotations.Nullable;

import com.gregtechceu.gtceu.api.data.chemical.ChemicalHelper;
import com.gregtechceu.gtceu.api.data.chemical.material.Material;
import com.gregtechceu.gtceu.api.data.chemical.material.properties.PropertyKey;
import com.gregtechceu.gtceu.config.ConfigHolder;

import net.minecraft.world.level.material.Fluid;

/**
 * Which fluids carry a GregTech hazard: the fluid of a material with GT's hazard property (nitrogen dioxide gives
 * Poisoning, liquid ender air Cancer...). GT warns of these on items (a material's buckets, dusts...) but not on the
 * fluid itself, so {@code client.FluidHazardTooltips} adds the warning to fluid tooltips. Loads anywhere.
 */
public final class FluidHazards {
    private FluidHazards() {}

    /** The GT material whose hazard {@code fluid} carries, or null: none, or GT's hazards are off. */
    public static @Nullable Material hazardousMaterial(Fluid fluid) {
        if (!ConfigHolder.INSTANCE.gameplay.hazardsEnabled) return null;
        Material material = ChemicalHelper.getMaterial(fluid);
        return material != null && material.hasProperty(PropertyKey.HAZARD) ? material : null;
    }
}
