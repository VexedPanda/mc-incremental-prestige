package io.github.vexedpanda.mcincremental.prestige.client;

/**
 * Where a Candidate area card cuts its preview, and how the tooltip with the cut-off rest is laid out so it stays on
 * screen. Pure arithmetic on line counts and pixel sizes, with no client classes, so GameTests can check it on the
 * dedicated server ({@code CandidateScreenGameTests}).
 */
public final class CardTooltipLayout {
    /** Pixels kept free between the tooltip's frame and the window edge. */
    public static final int EDGE = 2;
    /** How far the frame {@code TooltipRenderUtil.renderTooltipBackground} draws reaches past the content box. */
    public static final int FRAME = 4;
    /** Pixels between two columns of a tooltip too tall for one. */
    public static final int COLUMN_GAP = 8;
    /** The tooltip's offset from the cursor, as vanilla's ({@code TooltipRenderUtil.MOUSE_OFFSET}). */
    public static final int MOUSE_OFFSET = 12;

    private CardTooltipLayout() {}

    /**
     * How a card with {@code wrapped} lines and room for {@code fits} of them draws: all of them, or, when they don't
     * fit, the first {@code fits - 1} then "..." in the last line. The tooltip has the lines from {@code shown} on.
     */
    public record Cut(int shown, boolean cut) {
        /** The index of the first line the card doesn't draw, which the tooltip starts with. */
        public int remainderStart() {
            return shown;
        }
    }

    public static Cut cut(int wrapped, int fits) {
        int room = Math.max(1, fits);
        return wrapped > room ? new Cut(room - 1, true) : new Cut(wrapped, false);
    }

    /**
     * The tooltip's lines, flowed top to bottom into {@code columns} columns of {@code rows} lines each: line {@code
     * i} is at column {@code i / rows}, row {@code i % rows}. When even the widest columns that fit in the window can't
     * hold every line, only the first {@code shown} are drawn and "..." goes in the next slot ({@code ellipsis}).
     * {@code x}, {@code y}, {@code width} and {@code height} are the content box (the frame reaches {@link #FRAME}
     * pixels past it), always inside the window by at least {@link #EDGE} pixels plus the frame.
     */
    public record Layout(int columns, int rows, int columnWidth, int shown, boolean ellipsis, int x, int y, int width, int height) {
        public int lineX(int index) {
            return x + index / rows * (columnWidth + COLUMN_GAP);
        }

        public int lineY(int index, int lineHeight) {
            return y + index % rows * lineHeight;
        }
    }

    /**
     * Lays out {@code lines} tooltip lines, the widest {@code maxLineWidth} pixels, each {@code lineHeight} high, in
     * a {@code screenWidth} by {@code screenHeight} window (GUI-scaled pixels), anchored at {@code anchorX},
     * {@code anchorY} (the cursor): right of and above it like vanilla, flipped left of it when there's no room on
     * the right, then pushed inside the window. A tooltip taller than the window flows into columns, as many as fit
     * side by side; past that it is cut with "...".
     */
    public static Layout layout(int lines, int maxLineWidth, int lineHeight, int screenWidth, int screenHeight, int anchorX, int anchorY) {
        int margin = EDGE + FRAME;
        int availableWidth = Math.max(1, screenWidth - 2 * margin);
        int availableHeight = Math.max(lineHeight, screenHeight - 2 * margin);
        int columnWidth = Math.max(1, Math.min(maxLineWidth, availableWidth));
        int maxRows = Math.max(1, availableHeight / lineHeight);
        int maxColumns = Math.max(1, (availableWidth + COLUMN_GAP) / (columnWidth + COLUMN_GAP));

        int count = Math.max(0, lines);
        int shown = count;
        boolean ellipsis = false;
        if (count > maxRows * maxColumns) {
            // Even the widest layout can't hold them: the last slot says there's more.
            shown = maxRows * maxColumns - 1;
            ellipsis = true;
        }
        int slots = shown + (ellipsis ? 1 : 0);
        int columns = Math.max(1, ceilDiv(slots, maxRows));
        // Balanced columns: as few rows as hold every slot.
        int rows = Math.max(1, ceilDiv(slots, columns));

        int width = columns * columnWidth + (columns - 1) * COLUMN_GAP;
        int height = rows * lineHeight;
        int x = anchorX + MOUSE_OFFSET;
        if (x + width > screenWidth - margin) x = anchorX - MOUSE_OFFSET - width;
        x = clamp(x, margin, screenWidth - margin - width);
        int y = clamp(anchorY - MOUSE_OFFSET, margin, screenHeight - margin - height);
        return new Layout(columns, rows, columnWidth, shown, ellipsis, x, y, width, height);
    }

    private static int ceilDiv(int a, int b) {
        return (a + b - 1) / b;
    }

    /** Clamps to {@code [min, max]}, preferring {@code min} (the top or left edge) when the box is bigger than the window. */
    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(value, max));
    }
}
