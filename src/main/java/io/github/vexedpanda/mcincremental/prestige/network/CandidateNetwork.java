package io.github.vexedpanda.mcincremental.prestige.network;

import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import io.github.vexedpanda.mcincremental.prestige.client.ClientCandidates;
import io.github.vexedpanda.mcincremental.prestige.controller.CandidateArea;
import io.github.vexedpanda.mcincremental.prestige.controller.SearchProgress;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/**
 * The Candidate selection screen's network channel: {@link CandidatesPayload}, {@link CandidateFoundPayload} and
 * {@link SearchProgressPayload} to the client, {@link
 * ChooseCandidatePayload}, {@link CancelPrestigePayload} and {@link RequestCandidatesPayload} to the server. The server decides everything; the
 * client only shows what it is sent and reports clicks. Server thread only, apart from registration.
 */
@EventBusSubscriber(modid = McIncrementalPrestige.MODID, bus = EventBusSubscriber.Bus.MOD)
public final class CandidateNetwork {
    /**
     * "2" added {@link CancelPrestigePayload}; "3" added closed Run dimensions to {@link CandidatesPayload}; "4" the
     * candidate search: slots and progress in {@link CandidatesPayload}, {@link CandidateFoundPayload} and {@link
     * SearchProgressPayload}.
     */
    private static final String VERSION = "4";

    private CandidateNetwork() {}

    @SubscribeEvent
    static void register(RegisterPayloadHandlersEvent event) {
        event.registrar(VERSION)
                // A lambda body, not a method reference, so a dedicated server never loads the client class.
                .playToClient(CandidatesPayload.TYPE, CandidatesPayload.STREAM_CODEC,
                        (payload, context) -> ClientCandidates.handle(payload))
                .playToClient(CandidateFoundPayload.TYPE, CandidateFoundPayload.STREAM_CODEC,
                        (payload, context) -> ClientCandidates.handleFound(payload))
                .playToClient(SearchProgressPayload.TYPE, SearchProgressPayload.STREAM_CODEC,
                        (payload, context) -> ClientCandidates.handleProgress(payload))
                .playToServer(ChooseCandidatePayload.TYPE, ChooseCandidatePayload.STREAM_CODEC, ChooseCandidatePayload::handle)
                .playToServer(CancelPrestigePayload.TYPE, CancelPrestigePayload.STREAM_CODEC, CancelPrestigePayload::handle)
                .playToServer(RequestCandidatesPayload.TYPE, RequestCandidatesPayload.STREAM_CODEC, RequestCandidatesPayload::handle);
    }

    /**
     * Sends the player the candidates on offer now (no rows if none, which closes their screen). Skipped for a
     * connection without this mod's channel: a client without the mod, or a GameTest player.
     */
    public static void send(ServerPlayer player) {
        if (hasChannel(player)) PacketDistributor.sendToPlayer(player, CandidatesPayload.offered(player.getServer()));
    }

    /** Sends the player a candidate the search has found, by number, and the search's progress. */
    public static void sendFound(ServerPlayer player, int number, CandidateArea candidate) {
        if (hasChannel(player)) PacketDistributor.sendToPlayer(player, new CandidateFoundPayload(number, candidate));
    }

    /** Sends the player the candidate search's progress. */
    public static void sendProgress(ServerPlayer player, SearchProgress progress) {
        if (hasChannel(player)) PacketDistributor.sendToPlayer(player, new SearchProgressPayload(progress));
    }

    private static boolean hasChannel(ServerPlayer player) {
        return player.connection != null && player.connection.hasChannel(CandidatesPayload.TYPE);
    }
}
