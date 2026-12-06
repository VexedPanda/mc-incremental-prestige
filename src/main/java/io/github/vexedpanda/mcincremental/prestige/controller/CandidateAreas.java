package io.github.vexedpanda.mcincremental.prestige.controller;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import io.github.vexedpanda.mcincremental.prestige.gate.DimensionGates;
import io.github.vexedpanda.mcincremental.prestige.preview.CandidatePreview;
import io.github.vexedpanda.mcincremental.prestige.preview.OreVein;
import io.github.vexedpanda.mcincremental.prestige.run.RunArea;
import net.minecraft.ChatFormatting;
import net.minecraft.Util;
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
import net.minecraft.world.level.Level;

/**
 * The world's choosing state between the two steps of a Prestige: the world offers {@link #COUNT} Candidate areas per
 * dimension, each with its preview, found by the candidate search ({@link CandidateSearch}) and shown as it finds them,
 * until one is chosen ({@link Prestige#choose}) or the Prestige is cancelled ({@link Prestige#cancel}). World-global and
 * saved with the world. While the world is choosing (from the start of the search), every player is held still and
 * unhurt ({@link ChoosingFreeze}). Server thread only.
 */
public final class CandidateAreas {
    /** How many Candidate areas a Prestige offers. */
    public static final int COUNT = 3;
    /**
     * How many areas beyond the first {@link #COUNT} a Prestige may try per dimension to offer something new (#79).
     * Each costs its chunks' generation, about 2 s on a real world, within {@link CandidateSearch#SEARCH_BUDGET}.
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

    /**
     * The Candidate areas players can choose now, numbered from 1 through the dimension groups in order once the
     * candidate search has finished; while it runs, only the slots shown so far (so the list isn't numbered then:
     * see {@link #offeredSlots}). Empty when no choice is pending.
     */
    public static List<CandidateArea> offered(MinecraftServer server) {
        return CandidateAreaData.get(server).numbered().stream().filter(Objects::nonNull).toList();
    }

    /**
     * The slots on offer, numbered from 1 through the dimension groups in order ({@link #COUNT} per dimension), empty
     * where the candidate search hasn't shown a candidate yet. Empty when no choice is pending.
     */
    public static List<Optional<CandidateArea>> offeredSlots(MinecraftServer server) {
        return CandidateAreaData.get(server).numbered().stream().map(Optional::ofNullable).toList();
    }

    /**
     * The Candidate areas shown so far grouped by Run dimension, in group order ({@link #offeredDimensions}). Empty when
     * no choice is pending.
     */
    public static Map<ResourceKey<Level>, List<CandidateArea>> offeredByDimension(MinecraftServer server) {
        Map<ResourceKey<Level>, List<CandidateArea>> groups = new LinkedHashMap<>();
        CandidateAreaData.get(server).groups.forEach((dimension, candidates) ->
                groups.put(dimension, candidates.stream().filter(Objects::nonNull).toList()));
        return Collections.unmodifiableMap(groups);
    }

    /** {@link #offeredSlots} grouped by Run dimension, in group order: the rows of the selection screen. */
    public static Map<ResourceKey<Level>, List<Optional<CandidateArea>>> offeredSlotsByDimension(MinecraftServer server) {
        Map<ResourceKey<Level>, List<Optional<CandidateArea>>> groups = new LinkedHashMap<>();
        CandidateAreaData.get(server).groups.forEach((dimension, candidates) ->
                groups.put(dimension, candidates.stream().map(Optional::ofNullable).toList()));
        return Collections.unmodifiableMap(groups);
    }

    /**
     * The candidates a cancel parked, all that the search had found, grouped by dimension, empty where a slot is
     * unfilled; empty when nothing is parked. For tests and the server console.
     */
    public static Map<ResourceKey<Level>, List<Optional<CandidateArea>>> parkedByDimension(MinecraftServer server) {
        Map<ResourceKey<Level>, List<Optional<CandidateArea>>> groups = new LinkedHashMap<>();
        CandidateAreaData.get(server).parked.forEach((dimension, candidates) ->
                groups.put(dimension, candidates.stream().map(Optional::ofNullable).toList()));
        return Collections.unmodifiableMap(groups);
    }

    /**
     * Whether the world is between a Prestige and the choice of its next Run area: from the start of the candidate
     * search, before any candidate is shown, until the choice or a cancel.
     */
    public static boolean isOffered(MinecraftServer server) {
        return !CandidateAreaData.get(server).groups.isEmpty();
    }

    /**
     * Withdraws any candidates on offer, and any parked by a cancel, as if none had been, and stops any candidate
     * search: no Run starts and players are released. For a choice ({@link #take}) and GameTests, which share one
     * persistent world and must not leave it mid-choice.
     */
    public static void withdraw(MinecraftServer server) {
        CandidateSearch.drop();
        CandidateAreaData data = CandidateAreaData.get(server);
        data.groups.clear();
        data.parked.clear();
        data.searching.clear();
        data.searchMillis = 0;
        data.setDirty();
        ChoosingFreeze.release();
    }

    /**
     * Withdraws the candidates on offer for a cancelled Prestige ({@link Prestige#cancel}) but keeps them, with
     * everything the search has found so far, so the next Prestige in the same Run offers the same areas again ({@link
     * #offerParkedOrFresh}). The search goes on in the background ({@link CandidateSearch#park}). Players are released.
     */
    static void park(MinecraftServer server) {
        CandidateSearch.park(server);
        ChoosingFreeze.release();
    }

    /**
     * Offers the candidates a cancel parked, if they were offered in the current Run, with their new-ore and
     * undiscovered-block marks read again from the world's Knowledge as it stands now, and searches on for any slot
     * still unfilled and any dimension whose gate opened since ({@link CandidateSearch#resumeParked}); otherwise
     * starts a fresh search ({@link #offerFresh}).
     */
    static void offerParkedOrFresh(MinecraftServer server) {
        if (!CandidateSearch.resumeParked(server)) offerFresh(server);
    }

    /** The Run dimensions a Prestige offers Candidate areas in now, in order (the open ones, {@link DimensionGates#isOpen}). */
    public static List<ResourceKey<Level>> offeredDimensions(MinecraftServer server) {
        return DimensionGates.RUN_DIMENSIONS.stream().filter(d -> DimensionGates.isOpen(server, d)).toList();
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
     * Starts a fresh candidate search ({@link CandidateSearch}) for {@link #COUNT} Candidate areas in each Run
     * dimension a Prestige offers ({@link #offeredDimensions}: the Overworld, then the Nether and the End once their gates are open),
     * replacing any on offer (a re-roll) and any parked. The choice is pending from now: players are held, and the
     * candidates are shown as the search finds them.
     */
    static void offerFresh(MinecraftServer server) {
        CandidateSearch.startFresh(server);
    }

    /**
     * The random a fresh offer picks every area with, forked from the overworld's: seeding the overworld's random
     * fixes it. Public for tests that predict a re-roll's areas.
     */
    public static RandomSource pickingRandom(ServerLevel level) {
        return RandomSource.create(level.getRandom().nextLong());
    }

    /**
     * Takes candidate {@code number} (from 1, through the groups in order) and ends the choice: nothing is offered any
     * more and players are released. The area carries its Run dimension. Empty, changing nothing, when no candidate has
     * that number (none offered, or already chosen).
     */
    static Optional<RunArea> take(MinecraftServer server, int number) {
        List<CandidateArea> candidates = CandidateAreaData.get(server).numbered();
        // A slot the search hasn't shown yet can't be chosen.
        if (number < 1 || number > candidates.size() || candidates.get(number - 1) == null) return Optional.empty();
        RunArea chosen = candidates.get(number - 1).area();
        withdraw(server);
        return Optional.of(chosen);
    }

    /** Lists the candidates on offer in the player's chat, by dimension, with their previews and the command that chooses one. */
    static void list(ServerPlayer player) {
        MinecraftServer server = player.getServer();
        Map<ResourceKey<Level>, List<CandidateArea>> groups = offeredByDimension(server);
        if (groups.isEmpty()) return;
        int count = offeredSlots(server).size();
        player.sendSystemMessage(Component.translatable(HEADING_KEY, count));
        int n = 0;
        for (Map.Entry<ResourceKey<Level>, List<Optional<CandidateArea>>> group : offeredSlotsByDimension(server).entrySet()) {
            player.sendSystemMessage(Component.translatable(DIMENSION_KEY, dimensionName(group.getKey())));
            for (Optional<CandidateArea> slot : group.getValue()) {
                n++;
                if (slot.isEmpty()) continue;
                CandidatePreview preview = slot.get().preview();
                player.sendSystemMessage(Component.translatable(LINE_KEY, n, biomeName(preview),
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
