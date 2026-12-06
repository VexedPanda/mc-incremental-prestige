package io.github.vexedpanda.mcincremental.prestige.gate;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import io.github.vexedpanda.mcincremental.prestige.emc.WorldEmc;
import moze_intel.projecte.api.ItemInfo;
import net.minecraft.ChatFormatting;
import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.advancements.AdvancementProgress;
import net.minecraft.advancements.CriterionProgress;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.PlayerAdvancements;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStartedEvent;

/**
 * Dimension gates (pack ADR-0008, mod {@code docs/dimension-gates.md}): a Run dimension can be picked once the world's
 * Knowledge has held everything its gate needs. Both each requirement and each gate's open state are latched in world
 * saved data the first time they hold and never re-derived from Knowledge, which can shrink ({@code /projecte knowledge
 * clear}, {@link WorldEmc#forget}): an open gate stays open for good.
 *
 * <p>Checked whenever Knowledge grows ({@link WorldEmc} calls {@link #knowledgeGrew}) and once on server start, for
 * worlds that already pass a gate. A latched requirement is awarded at once to every player as its gate advancement's
 * criterion (the last one waits while a gate it depends on is closed); a gate that opens is announced to everyone. Players who weren't there catch up when they log in
 * ({@link PrestigeAdvancements}). Server thread only.
 */
@EventBusSubscriber(modid = McIncrementalPrestige.MODID)
public final class DimensionGates {
    /** The Nether's gate: Obsidian and Flint and Steel, a portal's worth. */
    public static final DimensionGate NETHER = new DimensionGate(Level.NETHER,
            List.of(Items.OBSIDIAN, Items.FLINT_AND_STEEL), Optional.empty(), PrestigeAdvancements.id("nether"));
    /**
     * The End's gate: an Eye of Ender, Blaze Powder and an Ender Pearl, and only once the Nether's is open, so a traded
     * ender pearl can't skip the Nether.
     */
    public static final DimensionGate END = new DimensionGate(Level.END,
            List.of(Items.ENDER_EYE, Items.BLAZE_POWDER, Items.ENDER_PEARL), Optional.of(Level.NETHER),
            PrestigeAdvancements.id("end"));
    /** Every gate, each after any gate it depends on, so one check can open a gate and then the next. */
    public static final List<DimensionGate> GATES = List.of(NETHER, END);

    private static final String KEY_PREFIX = McIncrementalPrestige.MODID + ".gate.";

    private DimensionGates() {}

    /** Every Run dimension, in the order a Prestige offers them (and numbers their Candidate areas). */
    public static final List<ResourceKey<Level>> RUN_DIMENSIONS = List.of(Level.OVERWORLD, Level.NETHER, Level.END);

    /** The dimension's gate, if it has one (the Overworld has none). */
    public static Optional<DimensionGate> gate(ResourceKey<Level> dimension) {
        return GATES.stream().filter(g -> g.dimension().equals(dimension)).findFirst();
    }

    /** Whether the dimension can be picked for a Run: its gate has opened, or it has no gate (the Overworld). */
    public static boolean isOpen(MinecraftServer server, ResourceKey<Level> dimension) {
        if (gate(dimension).isEmpty()) return dimension.equals(Level.OVERWORLD);
        return DimensionGateData.get(server).open.contains(dimension.location());
    }

    /** Whether a gate requirement has been latched: the world's Knowledge has held it at some point. */
    public static boolean isLatched(MinecraftServer server, Item requirement) {
        return DimensionGateData.get(server).latched.contains(itemId(requirement));
    }

    /** Checks the gates against the world's current Knowledge (on server start). */
    public static void check(MinecraftServer server) {
        check(server, WorldEmc.knowledge(server));
    }

    /**
     * Called by {@link WorldEmc} whenever the world's Knowledge grows, with that Knowledge. Mustn't call back into
     * {@code WorldEmc}, which is mid-update.
     */
    public static void knowledgeGrew(MinecraftServer server, Collection<ItemInfo> knowledge) {
        check(server, knowledge);
    }

    @SubscribeEvent
    static void onServerStarted(ServerStartedEvent event) {
        check(event.getServer());
    }

    private static void check(MinecraftServer server, Collection<ItemInfo> knowledge) {
        if (pins > 0) return;
        DimensionGateData data = DimensionGateData.get(server);
        if (data.open.size() == GATES.size()) return;
        // By item, not ItemInfo: a damaged or enchanted Flint and Steel is still Flint and Steel.
        Set<Item> known = new HashSet<>();
        for (ItemInfo info : knowledge) known.add(info.getItem().value());
        boolean changed = false;
        List<DimensionGate> opened = new ArrayList<>();
        for (DimensionGate gate : GATES) {
            for (Item requirement : gate.requirements()) {
                if (known.contains(requirement) && data.latched.add(itemId(requirement))) {
                    changed = true;
                    McIncrementalPrestige.LOGGER.info("Dimension gate requirement {} latched for {}",
                            itemId(requirement), gate.dimension().location());
                }
            }
            if (!data.open.contains(gate.dimension().location()) && canOpen(data, gate)) {
                data.open.add(gate.dimension().location());
                opened.add(gate);
                changed = true;
            }
        }
        if (!changed) return;
        data.setDirty();
        for (ServerPlayer player : PrestigeAdvancements.players(server)) award(player, data);
        for (DimensionGate gate : opened) {
            McIncrementalPrestige.LOGGER.info("The Dimension gate of {} has opened", gate.dimension().location());
            Component message = announcement(gate, "opened");
            for (ServerPlayer player : PrestigeAdvancements.players(server)) player.sendSystemMessage(message);
        }
    }

    private static boolean canOpen(DimensionGateData data, DimensionGate gate) {
        if (gate.after().isPresent() && !data.open.contains(gate.after().get().location())) return false;
        for (Item requirement : gate.requirements()) if (!data.latched.contains(itemId(requirement))) return false;
        return true;
    }

    /**
     * Awards a player who wasn't online for it everything the world has latched, and tells them, once, about each gate
     * whose advancement this completes for them (on login).
     */
    static void catchUp(ServerPlayer player) {
        DimensionGateData data = DimensionGateData.get(player.getServer());
        for (DimensionGate gate : award(player, data)) player.sendSystemMessage(announcement(gate, "opened_while_away"));
    }

    /**
     * Awards the player each latched requirement as its gate advancement's criterion, so item progress shows as soon
     * as items latch. While a gate it depends on is closed, the last missing criterion is held back (at most all but
     * one are awarded, in requirement order), so its advancement completes exactly when the gate opens, never early
     * from every item latched with the Nether closed. Idempotent.
     *
     * @return the gates whose advancement this completed for the player
     */
    private static List<DimensionGate> award(ServerPlayer player, DimensionGateData data) {
        List<DimensionGate> completed = new ArrayList<>();
        PlayerAdvancements advancements = player.getAdvancements();
        for (DimensionGate gate : GATES) {
            boolean held = gate.after().isPresent() && !data.open.contains(gate.after().get().location());
            AdvancementHolder holder = PrestigeAdvancements.holder(player.getServer(), gate.advancement());
            if (holder == null) continue;
            AdvancementProgress progress = advancements.getOrStartProgress(holder);
            boolean wasDone = progress.isDone();
            int done = 0;
            for (Item requirement : gate.requirements()) {
                CriterionProgress criterion = progress.getCriterion(DimensionGate.criterion(requirement));
                if (criterion != null && criterion.isDone()) done++;
            }
            for (Item requirement : gate.requirements()) {
                if (!data.latched.contains(itemId(requirement))) continue;
                CriterionProgress criterion = progress.getCriterion(DimensionGate.criterion(requirement));
                if (criterion != null && criterion.isDone()) continue;
                if (held && done >= gate.requirements().size() - 1) break;
                if (advancements.award(holder, DimensionGate.criterion(requirement))) done++;
            }
            if (!wasDone && advancements.getOrStartProgress(holder).isDone()
                    && data.open.contains(gate.dimension().location())) completed.add(gate);
        }
        return completed;
    }

    /**
     * The gate's announcement, bold gold: {@code kind} {@code opened} for everyone when it opens, {@code
     * opened_while_away} for a player who gets it late.
     */
    public static Component announcement(DimensionGate gate, String kind) {
        return Component.translatable(announcementKey(gate, kind)).withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD);
    }

    public static String announcementKey(DimensionGate gate, String kind) {
        ResourceLocation dim = gate.dimension().location();
        return KEY_PREFIX + kind + "." + dim.getNamespace() + "." + dim.getPath();
    }

    private static ResourceLocation itemId(Item item) {
        return BuiltInRegistries.ITEM.getKey(item);
    }

    // ---- Test seams ----

    /** How many {@link Pin}s are unreleased: while any is, checks latch and open nothing. */
    private static int pins;

    /**
     * Pins the gate state (tests) until the returned pin is closed: meanwhile Knowledge growing latches and opens
     * nothing, so a test that discovers Obsidian and Flint and Steel can't open the Nether's gate under a Prestige that
     * expects it closed. Use it in try-with-resources for one step, or keep it across ticks and close it when the test
     * ends. Pins nest; closing one twice releases it once.
     */
    public static Pin pinned() {
        pins++;
        return new Pin();
    }

    /** A hold on the gate state from {@link #pinned}; {@link #close} releases it (idempotent). */
    public static final class Pin implements AutoCloseable {
        private boolean released;

        private Pin() {}

        @Override
        public void close() {
            if (released) return;
            released = true;
            pins--;
        }
    }

    /** The world's gate state as saved (tests: save it to put it back afterwards). */
    public static CompoundTag saveState(MinecraftServer server) {
        return DimensionGateData.get(server).save(new CompoundTag(), server.registryAccess());
    }

    /**
     * Replaces the world's gate state with one loaded from {@code tag}, as a restart would; an empty tag closes every
     * gate and unlatches every requirement (tests). Awards and announces nothing.
     */
    public static void loadState(MinecraftServer server, CompoundTag tag) {
        DimensionGateData.set(server, DimensionGateData.load(tag, server.registryAccess()));
    }
}
