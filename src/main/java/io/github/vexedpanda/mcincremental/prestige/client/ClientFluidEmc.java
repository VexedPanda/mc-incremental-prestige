package io.github.vexedpanda.mcincremental.prestige.client;

import java.util.Map;
import java.util.Set;

import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import io.github.vexedpanda.mcincremental.prestige.emc.FluidEmc;
import io.github.vexedpanda.mcincremental.prestige.network.FluidEmcPayload;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.material.Fluid;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;

/**
 * The client's copy of the world's fluid Knowledge and fluid EMC values, from the server's latest {@link
 * FluidEmcPayload}, for fluid tooltips ({@link FluidEmcTooltips}). Empty until the first payload and after leaving a
 * world, so no fluid shows EMC lines then. Client thread only.
 */
@EventBusSubscriber(modid = McIncrementalPrestige.MODID, value = Dist.CLIENT)
public final class ClientFluidEmc {
    private static Set<ResourceLocation> learned = Set.of();
    private static Map<ResourceLocation, Long> values = Map.of();

    private ClientFluidEmc() {}

    /** The {@link FluidEmcPayload} handler, on the client thread. */
    public static void handle(FluidEmcPayload payload) {
        learned = payload.learned();
        values = payload.values();
    }

    /** EMC per 1000 mB of {@code fluid} (flowing fluids count as their source); 0 when it has no value. */
    public static long valuePerBucket(Fluid fluid) {
        return values.getOrDefault(id(fluid), 0L);
    }

    /** Whether the world's Knowledge holds {@code fluid} (or its source). */
    public static boolean knows(Fluid fluid) {
        return learned.contains(id(fluid));
    }

    private static ResourceLocation id(Fluid fluid) {
        return BuiltInRegistries.FLUID.getKey(FluidEmc.source(fluid));
    }

    @SubscribeEvent
    static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        learned = Set.of();
        values = Map.of();
    }
}
