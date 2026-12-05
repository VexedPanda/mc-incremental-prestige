package io.github.vexedpanda.mcincremental.prestige.network;

import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import io.github.vexedpanda.mcincremental.prestige.controller.CandidateArea;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Server to client: the candidate search has found Candidate area {@code number} (from 1, through the rows in order,
 * as {@code /prestige choose} numbers them): the Candidate selection screen fills that slot. Numbers never move as
 * slots fill, and a slot is sent once it is settled, so a shown card never changes under the player.
 */
public record CandidateFoundPayload(int number, CandidateArea candidate) implements CustomPacketPayload {
    public static final Type<CandidateFoundPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(McIncrementalPrestige.MODID, "candidate_found"));
    public static final StreamCodec<ByteBuf, CandidateFoundPayload> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, CandidateFoundPayload::number,
            ByteBufCodecs.fromCodec(CandidateArea.CODEC), CandidateFoundPayload::candidate,
            CandidateFoundPayload::new);

    @Override
    public Type<CandidateFoundPayload> type() {
        return TYPE;
    }
}
