package io.github.vexedpanda.mcincremental.prestige.preview.gt;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import com.gregtechceu.gtceu.api.data.chemical.ChemicalHelper;
import com.gregtechceu.gtceu.api.data.chemical.material.Material;
import com.gregtechceu.gtceu.api.data.chemical.material.properties.OreProperty;
import com.gregtechceu.gtceu.api.data.chemical.material.properties.PropertyKey;
import com.gregtechceu.gtceu.api.data.tag.TagPrefix;
import com.gregtechceu.gtceu.api.registry.GTRegistries;

import moze_intel.projecte.api.proxy.IEMCProxy;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/**
 * The end products of a GT ore's processing, which make an ore discovered for the new-ore rule ({@code
 * docs/candidate-areas.md}): every final output of GT's own ore processing page ({@code GTOreByProduct}, the outputs
 * that page doesn't feed into a further step), i.e. everything but the raw ore and the intermediates (crushed,
 * purified, refined, impure and pure dust):
 * <ul>
 * <li>the furnace's direct smelt result, unless the ore needs a blast furnace: the ingot of the smelt result
 * material (the ore's own, or its direct smelt result), else its gem, else its dust;</li>
 * <li>the ore's dust;</li>
 * <li>its first three byproducts' dusts, and the first's gem if it has one (the macerator's chance output);</li>
 * <li>with a chemical bath step, the fourth byproduct's dust;</li>
 * <li>with an electromagnetic separator step, its first separated material's dust and its last one's nugget (a
 * furnace-smeltable ingot material) or dust;</li>
 * <li>for a gem ore, the sifter's exquisite, flawless, plain, flawed and chipped gems.</li>
 * </ul>
 * Only those with EMC count, as only they can ever be in Knowledge. Keep every GT type inside this package.
 */
public final class GtOreProducts {
    private GtOreProducts() {}

    /** The items of {@code material}'s ore processing end products that have EMC; empty if it has no ore. */
    public static Set<Item> of(Material material) {
        OreProperty ore = material.getProperty(PropertyKey.ORE);
        if (ore == null) return Set.of();
        List<ItemStack> products = new ArrayList<>();
        if (!material.hasProperty(PropertyKey.BLAST)) {
            Material smelted = ore.getDirectSmeltResult() == null ? material : ore.getDirectSmeltResult().value();
            if (smelted.hasProperty(PropertyKey.INGOT)) products.add(ChemicalHelper.get(prefix("ingot"), smelted));
            else if (smelted.hasProperty(PropertyKey.GEM)) products.add(ChemicalHelper.get(prefix("gem"), smelted));
            else products.add(ChemicalHelper.get(prefix("dust"), smelted));
        }
        products.add(ChemicalHelper.get(prefix("dust"), material));
        Material first = ore.getOreByProduct(0, material);
        products.add(ChemicalHelper.get(prefix("gem"), first));
        for (int i = 0; i < 3; i++) products.add(ChemicalHelper.get(prefix("dust"), ore.getOreByProduct(i, material)));
        if (ore.getWashedIn().first() != null) products.add(ChemicalHelper.get(prefix("dust"), ore.getOreByProduct(3, material)));
        List<Material> separated = ore.getSeparatedInto().stream().map(Holder::value).toList();
        if (!separated.isEmpty()) {
            products.add(ChemicalHelper.get(prefix("dust"), separated.getFirst()));
            Material last = separated.getLast();
            boolean nugget = last.getBlastTemperature() == 0 && last.hasProperty(PropertyKey.INGOT);
            products.add(ChemicalHelper.get(prefix(nugget ? "nugget" : "dust"), last));
        }
        if (material.hasProperty(PropertyKey.GEM)) {
            for (String gem : List.of("exquisite_gem", "flawless_gem", "gem", "flawed_gem", "chipped_gem")) {
                products.add(ChemicalHelper.get(prefix(gem), material));
            }
        }
        Set<Item> items = new LinkedHashSet<>();
        for (ItemStack product : products) {
            if (!product.isEmpty() && IEMCProxy.INSTANCE.hasValue(product)) items.add(product.getItem());
        }
        return items;
    }
    /**
     * A GT tag prefix by its registry id ({@code gtceu:dust}): {@link TagPrefix}'s own constants are Registrate entries,
     * whose types aren't on this mod's compile classpath.
     */
    private static TagPrefix prefix(String name) {
        TagPrefix prefix = GTRegistries.TAG_PREFIXES.get(ResourceLocation.fromNamespaceAndPath("gtceu", name));
        if (prefix == null) throw new IllegalStateException("GT has no tag prefix gtceu:" + name);
        return prefix;
    }
}
