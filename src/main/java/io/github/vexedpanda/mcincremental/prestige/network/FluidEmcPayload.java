package io.github.vexedpanda.mcincremental.prestige.network;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import io.github.vexedpanda.mcincremental.prestige.emc.FluidEmc;
import io.github.vexedpanda.mcincremental.prestige.emc.WorldEmc;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;

/**
 * Server to client: what fluid tooltips show (docs/learning.md, "Fluid tooltips"). {@code learned} is the world's fluid
 * Knowledge ({@link WorldEmc#knownFluids}, source fluid ids); {@code values} the EMC per 1000 mB of every installed
 * source fluid worth more than 0 ({@link FluidEmc#valuePerBucket}: listed or derived). Free and valueless fluids are
 * left out, so they get no tooltip lines. Sent whole each time, by {@link FluidEmcNetwork}.
 */
public record FluidEmcPayload(Set<ResourceLocation> learned, Map<ResourceLocation, Long> values) implements CustomPacketPayload {
    public static final Type<FluidEmcPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(McIncrementalPrestige.MODID, "fluid_emc"));
    public static final StreamCodec<ByteBuf, FluidEmcPayload> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.collection(HashSet::new, ResourceLocation.STREAM_CODEC), FluidEmcPayload::learned,
            ByteBufCodecs.map(HashMap::new, ResourceLocation.STREAM_CODEC, ByteBufCodecs.VAR_LONG), FluidEmcPayload::values,
            FluidEmcPayload::new);

    public FluidEmcPayload {
        learned = Set.copyOf(learned);
        values = Map.copyOf(values);
    }

    /** The world's fluid Knowledge and fluid EMC values now. Server thread only. */
    public static FluidEmcPayload of(MinecraftServer server) {
        Map<ResourceLocation, Long> values = new HashMap<>();
        for (Fluid fluid : BuiltInRegistries.FLUID) {
            if (fluid == Fluids.EMPTY || FluidEmc.source(fluid) != fluid) continue;
            long value = FluidEmc.valuePerBucket(fluid);
            if (value > 0) values.put(BuiltInRegistries.FLUID.getKey(fluid), value);
        }
        return new FluidEmcPayload(WorldEmc.knownFluids(server), values);
    }

    @Override
    public Type<FluidEmcPayload> type() {
        return TYPE;
    }
}
