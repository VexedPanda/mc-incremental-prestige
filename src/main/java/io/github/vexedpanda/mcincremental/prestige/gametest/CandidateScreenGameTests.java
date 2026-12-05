package io.github.vexedpanda.mcincremental.prestige.gametest;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import io.github.vexedpanda.mcincremental.prestige.controller.CandidateArea;
import io.github.vexedpanda.mcincremental.prestige.controller.CandidateAreas;
import io.github.vexedpanda.mcincremental.prestige.controller.ClosedDimension;
import io.github.vexedpanda.mcincremental.prestige.controller.SearchProgress;
import io.github.vexedpanda.mcincremental.prestige.emc.WorldEmc;
import io.github.vexedpanda.mcincremental.prestige.network.CancelPrestigePayload;
import io.github.vexedpanda.mcincremental.prestige.network.CandidateFoundPayload;
import io.github.vexedpanda.mcincremental.prestige.network.CandidatesPayload;
import io.github.vexedpanda.mcincremental.prestige.network.SearchProgressPayload;
import io.github.vexedpanda.mcincremental.prestige.network.ChooseCandidatePayload;
import io.github.vexedpanda.mcincremental.prestige.preview.CandidatePreview;
import io.github.vexedpanda.mcincremental.prestige.preview.OreVein;
import io.github.vexedpanda.mcincremental.prestige.run.RunArea;
import io.github.vexedpanda.mcincremental.prestige.run.RunAreas;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.handling.ServerPayloadContext;

/**
 * The Candidate selection screen's network side (#78). The screen itself holds no game logic and has no automated
 * test (see the pack README's "What to try"); these check what it relies on: the candidates payload survives the
 * wire with its dimension rows intact, a choice sent from the screen starts the Run like {@code /prestige choose}, and
 * a cancel sent from it withdraws the candidates like {@code /prestige cancel}.
 */
@GameTestHolder(McIncrementalPrestige.MODID)
@PrefixGameTestTemplate(false)
public class CandidateScreenGameTests {
    @GameTest(template = GameTests.EMPTY_TEMPLATE)
    public static void theCandidatesPayloadRoundTripsWithItsRowsByDimension(GameTestHelper helper) {
        // Two rows, the Nether first, so a decode that regroups or reorders the dimensions is caught.
        CandidateArea fortress = new CandidateArea(new RunArea(new ChunkPos(-40, 12), 1), new CandidatePreview(
                Optional.of(id("minecraft", "nether_wastes")), List.of(), List.of(), List.of(id("minecraft", "fortress"))));
        CandidateArea magnetite = new CandidateArea(new RunArea(new ChunkPos(64, -128), 1), new CandidatePreview(
                Optional.of(id("minecraft", "plains")),
                List.of(new OreVein(id("gtceu", "magnetite"), List.of(id("gtceu", "gold"), id("gtceu", "magnetite")))),
                List.of(id("gtceu", "cassiterite"), id("gtceu", "gold"), id("gtceu", "magnetite")),
                List.of(id("minecraft", "mineshaft"), id("minecraft", "village_plains")),
                List.of(id("gtceu", "gold")))); // gold marked new (#79)
        CandidateArea unreadable = new CandidateArea(new RunArea(new ChunkPos(128, 0), 2), CandidatePreview.biomeOnly(Optional.empty()));
        CandidatesPayload sent = new CandidatesPayload(List.of(
                CandidatesPayload.Row.of(Level.NETHER, List.of(fortress)),
                CandidatesPayload.Row.of(Level.OVERWORLD, List.of(magnetite, unreadable))));

        CandidatesPayload received = roundTrip(helper, sent);

        helper.assertTrue(received.equals(sent), "The payload should decode to what was sent, " + sent + ", got " + received);
        helper.assertTrue(received.rows().stream().map(CandidatesPayload.Row::dimension).toList().equals(List.of(Level.NETHER, Level.OVERWORLD)),
                "The rows should keep their dimensions and order, got " + received.rows());
        helper.assertTrue(received.numbered().equals(List.of(Optional.of(fortress), Optional.of(magnetite), Optional.of(unreadable))),
                "Candidates should be numbered through the rows in order, got " + received.numbered());
        CandidatesPayload none = roundTrip(helper, new CandidatesPayload(List.of()));
        helper.assertTrue(none.rows().isEmpty(), "An empty payload (nothing offered) should stay empty, got " + none);
        helper.succeed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE)
    public static void theCandidatesPayloadRoundTripsWithAClosedDimensionAndItsRequirements(GameTestHelper helper) {
        // An open Nether row with a fortress candidate, and the End closed with one of its three items latched.
        CandidateArea fortress = new CandidateArea(new RunArea(Level.NETHER, new ChunkPos(-42, 12), 1), new CandidatePreview(
                Optional.of(id("minecraft", "soul_sand_valley")), List.of(), List.of(), List.of(id("minecraft", "fortress"))));
        ClosedDimension end = new ClosedDimension(Level.END, List.of(
                new ClosedDimension.Requirement(id("minecraft", "ender_eye"), false),
                new ClosedDimension.Requirement(id("minecraft", "blaze_powder"), true),
                new ClosedDimension.Requirement(id("minecraft", "ender_pearl"), false)));
        CandidatesPayload sent = new CandidatesPayload(List.of(CandidatesPayload.Row.of(Level.NETHER, List.of(fortress))),
                List.of(end));

        CandidatesPayload received = roundTrip(helper, sent);

        helper.assertTrue(received.equals(sent), "The payload should decode to what was sent, " + sent + ", got " + received);
        helper.assertTrue(received.numbered().getFirst().orElseThrow().area().dimension().equals(Level.NETHER),
                "A candidate should keep its Run dimension, got " + received.numbered());
        helper.assertTrue(received.closed().equals(List.of(end)),
                "The closed End should keep its requirements, in order, with blaze powder alone known, got " + received.closed());
        helper.assertTrue(received.numbered().equals(List.of(Optional.of(fortress))), "A closed dimension offers no candidate to number");
        helper.succeed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE)
    public static void theCandidatesPayloadRoundTripsWithAllThreeRunDimensionsOpen(GameTestHelper helper) {
        // Every gate open (spec 2 slice 3): three rows of 3, numbered 1-3, 4-6 and 7-9, and nothing closed.
        List<CandidatesPayload.Row> rows = new ArrayList<>();
        List<CandidateArea> all = new ArrayList<>();
        for (var dimension : List.of(Level.OVERWORLD, Level.NETHER, Level.END)) {
            List<CandidateArea> row = new ArrayList<>();
            for (int i = 0; i < 3; i++) {
                List<ResourceLocation> structures = dimension.equals(Level.END) && i == 0 ? List.of(id("minecraft", "end_city")) : List.of();
                row.add(new CandidateArea(new RunArea(dimension, new ChunkPos(100 + 9 * i, -60), 1), new CandidatePreview(
                        Optional.of(id("minecraft", dimension.equals(Level.END) ? "end_highlands" : "plains")), List.of(), List.of(), structures)));
            }
            rows.add(CandidatesPayload.Row.of(dimension, row));
            all.addAll(row);
        }
        CandidatesPayload sent = new CandidatesPayload(rows);

        CandidatesPayload received = roundTrip(helper, sent);

        helper.assertTrue(received.equals(sent), "The payload should decode to what was sent, " + sent + ", got " + received);
        helper.assertTrue(received.rows().stream().map(CandidatesPayload.Row::dimension).toList().equals(List.of(Level.OVERWORLD, Level.NETHER, Level.END)),
                "The rows should be the Overworld, the Nether and the End, got " + received.rows());
        helper.assertTrue(received.numbered().size() == 9 && received.numbered().get(6).equals(Optional.of(all.get(6)))
                        && received.numbered().get(6).orElseThrow().area().dimension().equals(Level.END)
                        && received.numbered().get(6).orElseThrow().preview().structures().contains(id("minecraft", "end_city")),
                "Candidate 7 should be the End's first, with its end city, got " + received.numbered());
        helper.assertTrue(received.closed().isEmpty(), "With every gate open, nothing should be closed, got " + received.closed());
        helper.succeed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE)
    public static void theCandidatesPayloadRoundTripsMidSearchWithEmptySlotsAndProgress(GameTestHelper helper) {
        CandidateArea plains = new CandidateArea(new RunArea(new ChunkPos(9, 3), 1), CandidatePreview.biomeOnly(Optional.of(id("minecraft", "plains"))));
        CandidateArea wastes = new CandidateArea(new RunArea(Level.NETHER, new ChunkPos(-3, 6), 1),
                CandidatePreview.biomeOnly(Optional.of(id("minecraft", "nether_wastes"))));
        SearchProgress progress = new SearchProgress(true, 0.25f, List.of(
                new SearchProgress.DimensionStatus(Level.OVERWORLD, 4, false),
                new SearchProgress.DimensionStatus(Level.NETHER, 3, true)));
        // Overworld slot 2 found, the Nether's slots 1 and 3 (numbers 4 and 6).
        CandidatesPayload sent = new CandidatesPayload(List.of(
                new CandidatesPayload.Row(Level.OVERWORLD, List.of(Optional.empty(), Optional.of(plains), Optional.empty())),
                new CandidatesPayload.Row(Level.NETHER, List.of(Optional.of(wastes), Optional.empty(), Optional.of(wastes)))),
                List.of(), progress);

        CandidatesPayload received = roundTrip(helper, sent);

        helper.assertTrue(received.equals(sent), "The payload should decode to what was sent, " + sent + ", got " + received);
        helper.assertTrue(received.numbered().size() == 6 && received.numbered().get(1).equals(Optional.of(plains))
                        && received.numbered().get(3).equals(Optional.of(wastes)) && received.numbered().get(4).isEmpty(),
                "Empty slots should keep every number in place, got " + received.numbered());
        helper.assertTrue(received.progress().equals(progress), "The progress should round-trip, got " + received.progress());
        helper.succeed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE)
    public static void theSearchProgressAndCandidateFoundPayloadsRoundTripAndFillTheirSlot(GameTestHelper helper) {
        SearchProgress progress = new SearchProgress(true, 0.5f, List.of(new SearchProgress.DimensionStatus(Level.NETHER, 7, false)));
        SearchProgressPayload progressReceived = roundTrip(helper, new SearchProgressPayload(progress), SearchProgressPayload.STREAM_CODEC);
        helper.assertTrue(progressReceived.progress().equals(progress), "The progress should round-trip, got " + progressReceived);

        CandidateArea found = new CandidateArea(new RunArea(Level.NETHER, new ChunkPos(12, -9), 1), new CandidatePreview(
                Optional.of(id("minecraft", "crimson_forest")), List.of(), List.of(), List.of(id("minecraft", "fortress"))));
        CandidateFoundPayload foundReceived = roundTrip(helper, new CandidateFoundPayload(5, found), CandidateFoundPayload.STREAM_CODEC);
        helper.assertTrue(foundReceived.equals(new CandidateFoundPayload(5, found)), "The found candidate should round-trip, got " + foundReceived);

        // Number 5 is the Nether's second slot: the screen's payload fills exactly that one.
        CandidatesPayload screen = new CandidatesPayload(List.of(
                new CandidatesPayload.Row(Level.OVERWORLD, List.of(Optional.empty(), Optional.empty(), Optional.empty())),
                new CandidatesPayload.Row(Level.NETHER, List.of(Optional.empty(), Optional.empty(), Optional.empty()))));
        CandidatesPayload filled = screen.withCandidate(foundReceived.number(), foundReceived.candidate());
        helper.assertTrue(filled.rows().get(1).slots().get(1).equals(Optional.of(found))
                        && filled.numbered().stream().filter(Optional::isPresent).count() == 1,
                "Candidate 5 should fill the Nether's second slot alone, got " + filled.numbered());
        helper.succeed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "candidate_screen_choose", timeoutTicks = 400)
    public static void aChoiceSentFromTheScreenStartsTheRunLikeTheCommand(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        PrestigeGameTests.withWorldRestored(helper, () -> {
            ServerPlayer player = GameTests.joinedPlayer(helper, "clicker");
            try {
                int runs = RunAreas.runNumber(server);
                PrestigeGameTests.runPrestigeCommand(helper);
                helper.assertTrue(CandidatesPayload.offered(server).numbered().equals(CandidateAreas.offeredSlots(server)),
                        "The payload should carry the candidates on offer, in their numbering");
                RunArea second = CandidateAreas.offered(server).get(1).area();

                receive(player, new ChooseCandidatePayload(2));

                helper.assertTrue(RunAreas.current(server).equals(Optional.of(second)),
                        "The Run should start in candidate 2's area " + second + ", got " + RunAreas.current(server));
                helper.assertTrue(RunAreas.runNumber(server) == runs + 1, "Exactly one Run should start");
                helper.assertTrue(second.contains(player.blockPosition()),
                        "The player at " + player.blockPosition() + " should be in the chosen area " + second);
                helper.assertTrue(CandidateAreas.offered(server).isEmpty(), "No candidates should be offered once chosen");

                receive(player, new ChooseCandidatePayload(1));
                helper.assertTrue(RunAreas.runNumber(server) == runs + 1, "A later choice from a screen should be ignored");
            } finally {
                player.discard();
            }
        });
        helper.succeed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "candidate_screen_cancel", timeoutTicks = 400)
    public static void aCancelSentFromTheScreenWithdrawsTheCandidatesLikeTheCommand(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        PrestigeGameTests.withWorldRestored(helper, () -> {
            ServerPlayer player = GameTests.joinedPlayer(helper, "quitter");
            try {
                int runs = RunAreas.runNumber(server);
                Optional<RunArea> area = RunAreas.current(server);
                BigInteger balance = WorldEmc.balance(server);
                PrestigeGameTests.runPrestigeCommand(helper);

                receive(player, CancelPrestigePayload.INSTANCE);

                helper.assertTrue(CandidateAreas.offered(server).isEmpty(), "A cancel from a screen should withdraw the candidates");
                helper.assertTrue(RunAreas.runNumber(server) == runs && RunAreas.current(server).equals(area),
                        "A cancel should start no Run");
                helper.assertTrue(WorldEmc.balance(server).equals(balance), "A cancel should credit nothing");

                receive(player, CancelPrestigePayload.INSTANCE);
                receive(player, new ChooseCandidatePayload(1));
                helper.assertTrue(RunAreas.runNumber(server) == runs, "Once cancelled, a choice from a screen should be ignored");
            } finally {
                player.discard();
            }
        });
        helper.succeed();
    }

    /** Delivers a cancel payload from {@code player} to the server's handler, as {@link #receive(ServerPlayer, ChooseCandidatePayload)}. */
    private static void receive(ServerPlayer player, CancelPrestigePayload payload) {
        RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), player.registryAccess());
        try {
            CancelPrestigePayload.STREAM_CODEC.encode(buf, payload);
            CancelPrestigePayload decoded = CancelPrestigePayload.STREAM_CODEC.decode(buf);
            CancelPrestigePayload.handle(decoded, new ServerPayloadContext(player.connection, CancelPrestigePayload.TYPE.id()));
        } finally {
            buf.release();
        }
    }

    /** Encodes then decodes {@code payload} with its stream codec, as the network does. */
    private static CandidatesPayload roundTrip(GameTestHelper helper, CandidatesPayload payload) {
        RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), helper.getLevel().registryAccess());
        try {
            CandidatesPayload.STREAM_CODEC.encode(buf, payload);
            CandidatesPayload decoded = CandidatesPayload.STREAM_CODEC.decode(buf);
            helper.assertTrue(buf.readableBytes() == 0, "The decode should read the whole payload");
            return decoded;
        } finally {
            buf.release();
        }
    }

    /** Encodes then decodes {@code payload} with {@code codec}, as the network does. */
    private static <T> T roundTrip(GameTestHelper helper, T payload, StreamCodec<ByteBuf, T> codec) {
        RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), helper.getLevel().registryAccess());
        try {
            codec.encode(buf, payload);
            T decoded = codec.decode(buf);
            helper.assertTrue(buf.readableBytes() == 0, "The decode should read the whole payload");
            return decoded;
        } finally {
            buf.release();
        }
    }

    /**
     * Delivers a choose payload from {@code player} to the server's handler: through its stream codec, then the handler
     * NeoForge calls with the player's connection. GameTest players never negotiated channels, so this skips only
     * NeoForge's channel check.
     */
    private static void receive(ServerPlayer player, ChooseCandidatePayload payload) {
        RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), player.registryAccess());
        try {
            ChooseCandidatePayload.STREAM_CODEC.encode(buf, payload);
            ChooseCandidatePayload decoded = ChooseCandidatePayload.STREAM_CODEC.decode(buf);
            ChooseCandidatePayload.handle(decoded, new ServerPayloadContext(player.connection, ChooseCandidatePayload.TYPE.id()));
        } finally {
            buf.release();
        }
    }

    private static ResourceLocation id(String namespace, String path) {
        return ResourceLocation.fromNamespaceAndPath(namespace, path);
    }
}
