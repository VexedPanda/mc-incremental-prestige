package io.github.vexedpanda.mcincremental.prestige.controller;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import io.github.vexedpanda.mcincremental.prestige.emc.WorldEmc;
import io.github.vexedpanda.mcincremental.prestige.gate.DimensionGates;
import io.github.vexedpanda.mcincremental.prestige.preview.CandidatePreview;
import io.github.vexedpanda.mcincremental.prestige.preview.CandidatePreviews;
import io.github.vexedpanda.mcincremental.prestige.preview.NewBlocks;
import io.github.vexedpanda.mcincremental.prestige.preview.NewOres;
import io.github.vexedpanda.mcincremental.prestige.preview.OreVein;
import io.github.vexedpanda.mcincremental.prestige.run.RunArea;
import io.github.vexedpanda.mcincremental.prestige.run.RunAreas;
import net.minecraft.ChatFormatting;
import net.minecraft.Util;
import net.minecraft.core.HolderSet;
import net.minecraft.core.registries.Registries;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.structure.BuiltinStructures;
import net.minecraft.world.level.levelgen.structure.Structure;

/**
 * The world's choosing state between the two steps of a Prestige: the world offers {@link #COUNT} Candidate areas per
 * dimension, each with its preview, until one is chosen ({@link Prestige#choose}) or the Prestige is cancelled
 * ({@link Prestige#cancel}). World-global and saved with the world.
 * While candidates are offered, every player is held still and unhurt ({@link ChoosingFreeze}). Server thread only.
 */
public final class CandidateAreas {
    /** How many Candidate areas a Prestige offers. */
    public static final int COUNT = 3;
    /**
     * How many areas beyond the first {@link #COUNT} a Prestige may try per dimension to offer something new (#79).
     * Each costs its chunks' generation, about 2 s on a real world.
     */
    public static final int MAX_EXTRA_AREAS = 6;

    /** Chat heading above the candidates. */
    public static final String HEADING_KEY = McIncrementalPrestige.MODID + ".candidates.heading";
    /** Chat line naming a dimension, above its candidates. */
    public static final String DIMENSION_KEY = McIncrementalPrestige.MODID + ".candidates.dimension";
    /** Chat text for one GT ore vein: its vein type's name and the materials found. */
    public static final String VEIN_KEY = McIncrementalPrestige.MODID + ".candidates.vein";
    /** Chat text marking an ore material new: the world can harvest it and hasn't discovered it. */
    public static final String NEW_KEY = McIncrementalPrestige.MODID + ".candidates.new";
    /** Chat text for an empty part of a preview. */
    public static final String NONE_KEY = McIncrementalPrestige.MODID + ".candidates.none";
    /**
     * Chat line for one candidate: its number, the biome at its middle, its GT ore veins, its structures and its
     * undiscovered blocks.
     */
    public static final String LINE_KEY = McIncrementalPrestige.MODID + ".candidates.line";
    /** Chat line for a Run dimension whose gate is closed: its name and the items its gate needs. */
    public static final String CLOSED_KEY = McIncrementalPrestige.MODID + ".candidates.closed";
    /** A closed gate's requirement the world's Knowledge has held: "✔ Obsidian". */
    public static final String KNOWN_KEY = McIncrementalPrestige.MODID + ".candidates.requirement.known";
    /** A closed gate's requirement the world's Knowledge has never held: "✘ Flint and Steel". */
    public static final String MISSING_KEY = McIncrementalPrestige.MODID + ".candidates.requirement.missing";
    /** A Run dimension's name, followed by its namespace and path: the selection screen's keys. */
    public static final String DIMENSION_NAME_KEY_PREFIX = McIncrementalPrestige.MODID + ".screen.dimension.";

    private CandidateAreas() {}

    /** The Candidate areas on offer, numbered from 1 through the dimension groups in order; empty when no choice is pending. */
    public static List<CandidateArea> offered(MinecraftServer server) {
        return List.copyOf(CandidateAreaData.get(server).numbered());
    }

    /**
     * The Candidate areas on offer grouped by Run dimension, in group order ({@link #offeredDimensions}). Empty when no
     * choice is pending.
     */
    public static Map<ResourceKey<Level>, List<CandidateArea>> offeredByDimension(MinecraftServer server) {
        Map<ResourceKey<Level>, List<CandidateArea>> groups = new LinkedHashMap<>();
        CandidateAreaData.get(server).groups.forEach((dimension, candidates) -> groups.put(dimension, List.copyOf(candidates)));
        return Collections.unmodifiableMap(groups);
    }

    /** Whether the world is between a Prestige and the choice of its next Run area. */
    public static boolean isOffered(MinecraftServer server) {
        return !CandidateAreaData.get(server).groups.isEmpty();
    }

    /**
     * Withdraws any candidates on offer, and any parked by a cancel, as if none had been: no Run starts and players are
     * released. For a choice ({@link #take}) and GameTests, which share one persistent world and must not leave it
     * mid-choice.
     */
    public static void withdraw(MinecraftServer server) {
        CandidateAreaData data = CandidateAreaData.get(server);
        data.groups.clear();
        data.parked.clear();
        data.setDirty();
        ChoosingFreeze.release();
    }

    /**
     * Withdraws the candidates on offer for a cancelled Prestige ({@link Prestige#cancel}) but keeps them, so the next
     * Prestige in the same Run offers the same areas again ({@link #offerParkedOrFresh}). Players are released.
     */
    static void park(MinecraftServer server) {
        CandidateAreaData data = CandidateAreaData.get(server);
        data.parked.clear();
        data.parked.putAll(data.groups);
        data.parkedRun = RunAreas.runNumber(server);
        data.groups.clear();
        data.setDirty();
        ChoosingFreeze.release();
    }

    /**
     * Offers the candidates a cancel parked, if they were offered in the current Run for the dimensions a Prestige offers
     * now (no gate opened since), with their new-ore and undiscovered-block marks read again from the world's Knowledge
     * as it stands now; otherwise picks fresh ones ({@link #offerFresh}).
     */
    static void offerParkedOrFresh(MinecraftServer server) {
        CandidateAreaData data = CandidateAreaData.get(server);
        if (data.parked.isEmpty() || data.parkedRun != RunAreas.runNumber(server)
                || !List.copyOf(data.parked.keySet()).equals(offeredDimensions(server))) {
            offerFresh(server);
            return;
        }
        data.groups.clear();
        data.parked.forEach((dimension, candidates) -> {
            NewOres newOres = NewOres.of(RunAreas.level(server, dimension));
            data.groups.put(dimension, candidates.stream()
                    .map(c -> new CandidateArea(c.area(), NewBlocks.mark(server, newOres.mark(c.preview())))).toList());
        });
        data.parked.clear();
        data.setDirty();
    }

    /** The Run dimensions a Prestige offers Candidate areas in now, in order ({@link DimensionGates#offersRuns}). */
    public static List<ResourceKey<Level>> offeredDimensions(MinecraftServer server) {
        return DimensionGates.RUN_DIMENSIONS.stream().filter(d -> DimensionGates.offersRuns(server, d)).toList();
    }

    /**
     * The Run dimensions whose Dimension gate is closed, in order, each with the items its gate needs and whether each
     * is latched: shown greyed out beside the candidates. A dimension whose gate is open but whose Runs aren't
     * implemented yet is neither offered nor shown.
     */
    public static List<ClosedDimension> closedDimensions(MinecraftServer server) {
        List<ClosedDimension> closed = new ArrayList<>();
        for (ResourceKey<Level> dimension : DimensionGates.RUN_DIMENSIONS) {
            if (DimensionGates.isOpen(server, dimension)) continue;
            DimensionGates.gate(dimension).ifPresent(gate -> closed.add(new ClosedDimension(dimension, gate.requirements().stream()
                    .map(item -> new ClosedDimension.Requirement(BuiltInRegistries.ITEM.getKey(item),
                            DimensionGates.isLatched(server, item)))
                    .toList())));
        }
        return closed;
    }

    /**
     * Picks {@link #COUNT} fresh Candidate areas in each Run dimension a Prestige offers ({@link #offeredDimensions}: the
     * Overworld, and the Nether once its gate is open), reads their previews from their generated chunks, marks what
     * each offers that's new ({@link NewOres}) and its undiscovered blocks ({@link NewBlocks}) and offers them,
     * replacing any on offer (a re-roll). Players stay held where they are.
     *
     * <p>Biased towards something new (#79): within each dimension at most one candidate may offer nothing new. While
     * more do, every one of them after the first is replaced by a freshly picked area, until the rule holds or
     * {@link #MAX_EXTRA_AREAS} more areas have been tried; then the best set found is offered. A new ore or an
     * undiscovered block counts as something new. Waived when no ore of the dimension is new anywhere ({@link
     * NewOres#anyLeft}) and none of the first areas has an undiscovered block (then there is likely none left to find).
     *
     * <p>Biased towards a Nether fortress (ADR-0008, the End's gate needs Blaze Powder): while the world's Knowledge
     * lacks Blaze Powder, one Nether candidate without a fortress (one offering nothing new if there is one) is
     * replaced, within the same {@link #MAX_EXTRA_AREAS}, by an area placed on a located fortress start ({@link
     * RunAreas#nearStructure}), until a candidate's preview lists a fortress.
     *
     * <p>Every area is picked with one random forked at the start ({@link #pickingRandom}), the Overworld's first, far
     * from every area already tried, so generating chunks can't change which areas are picked.
     */
    static void offerFresh(MinecraftServer server) {
        long start = System.nanoTime();
        RandomSource random = pickingRandom(server.overworld());
        Map<ResourceKey<Level>, List<CandidateArea>> offered = new LinkedHashMap<>();
        for (ResourceKey<Level> dimension : offeredDimensions(server)) {
            offered.put(dimension, offerFresh(server, RunAreas.level(server, dimension), random));
        }
        CandidateAreaData data = CandidateAreaData.get(server);
        data.groups.clear();
        data.parked.clear();
        data.groups.putAll(offered);
        data.setDirty();
        McIncrementalPrestige.LOGGER.info("Candidate areas: offered in {} in {} ms", offered.keySet(),
                (System.nanoTime() - start) / 1_000_000);
    }

    /** {@link #offerFresh(MinecraftServer)} in one dimension. */
    private static List<CandidateArea> offerFresh(MinecraftServer server, ServerLevel level, RandomSource random) {
        long start = System.nanoTime();
        ResourceKey<Level> dimension = level.dimension();
        NewOres newOres = NewOres.of(level);
        List<RunArea> tried = new ArrayList<>(RunAreas.candidates(server, dimension, COUNT, random, List.of()));
        List<CandidateArea> candidates = new ArrayList<>();
        for (RunArea area : tried) candidates.add(preview(level, area, newOres));
        boolean biased = newOres.anyLeft()
                || candidates.stream().anyMatch(c -> !c.preview().newBlocks().isEmpty());
        Optional<HolderSet<Structure>> fortress = fortressBias(server, level);
        while (true) {
            List<Integer> replace = biased ? surplusNothingNew(candidates) : new ArrayList<>();
            boolean seekFortress = fortress.isPresent() && candidates.stream().noneMatch(CandidateAreas::hasFortress);
            int budget = COUNT + MAX_EXTRA_AREAS - tried.size();
            if (budget <= 0 || replace.isEmpty() && !seekFortress) break;
            if (seekFortress) {
                Optional<RunArea> near = RunAreas.nearStructure(server, dimension, random, tried, fortress.get());
                if (near.isPresent()) {
                    // In place of a surplus candidate offering nothing new if there is one, so both rules gain.
                    int slot = replace.isEmpty() ? lastNothingNewOrLast(candidates) : replace.removeFirst();
                    tried.add(near.get());
                    candidates.set(slot, preview(level, near.get(), newOres));
                    budget--;
                } else {
                    McIncrementalPrestige.LOGGER.warn("Candidate areas: no free area with a {} found in {}",
                            FORTRESS.location(), dimension.location());
                    fortress = Optional.empty();
                }
            }
            int extra = Math.min(replace.size(), budget);
            if (extra <= 0) continue;
            List<RunArea> more = RunAreas.candidates(server, dimension, extra, random, tried);
            tried.addAll(more);
            for (int i = 0; i < extra; i++) candidates.set(replace.get(i), preview(level, more.get(i), newOres));
        }
        McIncrementalPrestige.LOGGER.info("Candidate areas in {}: generated and previewed {} areas in {} ms ({} offering something new)",
                dimension.location(), tried.size(), (System.nanoTime() - start) / 1_000_000,
                candidates.stream().filter(c -> c.preview().offersSomethingNew()).count());
        return List.copyOf(candidates);
    }

    /** The Nether fortress structure. */
    private static final ResourceKey<Structure> FORTRESS = BuiltinStructures.FORTRESS;

    /** The fortress to seek in {@code level}: in the Nether, while Knowledge lacks Blaze Powder; otherwise none. */
    private static Optional<HolderSet<Structure>> fortressBias(MinecraftServer server, ServerLevel level) {
        if (!level.dimension().equals(Level.NETHER) || WorldEmc.knows(server, new ItemStack(Items.BLAZE_POWDER))) {
            return Optional.empty();
        }
        return level.registryAccess().registryOrThrow(Registries.STRUCTURE).getHolder(FORTRESS).map(HolderSet::direct);
    }

    private static boolean hasFortress(CandidateArea candidate) {
        return candidate.preview().structures().contains(FORTRESS.location());
    }

    /** The last candidate offering nothing new, or the last candidate if they all offer something. */
    private static int lastNothingNewOrLast(List<CandidateArea> candidates) {
        for (int i = candidates.size() - 1; i >= 0; i--) if (!candidates.get(i).preview().offersSomethingNew()) return i;
        return candidates.size() - 1;
    }

    /**
     * The random a fresh offer picks every area with, forked from the overworld's: seeding the overworld's random
     * fixes it. Public for tests that predict a re-roll's areas.
     */
    public static RandomSource pickingRandom(ServerLevel level) {
        return RandomSource.create(level.getRandom().nextLong());
    }

    private static CandidateArea preview(ServerLevel level, RunArea area, NewOres newOres) {
        return new CandidateArea(area, NewBlocks.mark(level.getServer(), newOres.mark(CandidatePreviews.read(level, area))));
    }

    /** The positions of the candidates offering nothing new, except the first such one. */
    private static List<Integer> surplusNothingNew(List<CandidateArea> candidates) {
        List<Integer> surplus = new ArrayList<>();
        boolean first = true;
        for (int i = 0; i < candidates.size(); i++) {
            if (candidates.get(i).preview().offersSomethingNew()) continue;
            if (first) first = false;
            else surplus.add(i);
        }
        return surplus;
    }

    /**
     * Takes candidate {@code number} (from 1, through the groups in order) and ends the choice: nothing is offered any
     * more and players are released. The area carries its Run dimension. Empty, changing nothing, when no candidate has
     * that number (none offered, or already chosen).
     */
    static Optional<RunArea> take(MinecraftServer server, int number) {
        List<CandidateArea> candidates = CandidateAreaData.get(server).numbered();
        if (number < 1 || number > candidates.size()) return Optional.empty();
        RunArea chosen = candidates.get(number - 1).area();
        withdraw(server);
        return Optional.of(chosen);
    }

    /** Lists the candidates on offer in the player's chat, by dimension, with their previews and the command that chooses one. */
    static void list(ServerPlayer player) {
        MinecraftServer server = player.getServer();
        Map<ResourceKey<Level>, List<CandidateArea>> groups = offeredByDimension(server);
        if (groups.isEmpty()) return;
        int count = groups.values().stream().mapToInt(List::size).sum();
        player.sendSystemMessage(Component.translatable(HEADING_KEY, count));
        int n = 0;
        for (Map.Entry<ResourceKey<Level>, List<CandidateArea>> group : groups.entrySet()) {
            player.sendSystemMessage(Component.translatable(DIMENSION_KEY, dimensionName(group.getKey())));
            for (CandidateArea candidate : group.getValue()) {
                CandidatePreview preview = candidate.preview();
                player.sendSystemMessage(Component.translatable(LINE_KEY, ++n, biomeName(preview),
                        veins(preview), structures(preview), undiscovered(preview)));
            }
        }
        for (ClosedDimension closed : closedDimensions(server)) {
            player.sendSystemMessage(Component.translatable(CLOSED_KEY, dimensionName(closed.dimension()),
                    requirements(closed)).withStyle(ChatFormatting.GRAY));
        }
    }

    /** A Run dimension's name ("The Nether"), from the selection screen's lang keys; its id if it has none. */
    public static Component dimensionName(ResourceKey<Level> dimension) {
        ResourceLocation id = dimension.location();
        return Component.translatableWithFallback(DIMENSION_NAME_KEY_PREFIX + id.getNamespace() + "." + id.getPath(), id.toString());
    }

    /** "✔ Obsidian, ✘ Flint and Steel": each item a closed gate needs, green once latched and red until then. */
    public static MutableComponent requirements(ClosedDimension closed) {
        MutableComponent text = Component.empty();
        for (int i = 0; i < closed.requirements().size(); i++) {
            ClosedDimension.Requirement requirement = closed.requirements().get(i);
            if (i > 0) text.append(Component.literal(", ").withStyle(ChatFormatting.GRAY));
            text.append(Component.translatable(requirement.known() ? KNOWN_KEY : MISSING_KEY, blockName(requirement.item()))
                    .withStyle(requirement.known() ? ChatFormatting.GREEN : ChatFormatting.RED));
        }
        return text;
    }

    private static Component biomeName(CandidatePreview preview) {
        return preview.biome()
                .<Component>map(id -> Component.translatable(Util.makeDescriptionId("biome", id)))
                .orElseGet(() -> Component.literal("?"));
    }

    /** "magnetite vein (Gold, Magnetite), ...", or "none". */
    private static Component veins(CandidatePreview preview) {
        if (preview.veins().isEmpty()) return Component.translatable(NONE_KEY);
        MutableComponent text = Component.empty();
        for (int i = 0; i < preview.veins().size(); i++) {
            OreVein vein = preview.veins().get(i);
            if (i > 0) text.append(", ");
            MutableComponent materials = Component.empty();
            for (int j = 0; j < vein.materials().size(); j++) {
                if (j > 0) materials.append(", ");
                // GT's material names are under material.<namespace>.<name>.
                ResourceLocation material = vein.materials().get(j);
                Component name = Component.translatable(material.toLanguageKey("material"));
                materials.append(preview.isNew(material) ? newMark(name) : name);
            }
            text.append(Component.translatable(VEIN_KEY, vein.type().getPath(), materials));
        }
        return text;
    }

    /** "Gold (new)", in green. Public for the selection screen. */
    public static Component newMark(Component name) {
        return Component.translatable(NEW_KEY, name).withStyle(ChatFormatting.GREEN);
    }

    /** "Clay, Obsidian", in green, or "none". */
    private static Component undiscovered(CandidatePreview preview) {
        if (preview.newBlocks().isEmpty()) return Component.translatable(NONE_KEY);
        return blockNames(preview.newBlocks()).withStyle(ChatFormatting.GREEN);
    }

    /** The blocks' item names, comma-separated. Public for the selection screen. */
    public static MutableComponent blockNames(List<ResourceLocation> blocks) {
        MutableComponent text = Component.empty();
        for (int i = 0; i < blocks.size(); i++) {
            if (i > 0) text.append(", ");
            text.append(blockName(blocks.get(i)));
        }
        return text;
    }

    /** A block's item name, by item id; the id's path if no such item is registered. */
    public static Component blockName(ResourceLocation item) {
        return BuiltInRegistries.ITEM.getOptional(item)
                .<Component>map(i -> new ItemStack(i).getHoverName())
                .orElseGet(() -> Component.literal(item.getPath()));
    }

    /** "village_plains, mineshaft", or "none". */
    private static Component structures(CandidatePreview preview) {
        if (preview.structures().isEmpty()) return Component.translatable(NONE_KEY);
        return Component.literal(String.join(", ", preview.structures().stream().map(ResourceLocation::getPath).toList()));
    }
}
