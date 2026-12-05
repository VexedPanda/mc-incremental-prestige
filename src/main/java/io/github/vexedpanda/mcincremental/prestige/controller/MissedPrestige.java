package io.github.vexedpanda.mcincremental.prestige.controller;

import com.mojang.serialization.Codec;

import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import io.github.vexedpanda.mcincremental.prestige.network.CandidateNetwork;
import io.github.vexedpanda.mcincremental.prestige.run.RunArea;
import io.github.vexedpanda.mcincremental.prestige.run.RunAreas;
import io.github.vexedpanda.mcincremental.prestige.run.StartingItems;
import io.github.vexedpanda.mcincremental.prestige.sweep.EmcCredit;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.TickTask;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

/**
 * A Prestige only reaches the players online. Every player remembers the last Run they took part in; one who joins
 * having missed a Prestige catches up as if they had been there: their ender chest is credited to the world's EMC
 * balance at full value and emptied, they keep their inventory (uncredited), are topped up with any starting items
 * they lack and are moved into the current Run area, in its Run dimension. A player joining for the first time
 * during a Run outside the Overworld is moved into it too. A Prestige counts as missed once its choice has started the next
 * Run; one only offered (or cancelled) is not. Server thread only.
 */
@EventBusSubscriber(modid = McIncrementalPrestige.MODID)
public final class MissedPrestige {
    private static final DeferredRegister<AttachmentType<?>> ATTACHMENTS =
            DeferredRegister.create(NeoForgeRegistries.ATTACHMENT_TYPES, McIncrementalPrestige.MODID);

    /**
     * The {@link RunAreas#runNumber Run number} of the last Run the player took part in. Saved with the player and
     * kept through death. Absent for a player who has never joined.
     */
    private static final DeferredHolder<AttachmentType<?>, AttachmentType<Integer>> LAST_RUN = ATTACHMENTS.register(
            "last_run", () -> AttachmentType.builder(() -> 0).serialize(Codec.INT).copyOnDeath().build());

    private MissedPrestige() {}

    public static void register(IEventBus modEventBus) {
        ATTACHMENTS.register(modEventBus);
    }

    /** Records that the player is taking part in the world's current Run. */
    static void joinCurrentRun(ServerPlayer player) {
        player.setData(LAST_RUN, RunAreas.runNumber(player.getServer()));
    }

    /**
     * On join, before the starting-items top-up: a player who missed a Prestige catches up; a player joining for the
     * first time joins the current Run as they are. While Candidate areas are offered, they are then also shown the
     * candidates ({@link #showCandidates}).
     */
    @SubscribeEvent(priority = EventPriority.HIGH)
    static void onPlayerJoin(EntityJoinLevelEvent event) {
        if (event.getLevel().isClientSide() || !(event.getEntity() instanceof ServerPlayer player)
                || player instanceof FakePlayer) return;
        var server = player.getServer();
        RunArea area = RunAreas.current(server).orElse(null);
        if (area == null) return;
        if (player.hasData(LAST_RUN) && player.getData(LAST_RUN) < RunAreas.runNumber(server)) {
            catchUp(player, area);
        } else if (!player.hasData(LAST_RUN) && !player.level().dimension().equals(area.dimension())) {
            // A first join lands at the overworld's world spawn, which is in the Run area only for an Overworld Run.
            moveNextTick(player, area);
        }
        joinCurrentRun(player);
        if (CandidateAreas.isOffered(server)) showCandidates(player);
    }

    /**
     * A player joining while Candidate areas are offered (already caught up on any earlier Prestige they missed) is
     * shown the candidates, in chat and on the Candidate selection screen, and held still like everyone else ({@link
     * ChoosingFreeze}). Nothing of theirs is converted yet: the choice converts their ender chest with everyone
     * else's, if they are still online then (otherwise they catch up on their next join), and moves them.
     */
    private static void showCandidates(ServerPlayer player) {
        var server = player.getServer();
        // While the search runs, the candidates are listed in chat once it finishes, to everyone online then.
        if (!CandidateSearch.isSearching(server)) CandidateAreas.list(player);
        // The client is still loading the level while it is added: open its screen a tick later.
        server.tell(new TickTask(server.getTickCount() + 1, () -> {
            if (!player.isRemoved()) CandidateNetwork.send(player);
        }));
    }

    /** Moves a joining player into the Run area in another dimension: changing dimension while being added is unsafe. */
    private static void moveNextTick(ServerPlayer player, RunArea area) {
        var server = player.getServer();
        server.tell(new TickTask(server.getTickCount() + 1, () -> {
            if (player.isRemoved()) return;
            RunAreas.teleport(player, area);
            // Mid-choice, the freeze may already hold them where they joined: hold them here instead.
            ChoosingFreeze.forget(player);
        }));
    }

    private static void catchUp(ServerPlayer player, RunArea area) {
        EmcCredit credit = new EmcCredit();
        credit.addAndClear(player.getEnderChestInventory());
        credit.creditTo(player.getServer());
        StartingItems.topUp(player);
        if (player.level().dimension().equals(area.dimension())) {
            RunAreas.teleport(player, area);
            ChoosingFreeze.forget(player);
        } else {
            moveNextTick(player, area);
        }
        McIncrementalPrestige.LOGGER.info("{} missed a Prestige: credited {} and moved to the Run area around {}",
                player.getScoreboardName(), credit, area.centre());
    }
}
