package io.github.vexedpanda.mcincremental.prestige.controller;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import io.github.vexedpanda.mcincremental.prestige.preview.CandidatePreview;
import io.github.vexedpanda.mcincremental.prestige.run.RunArea;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;

/** A Candidate area: a Run area offered at a Prestige, in its Run dimension, with its preview. */
public record CandidateArea(RunArea area, CandidatePreview preview) {
    /** {@code dimension} is optional: candidates saved mid-choice before Run dimensions are all in the Overworld. */
    public static final Codec<CandidateArea> CODEC = RecordCodecBuilder.create(i -> i.group(
            Level.RESOURCE_KEY_CODEC.optionalFieldOf("dimension", Level.OVERWORLD).forGetter(c -> c.area().dimension()),
            Codec.LONG.fieldOf("centre").forGetter(c -> c.area().centre().toLong()),
            Codec.INT.fieldOf("radius").forGetter(c -> c.area().radiusChunks()),
            CandidatePreview.CODEC.fieldOf("preview").forGetter(CandidateArea::preview))
            .apply(i, (dimension, centre, radius, preview) ->
                    new CandidateArea(new RunArea(dimension, new ChunkPos(centre), radius), preview)));
}
