package io.github.vexedpanda.mcincremental.prestige.gametest;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import io.github.vexedpanda.mcincremental.prestige.controller.CandidateAreas;
import io.github.vexedpanda.mcincremental.prestige.emc.WorldEmc;
import io.github.vexedpanda.mcincremental.prestige.gate.DimensionGate;
import io.github.vexedpanda.mcincremental.prestige.gate.DimensionGates;
import io.github.vexedpanda.mcincremental.prestige.gate.PrestigeAdvancements;
import io.github.vexedpanda.mcincremental.prestige.run.RunArea;
import io.github.vexedpanda.mcincremental.prestige.run.RunAreas;
import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.advancements.AdvancementProgress;
import net.minecraft.advancements.DisplayInfo;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Dimension gates, their Prestige advancements and announcements (spec 2 slice 1). Gate state and Knowledge are shared
 * by every test and persist in the test world, so each test closes every gate on a Knowledge it sets, and puts both
 * back afterwards. Each runs in its own batch, synchronously, so no other test's players or Knowledge interfere.
 */
@GameTestHolder(McIncrementalPrestige.MODID)
@PrefixGameTestTemplate(false)
public class DimensionGateGameTests {
    private static final String OPENED = "opened";
    private static final String OPENED_WHILE_AWAY = "opened_while_away";

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "gate_nether")
    public static void theNetherOpensExactlyWhenObsidianAndFlintAndSteelAreKnown(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        withClosedGates(helper, List.of(), () -> {
            List<Component> messages = new ArrayList<>();
            ServerPlayer player = GameTests.joinedRecordingPlayer(helper, "gatekeeper", messages);
            try {
                assertClosed(helper, Level.NETHER);

                WorldEmc.learn(server, new ItemStack(Items.OBSIDIAN));
                helper.assertTrue(DimensionGates.isLatched(server, Items.OBSIDIAN), "Obsidian should be latched");
                assertClosed(helper, Level.NETHER);
                AdvancementProgress progress = progress(helper, player, DimensionGates.NETHER.advancement());
                helper.assertTrue(progress.getCriterion("obsidian").isDone(), "The obsidian criterion should be awarded: " + progress);
                helper.assertFalse(progress.isDone(), "The Nether advancement should be 1/2, not done: " + progress);
                helper.assertTrue(count(messages, DimensionGates.NETHER, OPENED) == 0, "Nothing should be announced yet");

                WorldEmc.learn(server, new ItemStack(Items.FLINT_AND_STEEL));
                helper.assertTrue(DimensionGates.isOpen(server, Level.NETHER), "The Nether's gate should open");
                helper.assertTrue(progress(helper, player, DimensionGates.NETHER.advancement()).isDone(),
                        "The Nether advancement should be awarded");
                assertClosed(helper, Level.END);
                helper.assertTrue(count(messages, DimensionGates.NETHER, OPENED) == 1,
                        "The opening should be announced once, got " + messages);
                helper.assertTrue(count(messages, DimensionGates.NETHER, OPENED_WHILE_AWAY) == 0,
                        "A player who was there shouldn't get the late version too");
                helper.assertTrue(DimensionGates.isOpen(server, Level.OVERWORLD), "The Overworld has no gate");
            } finally {
                player.discard();
            }
        });
        helper.succeed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "gate_end_after_nether")
    public static void theEndNeverOpensBeforeTheNether(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        withClosedGates(helper, stacks(DimensionGates.END.requirements()), () -> {
            List<Component> messages = new ArrayList<>();
            ServerPlayer player = GameTests.joinedRecordingPlayer(helper, "pearl_trader", messages);
            try {
                DimensionGates.check(server);
                for (Item item : DimensionGates.END.requirements()) {
                    helper.assertTrue(DimensionGates.isLatched(server, item), item + " should be latched");
                }
                assertClosed(helper, Level.END);
                // Item progress shows at once, but the last criterion waits for the Nether's gate, so "The End
                // Opens" can't complete while the End is closed.
                assertEndAtTwoOfThree(helper, player);
                helper.assertTrue(messages.isEmpty(), "Nothing should be announced, got " + messages);
                ServerPlayer late = GameTests.joinedPlayer(helper, "pearl_latecomer");
                try {
                    PrestigeAdvancements.catchUp(late);
                    assertEndAtTwoOfThree(helper, late);
                } finally {
                    late.discard();
                }

                WorldEmc.learn(server, new ItemStack(Items.OBSIDIAN));
                WorldEmc.learn(server, new ItemStack(Items.FLINT_AND_STEEL));
                helper.assertTrue(DimensionGates.isOpen(server, Level.NETHER), "The Nether's gate should open");
                helper.assertTrue(DimensionGates.isOpen(server, Level.END), "The End's gate should open right after the Nether's");
                helper.assertTrue(progress(helper, player, DimensionGates.END.advancement()).isDone(),
                        "The End advancement should be awarded");
                helper.assertTrue(count(messages, DimensionGates.NETHER, OPENED) == 1 && count(messages, DimensionGates.END, OPENED) == 1,
                        "Each opening should be announced once, got " + messages);
                helper.assertTrue(key(messages.get(0)).equals(DimensionGates.announcementKey(DimensionGates.NETHER, OPENED)),
                        "The Nether should be announced first, got " + messages);
                helper.assertTrue(key(messages.get(1)).equals("mcincremental_prestige.gate.opened.minecraft.the_end"),
                        "The End's announcement should say to pick it at the next Prestige, got " + key(messages.get(1)));
                helper.assertTrue(CandidateAreas.offeredDimensions(server).contains(Level.END), "An open End should be offered for Runs");
            } finally {
                player.discard();
            }
        });
        helper.succeed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "gate_stays_open")
    public static void anOpenGateStaysOpenWhenKnowledgeLosesItsItems(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        withClosedGates(helper, stacks(DimensionGates.NETHER.requirements()), () -> {
            List<Component> messages = new ArrayList<>();
            ServerPlayer player = GameTests.joinedRecordingPlayer(helper, "forgetful", messages);
            try {
                DimensionGates.check(server);
                helper.assertTrue(DimensionGates.isOpen(server, Level.NETHER), "Precondition: the Nether's gate is open");

                WorldEmc.forget(server, new ItemStack(Items.OBSIDIAN));
                helper.assertTrue(DimensionGates.isOpen(server, Level.NETHER), "The gate should stay open after a forget");
                helper.assertTrue(DimensionGates.isLatched(server, Items.OBSIDIAN), "Obsidian should stay latched");

                // As a restart would: the latches are saved with the world.
                DimensionGates.loadState(server, DimensionGates.saveState(server));
                helper.assertTrue(DimensionGates.isOpen(server, Level.NETHER), "The gate should stay open after a reload");
                helper.assertTrue(DimensionGates.isLatched(server, Items.FLINT_AND_STEEL), "Requirements should stay latched after a reload");
                assertClosed(helper, Level.END);

                WorldEmc.learn(server, new ItemStack(Items.OBSIDIAN));
                DimensionGates.check(server);
                helper.assertTrue(count(messages, DimensionGates.NETHER, OPENED) == 1,
                        "Discovering them again should not announce the opening again, got " + messages);
            } finally {
                player.discard();
            }
        });
        helper.succeed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "gate_late_joiner")
    public static void aPlayerWhoLogsInLaterGetsTheAdvancementsAndOneAnnouncement(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        List<ItemStack> knowledge = new ArrayList<>(stacks(DimensionGates.NETHER.requirements()));
        knowledge.add(new ItemStack(Items.ENDER_PEARL));
        withClosedGates(helper, knowledge, () -> {
            DimensionGates.check(server); // nobody online
            helper.assertTrue(DimensionGates.isOpen(server, Level.NETHER), "Precondition: the Nether's gate is open");

            List<Component> messages = new ArrayList<>();
            ServerPlayer player = GameTests.joinedRecordingPlayer(helper, "latecomer", messages);
            try {
                helper.assertFalse(progress(helper, player, DimensionGates.NETHER.advancement()).isDone(),
                        "Precondition: joining a level alone awards nothing");

                // What PlayerLoggedInEvent runs: GameTest players never log in through the player list, and other
                // mods' login handlers throw for them.
                PrestigeAdvancements.catchUp(player);
                helper.assertTrue(progress(helper, player, DimensionGates.NETHER.advancement()).isDone(),
                        "The Nether advancement should be awarded on login");
                AdvancementProgress end = progress(helper, player, DimensionGates.END.advancement());
                helper.assertTrue(end.getCriterion("ender_pearl").isDone() && !end.isDone(),
                        "The End advancement should show the latched ender pearl only: " + end);
                helper.assertTrue(count(messages, DimensionGates.NETHER, OPENED_WHILE_AWAY) == 1,
                        "The late player should be told once, got " + messages);
                helper.assertTrue(count(messages, DimensionGates.END, OPENED_WHILE_AWAY) == 0, "The End's gate isn't open");

                PrestigeAdvancements.catchUp(player); // a later login
                helper.assertTrue(count(messages, DimensionGates.NETHER, OPENED_WHILE_AWAY) == 1,
                        "A later login should not repeat it, got " + messages);
                helper.assertTrue(count(messages, DimensionGates.NETHER, OPENED) == 0, "No server-wide copy for a late player");
            } finally {
                player.discard();
            }
        });
        helper.succeed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "gate_on_start")
    public static void aWorldAlreadyPastAGateOpensItOnStart(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        // Knowledge from before this update: no requirement was ever latched.
        withClosedGates(helper, stacks(DimensionGates.NETHER.requirements()), () -> {
            assertClosed(helper, Level.NETHER);
            List<Component> messages = new ArrayList<>();
            ServerPlayer player = GameTests.joinedRecordingPlayer(helper, "updater", messages);
            try {
                DimensionGates.check(server); // what ServerStartedEvent runs
                helper.assertTrue(DimensionGates.isOpen(server, Level.NETHER), "The Nether's gate should open on start");
                helper.assertTrue(count(messages, DimensionGates.NETHER, OPENED) == 1, "It should be announced once, got " + messages);
                helper.assertTrue(progress(helper, player, DimensionGates.NETHER.advancement()).isDone(),
                        "The Nether advancement should be awarded");
            } finally {
                player.discard();
            }
        });
        helper.succeed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "gate_fresh_start")
    public static void aFreshStartIsAwardedOnceTheWorldHasHadARun(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        List<RunArea> visited = RunAreas.visited(server);
        ServerPlayer player = GameTests.joinedPlayer(helper, "fresh");
        try {
            RunAreas.replaceVisited(server, List.of());
            PrestigeAdvancements.catchUp(player);
            helper.assertFalse(progress(helper, player, PrestigeAdvancements.FRESH_START).isDone(),
                    "A world with no Run yet should not award A Fresh Start");

            RunAreas.replaceVisited(server, List.of(new RunArea(new ChunkPos(300, 300), 1)));
            PrestigeAdvancements.catchUp(player);
            helper.assertTrue(progress(helper, player, PrestigeAdvancements.FRESH_START).isDone(),
                    "A world past its first Run should award A Fresh Start on login");

            ServerPlayer other = GameTests.joinedPlayer(helper, "fresh_too");
            try {
                PrestigeAdvancements.awardFreshStart(server);
                helper.assertTrue(progress(helper, other, PrestigeAdvancements.FRESH_START).isDone(),
                        "A Run starting should award A Fresh Start to everyone online");
            } finally {
                other.discard();
            }
        } finally {
            RunAreas.replaceVisited(server, visited);
            player.discard();
        }
        helper.succeed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "gate_advancements")
    public static void thePrestigeAdvancementsLoadWithOneCriterionPerItem(GameTestHelper helper) {
        AdvancementHolder root = holder(helper, PrestigeAdvancements.FRESH_START);
        helper.assertTrue(root.value().parent().isEmpty(), "A Fresh Start should be the tab's root");
        helper.assertTrue(root.value().display().flatMap(DisplayInfo::getBackground).isPresent(), "The root needs a background");
        helper.assertTrue(root.value().criteria().keySet().equals(Set.of(PrestigeAdvancements.FRESH_START_CRITERION)),
                "A Fresh Start's criteria: " + root.value().criteria().keySet());
        ResourceLocation parent = PrestigeAdvancements.FRESH_START;
        for (DimensionGate gate : DimensionGates.GATES) {
            AdvancementHolder holder = holder(helper, gate.advancement());
            Set<String> criteria = gate.requirements().stream().map(DimensionGate::criterion).collect(Collectors.toSet());
            helper.assertTrue(holder.value().criteria().keySet().equals(criteria),
                    gate.advancement() + " should have one criterion per item " + criteria + ", got " + holder.value().criteria().keySet());
            helper.assertTrue(holder.value().parent().equals(java.util.Optional.of(parent)),
                    gate.advancement() + " should be a child of " + parent);
            DisplayInfo display = holder.value().display().orElseThrow();
            helper.assertFalse(display.shouldAnnounceChat(), gate.advancement() + " shouldn't announce to chat");
            helper.assertTrue(display.shouldShowToast(), gate.advancement() + " should show a toast");
            parent = gate.advancement();
        }
        helper.succeed();
    }

    // ---- Helpers ----

    /**
     * Runs the body with the world's Knowledge set to {@code knowledge} and then every gate closed and unlatched, then
     * puts back both. Gates are restored last: restoring Knowledge can latch and open gates again.
     */
    private static void withClosedGates(GameTestHelper helper, List<ItemStack> knowledge, Runnable body) {
        MinecraftServer server = helper.getLevel().getServer();
        CompoundTag gates = DimensionGates.saveState(server);
        try {
            GameTests.withKnowledge(server, knowledge, () -> {
                DimensionGates.loadState(server, new CompoundTag());
                body.run();
            });
        } finally {
            DimensionGates.loadState(server, gates);
        }
    }

    private static List<ItemStack> stacks(List<Item> items) {
        return items.stream().map(ItemStack::new).toList();
    }

    private static void assertClosed(GameTestHelper helper, net.minecraft.resources.ResourceKey<Level> dimension) {
        helper.assertFalse(DimensionGates.isOpen(helper.getLevel().getServer(), dimension), dimension.location() + "'s gate should be closed");
    }

    private static AdvancementHolder holder(GameTestHelper helper, ResourceLocation id) {
        AdvancementHolder holder = helper.getLevel().getServer().getAdvancements().get(id);
        helper.assertTrue(holder != null, "Advancement " + id + " should be loaded");
        return holder;
    }

    private static AdvancementProgress progress(GameTestHelper helper, ServerPlayer player, ResourceLocation id) {
        return player.getAdvancements().getOrStartProgress(holder(helper, id));
    }

    /** Two of the End's three criteria done, in requirement order, and the advancement not done. */
    private static void assertEndAtTwoOfThree(GameTestHelper helper, ServerPlayer player) {
        AdvancementProgress end = progress(helper, player, DimensionGates.END.advancement());
        List<Item> items = DimensionGates.END.requirements();
        long done = items.stream().filter(item -> end.getCriterion(DimensionGate.criterion(item)).isDone()).count();
        helper.assertTrue(done == 2 && !end.isDone(),
                "With the Nether closed, " + player.getScoreboardName() + "'s End advancement should be at 2/3, got " + end);
    }

    private static String key(Component message) {
        return message.getContents() instanceof TranslatableContents t ? t.getKey() : "";
    }

    private static long count(List<Component> messages, DimensionGate gate, String kind) {
        String key = DimensionGates.announcementKey(gate, kind);
        return messages.stream().filter(m -> key(m).equals(key)).count();
    }
}
