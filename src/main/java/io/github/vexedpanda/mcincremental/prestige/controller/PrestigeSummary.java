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

    /**
     * {@link Prestige#offer}: the candidate search starts (or a parked one resumes), and every player's selection screen
     * opens on it ({@link #sendChanges}). The candidates are listed in chat once the search has found them all ({@link
     * #announce}). @return the candidates shown so far
     */
    public static List<CandidateArea> offerAndAnnounce(MinecraftServer server) {
        return Prestige.offer(server);
    }

    /** The candidate search has finished: lists the candidates in every player's chat and shows them on their screens. */
    static void announce(MinecraftServer server) {
        for (ServerPlayer player : Prestige.players(server)) {
            CandidateAreas.list(player);
            CandidateNetwork.send(player);
        }
    }

    /**
     * The candidates players can choose changed, from {@code before} to {@code after} (numbered slots, null where
     * unfilled): every player's screen is updated. A new set of rows opens or replaces the screen.
     */
    static void sendChanges(MinecraftServer server, List<CandidateArea> before, List<CandidateArea> after, boolean rowsChanged) {
        if (!rowsChanged && before.equals(after)) return;
        boolean onlyAdded = !rowsChanged;
        for (int i = 0; onlyAdded && i < before.size(); i++) {
            if (before.get(i) != null && !before.get(i).equals(after.get(i))) onlyAdded = false;
        }
        SearchProgress progress = CandidateSearch.progress(server);
        for (ServerPlayer player : Prestige.players(server)) {
            if (!onlyAdded) {
                CandidateNetwork.send(player);
                continue;
            }
            for (int i = 0; i < after.size(); i++) {
                if (after.get(i) != null && before.get(i) == null) CandidateNetwork.sendFound(player, i + 1, after.get(i));
            }
            CandidateNetwork.sendProgress(player, progress);
        }
    }

    /** The candidate search's progress to every player's screen. */
    static void sendProgress(MinecraftServer server) {
        SearchProgress progress = CandidateSearch.progress(server);
        for (ServerPlayer player : Prestige.players(server)) CandidateNetwork.sendProgress(player, progress);
    }

    /** Tells the player what a Prestige gave: the world's balance went from {@code before} to {@code after}. */
    static void sendSummary(ServerPlayer player, BigInteger before, BigInteger after) {
        player.sendSystemMessage(Component.translatable(SUMMARY_KEY, after.subtract(before).toString(), after.toString()));
    }
}
