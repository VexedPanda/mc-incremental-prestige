package io.github.vexedpanda.mcincremental.prestige.network;

import org.jetbrains.annotations.Nullable;

import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import io.github.vexedpanda.mcincremental.prestige.client.ClientFluidEmc;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.OnDatapackSyncEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/**
 * The fluid tooltip channel: {@link FluidEmcPayload} to the client, which keeps the latest copy ({@link
 * ClientFluidEmc}) for the fluid EMC tooltips. Sent to a joining player and to everyone after a datapack reload (both
 * {@link OnDatapackSyncEvent}), and to everyone whenever the world's fluid Knowledge changes ({@link #broadcast}, from
 * {@code WorldEmc.learnFluid}/{@code forgetFluid}). Server thread only, apart from registration.
 */
@EventBusSubscriber(modid = McIncrementalPrestige.MODID, bus = EventBusSubscriber.Bus.MOD)
public final class FluidEmcNetwork {
    private static final String VERSION = "1";

    /** The payload {@link #broadcast} last built, whether or not anyone had the channel; for GameTests. */
    @Nullable
    private static volatile FluidEmcPayload lastBroadcast;

    private FluidEmcNetwork() {}

    @SubscribeEvent
    static void register(RegisterPayloadHandlersEvent event) {
        event.registrar(VERSION)
                // A lambda body, not a method reference, so a dedicated server never loads the client class.
                .playToClient(FluidEmcPayload.TYPE, FluidEmcPayload.STREAM_CODEC,
                        (payload, context) -> ClientFluidEmc.handle(payload));
    }

    /** Sends every online player the world's fluid Knowledge and fluid values now. */
    public static void broadcast(MinecraftServer server) {
        FluidEmcPayload payload = FluidEmcPayload.of(server);
        lastBroadcast = payload;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) send(player, payload);
    }

    /** The payload {@link #broadcast} last built (null before the first), for GameTests: their players have no channel. */
    @Nullable
    public static FluidEmcPayload lastBroadcast() {
        return lastBroadcast;
    }

    /**
     * Skipped for a connection without this mod's channel: a client without the mod, or a GameTest player. A memory
     * connection (singleplayer) is sent to as well: the client keeps its own copy.
     */
    private static void send(ServerPlayer player, FluidEmcPayload payload) {
        if (player.connection != null && player.connection.hasChannel(FluidEmcPayload.TYPE)) {
            PacketDistributor.sendToPlayer(player, payload);
        }
    }

    @EventBusSubscriber(modid = McIncrementalPrestige.MODID)
    static final class Sync {
        private Sync() {}

        /**
         * A player joining, or a datapack reload ({@code /reload}). Lowest priority: ProjectE recomputes its EMC map,
         * which holds the fluid values derived from recipes, in its own handler of this event.
         */
        @SubscribeEvent(priority = EventPriority.LOWEST)
        static void onDatapackSync(OnDatapackSyncEvent event) {
            if (event.getPlayer() == null) {
                broadcast(event.getPlayerList().getServer());
            } else {
                send(event.getPlayer(), FluidEmcPayload.of(event.getPlayerList().getServer()));
            }
        }
    }
}
