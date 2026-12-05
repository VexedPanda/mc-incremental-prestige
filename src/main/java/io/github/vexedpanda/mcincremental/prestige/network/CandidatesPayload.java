package io.github.vexedpanda.mcincremental.prestige.network;

import java.util.ArrayList;
import java.util.List;

import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import io.github.vexedpanda.mcincremental.prestige.controller.CandidateArea;
import io.github.vexedpanda.mcincremental.prestige.controller.CandidateAreas;
import io.github.vexedpanda.mcincremental.prestige.controller.ClosedDimension;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.Level;

/**
 * Server to client: the Candidate areas on offer, one row per Run dimension in the server's numbering order, and the
 * Run dimensions whose Dimension gate is closed, each with its gate's items and whether each is known, for the
 * Candidate selection screen. Sent when candidates are offered or re-rolled, when a player joins mid-choice, when a
 * player's screen asks again ({@link RequestCandidatesPayload}) and, with no rows, at the choice or a cancel. No rows
 * means nothing is offered: the screen closes (and no closed dimensions are sent).
 */
public record CandidatesPayload(List<Row> rows, List<ClosedDimension> closed) implements CustomPacketPayload {
    /** One dimension's candidates, in order. */
    public record Row(ResourceKey<Level> dimension, List<CandidateArea> candidates) {
        public Row {
            candidates = List.copyOf(candidates);
        }

        static final StreamCodec<ByteBuf, Row> STREAM_CODEC = StreamCodec.composite(
                ResourceKey.streamCodec(Registries.DIMENSION), Row::dimension,
                ByteBufCodecs.fromCodec(CandidateArea.CODEC).apply(ByteBufCodecs.list()), Row::candidates,
                Row::new);
    }

    private static final StreamCodec<ByteBuf, ClosedDimension.Requirement> REQUIREMENT_CODEC = StreamCodec.composite(
            ResourceLocation.STREAM_CODEC, ClosedDimension.Requirement::item,
            ByteBufCodecs.BOOL, ClosedDimension.Requirement::known,
            ClosedDimension.Requirement::new);
    private static final StreamCodec<ByteBuf, ClosedDimension> CLOSED_CODEC = StreamCodec.composite(
            ResourceKey.streamCodec(Registries.DIMENSION), ClosedDimension::dimension,
            REQUIREMENT_CODEC.apply(ByteBufCodecs.list()), ClosedDimension::requirements,
            ClosedDimension::new);

    public static final Type<CandidatesPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(McIncrementalPrestige.MODID, "candidates"));
    public static final StreamCodec<ByteBuf, CandidatesPayload> STREAM_CODEC = StreamCodec.composite(
            Row.STREAM_CODEC.apply(ByteBufCodecs.list()), CandidatesPayload::rows,
            CLOSED_CODEC.apply(ByteBufCodecs.list()), CandidatesPayload::closed,
            CandidatesPayload::new);

    public CandidatesPayload {
        rows = List.copyOf(rows);
        closed = List.copyOf(closed);
    }

    /** Candidates by dimension, with no closed dimensions. */
    public CandidatesPayload(List<Row> rows) {
        this(rows, List.of());
    }

    /** The candidates the world offers now, by dimension, and its closed dimensions; empty when no choice is pending. */
    public static CandidatesPayload offered(MinecraftServer server) {
        List<Row> rows = new ArrayList<>();
        CandidateAreas.offeredByDimension(server).forEach((dimension, candidates) -> rows.add(new Row(dimension, candidates)));
        return new CandidatesPayload(rows, rows.isEmpty() ? List.of() : CandidateAreas.closedDimensions(server));
    }

    /** Every candidate, numbered from 1 through the rows in order, as {@code /prestige choose} numbers them. */
    public List<CandidateArea> numbered() {
        return rows.stream().flatMap(row -> row.candidates().stream()).toList();
    }

    @Override
    public Type<CandidatesPayload> type() {
        return TYPE;
    }
}
