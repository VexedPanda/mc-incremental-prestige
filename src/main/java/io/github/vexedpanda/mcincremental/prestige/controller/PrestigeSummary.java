package io.github.vexedpanda.mcincremental.prestige.controller;

import java.math.BigInteger;
import java.util.List;

import io.github.vexedpanda.mcincremental.prestige.network.CandidateNetwork;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * What players are told about a Prestige: at the offer (or a re-roll), the Candidate areas, in chat and on the
 * Candidate selection screen; at the choice ({@link Prestige#choose}), the EMC gained (the world's balance after minus
 * before, which is what the Prestige sweep and the ender chests added) and the new balance. Server thread only.
 */
public final class PrestigeSummary {
    /** Chat message at the choice: the EMC gained, then the new balance. */
    public static final String SUMMARY_KEY = "mcincremental_prestige.prestige.summary";

    private PrestigeSummary() {}

    /** {@link Prestige#offer}, then the candidates to every player. @return the candidates offered */
    public static List<CandidateArea> offerAndAnnounce(MinecraftServer server) {
        List<CandidateArea> candidates = Prestige.offer(server);
        for (ServerPlayer player : Prestige.players(server)) {
            CandidateAreas.list(player);
            CandidateNetwork.send(player);
        }
        return candidates;
    }

    /** Tells the player what a Prestige gave: the world's balance went from {@code before} to {@code after}. */
    static void sendSummary(ServerPlayer player, BigInteger before, BigInteger after) {
        player.sendSystemMessage(Component.translatable(SUMMARY_KEY, after.subtract(before).toString(), after.toString()));
    }
}
