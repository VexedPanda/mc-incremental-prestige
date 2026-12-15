package io.github.vexedpanda.mcincremental.prestige.client;

import java.util.ArrayList;
import java.util.List;

import io.github.vexedpanda.mcincremental.prestige.emc.FluidEmcTooltip;
import io.github.vexedpanda.mcincremental.prestige.emc.FluidEmcTooltip.AmountEmc;
import io.github.vexedpanda.mcincremental.prestige.emc.FluidEmcTooltip.Emc;
import io.github.vexedpanda.mcincremental.prestige.emc.FluidEmcTooltip.Knowledge;
import moze_intel.projecte.config.ProjectEConfig;
import moze_intel.projecte.utils.EMCHelper;
import moze_intel.projecte.utils.text.PELang;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.material.Fluid;

/**
 * The EMC tooltip lines for a fluid, as ProjectE writes them for an item: "EMC: N", "Stack EMC: M" and
 * Learned/Unlearned, with ProjectE's own text and colours, shown under ProjectE's client settings. Which lines is
 * {@link FluidEmcTooltip}; the value and Knowledge come from {@link ClientFluidEmc}. Used by the EMI and ModularUI
 * fluid tooltip mixins ({@code client.mixin}). Client thread only.
 */
public final class FluidEmcTooltips {
    private FluidEmcTooltips() {}

    /** The lines for {@code mB} of {@code fluid}; {@code mB} 0 when the amount isn't known (no "Stack EMC" line). */
    public static List<Component> lines(Fluid fluid, long mB) {
        long value = ClientFluidEmc.valuePerBucket(fluid);
        if (value <= 0) return List.of();
        var client = ProjectEConfig.client;
        var settings = new FluidEmcTooltip.Settings(client.emcToolTips.get(), client.shiftEmcToolTips.get(),
                client.shiftLearnedToolTips.get(), Screen.hasShiftDown(), Minecraft.getInstance().player != null);
        List<Component> text = new ArrayList<>();
        for (FluidEmcTooltip.Line line : FluidEmcTooltip.lines(value, mB, ClientFluidEmc.knows(fluid), settings)) {
            text.add(switch (line) {
                case Emc emc -> EMCHelper.getEmcTextComponent(emc.valuePerBucket(), 1);
                case AmountEmc amount -> amountText(amount);
                case Knowledge knowledge -> knowledge.learned()
                        ? PELang.EMC_HAS_KNOWLEDGE.translateColored(ChatFormatting.YELLOW)
                        : PELang.EMC_NO_KNOWLEDGE.translateColored(ChatFormatting.RED);
            });
        }
        return text;
    }

    /**
     * ProjectE's stack line ({@code EMCHelper.getEmcTextComponent(value, count)} for {@code count > 1}) for an amount of
     * fluid: that method multiplies by a whole count, so the line is built from the same lang entries here. With
     * covalence loss (a sell value below the value) it shows the sell value too, as ProjectE does.
     */
    private static Component amountText(AmountEmc amount) {
        String emc = EMCHelper.formatEmc(FluidEmcTooltip.amountEmc(amount.valuePerBucket(), amount.mB()));
        if (ProjectEConfig.server.difficulty.covalenceLoss.get() == 1.0) {
            return PELang.EMC_STACK_TOOLTIP.translateColored(ChatFormatting.YELLOW, ChatFormatting.WHITE, emc);
        }
        long sellPerBucket = EMCHelper.getEmcSellValue(amount.valuePerBucket());
        String sell = EMCHelper.formatEmc(FluidEmcTooltip.amountEmc(sellPerBucket, amount.mB()));
        return PELang.EMC_STACK_TOOLTIP_WITH_SELL.translateColored(ChatFormatting.YELLOW, ChatFormatting.WHITE, emc,
                ChatFormatting.BLUE, sell);
    }
}
