package io.github.vexedpanda.mcincremental.prestige.controller;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import io.github.vexedpanda.mcincremental.prestige.gate.PrestigeAdvancements;
import io.github.vexedpanda.mcincremental.prestige.discovery.Discovery;
import io.github.vexedpanda.mcincremental.prestige.emc.WorldEmc;
import io.github.vexedpanda.mcincremental.prestige.network.CandidateNetwork;
import io.github.vexedpanda.mcincremental.prestige.sweep.PrestigeSweep;
import io.github.vexedpanda.mcincremental.prestige.sweep.EmcCredit;
import io.github.vexedpanda.mcincremental.prestige.sweep.RunSnapshots;
import io.github.vexedpanda.mcincremental.prestige.run.RunArea;
import io.github.vexedpanda.mcincremental.prestige.run.RunAreas;
import io.github.vexedpanda.mcincremental.prestige.run.StartingItems;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.common.util.FakePlayer;

/**
 * The Prestige controller: offers Candidate areas for the next Run; once one is chosen, ends the world's current Run
 * (the Prestige sweep) and starts the next in the chosen area (ADR-0001, ADR-0004, ADR-0008); or cancels the Prestige
 * before a choice. Everything here is world-global: a Prestige affects every player in the world, and any of them (or
 * the console) chooses or cancels for all. Server thread only.
 */
public final class Prestige {
    /** Chat message to every player when a Prestige is cancelled. */
    public static final String CANCELLED_KEY = McIncrementalPrestige.MODID + ".prestige.cancelled";

    private Prestige() {}

    /**
     * Starts a Prestige for the world, the first of its two steps: starts the candidate search ({@link
     * CandidateSearch}) for {@link CandidateAreas#COUNT} Candidate areas per open Run dimension, previewed from their
     * generated chunks, holding every player still until one is chosen ({@link #choose}) or the Prestige is cancelled
     * ({@link #cancel}). Nothing is swept, converted or credited yet: the old Run is left untouched until the choice.
     * After a cancel in the same Run it offers the same areas again, searching on where the background search left
     * off; while candidates are already offered, or still being searched for, it re-rolls them.
     *
     * @return the Candidate areas shown so far (all of them once the search has finished)
     */
    public static List<CandidateArea> offer(MinecraftServer server) {
        boolean reroll = CandidateAreas.isOffered(server);
        if (reroll) CandidateAreas.offerFresh(server);
        else CandidateAreas.offerParkedOrFresh(server);
        McIncrementalPrestige.LOGGER.info(reroll ? "Prestige: re-rolled the Candidate areas" : "Prestige: Candidate areas offered");
        return CandidateAreas.offered(server);
    }

    /**
     * The second step of a Prestige: ends the old Run and starts the next in Candidate area {@code number} (from 1) for
     * everyone. First a {@linkplain Discovery#scan Discovery scan}, catching what was made or picked up since the last
     * periodic scan; then the Prestige sweep of the old Run area and every online player's ender chest, into one credit
     * to the world's EMC balance. Both take only what the world's Knowledge holds; unknown things are left where they
     * are. Players keep their inventory (main, armour, offhand, crafting grid, cursor and any open menu), uncredited.
     * Then the usual Run start (starting items, border, world spawn, Run snapshot, teleport); every player's Candidate
     * selection screen closes and every player is told the EMC gained and the new balance. The command and the screen
     * both choose through here. The first choice wins: with no candidates offered (none yet, already chosen, or
     * cancelled) it does nothing.
     *
     * @return the new Run area, or empty if nothing was chosen
     */
    public static Optional<RunArea> choose(MinecraftServer server, int number) {
        // Taken first, so a second choice or a cancel handled while the sweep loads chunks finds nothing offered.
        Optional<RunArea> chosen = CandidateAreas.take(server, number);
        chosen.ifPresent(area -> {
            List<ServerPlayer> players = players(server);
            BigInteger before = WorldEmc.balance(server);
            sweepOldRun(server, players);
            BigInteger after = WorldEmc.balance(server);
            for (ServerPlayer player : players) StartingItems.topUp(player);
            startRun(server, area, players);
            for (ServerPlayer player : players) {
                // Nothing is offered any more: this closes the player's Candidate selection screen.
                CandidateNetwork.send(player);
                // Gained by the sweep; the balance is after the starting items bought back.
                PrestigeSummary.sendSummary(player, after.subtract(before), WorldEmc.balance(server));
            }
        });
        return chosen;
    }

    /**
     * After a Discovery scan, sweeps the old Run area and converts every player's ender chest into one credit (owner
     * decisions: ender chests are converted, #30, unknown items in them stay; inventories are kept, superseding #57's
     * conversion). Runs before the next Run starts, which replaces the current Run area and its snapshot.
     */
    private static void sweepOldRun(MinecraftServer server, List<ServerPlayer> players) {
        long start = System.nanoTime();
        Discovery.scan(server);
        EmcCredit credit = PrestigeSweep.sweep(server);
        for (ServerPlayer player : players) credit.addAndClear(player.getEnderChestInventory());
        credit.creditTo(server);
        McIncrementalPrestige.LOGGER.info("Prestige: scan, sweep and ender chests credited {} in {} ms", credit,
                (System.nanoTime() - start) / 1_000_000);
    }

    /**
     * Cancels the pending Prestige: withdraws the Candidate areas on offer, releases every player, closes every
     * player's Candidate selection screen and tells everyone in chat that the Run goes on. Nothing is swept or
     * converted before the choice, so there is nothing to undo. Like choosing, any player (from the screen) or the
     * console cancels for the whole world.
     *
     * @return whether a Prestige was cancelled; false, changing nothing, when no candidates are offered
     */
    public static boolean cancel(MinecraftServer server) {
        if (!CandidateAreas.isOffered(server)) return false;
        CandidateAreas.park(server);
        for (ServerPlayer player : players(server)) {
            // Nothing is offered any more: this closes the player's Candidate selection screen.
            CandidateNetwork.send(player);
            player.sendSystemMessage(Component.translatable(CANCELLED_KEY));
        }
        McIncrementalPrestige.LOGGER.info("Prestige: cancelled, the Run goes on");
        return true;
    }

    /**
     * Starts the world's first Run if it has none yet: a new Overworld Run area, picked as a candidate would be but with
     * no choice, and no sweep, ender chest conversion or starting items. Does nothing for a world that already has a Run.
     *
     * @return the first Run area, or empty if the world already had a Run
     */
    public static Optional<RunArea> startFirstRun(MinecraftServer server) {
        if (RunAreas.current(server).isPresent()) return Optional.empty();
        return Optional.of(startRun(server, RunAreas.candidates(server, 1).getFirst(), players(server)));
    }

    /**
     * Starts a new Run in {@code area}: the single place a Run begins, after a choice and for the world's first Run.
     * Makes it the current Run area (border and world spawn move to it), takes its Run start snapshot and teleports
     * the players there, in its Run dimension.
     */
    private static RunArea startRun(MinecraftServer server, RunArea area, List<ServerPlayer> players) {
        RunAreas.beginRun(server, area);
        long snapshotStart = System.nanoTime();
        RunSnapshots.take(server, area);
        McIncrementalPrestige.LOGGER.info("New Run area {} snapshotted in {} ms",
                area.centre(), (System.nanoTime() - snapshotStart) / 1_000_000);
        for (ServerPlayer player : players) {
            // Joined first: a teleport into another dimension adds the player to its level, which must not count as
            // joining after a missed Prestige.
            MissedPrestige.joinCurrentRun(player);
            RunAreas.teleport(player, area);
        }
        PrestigeAdvancements.awardFreshStart(server);
        return area;
    }

    /**
     * Every player in the world's levels. Not {@code PlayerList}: GameTest players are in a level but not the list,
     * and a real player is always in a level.
     */
    static List<ServerPlayer> players(MinecraftServer server) {
        List<ServerPlayer> players = new ArrayList<>();
        for (ServerLevel level : server.getAllLevels()) {
            for (ServerPlayer player : level.players()) {
                if (!(player instanceof FakePlayer) && !player.isRemoved()) players.add(player);
            }
        }
        return players;
    }
}
