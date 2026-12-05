package io.github.vexedpanda.mcincremental.prestige.network;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import io.github.vexedpanda.mcincremental.prestige.controller.CandidateArea;
import io.github.vexedpanda.mcincremental.prestige.controller.CandidateAreas;
import io.github.vexedpanda.mcincremental.prestige.controller.CandidateSearch;
import io.github.vexedpanda.mcincremental.prestige.controller.ClosedDimension;
import io.github.vexedpanda.mcincremental.prestige.controller.SearchProgress;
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
 * Server to client: the Candidate areas on offer, one row per Run dimension in the server's numbering order, each row
 * its slots (empty until the candidate search shows one), the Run dimensions whose Dimension gate is closed, each with
 * its gate's items and whether each is known, and the search's progress, for the Candidate selection screen. Sent when
 * a Prestige starts (every slot empty) or its rows change, when the search finishes, when a player joins mid-choice,
 * when a player's screen asks again ({@link RequestCandidatesPayload}) and, with no rows, at the choice or a cancel.
 * No rows means nothing is offered: the screen closes (and no closed dimensions are sent). In between, {@link
 * CandidateFoundPayload} and {@link SearchProgressPayload} update the screen.
 */
public record CandidatesPayload(List<Row> rows, List<ClosedDimension> closed, SearchProgress progress) implements CustomPacketPayload {
    /** One dimension's slots, in order, empty where no candidate is shown yet. */
    public record Row(ResourceKey<Level> dimension, List<Optional<CandidateArea>> slots) {
        public Row {
            slots = List.copyOf(slots);
        }

        /** A row whose slots are all filled with {@code candidates}. */
        public static Row of(ResourceKey<Level> dimension, List<CandidateArea> candidates) {
            return new Row(dimension, candidates.stream().map(Optional::of).toList());
        }

        static final StreamCodec<ByteBuf, Row> STREAM_CODEC = StreamCodec.composite(
                ResourceKey.streamCodec(Registries.DIMENSION), Row::dimension,
                ByteBufCodecs.optional(ByteBufCodecs.fromCodec(CandidateArea.CODEC)).apply(ByteBufCodecs.list()), Row::slots,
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
            SearchProgressPayload.PROGRESS_CODEC, CandidatesPayload::progress,
            CandidatesPayload::new);

    public CandidatesPayload {
        rows = List.copyOf(rows);
        closed = List.copyOf(closed);
    }

    /** Candidates by dimension, with no closed dimensions and no search running. */
    public CandidatesPayload(List<Row> rows) {
        this(rows, List.of(), SearchProgress.NONE);
    }

    /** Candidates by dimension and the closed dimensions, with no search running. */
    public CandidatesPayload(List<Row> rows, List<ClosedDimension> closed) {
        this(rows, closed, SearchProgress.NONE);
    }

    /**
     * The slots the world offers now, by dimension, its closed dimensions and the search's progress; empty when no
     * choice is pending.
     */
    public static CandidatesPayload offered(MinecraftServer server) {
        List<Row> rows = new ArrayList<>();
        CandidateAreas.offeredSlotsByDimension(server).forEach((dimension, slots) -> rows.add(new Row(dimension, slots)));
        if (rows.isEmpty()) return new CandidatesPayload(rows);
        return new CandidatesPayload(rows, CandidateAreas.closedDimensions(server), CandidateSearch.progress(server));
    }

    /** Every slot, numbered from 1 through the rows in order, as {@code /prestige choose} numbers them. */
    public List<Optional<CandidateArea>> numbered() {
        return rows.stream().flatMap(row -> row.slots().stream()).toList();
    }

    /** This payload with slot {@code number} (from 1) filled with {@code candidate}; unchanged if there is no such slot. */
    public CandidatesPayload withCandidate(int number, CandidateArea candidate) {
        List<Row> updated = new ArrayList<>();
        int first = 1;
        for (Row row : rows) {
            int index = number - first;
            if (index >= 0 && index < row.slots().size()) {
                List<Optional<CandidateArea>> slots = new ArrayList<>(row.slots());
                slots.set(index, Optional.of(candidate));
                updated.add(new Row(row.dimension(), slots));
            } else {
                updated.add(row);
            }
            first += row.slots().size();
        }
        return new CandidatesPayload(updated, closed, progress);
    }

    /** This payload with the search's progress replaced. */
    public CandidatesPayload withProgress(SearchProgress progress) {
        return new CandidatesPayload(rows, closed, progress);
    }

    @Override
    public Type<CandidatesPayload> type() {
        return TYPE;
    }
}
