package io.github.vexedpanda.mcincremental.prestige.network;

import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import io.github.vexedpanda.mcincremental.prestige.controller.SearchProgress;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;

/**
 * Server to client: how far the candidate search has got ({@link SearchProgress}: the share of the budget used and a
 * status per dimension), for the progress bar and status lines of the Candidate selection screen. Sent every few ticks
 * during the foreground search and with every candidate found ({@link CandidateFoundPayload}).
 */
public record SearchProgressPayload(SearchProgress progress) implements CustomPacketPayload {
    private static final StreamCodec<ByteBuf, SearchProgress.DimensionStatus> STATUS_CODEC = StreamCodec.composite(
            ResourceKey.streamCodec(Registries.DIMENSION), SearchProgress.DimensionStatus::dimension,
            ByteBufCodecs.VAR_INT, SearchProgress.DimensionStatus::previewed,
            ByteBufCodecs.BOOL, SearchProgress.DimensionStatus::done,
            SearchProgress.DimensionStatus::new);
    /** {@link SearchProgress} on the wire; {@link CandidatesPayload} carries one too. */
    static final StreamCodec<ByteBuf, SearchProgress> PROGRESS_CODEC = StreamCodec.composite(
            ByteBufCodecs.BOOL, SearchProgress::searching,
            ByteBufCodecs.FLOAT, SearchProgress::budgetUsed,
            STATUS_CODEC.apply(ByteBufCodecs.list()), SearchProgress::dimensions,
            SearchProgress::new);

    public static final Type<SearchProgressPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(McIncrementalPrestige.MODID, "search_progress"));
    public static final StreamCodec<ByteBuf, SearchProgressPayload> STREAM_CODEC =
            PROGRESS_CODEC.map(SearchProgressPayload::new, SearchProgressPayload::progress);

    @Override
    public Type<SearchProgressPayload> type() {
        return TYPE;
    }
}
