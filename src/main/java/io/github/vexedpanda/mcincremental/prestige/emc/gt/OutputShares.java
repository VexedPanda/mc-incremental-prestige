package io.github.vexedpanda.mcincremental.prestige.emc.gt;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import io.github.vexedpanda.mcincremental.prestige.emc.gt.GtRecipeEmcMapper.Split;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import moze_intel.projecte.api.mapper.IEMCMapper;
import moze_intel.projecte.api.mapper.arithmetic.IValueArithmetic;
import moze_intel.projecte.api.mapper.collector.IExtendedMappingCollector;
import moze_intel.projecte.api.nss.NormalizedSimpleStack;
import moze_intel.projecte.config.MappingConfig;
import moze_intel.projecte.emc.EMCMappingHandler;
import moze_intel.projecte.emc.SimpleGraphMapper;
import moze_intel.projecte.emc.arithmetic.HiddenBigFractionArithmetic;
import moze_intel.projecte.emc.collector.LongToBigFractionCollector;
import moze_intel.projecte.shaded.org.apache.commons.math3.fraction.BigFraction;
import net.minecraft.core.RegistryAccess;
import net.minecraft.server.ReloadableServerResources;
import net.minecraft.server.packs.resources.ResourceManager;

/**
 * How each GT recipe's cost is split across its outputs ({@link GtRecipeEmcMapper}, VexedPanda/Mc-incremental#58).
 *
 * <p>The split is found from a <em>seed</em>: ProjectE's own value generator, run privately on what the other enabled
 * EMC mappers add plus every GT recipe giving its whole cost to its first output (the #52 mapping, which never
 * collapses). From the seed's values:
 * <ul>
 *   <li>An output is the recipe's <em>own</em> when the recipe is what values it: the first output when the recipe
 *       gives it its seed value (or it has none), any other output when nothing else values it. Outputs valued
 *       elsewhere (byproducts with a value of their own) and pinned outputs keep their value. Packing doesn't value an
 *       output: a first output cheaper elsewhere only through packing (its tiny dusts packed back into it) is still the
 *       recipe's ({@link Packing}; #63).</li>
 *   <li>The own outputs share what's left of the cost once the other outputs are paid at their values, in proportion
 *       to their values (an own output with no value weighs the average per unit of those that have one). So the
 *       outputs together are worth the inputs. A recipe whose other outputs already take the whole cost, or with
 *       nothing to split, keeps the #52 conversion: its outputs then gain, which only re-pricing can fix.</li>
 *   <li>Except, in a recipe whose outputs valued elsewhere are worth more than its inputs: outputs valued by a GT tool
 *       craft become its own, so a cheaper machine route sets their price (the lathe's rod; #69); and so does any
 *       output worth more on its own than the recipe's whole cost (a desulfurized fuel priced by a distillery; #83), then
 *       the next largest until the rest are worth less than the cost (deuterium after tritium from liquid ender air; #63).</li>
 *   <li>The shares are fixed, so they can't feed back into themselves within ProjectE's mapping. A share that would
 *       lower an output that leads back (within {@link #NEAR} of its value) to one of the recipe's inputs, or one that
 *       takes away more than {@link #NEAR} of the cost, could still pull a loop of recipes down to 0 as ProjectE
 *       walks it; those outputs get a fixed value instead (computed from the seed, then refreshed from more private
 *       passes until they settle), which nothing can lower. Every other share is a fixed fraction of the inputs, so the
 *       output follows the inputs' values.</li>
 *   <li>The passes also catch what the seed can't see (#83): a recipe split by share whose outputs valued elsewhere
 *       come to be worth more of its cost (its inputs fell) gets fixed values instead, and a recipe whose inputs only
 *       get a value after the seed is split from the first pass that values them, with fixed values.</li>
 * </ul>
 */
final class OutputShares {
    /** How close (relative) a route must be to an output's value to count as leading back, and the largest share
     *  taken away from the own outputs that is still applied as a fraction of the inputs. */
    static final double NEAR = 0.05;
    /**
     * Private passes after the seed that refresh the fixed values: at least {@link #PASSES}, then until no fixed value
     * moves by more than {@link #SETTLED} of itself (and no recipe changes how it is split), at most {@link #MAX_PASSES}.
     */
    static final int PASSES = 4;
    static final int MAX_PASSES = 16;
    static final double SETTLED = 0.0005;
    /** How much (relative to the cost) a recipe split by share may make once its shares drift, before it gets fixed values. */
    static final double DRIFT = 0.001;

    enum Kind { SEED, SPLIT, FIXED }

    private final GtRecipeEmcMapper.Recipes recipes;
    private final Kind[] kinds;
    private final boolean[][] own;
    /** {@link Kind#SPLIT}: each own output's share of the recipe's cost. */
    private final BigFraction[][] shares;
    /** {@link Kind#FIXED}: each own output's weight among the own outputs, and its fixed value per run (null: #52). */
    private final double[][] weights;
    private final double[][] values;
    /** Whether the recipe has been classified: its inputs had values in the seed, or in a later pass. */
    private final boolean[] planned;
    /** Nodes pinned at a fixed value (by other mappers, or listed fluids). */
    Set<NormalizedSimpleStack> pinned = Set.of();
    /** The packing conversions (VexedPanda/Mc-incremental#63); null until the seed is planned. */
    private Packing packing;
    /** Recipes whose first output is cheaper elsewhere only through packing, which is ignored ({@link #findOwn}). */
    private int packingIgnored;
    /**
     * The seed's values for outputs no first-output conversion values ({@link #seedUnvalued}): each recipe's value per
     * run for its outputs, and their conversions (only while seeding).
     */
    private final double[][] seeded;
    /** The seeded values as fractions of the recipe's cost in the seed, so the conversion kept for them follows the inputs. */
    private final double[][] seededShare;
    private RecordingCollector provisional;
    /**
     * Recipes making some of a distillation tower's fractions alone, voiding the rest ({@link GtRecipeEmcMapper.Recipes#voiding}):
     * left out while the seed is made ({@link #seeding}), so they don't give a fraction the whole feed's value there.
     */
    private BitSet voiding = new BitSet();
    private boolean seeding;
    /** Decompositions whose outputs were worth more than their cost: they share it by amount ({@link #refreshTower}). */
    private final BitSet breakdown = new BitSet();
    /** True only while {@link #seedUnvalued} runs: an output with a main route is then never seeded from a byproduct. */
    private boolean seedingUnvalued;
    /**
     * Outputs with a main route (VexedPanda/Mc-incremental#63, design call 1A): the first output of a recipe that gives
     * it its whole cost ({@link Split#primary}). Only such a route sets their price: elsewhere they are byproducts
     * credited at their value, never given what's left of a cost, and a decomposition never lowers them.
     */
    private Set<NormalizedSimpleStack> primary = Set.of();
    /** Outputs with no first-output main route that the seed valued by amount as a main route's byproduct. */
    private final Set<NormalizedSimpleStack> coProducts = new HashSet<>();
    /**
     * Reverse packing conversions ({@link ReversePacking}) put back because they are the only way to make their dust:
     * U-235 dust is made only from its tiny dusts, which enrichment makes. Added to the real mapping as well.
     */
    final RecordingCollector restored = new RecordingCollector();
    /** The reverse packing conversions ProjectE's other mappers made ({@link ReversePacking}). */
    private RecordingCollector reverse;
    /** Rounds of {@link #seedUnvalued}: each values the outputs of recipes whose inputs the round before valued. */
    static final int SEED_ROUNDS = 32;

    private OutputShares(GtRecipeEmcMapper.Recipes recipes) {
        this.recipes = recipes;
        int n = recipes.splits.size();
        kinds = new Kind[n];
        java.util.Arrays.fill(kinds, Kind.SEED);
        own = new boolean[n][];
        shares = new BigFraction[n][];
        weights = new double[n][];
        values = new double[n][];
        planned = new boolean[n];
        seeded = new double[n][];
        seededShare = new double[n][];
    }

    /** The recipes whose cost is split across their outputs: by share ({@code fixed} false) or with fixed values. */
    Set<net.minecraft.resources.ResourceLocation> splitRecipes(boolean fixed) {
        Set<net.minecraft.resources.ResourceLocation> ids = new HashSet<>();
        for (int r = 0; r < kinds.length; r++) {
            boolean match = fixed ? kinds[r] == Kind.FIXED && values[r] != null : kinds[r] == Kind.SPLIT;
            if (match && recipes.splits.get(r).id() != null) ids.add(recipes.splits.get(r).id());
        }
        return ids;
    }

    int count(Kind kind) {
        int count = 0;
        for (Kind k : kinds) if (k == kind) count++;
        return count;
    }

    /**
     * The outputs with a main route ({@link #primary}). A recipe making tower fractions alone is no main route, nor is
     * packing or unpacking ({@link Packing}: a dust unpacked into tiny dusts doesn't own the tiny dust's price, so
     * enrichment's tiny uranium 235 still values it), and nor is one going through the output's own products: one of its inputs is made only by recipes consuming the output
     * (magnesium from magnesium chloride, which only the titanium blast furnace makes from magnesium), as R1 ignores such
     * routes in the Pack's pricing. An element whose only routes are its minerals' decompositions keeps those as its
     * price.
     */
    private Set<NormalizedSimpleStack> primaryOutputs() {
        Set<NormalizedSimpleStack> outputs = new HashSet<>();
        for (int r = 0; r < recipes.splits.size(); r++) {
            Split split = recipes.splits.get(r);
            if (split.primary() && !voiding.get(r) && !throughOwnProducts(split)
                    && !packing.isPacking(split, recipes.euAndTime)) {
                outputs.add(split.outputs().get(0));
            }
        }
        return outputs;
    }

    /** Whether one of the recipe's inputs is made only by GT recipes that consume its first output. */
    private boolean throughOwnProducts(Split split) {
        makers();
        NormalizedSimpleStack output = split.outputs().get(0);
        for (NormalizedSimpleStack input : split.inputs().keySet()) {
            List<Split> made = makers.getOrDefault(input, List.of());
            if (!made.isEmpty() && made.stream().allMatch(maker -> maker.inputs().containsKey(output))) return true;
        }
        return false;
    }

    /**
     * Whether output k of recipe r has a main route elsewhere: it is a byproduct here, credited at its value. An output
     * with no first-output main route that main routes make alongside their main product (oxygen from air separation,
     * water electrolysis) has those as its main routes ({@link #coProducts}), once the seed has valued it there.
     */
    private boolean byproductWithMainRoute(int r, int k) {
        Split split = recipes.splits.get(r);
        if (k == 0 && split.primary()) return false;
        NormalizedSimpleStack output = split.outputs().get(k);
        if (primary.contains(output)) return true;
        return coProducts.contains(output) && !(mainRoute(split) && seeded[r] != null && seeded[r][k] > 0);
    }

    private static boolean mainRoute(Split split) {
        return split.primary() && !split.tower();
    }

    /** Finds the shares; when ProjectE's other mappers can't be read, every recipe keeps the #52 conversion. */
    static OutputShares find(GtRecipeEmcMapper self, GtRecipeEmcMapper.Recipes recipes, ReloadableServerResources serverResources,
            RegistryAccess registryAccess, ResourceManager resourceManager) {
        long start = System.nanoTime();
        OutputShares result = new OutputShares(recipes);
        RecordingCollector reverse = new RecordingCollector();
        ReversePacking.capture(reverse);
        RecordingCollector others;
        try {
            others = recordOtherMappers(self, serverResources, registryAccess, resourceManager);
        } finally {
            ReversePacking.capture(null);
        }
        result.reverse = reverse;
        if (others == null) return result;
        boolean silenced = setLogFoundExploits(false);
        int passes = 0;
        try {
            result.pinned = recipes.pinned(others);
            result.packing = new Packing(others, recipes);
            result.voiding = recipes.voiding();
            result.primary = result.primaryOutputs();
            result.seeding = true;
            Map<NormalizedSimpleStack, Double> seed = result.seedUnvalued(others, registryAccess,
                    result.generateValues(others, registryAccess));
            result.plan(others, seed);
            result.seeding = false;
            double moved = 1;
            while (passes < MAX_PASSES && (passes < PASSES || moved > SETTLED)) {
                moved = result.refresh(result.generateValues(others, registryAccess));
                passes++;
            }
        } finally {
            if (silenced) setLogFoundExploits(MappingConfig.logExploits());
        }
        McIncrementalPrestige.LOGGER.info("GT recipe EMC mapper: found output shares in {} ms and {} passes ({} recipes "
                + "split by share, {} with fixed values, {} keep the first-output conversion; {} first outputs valued lower "
                + "only through packing; {} recipes making tower fractions alone left out of the seed; {} outputs with a "
                + "main route)", (System.nanoTime() - start) / 1_000_000, passes, result.count(Kind.SPLIT),
                result.count(Kind.FIXED), result.count(Kind.SEED), result.packingIgnored, result.voiding.cardinality(),
                result.primary.size());
        return result;
    }

    /** Adds every recipe's conversions. Returns how many outputs were left out because their amounts overflow. */
    @SuppressWarnings({"rawtypes", "unchecked"})
    int emit(IExtendedMappingCollector target) {
        IValueArithmetic arithmetic = new NeverFreeArithmetic<>((IValueArithmetic) target.getArithmetic());
        int dropped = 0;
        List<Split> splits = recipes.splits;
        for (int r = 0; r < splits.size(); r++) {
            Split split = splits.get(r);
            // While the seed is made, neither a recipe making tower fractions alone nor a generator (whose product is its
            // EU: a plasma generator would value oxygen at oxygen plasma's price) values an output.
            if (seeding && (voiding.get(r) || split.generator())) continue;
            boolean firstOnly = kinds[r] == Kind.SEED || (kinds[r] == Kind.FIXED && values[r] == null);
            // The #52 conversion: the recipe's whole cost to its first output (never for recycling and decomposition).
            // A split recipe keeps it too when its first output is valued elsewhere (it then only matters if that other
            // route goes).
            if (split.first() && (firstOnly || !own[r][0])
                    && !GtRecipeEmcMapper.addShare(target, arithmetic, split, 0, BigFraction.ONE)) {
                dropped++;
            }
            for (int k = 0; k < split.outputs().size(); k++) {
                // A seeded output this recipe doesn't value keeps a conversion at its seed share of the inputs (#63): the
                // route that values it more cheaply in the seed may itself rest on seeded values (reinforced epoxy resin's
                // plate, macerated and melted, valued its dust and its fluid through each other) and vanish once seeding
                // ends. A share, not a fixed value, so it follows the inputs (a fixed value kept that dust at 1,819 while
                // its plate fell to 444).
                boolean valued = !firstOnly && own[r] != null && own[r][k];
                if (!valued && seeded[r] != null && seeded[r][k] > 0
                        && !GtRecipeEmcMapper.addShare(target, arithmetic, split, k, roundUp(seededShare[r][k]))) {
                    dropped++;
                }
            }
            if (firstOnly) continue;
            for (int k = 0; k < split.outputs().size(); k++) {
                if (!own[r][k]) continue;
                boolean added = kinds[r] == Kind.SPLIT
                        ? GtRecipeEmcMapper.addShare(target, arithmetic, split, k, shares[r][k])
                        : recipes.addFixed(target, arithmetic, split, k, values[r][k]);
                if (!added) dropped++;
            }
        }
        return dropped;
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private Map<NormalizedSimpleStack, Double> generateValues(RecordingCollector others, RegistryAccess registryAccess) {
        SimpleGraphMapper graph = new SimpleGraphMapper(new HiddenBigFractionArithmetic());
        LongToBigFractionCollector collector = new LongToBigFractionCollector(graph);
        others.replayInto(collector);
        recipes.nodes.replayInto(collector);
        if (provisional != null) provisional.replayInto(collector);
        restored.replayInto(collector);
        emit(collector);
        collector.finishCollection(registryAccess);
        Map<NormalizedSimpleStack, BigFraction> generated = graph.generateValues();
        Map<NormalizedSimpleStack, Double> values = new HashMap<>(generated.size());
        generated.forEach((node, value) -> {
            if (value.compareTo(BigFraction.ZERO) > 0) values.put(node, value.doubleValue());
        });
        return values;
    }

    /** Classifies every recipe from the seed's values. */
    private void plan(RecordingCollector others, Map<NormalizedSimpleStack, Double> seed) {
        List<Split> splits = recipes.splits;
        double[] cost = new double[splits.size()];
        for (int r = 0; r < splits.size(); r++) {
            cost[r] = cost(splits.get(r), seed);
            own[r] = new boolean[splits.get(r).outputs().size()];
            planned[r] = cost[r] > 0;
            if (planned[r]) findOwn(r, seed, cost[r]);
        }
        Map<NormalizedSimpleStack, Integer> loops = components(others, seed);
        for (int r = 0; r < splits.size(); r++) {
            if (planned[r]) classify(r, seed, cost[r], loops);
        }
    }

    /**
     * Which outputs the recipe values itself, at these values (the seed's, or a later pass's). Packing doesn't price an
     * output (VexedPanda/Mc-incremental#63): the first output is still the recipe's when it is cheaper elsewhere only
     * through packing, such as its own tiny dusts packed back into a dust ({@link Packing}).
     */
    private void findOwn(int r, Map<NormalizedSimpleStack, Double> values, double cost) {
        Split split = recipes.splits.get(r);
        if (own[r] == null) own[r] = new boolean[split.outputs().size()];
        if (split.tower()) {
            // A distillation tower values all its fractions, by amount (#63 design call 2A); refreshTower() keeps those
            // another route makes for less at that route's value.
            for (int k = 0; k < own[r].length; k++) own[r][k] = !pinned.contains(split.outputs().get(k)) && !locked(r, k, values);
            return;
        }
        double ownValue = floorValue(cost / split.amounts().get(0).doubleValue());
        boolean valuesFirst = valuedHere(split.outputs().get(0), ownValue, values, 1e-9);
        for (int k = 0; k < own[r].length; k++) {
            NormalizedSimpleStack output = split.outputs().get(k);
            boolean here = k == 0 && split.first() ? valuesFirst : !values.containsKey(output)
                    || (seeded[r] != null && seeded[r][k] > 0 && valuedHere(output,
                            floorValue(seeded[r][k] / split.amounts().get(k).doubleValue()), values, 1e-3));
            own[r][k] = !pinned.contains(output) && here;
        }
        // The main route owns the price (#63 design call 1A): an output with a main route elsewhere is only this
        // recipe's when nothing values it yet, and never while the seed is made, so no remainder seeds it.
        for (int k = 0; k < own[r].length; k++) {
            if (own[r][k] && byproductWithMainRoute(r, k)
                    && (seedingUnvalued || values.containsKey(split.outputs().get(k)))) {
                own[r][k] = false;
            }
        }
        ownToolCrafted(split, own[r], values, cost);
        if (split.primary()) ownMainProduct(split, own[r], values, cost);
        // A recipe with only chanced outputs too (#63): centrifuging ash makes its 15% magnesia for far less than
        // the magnesite route values it, so its magnesia is its own. Also an output with a main route elsewhere: a
        // recipe making it for less than its own whole cost is a cheaper real route (pyrolysing logs for creosote).
        if (split.first() || split.chancedOnly()) ownLargest(split, own[r], values, cost);
    }

    /**
     * Whether a recipe giving the output {@code ownValue} is what values it: it has no value, or that value, or one
     * lower only through packing (VexedPanda/Mc-incremental#63: ProjectE rounds down on every pass through a dust's 4
     * small or 9 tiny dusts and back, so a dust settles at a multiple of 36 below its route, such as Prussian blue's
     * 61,164 below its reactor's 61,168).
     */
    private boolean valuedHere(NormalizedSimpleStack output, double ownValue, Map<NormalizedSimpleStack, Double> values,
            double tolerance) {
        Double value = values.get(output);
        if (value == null || near(ownValue, value, tolerance)) return true;
        if (value < ownValue && packing != null
                && near(packing.unpackedValue(output, values, pinned, ownValue), ownValue, tolerance)) {
            packingIgnored++;
            return true;
        }
        return false;
    }

    /** Recipes by what they make. */
    private Map<NormalizedSimpleStack, List<Split>> makers;

    private void makers() {
        if (makers != null) return;
        makers = new HashMap<>();
        for (Split other : recipes.splits) {
            for (NormalizedSimpleStack output : other.outputs()) makers.computeIfAbsent(output, x -> new ArrayList<>()).add(other);
        }
    }

    /** What the recipes making any of this recipe's inputs consume. */
    private Set<NormalizedSimpleStack> ingredientsOfMakers(Split split) {
        makers();
        Set<NormalizedSimpleStack> ingredients = new HashSet<>();
        for (NormalizedSimpleStack input : split.inputs().keySet()) {
            for (Split maker : makers.getOrDefault(input, List.of())) ingredients.addAll(maker.inputs().keySet());
        }
        return ingredients;
    }

    /**
     * An output's value for weighing it against the recipe's other outputs: its value before packing's rounding
     * ({@link #valuedHere}; #63), so soda ash, rounded from about 20 down to 8 through its small and tiny dusts, isn't
     * given a share of a recipe from that rounded value.
     */
    private double weighValue(NormalizedSimpleStack output, Map<NormalizedSimpleStack, Double> values) {
        double value = values.get(output);
        if (packing == null) return value;
        double unpacked = packing.unpackedValue(output, values, pinned, Double.POSITIVE_INFINITY);
        return unpacked > value && unpacked < Double.POSITIVE_INFINITY ? unpacked : value;
    }

    /**
     * Gives the seed a value for every output no first-output conversion values (VexedPanda/Mc-incremental#63):
     * decomposition outputs, and byproducts nothing else makes. Without one, chlorine (made only by electrolysis, never
     * as a first output) had no seed value, so nothing made from it was split from the seed or checked for loops, and
     * a pinned chloroform decomposition set its price. A recipe whose inputs have values and whose one own output has
     * no value gives it what's left of the cost once the outputs valued elsewhere are paid (electrolysing salt gives
     * chlorine the salt less its sodium). Only when no such recipe is left does a recipe with several own outputs
     * value those with none, split as {@link #classify} splits it (by the average value of the others): that share is
     * a guess, and a whole remainder is a real route (a distillation tower guessing ethylbenzene's share of coal gas
     * priced it 13 times below the distillery making it alone). Repeated, as each round values more inputs, until
     * nothing new is valued.
     * The values are only the seed's: the recipe is then classified like any other, its seeded outputs as its own.
     */
    @SuppressWarnings({"rawtypes", "unchecked"})
    private Map<NormalizedSimpleStack, Double> seedUnvalued(RecordingCollector others, RegistryAccess registryAccess,
            Map<NormalizedSimpleStack, Double> seed) {
        List<Split> splits = recipes.splits;
        provisional = new RecordingCollector();
        seedingUnvalued = true;
        boolean strict = true;
        for (int round = 0; round < SEED_ROUNDS; round++) {
            List<Object[]> rows = new ArrayList<>();
            for (int r = 0; r < splits.size(); r++) {
                Split split = splits.get(r);
                if (voiding.get(r)) continue;
                double cost = cost(split, seed);
                if (!(cost > 0)) continue;
                int n = split.outputs().size();
                boolean missing = false;
                for (int k = 0; k < n; k++) {
                    NormalizedSimpleStack output = split.outputs().get(k);
                    missing |= !seed.containsKey(output) && !pinned.contains(output) && !byproductWithMainRoute(r, k)
                            && (seeded[r] == null || seeded[r][k] == 0);
                }
                if (!missing) continue;
                findOwn(r, seed, cost);
                if (strict && !(split.primary() && !split.tower())) {
                    // First only recipes that leave one output to value: it takes all that's left of the cost. A main
                    // route's byproducts are valued by amount (below), which is no guess.
                    int owned = 0;
                    for (int k = 0; k < n; k++) if (own[r][k]) owned++;
                    if (owned != 1) continue;
                }
                double kept = 0;
                double ownValue = 0;
                double ownAmount = 0;
                for (int k = 0; k < n; k++) {
                    double amount = split.amounts().get(k).doubleValue();
                    Double value = seed.get(split.outputs().get(k));
                    if (!own[r][k]) {
                        if (value != null) kept += amount * value;
                    } else if (value != null) {
                        ownValue += amount * value;
                        ownAmount += amount;
                    }
                }
                double rest = cost - kept;
                if (rest <= cost * 1e-9) continue;
                double perUnit = ownAmount > 0 ? ownValue / ownAmount : 1;
                double[] weight = new double[n];
                double total = 0;
                for (int k = 0; k < n; k++) {
                    if (!own[r][k]) continue;
                    Double value = seed.get(split.outputs().get(k));
                    weight[k] = split.amounts().get(k).doubleValue() * (value != null ? weighValue(split.outputs().get(k), seed) : perUnit);
                    total += weight[k];
                }
                if (split.primary() && !split.tower()) {
                    // A byproduct of a main route that has no main route of its own (oxygen from air separation) takes
                    // its part of the cost by amount alongside the main product, whether or not this recipe values the
                    // main product (#63 design call 1A): never what's left once the main product is paid elsewhere.
                    java.util.Arrays.fill(weight, 0);
                    total = split.amounts().get(0).doubleValue();
                    rest = cost;
                    for (int k = 1; k < n; k++) {
                        Double value = seed.get(split.outputs().get(k));
                        if (!own[r][k]) {
                            if (value != null) rest -= split.amounts().get(k).doubleValue() * value;
                            continue;
                        }
                        weight[k] = split.amounts().get(k).doubleValue();
                        total += weight[k];
                    }
                    if (rest <= cost * 1e-9) continue;
                }
                for (int k = 0; k < n; k++) {
                    NormalizedSimpleStack output = split.outputs().get(k);
                    if (!own[r][k] || seed.containsKey(output) || weight[k] <= 0) continue;
                    if (seeded[r] != null && seeded[r][k] > 0) continue;
                    rows.add(new Object[] {split, k, rest * weight[k] / total, r, cost});
                }
            }
            // A main route seeds its byproducts before any decomposition or remainder does (#63 design call 1A): those
            // find the output valued in the next round. Oxygen takes air separation's part by amount, not what an
            // electrolysis of a pinned mineral leaves once its elements are paid.
            Set<NormalizedSimpleStack> byMainRoutes = new HashSet<>();
            for (Object[] row : rows) {
                Split split = (Split) row[0];
                if (mainRoute(split)) byMainRoutes.add(split.outputs().get((int) row[1]));
            }
            rows.removeIf(row -> {
                Split split = (Split) row[0];
                return !mainRoute(split) && byMainRoutes.contains(split.outputs().get((int) row[1]));
            });
            for (Object[] row : rows) {
                int r = (int) row[3];
                int k = (int) row[1];
                int n = ((Split) row[0]).outputs().size();
                if (seeded[r] == null) seeded[r] = new double[n];
                seeded[r][k] = (double) row[2];
                if (mainRoute((Split) row[0])) coProducts.add(((Split) row[0]).outputs().get(k));
                if (seededShare[r] == null) seededShare[r] = new double[n];
                seededShare[r][k] = seeded[r][k] / (double) row[4];
            }
            if (rows.isEmpty()) {
                // Nothing else values a dust whose small or tiny dust has a value: packing is its only route.
                if (restoreOnlyRoutes(reverse, seed)) {
                    seed = generateValues(others, registryAccess);
                    strict = true;
                    continue;
                }
                if (!strict) break;
                strict = false;
                continue;
            }
            strict = true;
            RecordingCollector added = new RecordingCollector();
            for (Object[] row : rows) {
                recipes.addFixed(added, (IValueArithmetic) added.getArithmetic(), (Split) row[0], (int) row[1], (double) row[2]);
            }
            added.replayInto(provisional);
            packing.addRoutes(added.conversions());
            seed = generateValues(others, registryAccess);
        }
        provisional = null;
        seedingUnvalued = false;
        packingIgnored = 0;
        return seed;
    }

    /**
     * Puts back the reverse packing conversions into dusts that have no value without them while their small or tiny
     * dust has one: packing is then the only way to make the dust, so it is its price. True when any were put back.
     */
    private boolean restoreOnlyRoutes(RecordingCollector reverse, Map<NormalizedSimpleStack, Double> seed) {
        if (reverse == null) return false;
        boolean added = false;
        for (RecordingCollector.Row row : reverse.conversions()) {
            if (seed.containsKey(row.output()) || pinned.contains(row.output())) continue;
            NormalizedSimpleStack ingredient = row.ingredients().keySet().iterator().next();
            if (!seed.containsKey(ingredient)) continue;
            restored.addConversion(row.outnumber(), row.output(), row.ingredients(), restored.getArithmetic());
            restoredDusts.add(row.output());
            added = true;
        }
        return added;
    }

    private final Set<NormalizedSimpleStack> restoredDusts = new HashSet<>();

    /**
     * Splits the recipe's cost across its own outputs: by share, or with fixed values when a share would take away more
     * than {@link #NEAR} of the cost or an own output leads back to an input ({@code loops} null: always fixed).
     */
    private void classify(int r, Map<NormalizedSimpleStack, Double> prices, double cost, Map<NormalizedSimpleStack, Integer> loops) {
        Split split = recipes.splits.get(r);
        int n = split.outputs().size();
        double kept = 0;
        int owned = 0;
        double ownValue = 0;
        double ownAmount = 0;
        for (int k = 0; k < n; k++) {
            double amount = split.amounts().get(k).doubleValue();
            Double value = prices.get(split.outputs().get(k));
            if (!own[r][k]) {
                if (value != null) kept += amount * value;
            } else {
                owned++;
                if (value != null) {
                    ownValue += amount * value;
                    ownAmount += amount;
                }
            }
        }
        double rest = cost - kept;
        if (rest <= cost * 1e-9) {
            if (split.decomposition()) {
                breakdown.set(r);
                kinds[r] = Kind.FIXED;
                values[r] = null;
                refreshTower(r, prices);
            }
            return;
        }
        if (owned == 0 || (owned == 1 && kept == 0 && split.first() && own[r][0])) return;
        double perUnit = ownAmount > 0 ? ownValue / ownAmount : 1;
        weights[r] = new double[n];
        double total = 0;
        boolean byAmount = split.tower() || byAmount(r, split);
        for (int k = 0; k < n; k++) {
            if (!own[r][k]) continue;
            Double value = prices.get(split.outputs().get(k));
            weights[r][k] = split.amounts().get(k).doubleValue()
                    * (byAmount ? 1 : value != null ? weighValue(split.outputs().get(k), prices) : perUnit);
            total += weights[r][k];
        }
        for (int k = 0; k < n; k++) weights[r][k] /= total;
        if (loops == null || split.tower() || kept > NEAR * cost || leadsBack(loops, split, own[r])) {
            kinds[r] = Kind.FIXED;
            values[r] = fixedValues(r, rest, null);
        } else {
            kinds[r] = Kind.SPLIT;
            shares[r] = new BigFraction[n];
            for (int k = 0; k < n; k++) {
                if (own[r][k]) shares[r][k] = roundUp(rest / cost * weights[r][k]);
            }
        }
    }

    /**
     * Whether a main route's own outputs share its cost by amount (#63 design call 1A): its main product and byproducts
     * with no main route of their own, which the seed valued by amount ({@link #seedUnvalued}), and nothing it lowers
     * from a value set elsewhere.
     */
    private boolean byAmount(int r, Split split) {
        if (!split.primary()) return false;
        for (int k = 1; k < own[r].length; k++) {
            if (own[r][k] && primary.contains(split.outputs().get(k))) return false;
            if (own[r][k] && (seeded[r] == null || seeded[r][k] <= 0)) return false;
        }
        return true;
    }

    /**
     * A machine route cheaper than a GT tool craft sets the price (VexedPanda/Mc-incremental#69). When a recipe's outputs
     * valued elsewhere are worth more than its inputs, those valued by a GT tool craft (the craft gives them their seed
     * value) become its own, so they share what's left once the others are paid: the lathe turning an ingot into a rod
     * and 2 small dusts values the rod at the rest of the ingot, its EU and its time, below the file craft's whole
     * ingot. Only tool-crafted outputs are lowered: an instant craft ignores the byproducts a machine makes, while
     * lowering byproducts valued by other machine recipes carries through the economy (#58). Left as it is when the
     * outputs not valued by a tool craft alone are worth the inputs.
     */
    private void ownToolCrafted(Split split, boolean[] own, Map<NormalizedSimpleStack, Double> seed, double cost) {
        if (!(cost > 0) || recipes.toolCrafts.isEmpty()) return;
        int n = own.length;
        boolean[] crafted = new boolean[n];
        double kept = 0;
        double craftedValue = 0;
        for (int k = 0; k < n; k++) {
            if (own[k]) continue;
            NormalizedSimpleStack output = split.outputs().get(k);
            Double value = seed.get(output);
            if (value == null) continue;
            double worth = split.amounts().get(k).doubleValue() * value;
            kept += worth;
            if (!pinned.contains(output) && toolCrafted(output, value, seed)) {
                crafted[k] = true;
                craftedValue += worth;
            }
        }
        if (craftedValue <= 0 || kept <= cost * (1 + 1e-9) || kept - craftedValue >= cost * (1 - 1e-9)) return;
        for (int k = 0; k < n; k++) own[k] |= crafted[k];
    }

    /**
     * The main product takes the cost less its byproducts' credits (#63 design call 1A): a main route whose outputs at
     * their values elsewhere are worth more than its inputs values its first output, even when another route values it
     * for less than this recipe's whole cost: a gaining recipe then makes its main product for less than that other
     * route. Pyrolysing coal blocks makes coke blocks (valued from coke gems) and creosote worth more than the coal and
     * the oven's time, so the coke blocks take what the creosote leaves.
     */
    private void ownMainProduct(Split split, boolean[] own, Map<NormalizedSimpleStack, Double> values, double cost) {
        NormalizedSimpleStack first = split.outputs().get(0);
        if (own[0] || !(cost > 0) || pinned.contains(first) || !values.containsKey(first)) return;
        double worth = 0;
        double byproducts = 0;
        for (int k = 0; k < own.length; k++) {
            Double value = values.get(split.outputs().get(k));
            if (value == null) continue;
            double w = split.amounts().get(k).doubleValue() * value;
            worth += w;
            if (k > 0 && !own[k]) byproducts += w;
        }
        if (worth > cost * (1 + 1e-9) && byproducts < cost * (1 - 1e-9)) own[0] = true;
    }

    /**
     * A recipe that makes its outputs for less than other routes value them sets the price of the largest ones
     * (VexedPanda/Mc-incremental#83). When the outputs valued elsewhere are still worth more than the inputs (after
     * {@link #ownToolCrafted}), the most valuable of them become its own, largest first, until the rest are worth less
     * than the inputs: desulfurizing sulfuric heavy fuel values the heavy fuel at its cost less the hydrogen sulfide,
     * below a distillery that gives the whole cost of a cracked fuel to the small part of it that is heavy fuel; and
     * distilling liquid ender air values its tritium (worth more than the tower's whole cost) and then its deuterium too
     * (#63), as the rest are still worth more than the inputs once tritium is lowered. It fires only when the largest
     * output alone is worth more than the whole cost; then as few outputs as needed are lowered, the most valuable first.
     * Pinned outputs can't be lowered, outputs with no seed value are left out, and if the rest can't be brought under
     * the inputs nothing is lowered; decompositions split their cost by amount instead ({@link #refreshTower}).
     */
    private void ownLargest(Split split, boolean[] own, Map<NormalizedSimpleStack, Double> seed, double cost) {
        if (!(cost > 0)) return;
        int n = own.length;
        double kept = 0;
        List<Integer> lowerable = new ArrayList<>();
        double[] worth = new double[n];
        for (int k = 0; k < n; k++) {
            if (own[k]) continue;
            NormalizedSimpleStack output = split.outputs().get(k);
            Double value = seed.get(output);
            if (value == null) continue;
            worth[k] = split.amounts().get(k).doubleValue() * value;
            kept += worth[k];
            if (!pinned.contains(output)) lowerable.add(k);
        }
        if (kept <= cost * (1 + 1e-9)) return;
        lowerable.sort((a, b) -> Double.compare(worth[b], worth[a]));
        // Only when the largest is worth more than the whole cost on its own: lowering outputs that only together make
        // up the gain pulled the oil chain to 0 (two fractions of oil each worth part of it; #63 "2a").
        if (lowerable.isEmpty() || worth[lowerable.get(0)] <= cost * (1 + 1e-9)) return;
        List<Integer> lowered = new ArrayList<>();
        for (int k : lowerable) {
            if (kept < cost * (1 - 1e-9)) break;
            lowered.add(k);
            kept -= worth[k];
        }
        if (kept >= cost * (1 - 1e-9)) return;
        for (int k : lowered) own[k] = true;
    }

    /** Whether a GT tool craft gives the output its seed value. */
    private boolean toolCrafted(NormalizedSimpleStack output, double value, Map<NormalizedSimpleStack, Double> seed) {
        for (RecordingCollector.Row craft : recipes.toolCrafts.getOrDefault(output, List.of())) {
            double total = 0;
            boolean costed = true;
            for (Object2IntMap.Entry<NormalizedSimpleStack> entry : craft.ingredients().object2IntEntrySet()) {
                Double v = seed.get(entry.getKey());
                if (v == null) {
                    costed = false;
                    break;
                }
                total += entry.getIntValue() * v;
            }
            if (costed && near(floorValue(total / craft.outnumber()), value, 1e-9)) return true;
        }
        return false;
    }

    /**
     * Recomputes the fixed values from a pass's values, halfway from the previous ones (so they settle), and the shares
     * from the pass's values (VexedPanda/Mc-incremental#83): an output valued elsewhere keeps its value while the inputs
     * may fall below the seed's, so a share taken from the seed would leave that output a larger part of the cost.
     */
    private double refresh(Map<NormalizedSimpleStack, Double> pass) {
        List<Split> splits = recipes.splits;
        double moved = 0;
        for (int r = 0; r < splits.size(); r++) {
            Kind before = kinds[r];
            if (planned[r] && !breakdown.get(r) && splits.get(r).decomposition() && gains(splits.get(r), pass)) {
                breakdown.set(r);
                kinds[r] = Kind.FIXED;
                values[r] = null;
                refreshTower(r, pass);
                moved = 1;
                continue;
            }
            if (!planned[r]) {
                planLate(r, pass);
                if (kinds[r] != before) moved = 1;
                continue;
            }
            if (kinds[r] == Kind.SPLIT) {
                fixIfDrifted(r, splits.get(r), pass);
                if (kinds[r] != before) moved = 1;
                continue;
            }
            if (kinds[r] == Kind.SEED) {
                ownIfNowCheapest(r, splits.get(r), pass);
                if (kinds[r] != before) moved = 1;
                continue;
            }
            if (kinds[r] != Kind.FIXED) continue;
            if (splits.get(r).tower() || breakdown.get(r)) {
                moved = Math.max(moved, refreshTower(r, pass));
                continue;
            }
            Split split = splits.get(r);
            double cost = cost(split, pass);
            double kept = 0;
            boolean costed = cost > 0;
            for (int k = 0; k < split.outputs().size() && costed; k++) {
                if (own[r][k]) continue;
                Double value = pass.get(split.outputs().get(k));
                if (value != null) kept += split.amounts().get(k).doubleValue() * value;
            }
            double rest = cost - kept;
            double[] previous = values[r];
            values[r] = costed && rest > cost * 1e-9 ? fixedValues(r, rest, previous) : null;
            moved = Math.max(moved, moved(previous, values[r]));
        }
        return moved;
    }

    /**
     * A distillation tower's fixed values from a pass (VexedPanda/Mc-incremental#63, design call 2A): every fraction
     * costs the same per unit (1 item = 1000 mB), except those another route makes for less, which keep that route's
     * value; the fractions together are worth the tower's inputs. A fraction is kept at its other route's value when
     * that is below both this tower's own price for it last pass and the price per unit; the price per unit is then
     * found again without it, until none is left to keep. Halfway from the previous values, as other fixed values.
     */
    private double refreshTower(int r, Map<NormalizedSimpleStack, Double> pass) {
        Split split = recipes.splits.get(r);
        double cost = cost(split, pass);
        double[] previous = values[r];
        if (!(cost > 0)) {
            values[r] = null;
            return moved(previous, null);
        }
        int n = split.outputs().size();
        double[] amount = new double[n];
        double[] elsewhere = new double[n];
        boolean[] mine = new boolean[n];
        for (int k = 0; k < n; k++) {
            NormalizedSimpleStack output = split.outputs().get(k);
            amount[k] = split.amounts().get(k).doubleValue();
            Double value = pass.get(output);
            if (pinned.contains(output) || locked(r, k, pass)) {
                elsewhere[k] = value == null ? 0 : value;
                continue;
            }
            mine[k] = true;
            if (own[r][k] && previous != null && previous[k] > 0) {
                // The pass's value is this tower's own unless another route undercuts it.
                double ours = floorValue(previous[k] / amount[k]);
                elsewhere[k] = value != null && value < ours * (1 - 1e-6) ? value : Double.POSITIVE_INFINITY;
            } else {
                elsewhere[k] = value != null ? value : Double.POSITIVE_INFINITY;
            }
        }
        double perUnit;
        while (true) {
            double kept = 0;
            double owned = 0;
            for (int k = 0; k < n; k++) {
                if (mine[k]) owned += amount[k];
                else kept += amount[k] * elsewhere[k];
            }
            perUnit = owned > 0 ? (cost - kept) / owned : 0;
            if (!(perUnit > 0)) break;
            boolean changed = false;
            for (int k = 0; k < n; k++) {
                if (mine[k] && elsewhere[k] < perUnit * (1 - 1e-6)) {
                    mine[k] = false;
                    changed = true;
                }
            }
            if (!changed) break;
        }
        if (!(perUnit > 0)) {
            values[r] = null;
            return moved(previous, null);
        }
        double[] next = new double[n];
        for (int k = 0; k < n; k++) {
            if (!mine[k]) continue;
            next[k] = perUnit * amount[k];
            if (previous != null && previous[k] > 0) next[k] = (next[k] + previous[k]) / 2;
        }
        own[r] = mine;
        values[r] = next;
        return moved(previous, next);
    }

    /** Whether the recipe's outputs at these values are worth more than its cost. */
    private boolean gains(Split split, Map<NormalizedSimpleStack, Double> pass) {
        double cost = cost(split, pass);
        if (!(cost > 0)) return false;
        double worth = 0;
        for (int k = 0; k < split.outputs().size(); k++) {
            Double value = pass.get(split.outputs().get(k));
            if (value != null) worth += split.amounts().get(k).doubleValue() * value;
        }
        return worth > cost * (1 + DRIFT);
    }

    /**
     * Outputs a by-amount split never prices, credited at their value: a tower's chanced output that has a main route
     * (ender pearl dust from liquid ender air: a leftover), and in a decomposition of something recipes price, what the
     * recipe pricing that input consumes (the decomposition undoes that recipe; lowering it would walk the loop down:
     * hydrochloric acid, made from hydrogen and chlorine). Only a recipe that makes the input for about its price
     * ({@link #undoes}) counts (VexedPanda/Mc-incremental#63): ammonia, priced from fermented biomass, is also made from
     * nitrogen and hydrogen for far more, so electrolysing it is a real cheaper route to them and shares its cost by
     * amount instead of gaining.
     */
    private boolean locked(int r, int k, Map<NormalizedSimpleStack, Double> values) {
        Split split = recipes.splits.get(r);
        NormalizedSimpleStack output = split.outputs().get(k);
        if (split.tower()) return k >= split.guaranteed() && primary.contains(output);
        if (!split.decomposition()) return false;
        boolean raw = true;
        for (NormalizedSimpleStack input : split.inputs().keySet()) {
            raw &= recipes.euAndTime.contains(input) || pinned.contains(input);
        }
        if (raw) return false;
        makers();
        for (NormalizedSimpleStack input : split.inputs().keySet()) {
            if (recipes.euAndTime.contains(input) || pinned.contains(input)) continue;
            for (Split maker : makers.getOrDefault(input, List.of())) {
                if (maker.inputs().containsKey(output) && undoes(maker, input, values)) return true;
            }
        }
        return false;
    }

    /**
     * Whether a recipe making the input could be what prices it: its cost less its other outputs, per unit of the
     * input, is within {@link #NEAR} of the input's value (or either can't be told yet).
     */
    private static boolean undoes(Split maker, NormalizedSimpleStack input, Map<NormalizedSimpleStack, Double> values) {
        Double price = values.get(input);
        double cost = cost(maker, values);
        if (price == null || !(cost > 0)) return true;
        double amount = 0;
        double others = 0;
        for (int k = 0; k < maker.outputs().size(); k++) {
            NormalizedSimpleStack made = maker.outputs().get(k);
            double n = maker.amounts().get(k).doubleValue();
            if (made.equals(input)) {
                amount += n;
            } else {
                Double value = values.get(made);
                if (value != null) others += n * value;
            }
        }
        return !(amount > 0) || (cost - others) / amount <= price * (1 + NEAR);
    }

    /** How far a recipe's fixed values moved, relative to their total (to at least 1 EMC: {@code 1 / SETTLED}). */
    private static double moved(double[] previous, double[] next) {
        if (previous == null || next == null) return previous == next ? 0 : 1;
        double before = 0;
        double change = 0;
        for (int k = 0; k < next.length; k++) {
            before += previous[k];
            change += Math.abs(next[k] - previous[k]);
        }
        return change / Math.max(before, 1 / SETTLED);
    }

    /**
     * A recipe whose inputs only get a value after the seed (its inputs are made by recipes the seed doesn't split) is
     * classified from the first pass that values them, always with fixed values: the loops are only known for the
     * seed.
     */
    private void planLate(int r, Map<NormalizedSimpleStack, Double> pass) {
        double cost = cost(recipes.splits.get(r), pass);
        if (!(cost > 0)) return;
        planned[r] = true;
        findOwn(r, pass, cost);
        classify(r, pass, cost, null);
    }

    /**
     * Shares are fixed fractions of the cost, but an output valued elsewhere keeps its value: when the inputs fall below
     * the seed's (or that output rises), it is worth a larger part of the cost and the recipe makes EMC
     * (VexedPanda/Mc-incremental#83). Such a recipe gets fixed values from the pass's values instead, refreshed like the
     * others. Shares themselves are never refreshed: taken from values they feed into, they pull loops down to 0.
     */
    private void fixIfDrifted(int r, Split split, Map<NormalizedSimpleStack, Double> pass) {
        double cost = cost(split, pass);
        if (!(cost > 0)) return;
        double kept = 0;
        double share = 0;
        for (int k = 0; k < split.outputs().size(); k++) {
            if (own[r][k]) {
                share += shares[r][k].doubleValue();
                continue;
            }
            Double value = pass.get(split.outputs().get(k));
            if (value != null) kept += split.amounts().get(k).doubleValue() * value;
        }
        double rest = cost - kept;
        if (share * cost <= rest + DRIFT * cost) return;
        kinds[r] = Kind.FIXED;
        values[r] = rest > cost * 1e-9 ? fixedValues(r, rest, null) : null;
    }

    /**
     * A main route the seed left with the first-output conversion alone, because another route valued its main product
     * for less there, is split from the first pass in which it is what values that product (its inputs fell since the
     * seed, VexedPanda/Mc-incremental#63): the main product then takes the cost less its byproducts' credits, with fixed
     * values (enriched uranium hexafluoride electrolysis: uranium-235 less the fluorine).
     */
    private void ownIfNowCheapest(int r, Split split, Map<NormalizedSimpleStack, Double> pass) {
        if (!split.primary() || split.tower() || split.outputs().size() < 2 || own[r] == null || own[r][0]) return;
        NormalizedSimpleStack first = split.outputs().get(0);
        if (pinned.contains(first) || !pass.containsKey(first)) return;
        double cost = cost(split, pass);
        if (!(cost > 0)) return;
        double ownValue = floorValue(cost / split.amounts().get(0).doubleValue());
        if (!near(ownValue, pass.get(first), 1e-9)) return;
        double kept = 0;
        for (int k = 1; k < split.outputs().size(); k++) {
            Double value = pass.get(split.outputs().get(k));
            if (value != null) kept += split.amounts().get(k).doubleValue() * value;
        }
        if (kept <= DRIFT * cost) return;
        findOwn(r, pass, cost);
        if (own[r][0]) classify(r, pass, cost, null);
    }

    private double[] fixedValues(int r, double rest, double[] previous) {
        double[] fixed = new double[weights[r].length];
        for (int k = 0; k < fixed.length; k++) {
            fixed[k] = rest * weights[r][k];
            if (previous != null) fixed[k] = (fixed[k] + previous[k]) / 2;
        }
        return fixed;
    }

    /** Whether an own output reaches one of the recipe's inputs (same strongly connected component). */
    private static boolean leadsBack(Map<NormalizedSimpleStack, Integer> components, Split split, boolean[] own) {
        Set<Integer> inputs = new HashSet<>();
        for (NormalizedSimpleStack input : split.inputs().keySet()) {
            Integer c = components.get(input);
            if (c != null) inputs.add(c);
        }
        for (int k = 0; k < own.length; k++) {
            if (!own[k]) continue;
            Integer c = components.get(split.outputs().get(k));
            if (c != null && inputs.contains(c)) return true;
        }
        return false;
    }

    /**
     * Strongly connected components of the graph whose edges go from each ingredient to the output of every conversion
     * within {@link #NEAR} of the output's seed value, plus from each GT recipe's inputs to its own outputs.
     */
    private Map<NormalizedSimpleStack, Integer> components(RecordingCollector others, Map<NormalizedSimpleStack, Double> seed) {
        Map<NormalizedSimpleStack, Set<NormalizedSimpleStack>> edges = new HashMap<>();
        List<RecordingCollector.Row> conversions = new ArrayList<>(others.conversions());
        conversions.addAll(recipes.nodes.conversions());
        for (RecordingCollector.Row row : conversions) {
            Double value = seed.get(row.output());
            if (value == null) continue;
            double total = 0;
            boolean costed = true;
            for (Object2IntMap.Entry<NormalizedSimpleStack> entry : row.ingredients().object2IntEntrySet()) {
                Double v = seed.get(entry.getKey());
                if (v == null) {
                    costed = false;
                    break;
                }
                total += entry.getIntValue() * v;
            }
            if (!costed || total <= 0 || floorValue(total / row.outnumber()) > value * (1 + NEAR)) continue;
            for (NormalizedSimpleStack ingredient : row.ingredients().keySet()) {
                edges.computeIfAbsent(ingredient, x -> new HashSet<>()).add(row.output());
            }
        }
        List<Split> splits = recipes.splits;
        for (int r = 0; r < splits.size(); r++) {
            Split split = splits.get(r);
            double cost = cost(split, seed);
            for (int k = 0; k < split.outputs().size(); k++) {
                NormalizedSimpleStack output = split.outputs().get(k);
                boolean edge = own[r][k];
                if (k == 0 && !edge && split.first() && cost > 0 && seed.containsKey(output)) {
                    // The #52 conversion of an output valued elsewhere: an edge when it's near that value.
                    edge = floorValue(cost / split.amounts().get(0).doubleValue()) <= seed.get(output) * (1 + NEAR);
                }
                if (!edge) continue;
                for (NormalizedSimpleStack input : split.inputs().keySet()) {
                    edges.computeIfAbsent(input, x -> new HashSet<>()).add(output);
                }
            }
        }
        return tarjan(edges);
    }

    /** Iterative Tarjan: each node's strongly connected component number. */
    private static Map<NormalizedSimpleStack, Integer> tarjan(Map<NormalizedSimpleStack, Set<NormalizedSimpleStack>> edges) {
        Map<NormalizedSimpleStack, Integer> index = new HashMap<>();
        Map<NormalizedSimpleStack, Integer> low = new HashMap<>();
        Map<NormalizedSimpleStack, Integer> component = new HashMap<>();
        ArrayDeque<NormalizedSimpleStack> stack = new ArrayDeque<>();
        Set<NormalizedSimpleStack> onStack = new HashSet<>();
        int next = 0;
        int components = 0;
        for (NormalizedSimpleStack root : edges.keySet()) {
            if (index.containsKey(root)) continue;
            ArrayDeque<Map.Entry<NormalizedSimpleStack, Iterator<NormalizedSimpleStack>>> work = new ArrayDeque<>();
            index.put(root, next);
            low.put(root, next++);
            stack.push(root);
            onStack.add(root);
            work.push(Map.entry(root, edges.getOrDefault(root, Set.of()).iterator()));
            while (!work.isEmpty()) {
                var top = work.peek();
                NormalizedSimpleStack v = top.getKey();
                Iterator<NormalizedSimpleStack> it = top.getValue();
                if (it.hasNext()) {
                    NormalizedSimpleStack w = it.next();
                    if (!index.containsKey(w)) {
                        index.put(w, next);
                        low.put(w, next++);
                        stack.push(w);
                        onStack.add(w);
                        work.push(Map.entry(w, edges.getOrDefault(w, Set.of()).iterator()));
                    } else if (onStack.contains(w)) {
                        low.put(v, Math.min(low.get(v), index.get(w)));
                    }
                    continue;
                }
                work.pop();
                if (!work.isEmpty()) {
                    NormalizedSimpleStack parent = work.peek().getKey();
                    low.put(parent, Math.min(low.get(parent), low.get(v)));
                }
                if (low.get(v).equals(index.get(v))) {
                    NormalizedSimpleStack w;
                    do {
                        w = stack.pop();
                        onStack.remove(w);
                        component.put(w, components);
                    } while (w != v);
                    components++;
                }
            }
        }
        return component;
    }

    /** The recipe's consumed inputs' value per run; NaN when one has no value. */
    static double cost(Split split, Map<NormalizedSimpleStack, Double> values) {
        double total = 0;
        for (var input : split.inputs().entrySet()) {
            Double value = values.get(input.getKey());
            if (value == null) return Double.NaN;
            total += input.getValue().doubleValue() * value;
        }
        return total;
    }

    /** ProjectE's rounding of a conversion's value: down to a whole number when at least 1. */
    static double floorValue(double value) {
        return value >= 1 ? Math.floor(value + 1e-9) : value;
    }

    private static boolean near(double a, double b, double relative) {
        return Math.abs(a - b) <= relative * Math.max(1, Math.max(Math.abs(a), Math.abs(b)));
    }

    /** A share rounded up to millionths. */
    private static BigFraction roundUp(double share) {
        long millionths = Math.max(1, (long) Math.ceil(share * GtRecipeEmcMapper.SHARE_DENOMINATOR - 1e-6));
        return new BigFraction(millionths, GtRecipeEmcMapper.SHARE_DENOMINATOR);
    }

    /**
     * What every other enabled EMC mapper adds (ProjectE runs them in this order, ending with its tag mapper); null,
     * so every recipe keeps the #52 conversion, when ProjectE's mapper list can't be read.
     */
    @SuppressWarnings("unchecked")
    private static RecordingCollector recordOtherMappers(GtRecipeEmcMapper self, ReloadableServerResources serverResources,
            RegistryAccess registryAccess, ResourceManager resourceManager) {
        List<IEMCMapper<NormalizedSimpleStack, Long>> mappers;
        try {
            Field field = EMCMappingHandler.class.getDeclaredField("mappers");
            field.setAccessible(true);
            mappers = new ArrayList<>((List<IEMCMapper<NormalizedSimpleStack, Long>>) field.get(null));
        } catch (ReflectiveOperationException | RuntimeException e) {
            McIncrementalPrestige.LOGGER.error("GT recipe EMC mapper: can't read ProjectE's EMC mappers, so each GT recipe "
                    + "gives its whole cost to its first output", e);
            return null;
        }
        RecordingCollector recorded = new RecordingCollector();
        for (IEMCMapper<NormalizedSimpleStack, Long> mapper : mappers) {
            if (mapper == self || mapper instanceof GtRecipeEmcMapper || !MappingConfig.isEnabled(mapper)) continue;
            try {
                mapper.addMappings(recorded, serverResources, registryAccess, resourceManager);
            } catch (Exception e) {
                McIncrementalPrestige.LOGGER.warn("GT recipe EMC mapper: EMC mapper {} failed while finding output shares",
                        mapper.getName(), e);
            }
        }
        return recorded;
    }

    /** ProjectE logs exploits on every value generation; its private passes here must not. True when it was set. */
    private static boolean setLogFoundExploits(boolean log) {
        try {
            Method method = SimpleGraphMapper.class.getDeclaredMethod("setLogFoundExploits", boolean.class);
            method.setAccessible(true);
            method.invoke(null, log);
            return true;
        } catch (ReflectiveOperationException | RuntimeException e) {
            McIncrementalPrestige.LOGGER.warn("GT recipe EMC mapper: can't silence ProjectE's exploit log for its private "
                    + "passes; exploits may be logged more than once", e);
            return false;
        }
    }
}
