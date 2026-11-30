package io.github.vexedpanda.mcincremental.prestige.emc.gt;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.github.vexedpanda.mcincremental.prestige.emc.gt.GtRecipeEmcMapper.Split;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import moze_intel.projecte.api.nss.NSSItem;
import moze_intel.projecte.api.nss.NormalizedSimpleStack;
import moze_intel.projecte.shaded.org.apache.commons.math3.fraction.BigFraction;

/**
 * Packing and unpacking (VexedPanda/Mc-incremental#63): conversions that only change the form or quantity of one
 * material, such as a dust into 9 tiny dusts and back, an ingot into nuggets or a block and back, any 9-to-1 or 4-to-1
 * crafting with its reverse, and GT's packer, unpacker, compressor and extractor doing the same. They don't establish a
 * price: a dust's tiny dusts are worth what the dust is, so packing them back into a dust only returns that value (less
 * ProjectE's rounding). A packing route counts only as the way to carry a price from another form of the material, made
 * by a route that isn't packing.
 *
 * <p>A conversion is packing when it turns one item into one other item (leaving out a GT recipe's EU and time) and the
 * exact reverse conversion also exists: undoing it gives back what it took.
 */
final class Packing {
    /** A packing conversion into a node: one output is worth {@code ratio} of {@code from}. */
    private record Edge(NormalizedSimpleStack from, double ratio) {
    }

    /** The largest material family walked (every form of one material, linked by packing). */
    private static final int MAX_FAMILY = 64;

    /** Packing conversions, by output. */
    private final Map<NormalizedSimpleStack, List<Edge>> packed = new HashMap<>();
    /** Nodes linked by packing either way. */
    private final Map<NormalizedSimpleStack, Set<NormalizedSimpleStack>> linked = new HashMap<>();
    /** Conversions that aren't packing, by output: recorded ones, and GT recipes' first-output (#52) conversions. */
    private final Map<NormalizedSimpleStack, List<RecordingCollector.Row>> rows = new HashMap<>();
    private final Map<NormalizedSimpleStack, List<Split>> splits = new HashMap<>();

    Packing(RecordingCollector others, GtRecipeEmcMapper.Recipes recipes) {
        // One item into one other item: (from, to) -> how many of from each to takes.
        Map<List<NormalizedSimpleStack>, List<Double>> single = new HashMap<>();
        List<RecordingCollector.Row> conversions = new ArrayList<>(others.conversions());
        conversions.addAll(recipes.nodes.conversions());
        conversions.removeIf(row -> row.kind() != RecordingCollector.Kind.CONVERSION);
        for (RecordingCollector.Row row : conversions) {
            if (row.ingredients().size() != 1 || row.outnumber() <= 0) continue;
            Object2IntMap.Entry<NormalizedSimpleStack> in = row.ingredients().object2IntEntrySet().iterator().next();
            if (isItem(in.getKey()) && isItem(row.output()) && !in.getKey().equals(row.output())) {
                single.computeIfAbsent(List.of(in.getKey(), row.output()), x -> new ArrayList<>())
                        .add((double) in.getIntValue() / row.outnumber());
            }
        }
        for (Split split : recipes.splits) {
            NormalizedSimpleStack in = singleInput(split, recipes.euAndTime);
            if (!split.first() || in == null || split.outputs().size() != 1 || !isItem(split.outputs().get(0))) continue;
            BigFraction ratio = split.inputs().get(in).divide(split.amounts().get(0));
            single.computeIfAbsent(List.of(in, split.outputs().get(0)), x -> new ArrayList<>()).add(ratio.doubleValue());
        }
        for (var pair : single.entrySet()) {
            NormalizedSimpleStack from = pair.getKey().get(0);
            NormalizedSimpleStack to = pair.getKey().get(1);
            List<Double> reverse = single.get(List.of(to, from));
            if (reverse == null) continue;
            for (double ratio : pair.getValue()) {
                if (reverse.stream().noneMatch(back -> Math.abs(ratio * back - 1) < 1e-9)) continue;
                packed.computeIfAbsent(to, x -> new ArrayList<>()).add(new Edge(from, ratio));
                linked.computeIfAbsent(to, x -> new LinkedHashSet<>()).add(from);
                linked.computeIfAbsent(from, x -> new LinkedHashSet<>()).add(to);
            }
        }
        for (RecordingCollector.Row row : conversions) {
            if (!isPacking(row)) rows.computeIfAbsent(row.output(), x -> new ArrayList<>()).add(row);
        }
        for (Split split : recipes.splits) {
            if (!split.first()) continue;
            NormalizedSimpleStack in = singleInput(split, recipes.euAndTime);
            if (in != null && split.outputs().size() == 1 && isPacked(in, split.outputs().get(0))) continue;
            splits.computeIfAbsent(split.outputs().get(0), x -> new ArrayList<>()).add(split);
        }
    }

    /** Adds conversions that aren't packing (the seed's values for outputs nothing else values). */
    void addRoutes(List<RecordingCollector.Row> conversions) {
        for (RecordingCollector.Row row : conversions) rows.computeIfAbsent(row.output(), x -> new ArrayList<>()).add(row);
    }

    /**
     * The node's cheapest value through routes that aren't packing, into it or into any other form of its material,
     * carried to it through packing at the exact ratios (no rounding); {@code own} is the value the asking recipe gives
     * it. Infinity when nothing else values it.
     */
    double unpackedValue(NormalizedSimpleStack node, Map<NormalizedSimpleStack, Double> values, Set<NormalizedSimpleStack> pinned,
            double own) {
        List<NormalizedSimpleStack> family = family(node);
        Map<NormalizedSimpleStack, Double> best = new HashMap<>();
        for (NormalizedSimpleStack member : family) {
            double value = pinned.contains(member) ? values.getOrDefault(member, Double.POSITIVE_INFINITY) : routeValue(member, values);
            if (member.equals(node)) value = Math.min(value, own);
            best.put(member, value);
        }
        for (int round = 0; round < family.size(); round++) {
            boolean changed = false;
            for (NormalizedSimpleStack member : family) {
                for (Edge edge : packed.getOrDefault(member, List.of())) {
                    Double from = best.get(edge.from());
                    if (from == null || pinned.contains(member)) continue;
                    double value = from * edge.ratio();
                    if (value < best.get(member) * (1 - 1e-12)) {
                        best.put(member, value);
                        changed = true;
                    }
                }
            }
            if (!changed) break;
        }
        return best.get(node);
    }

    /** Every form linked to the node by packing, the node first. */
    private List<NormalizedSimpleStack> family(NormalizedSimpleStack node) {
        Set<NormalizedSimpleStack> seen = new LinkedHashSet<>();
        ArrayDeque<NormalizedSimpleStack> queue = new ArrayDeque<>();
        seen.add(node);
        queue.add(node);
        while (!queue.isEmpty() && seen.size() < MAX_FAMILY) {
            for (NormalizedSimpleStack next : linked.getOrDefault(queue.poll(), Set.of())) {
                if (seen.size() < MAX_FAMILY && seen.add(next)) queue.add(next);
            }
        }
        return new ArrayList<>(seen);
    }

    /** The cheapest conversion into the node that isn't packing, at these values (rounded as ProjectE does). */
    private double routeValue(NormalizedSimpleStack node, Map<NormalizedSimpleStack, Double> values) {
        double best = Double.POSITIVE_INFINITY;
        for (RecordingCollector.Row row : rows.getOrDefault(node, List.of())) {
            double total = 0;
            boolean costed = true;
            for (Object2IntMap.Entry<NormalizedSimpleStack> entry : row.ingredients().object2IntEntrySet()) {
                Double v = values.get(entry.getKey());
                if (v == null) {
                    costed = false;
                    break;
                }
                total += entry.getIntValue() * v;
            }
            if (costed && total > 0) best = Math.min(best, OutputShares.floorValue(total / row.outnumber()));
        }
        for (Split split : splits.getOrDefault(node, List.of())) {
            double cost = OutputShares.cost(split, values);
            if (cost > 0) best = Math.min(best, OutputShares.floorValue(cost / split.amounts().get(0).doubleValue()));
        }
        return best;
    }

    /**
     * Whether a GT recipe only packs or unpacks one item into another (#63): one consumed item besides its EU and time,
     * one output, and the reverse exists; or it unpacks a dust into its small or tiny dusts (whose packing back is left
     * out of the mapping, {@link ReversePacking}).
     */
    boolean isPacking(Split split, Set<NormalizedSimpleStack> euAndTime) {
        NormalizedSimpleStack in = singleInput(split, euAndTime);
        if (in == null || split.outputs().size() != 1) return false;
        NormalizedSimpleStack out = split.outputs().get(0);
        if (isPacked(in, out)) return true;
        BigFraction made = split.amounts().get(0);
        return split.inputs().get(in).equals(BigFraction.ONE) && made.getDenominator().intValue() == 1
                && ReversePacking.isReversePacking(1, in, out, made.longValue());
    }

    private boolean isPacking(RecordingCollector.Row row) {
        if (row.ingredients().size() != 1 || row.outnumber() <= 0) return false;
        Object2IntMap.Entry<NormalizedSimpleStack> in = row.ingredients().object2IntEntrySet().iterator().next();
        return isPacked(in.getKey(), row.output());
    }

    private boolean isPacked(NormalizedSimpleStack from, NormalizedSimpleStack to) {
        return linked.getOrDefault(to, Set.of()).contains(from);
    }

    /** The recipe's one consumed input besides its EU and time; null when it has more. */
    private static NormalizedSimpleStack singleInput(Split split, Set<NormalizedSimpleStack> euAndTime) {
        NormalizedSimpleStack single = null;
        for (NormalizedSimpleStack input : split.inputs().keySet()) {
            if (euAndTime.contains(input)) continue;
            if (single != null || !isItem(input)) return null;
            single = input;
        }
        return single;
    }

    private static boolean isItem(NormalizedSimpleStack node) {
        return node instanceof NSSItem item && !item.representsTag();
    }
}
