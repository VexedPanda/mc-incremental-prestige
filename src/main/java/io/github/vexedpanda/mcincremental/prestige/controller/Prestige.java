package io.github.vexedpanda.mcincremental.prestige.controller;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import io.github.vexedpanda.mcincremental.prestige.discovery.Discovery;
import io.github.vexedpanda.mcincremental.prestige.network.CandidateNetwork;
import io.github.vexedpanda.mcincremental.prestige.sweep.PrestigeSweep;
import io.github.vexedpanda.mcincremental.prestige.sweep.EmcCredit;
import io.github.vexedpanda.mcincremental.prestige.sweep.RunSnapshots;
import io.github.vexedpanda.mcincremental.prestige.run.RunArea;
import io.github.vexedpanda.mcincremental.prestige.run.RunAreas;
import io.github.vexedpanda.mcincremental.prestige.run.StartingItems;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.common.util.FakePlayer;

/**
 * The Prestige controller: ends the world's current Run, offers Candidate areas for the next one and starts it in the
 * chosen area (ADR-0001, ADR-0004, ADR-0008). Everything here is world-global: a Prestige affects every player in the
 * world, and any of them (or the console) chooses for all. Server thread only.
 */
public final class Prestige {
    private Prestige() {}

    /**
     * Runs a Prestige for the world, the first of its two steps: sweeps the current Run area into the world's EMC
     * balance, converts every player's ender chest into EMC (crediting what is known, then emptying those slots), then
     * offers {@link CandidateAreas#COUNT} Candidate areas for the next Run, previewed from their generated chunks,
     * holding every player still until one is chosen ({@link #choose}). Players keep their inventory (main, armour,
     * offhand, crafting grid, cursor and any open menu), uncredited. The sweep and the ender chests take only what the
     * world's Knowledge holds, so a {@linkplain Discovery#scan Discovery scan} runs first, catching what was made or
     * picked up since the last periodic scan; unknown things are left where they are. The balance only grows by what the
     * sweep and the ender chests credit.
     *
     * <p>While candidates are already offered, a Prestige only re-rolls them: the old area is already swept and the
     * ender chests already converted, so nothing is swept or converted again.
     *
     * @return the Candidate areas now offered
     */
    public static List<CandidateArea> run(MinecraftServer server) {
        if (CandidateAreas.isOffered(server)) {
            CandidateAreas.offerFresh(server);
            McIncrementalPrestige.LOGGER.info("Prestige: re-rolled the Candidate areas");
            return CandidateAreas.offered(server);
        }
        long start = System.nanoTime();
        Discovery.scan(server);
        EmcCredit credit = PrestigeSweep.sweep(server);
        long sweptAt = System.nanoTime();
        for (ServerPlayer player : players(server)) {
            // Owner decisions: ender chests are converted (#30), unknown items in them stay (the sweep's credit is
            // learned-only); inventories are kept (superseding #57's conversion).
            credit.addAndClear(player.getEnderChestInventory());
            CandidateAreas.markConverted(server, player.getUUID());
        }
        credit.creditTo(server);
        McIncrementalPrestige.LOGGER.info("Prestige: sweep and ender chests credited {} in {} ms", credit, (sweptAt - start) / 1_000_000);
        CandidateAreas.offerFresh(server);
        return CandidateAreas.offered(server);
    }

    /**
     * The second step of a Prestige: starts the Run in Candidate area {@code number} (from 1) for everyone, with the
     * usual Run start (border, world spawn, Run snapshot, starting items, teleport), and closes every player's Candidate
     * selection screen. The command and the screen both choose through here. The first choice wins: with no
     * candidates offered (none yet, or already chosen) it does nothing.
     *
     * @return the new Run area, or empty if nothing was chosen
     */
    public static Optional<RunArea> choose(MinecraftServer server, int number) {
        Optional<RunArea> chosen = CandidateAreas.take(server, number);
        chosen.ifPresent(area -> {
            List<ServerPlayer> players = players(server);
            for (ServerPlayer player : players) StartingItems.topUp(player);
            startRun(server, area, players);
            // Nothing is offered any more: this closes every player's Candidate selection screen.
            for (ServerPlayer player : players) CandidateNetwork.send(player);
        });
        return chosen;
    }

    /**
     * Starts the world's first Run if it has none yet: a new Run area, picked as a candidate would be but with no
     * choice, and no sweep, ender chest conversion or starting items. Does nothing for a world that already has a Run.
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
     * the players there.
     */
    private static RunArea startRun(MinecraftServer server, RunArea area, List<ServerPlayer> players) {
        RunAreas.beginRun(server, area);
        long snapshotStart = System.nanoTime();
        RunSnapshots.take(server, area);
        McIncrementalPrestige.LOGGER.info("New Run area {} snapshotted in {} ms",
                area.centre(), (System.nanoTime() - snapshotStart) / 1_000_000);
        for (ServerPlayer player : players) {
            RunAreas.teleport(player, area);
            MissedPrestige.joinCurrentRun(player);
        }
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
