package io.github.vexedpanda.mcincremental.prestige.preview;

import java.util.List;
import java.util.TreeSet;

import io.github.vexedpanda.mcincremental.prestige.emc.WorldEmc;
import io.github.vexedpanda.mcincremental.prestige.preview.gt.GtRecipeInputs;
import moze_intel.projecte.api.proxy.IEMCProxy;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;

/**
 * Which natural blocks of a Candidate area are undiscovered, read from the world's Knowledge when the candidates are
 * offered: a block of the preview's {@code blocks} is undiscovered when its item has EMC, the world's Knowledge lacks
 * it, and its own item (not its drop) is a direct input of a GregTech machine recipe, recycling aside
 * ({@link GtRecipeInputs}; VexedPanda/Mc-incremental#128). So blocks no recipe uses (GT surface rock, leaves, tuff)
 * are never listed: they could never become useful. GregTech is always in the Pack, so there is no rule without it.
 * Like new ores ({@link NewOres}), they count towards the bias towards something new. Server thread only.
 */
public final class NewBlocks {
    private NewBlocks() {}

    /** {@code preview} with its undiscovered blocks marked, as the world's Knowledge stands now. */
    public static CandidatePreview mark(MinecraftServer server, CandidatePreview preview) {
        TreeSet<ResourceLocation> found = new TreeSet<>();
        for (ResourceLocation id : preview.blocks()) {
            ItemStack stack = BuiltInRegistries.ITEM.getOptional(id).map(item -> new ItemStack(item)).orElse(ItemStack.EMPTY);
            if (!stack.isEmpty() && IEMCProxy.INSTANCE.hasValue(stack) && !WorldEmc.knows(server, stack)
                    && GtRecipeInputs.uses(server.getRecipeManager(), stack.getItem())) found.add(id);
        }
        return preview.withNewBlocks(List.copyOf(found));
    }
}
