package io.github.vexedpanda.mcincremental.prestige.network;

import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import io.github.vexedpanda.mcincremental.prestige.controller.Prestige;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * Client to server: the player clicked Cancel on the Candidate selection screen. Like choosing, any player may cancel,
 * with no permission check; the server does what {@code /prestige cancel} does, so a click once nothing is offered
 * (already chosen or cancelled) does nothing.
 */
public record CancelPrestigePayload() implements CustomPacketPayload {
    public static final CancelPrestigePayload INSTANCE = new CancelPrestigePayload();
    public static final Type<CancelPrestigePayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(McIncrementalPrestige.MODID, "cancel_prestige"));
    public static final StreamCodec<ByteBuf, CancelPrestigePayload> STREAM_CODEC = StreamCodec.unit(INSTANCE);

    /** The server's handler, on the main thread. */
    public static void handle(CancelPrestigePayload payload, IPayloadContext context) {
        if (!(context.player() instanceof ServerPlayer player)) return;
        if (Prestige.cancel(player.getServer())) {
            McIncrementalPrestige.LOGGER.info("{} cancelled the Prestige on the selection screen", player.getScoreboardName());
        }
    }

    @Override
    public Type<CancelPrestigePayload> type() {
        return TYPE;
    }
}
