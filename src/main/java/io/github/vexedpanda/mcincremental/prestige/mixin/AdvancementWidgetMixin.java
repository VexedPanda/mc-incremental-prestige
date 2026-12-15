package io.github.vexedpanda.mcincremental.prestige.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.advancements.AdvancementWidget;
import net.minecraft.network.chat.Component;

/**
 * Wraps long advancement descriptions wider. Vanilla wraps a description to its title's width (about 90 px for a short
 * title), so the Pack's GregTech Progression descriptions became boxes 30+ lines tall that ran off the screen. A
 * description now wraps at a width that keeps it to about {@value #TARGET_LINES} lines, between the vanilla width and
 * {@value #MAX_WIDTH} px; short descriptions keep the vanilla layout.
 */
@Mixin(AdvancementWidget.class)
public abstract class AdvancementWidgetMixin {
    private static final int TARGET_LINES = 9;
    private static final int MAX_WIDTH = 300;

    @ModifyArg(method = "<init>", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/screens/advancements/AdvancementWidget;findOptimalLines(Lnet/minecraft/network/chat/Component;I)Ljava/util/List;"),
            index = 1)
    private int mcincremental_prestige$widenLongDescriptions(Component description, int vanillaWidth) {
        int textWidth = Minecraft.getInstance().font.width(description);
        return Math.max(vanillaWidth, Math.min(MAX_WIDTH, textWidth / TARGET_LINES + 10));
    }
}
