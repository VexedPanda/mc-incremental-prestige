package io.github.vexedpanda.mcincremental.prestige.preview;

import java.util.List;
import java.util.TreeSet;

import io.github.vexedpanda.mcincremental.prestige.emc.WorldEmc;
import moze_intel.projecte.api.proxy.IEMCProxy;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;

/**
 * Which natural blocks of a Candidate area are undiscovered, read from the world's Knowledge when the candidates are
 * offered: a block of the preview's {@code blocks} is undiscovered when its item has EMC and the world's Knowledge
 * lacks it. Shown only: unlike new ores ({@link NewOres}), undiscovered blocks don't count towards the bias towards
 * something new. Server thread only.
 */
public final class NewBlocks {
    private NewBlocks() {}

    /** {@code preview} with its undiscovered blocks marked, as the world's Knowledge stands now. */
    public static CandidatePreview mark(MinecraftServer server, CandidatePreview preview) {
        TreeSet<ResourceLocation> found = new TreeSet<>();
        for (ResourceLocation id : preview.blocks()) {
            ItemStack stack = BuiltInRegistries.ITEM.getOptional(id).map(item -> new ItemStack(item)).orElse(ItemStack.EMPTY);
            if (!stack.isEmpty() && IEMCProxy.INSTANCE.hasValue(stack) && !WorldEmc.knows(server, stack)) found.add(id);
        }
        return preview.withNewBlocks(List.copyOf(found));
    }
}
