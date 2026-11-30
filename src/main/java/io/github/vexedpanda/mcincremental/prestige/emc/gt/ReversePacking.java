package io.github.vexedpanda.mcincremental.prestige.emc.gt;

import java.lang.reflect.Field;
import java.util.List;

import com.gregtechceu.gtceu.api.data.chemical.ChemicalHelper;
import com.gregtechceu.gtceu.api.data.chemical.material.stack.MaterialEntry;

import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import moze_intel.projecte.api.mapper.IEMCMapper;
import moze_intel.projecte.api.mapper.arithmetic.IValueArithmetic;
import moze_intel.projecte.api.mapper.collector.IExtendedMappingCollector;
import moze_intel.projecte.api.mapper.collector.IMappingCollector;
import moze_intel.projecte.api.nss.NSSItem;
import moze_intel.projecte.api.nss.NormalizedSimpleStack;
import moze_intel.projecte.emc.EMCMappingHandler;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.ReloadableServerResources;
import net.minecraft.core.RegistryAccess;
import net.minecraft.server.packs.resources.ResourceManager;
import net.neoforged.neoforge.common.ModConfigSpec;

/**
 * Crafting 4 small or 9 tiny dusts back into a dust doesn't set the dust's price (VexedPanda/Mc-incremental#63).
 * ProjectE values a conversion's output in whole EMC, rounded down, when it is 1 or more: a dust's tiny dust is a
 * ninth of it rounded down, so 9 tiny dusts crafted back are worth up to 8 less than the dust, and ProjectE's solver,
 * taking the cheapest route, walks that loop until the dust is a multiple of 36 below its real route (sodium hydroxide
 * 165 to 144, Prussian blue 61,168 to 61,164) or, under 36, about 8 (soda ash 34 to 8). So those conversions are left
 * out of the mapping, from every EMC mapper: the dust keeps its real route, and its small and tiny dusts are whole
 * fractions of it, rounded down. Crafting them back gains under 9 EMC per dust, accepted as rounding.
 *
 * <p>Recognised by name: one ingredient, {@code <ns>:small_<m>_dust} x 4 or {@code <ns>:tiny_<m>_dust} x 9, making one
 * {@code <ns>:<m>_dust} (GT's material forms); or by GT's material forms, for a material whose dust is a vanilla item
 * (9 {@code gtceu:tiny_blaze_dust} into {@code minecraft:blaze_powder}).
 */
final class ReversePacking {
    private ReversePacking() {
    }

    /** Whether the conversion crafts a dust's small or tiny dusts back into it. */
    static boolean isReversePacking(int outnumber, NormalizedSimpleStack output, NormalizedSimpleStack ingredient, long count) {
        if (outnumber != 1 || (count != 4 && count != 9)) return false;
        ResourceLocation dust = itemId(output);
        ResourceLocation part = itemId(ingredient);
        if (dust == null || part == null) return false;
        if (dust.getNamespace().equals(part.getNamespace()) && dust.getPath().endsWith("_dust")
                && part.getPath().equals((count == 4 ? "small_" : "tiny_") + dust.getPath())) {
            return true;
        }
        return isMaterialDust(dust, part, count == 4 ? "small_dust" : "tiny_dust");
    }

    /**
     * GT's material forms, for the dusts not named {@code <m>_dust}: vanilla items GT uses as a material's dust
     * (blaze powder, gunpowder, sugar, bone meal, redstone, glowstone dust), whose small and tiny dusts are GT's
     * ({@code gtceu:tiny_blaze_dust}).
     */
    private static boolean isMaterialDust(ResourceLocation dust, ResourceLocation part, String prefix) {
        try {
            MaterialEntry whole = ChemicalHelper.getMaterialEntry(BuiltInRegistries.ITEM.get(dust));
            MaterialEntry piece = ChemicalHelper.getMaterialEntry(BuiltInRegistries.ITEM.get(part));
            return whole != null && piece != null && whole.tagPrefix() != null && piece.tagPrefix() != null
                    && "dust".equals(whole.tagPrefix().name()) && prefix.equals(piece.tagPrefix().name())
                    && whole.material() != null && whole.material() == piece.material();
        } catch (RuntimeException e) {
            return false;
        }
    }

    static boolean isReversePacking(int outnumber, NormalizedSimpleStack output, Object2IntMap<NormalizedSimpleStack> ingredients) {
        if (ingredients.size() != 1) return false;
        Object2IntMap.Entry<NormalizedSimpleStack> entry = ingredients.object2IntEntrySet().iterator().next();
        return isReversePacking(outnumber, output, entry.getKey(), entry.getIntValue());
    }

    private static ResourceLocation itemId(NormalizedSimpleStack node) {
        return node instanceof NSSItem item && !item.representsTag() ? item.getResourceLocation() : null;
    }

    /**
     * Wraps every other EMC mapper in ProjectE's list so that its conversions pass through {@link Filter}. Called from
     * {@link GtRecipeEmcMapper}, which runs first (highest priority), so the others are wrapped before they run.
     */
    @SuppressWarnings("unchecked")
    static void install() {
        try {
            Field field = EMCMappingHandler.class.getDeclaredField("mappers");
            field.setAccessible(true);
            List<IEMCMapper<NormalizedSimpleStack, Long>> mappers = (List<IEMCMapper<NormalizedSimpleStack, Long>>) field.get(null);
            for (int i = 0; i < mappers.size(); i++) {
                IEMCMapper<NormalizedSimpleStack, Long> mapper = mappers.get(i);
                if (mapper instanceof GtRecipeEmcMapper || mapper instanceof Filtered) continue;
                mappers.set(i, new Filtered(mapper));
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            McIncrementalPrestige.LOGGER.error("GT recipe EMC mapper: can't filter ProjectE's EMC mappers, so crafting small "
                    + "and tiny dusts back into a dust still sets its price", e);
        }
    }

    /** Another EMC mapper, its reverse packing conversions left out. */
    static final class Filtered implements IEMCMapper<NormalizedSimpleStack, Long> {
        private final IEMCMapper<NormalizedSimpleStack, Long> inner;

        Filtered(IEMCMapper<NormalizedSimpleStack, Long> inner) {
            this.inner = inner;
        }

        IEMCMapper<NormalizedSimpleStack, Long> inner() {
            return inner;
        }

        @Override
        public String getName() {
            return inner.getName();
        }

        @Override
        public String getConfigPath() {
            return inner.getConfigPath();
        }

        @Override
        public String getTranslationKey() {
            return inner.getTranslationKey();
        }

        @Override
        public String getDescription() {
            return inner.getDescription();
        }

        @Override
        public boolean isAvailable() {
            return inner.isAvailable();
        }

        @Override
        public void addConfigOptions(ModConfigSpec.Builder builder) {
            inner.addConfigOptions(builder);
        }

        @Override
        @SuppressWarnings({"rawtypes", "unchecked"})
        public void addMappings(IMappingCollector<NormalizedSimpleStack, Long> collector, ReloadableServerResources serverResources,
                RegistryAccess registryAccess, ResourceManager resourceManager) {
            IMappingCollector<NormalizedSimpleStack, Long> filtered = collector instanceof IExtendedMappingCollector ext
                    ? new Filter(ext) : collector;
            inner.addMappings(filtered, serverResources, registryAccess, resourceManager);
        }
    }

    /** Where the conversions {@link Filter} drops are recorded while ProjectE's other mappers are recorded privately. */
    private static final ThreadLocal<RecordingCollector> CAPTURE = new ThreadLocal<>();

    static void capture(RecordingCollector into) {
        if (into == null) CAPTURE.remove();
        else CAPTURE.set(into);
    }

    /** A collector that drops reverse packing conversions. */
    @SuppressWarnings({"rawtypes", "unchecked"})
    static final class Filter implements IExtendedMappingCollector<NormalizedSimpleStack, Long, IValueArithmetic<?>> {
        private final IExtendedMappingCollector target;
        int dropped;

        Filter(IExtendedMappingCollector target) {
            this.target = target;
        }

        @Override
        public void addConversion(int outnumber, NormalizedSimpleStack output, Object2IntMap<NormalizedSimpleStack> ingredients,
                IValueArithmetic<?> arithmetic) {
            if (isReversePacking(outnumber, output, ingredients)) {
                dropped++;
                RecordingCollector capture = CAPTURE.get();
                if (capture != null) capture.addConversion(outnumber, output, ingredients, capture.getArithmetic());
                return;
            }
            target.addConversion(outnumber, output, ingredients, arithmetic);
        }

        @Override
        public void addConversion(int outnumber, NormalizedSimpleStack output, Iterable<NormalizedSimpleStack> ingredients,
                IValueArithmetic<?> arithmetic) {
            addConversion(outnumber, output, counts(ingredients), arithmetic);
        }

        @Override
        public void addConversion(int outnumber, NormalizedSimpleStack output, Object2IntMap<NormalizedSimpleStack> ingredients) {
            addConversion(outnumber, output, ingredients, getArithmetic());
        }

        @Override
        public void addConversion(int outnumber, NormalizedSimpleStack output, Iterable<NormalizedSimpleStack> ingredients) {
            addConversion(outnumber, output, counts(ingredients), getArithmetic());
        }

        @Override
        public void setValueBefore(NormalizedSimpleStack something, Long value) {
            target.setValueBefore(something, value);
        }

        @Override
        public void setValueAfter(NormalizedSimpleStack something, Long value) {
            target.setValueAfter(something, value);
        }

        @Override
        public void setValueFromConversion(int outnumber, NormalizedSimpleStack something, Iterable<NormalizedSimpleStack> ingredients) {
            target.setValueFromConversion(outnumber, something, ingredients);
        }

        @Override
        public void setValueFromConversion(int outnumber, NormalizedSimpleStack something, Object2IntMap<NormalizedSimpleStack> ingredients) {
            target.setValueFromConversion(outnumber, something, ingredients);
        }

        @Override
        public void finishCollection(HolderLookup.Provider registries) {
            target.finishCollection(registries);
        }

        @Override
        public IValueArithmetic<?> getArithmetic() {
            return (IValueArithmetic<?>) target.getArithmetic();
        }

        private static Object2IntMap<NormalizedSimpleStack> counts(Iterable<NormalizedSimpleStack> ingredients) {
            Object2IntMap<NormalizedSimpleStack> counts = new Object2IntOpenHashMap<>();
            for (NormalizedSimpleStack ingredient : ingredients) counts.mergeInt(ingredient, 1, Integer::sum);
            return counts;
        }
    }
}
