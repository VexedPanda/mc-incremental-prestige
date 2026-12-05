package io.github.vexedpanda.mcincremental.prestige.gate;

import java.util.ArrayList;
import java.util.List;

import javax.annotation.Nullable;

import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import io.github.vexedpanda.mcincremental.prestige.run.RunAreas;
import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

/**
 * The Prestige advancement tab ({@code data/mcincremental_prestige/advancement/prestige/}): "A Fresh Start" (the
 * world's first Run), then each {@linkplain DimensionGates Dimension gate}. Every criterion is {@code
 * minecraft:impossible} and awarded from code, to every player, since Knowledge and Runs are world-wide (ADR-0004):
 * to those online when it happens, and to everyone else when they log in. Server thread only.
 */
@EventBusSubscriber(modid = McIncrementalPrestige.MODID)
public final class PrestigeAdvancements {
    /** "A Fresh Start", the tab's root, and its one criterion. */
    public static final ResourceLocation FRESH_START = id("root");
    public static final String FRESH_START_CRITERION = "first_run";

    private PrestigeAdvancements() {}

    static ResourceLocation id(String name) {
        return ResourceLocation.fromNamespaceAndPath(McIncrementalPrestige.MODID, "prestige/" + name);
    }

    /** Awards "A Fresh Start" to every player (a Run has just started). */
    public static void awardFreshStart(MinecraftServer server) {
        for (ServerPlayer player : players(server)) awardFreshStart(player);
    }

    private static void awardFreshStart(ServerPlayer player) {
        AdvancementHolder holder = holder(player.getServer(), FRESH_START);
        if (holder != null) player.getAdvancements().award(holder, FRESH_START_CRITERION);
    }

    /**
     * Awards a player everything the world has earned: "A Fresh Start" once it has had a Run, and every latched gate
     * requirement, telling them once about each gate whose advancement this completes. Run on login; idempotent.
     */
    public static void catchUp(ServerPlayer player) {
        if (RunAreas.runNumber(player.getServer()) > 0) awardFreshStart(player);
        DimensionGates.catchUp(player);
    }

    @SubscribeEvent
    static void onLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && !(player instanceof FakePlayer)) catchUp(player);
    }

    /**
     * The loaded advancement, looked up afresh each time (a resource reload replaces every holder); null, logged, if
     * it didn't load.
     */
    @Nullable
    static AdvancementHolder holder(MinecraftServer server, ResourceLocation id) {
        AdvancementHolder holder = server.getAdvancements().get(id);
        if (holder == null) McIncrementalPrestige.LOGGER.error("Prestige advancement {} isn't loaded", id);
        return holder;
    }

    /** Every player in any level, including GameTest players that aren't in the player list. */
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
