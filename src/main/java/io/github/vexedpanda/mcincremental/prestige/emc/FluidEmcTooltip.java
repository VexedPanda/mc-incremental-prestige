package io.github.vexedpanda.mcincremental.prestige.emc;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;

/**
 * Which EMC tooltip lines a fluid gets, mirroring the lines ProjectE adds to an item's tooltip ({@code
 * moze_intel.projecte.events.ToolTipEvent}), with 1000 mB of the fluid as "one" ({@link FluidEmc#valuePerBucket}).
 * Pure: the caller passes the value, Knowledge and ProjectE's client settings in, so this loads anywhere (GameTests
 * test it on a dedicated server); {@code client.FluidEmcTooltips} turns the lines into text. See {@code
 * docs/learning.md}, "Fluid tooltips".
 */
public final class FluidEmcTooltip {
    /** The amount that counts as "one" of a fluid: EMC values are per 1000 mB. */
    public static final long ONE_MB = 1000;

    private FluidEmcTooltip() {}

    /** A tooltip line. */
    public sealed interface Line permits Emc, AmountEmc, Knowledge {}

    /** "EMC: N": the value of 1000 mB, like ProjectE's per-item value line. */
    public record Emc(long valuePerBucket) implements Line {}

    /**
     * "Stack EMC: M": the value of the amount shown, like ProjectE's line for a stack of more than one, M being {@link
     * #amountEmc}.
     */
    public record AmountEmc(long valuePerBucket, long mB) implements Line {}

    /** "Learned" or "Unlearned": whether the world's Knowledge holds the fluid. */
    public record Knowledge(boolean learned) implements Line {}

    /**
     * ProjectE's client tooltip settings ({@code emcToolTips}, {@code shiftEmcToolTips}, {@code
     * shiftLearnedToolTips}), whether Shift is held, and whether there is a player (ProjectE shows Learned/Unlearned
     * only with one).
     */
    public record Settings(boolean emcToolTips, boolean shiftEmcToolTips, boolean shiftLearnedToolTips, boolean shiftDown,
            boolean hasPlayer) {}

    /**
     * The lines for {@code mB} of a fluid worth {@code valuePerBucket} per 1000 mB, in order. None for a fluid worth 0
     * (a free fluid like water, or an unlisted one with no derived value), or when the settings hide EMC tooltips.
     * Otherwise "EMC: N"; then "Stack EMC: M" if the amount is known ({@code mB > 0}), isn't exactly 1000 mB and is
     * worth at least 1 EMC rounded down (a few mB of a cheap fluid are worth a fraction of an EMC, and "Stack EMC: 0"
     * would wrongly read as worthless); then Learned/Unlearned, as for items.
     */
    public static List<Line> lines(long valuePerBucket, long mB, boolean learned, Settings settings) {
        List<Line> lines = new ArrayList<>(3);
        if (valuePerBucket <= 0 || !settings.emcToolTips() || (settings.shiftEmcToolTips() && !settings.shiftDown())) {
            return lines;
        }
        lines.add(new Emc(valuePerBucket));
        if (mB > 0 && mB != ONE_MB && amountEmc(valuePerBucket, mB).signum() > 0) lines.add(new AmountEmc(valuePerBucket, mB));
        if (settings.hasPlayer() && (!settings.shiftLearnedToolTips() || settings.shiftDown())) lines.add(new Knowledge(learned));
        return lines;
    }

    /** The whole EMC {@code mB} of a fluid worth {@code valuePerBucket} per 1000 mB is worth, rounded down. */
    public static BigInteger amountEmc(long valuePerBucket, long mB) {
        return BigInteger.valueOf(valuePerBucket).multiply(BigInteger.valueOf(mB)).divide(BigInteger.valueOf(ONE_MB));
    }
}
