package io.github.vexedpanda.mcincremental.prestige.client;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import net.neoforged.fml.loading.LoadingModList;

/**
 * Applies each fluid tooltip mixin ({@code mcincremental_prestige.fluid_tooltips.mixins.json}) only when the mod it
 * targets is installed: EMI ({@code emi}) and ModularUI ({@code modularui}, shipped inside GregTech). Without it the
 * mixin is skipped before its target is looked up, so a missing mod never fails the game. Outside the mixin package:
 * classes there can't be loaded directly.
 */
public final class FluidTooltipMixinPlugin implements IMixinConfigPlugin {
    private static final String PACKAGE = "io.github.vexedpanda.mcincremental.prestige.client.mixin.";
    /** Mixin class (without the package) to the mod id of its target. */
    private static final Map<String, String> TARGET_MODS = Map.of(
            "FluidEmiStackTooltipMixin", "emi",
            "FluidSlotTooltipMixin", "modularui");

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        String mod = TARGET_MODS.get(mixinClassName.startsWith(PACKAGE) ? mixinClassName.substring(PACKAGE.length()) : mixinClassName);
        return mod != null && isLoaded(mod);
    }

    private static boolean isLoaded(String modId) {
        LoadingModList mods = LoadingModList.get();
        return mods != null && mods.getModFileById(modId) != null;
    }

    @Override
    public void onLoad(String mixinPackage) {}

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {}

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}
}
