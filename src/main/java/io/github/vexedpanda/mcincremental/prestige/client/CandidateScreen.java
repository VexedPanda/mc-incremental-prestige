package io.github.vexedpanda.mcincremental.prestige.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import javax.annotation.Nullable;

import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import io.github.vexedpanda.mcincremental.prestige.controller.CandidateArea;
import io.github.vexedpanda.mcincremental.prestige.controller.CandidateAreas;
import io.github.vexedpanda.mcincremental.prestige.controller.ClosedDimension;
import io.github.vexedpanda.mcincremental.prestige.controller.SearchProgress;
import io.github.vexedpanda.mcincremental.prestige.network.CancelPrestigePayload;
import io.github.vexedpanda.mcincremental.prestige.network.CandidatesPayload;
import io.github.vexedpanda.mcincremental.prestige.network.ChooseCandidatePayload;
import io.github.vexedpanda.mcincremental.prestige.preview.CandidatePreview;
import io.github.vexedpanda.mcincremental.prestige.preview.OreVein;
import net.minecraft.ChatFormatting;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.screens.inventory.tooltip.TooltipRenderUtil;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * The Candidate selection screen (#78): one row of cards per Run dimension, each card one Candidate area with its biome,
 * undiscovered natural blocks, GT ore veins (ores new to the world marked, #79) and structures. Clicking a card sends {@link ChooseCandidatePayload}, and the Cancel button {@link
 * CancelPrestigePayload}. Run dimensions whose gate is closed are greyed-out rows listing their gate's items, each
 * marked ✔ or ✘. The server decides whether it counts and closes every screen once a choice is made or the
 * Prestige is cancelled. While the candidate search runs, a progress bar shows the share of its budget used, each
 * row's label what the search is doing in that dimension, and slots not found yet are placeholders, filled as {@link
 * io.github.vexedpanda.mcincremental.prestige.network.CandidateFoundPayload}s arrive (numbers never move). Holds no
 * game logic: everything shown comes from the {@link CandidatesPayload}. Doesn't pause the game, so the integrated server keeps handling the choice.
 */
public class CandidateScreen extends Screen {
    private static final String KEY = McIncrementalPrestige.MODID + ".screen.";
    private static final int GUTTER = 16;
    private static final int GAP = 8;
    private static final int MAX_CARD_WIDTH = 180;
    private static final int MAX_CARD_HEIGHT = 150;
    private static final int TOP = 44;
    private static final int ROW_LABEL_HEIGHT = 12;
    private static final int BOTTOM = 32;
    /** The search's progress bar, between the hint and the rows. */
    private static final int PROGRESS_Y = 37;
    private static final int PROGRESS_WIDTH = 200;

    /** Height of a closed dimension's row: its label and its gate's items. */
    private static final int CLOSED_ROW_HEIGHT = 2 * ROW_LABEL_HEIGHT + 2;

    private CandidatesPayload payload;
    /** Each row's dimension label and the y it is drawn at, laid out by {@link #init}. */
    private final List<RowLabel> rowLabels = new ArrayList<>();

    private record RowLabel(Component name, int y, int colour) {}

    /** What the hovered (or keyboard-focused) card cut off, and where to anchor it, drawn last by {@link #render}. */
    private record CardTooltip(List<FormattedCharSequence> lines, int anchorX, int anchorY) {}

    @Nullable
    private CardTooltip cardTooltip;

    public CandidateScreen(CandidatesPayload payload) {
        super(Component.translatable(KEY + "title"));
        this.payload = payload;
    }

    /** Shows {@code payload} instead: a candidate found, the search's progress, or new rows. */
    public void update(CandidatesPayload payload) {
        this.payload = payload;
        if (minecraft != null) rebuildWidgets();
    }

    @Override
    protected void init() {
        List<CandidatesPayload.Row> rows = payload.rows();
        int columns = rows.stream().mapToInt(row -> row.slots().size()).max().orElse(1);
        int cardWidth = Math.max(60, Math.min(MAX_CARD_WIDTH, (width - 2 * GUTTER - (columns - 1) * GAP) / columns));
        int closedHeight = payload.closed().size() * CLOSED_ROW_HEIGHT;
        int rowHeight = Math.max(40, (height - TOP - BOTTOM - closedHeight) / Math.max(1, rows.size()));
        int cardHeight = Math.min(MAX_CARD_HEIGHT, rowHeight - ROW_LABEL_HEIGHT - GAP);
        int number = 0;
        int y = TOP;
        rowLabels.clear();
        placeholders.clear();
        for (CandidatesPayload.Row row : rows) {
            rowLabels.add(new RowLabel(rowLabel(row.dimension()), y + 2, 0xFFFFA0));
            int rowWidth = row.slots().size() * cardWidth + (row.slots().size() - 1) * GAP;
            int x = (width - rowWidth) / 2;
            for (Optional<CandidateArea> slot : row.slots()) {
                ++number;
                // A slot not found yet: a placeholder, which can't be chosen.
                if (slot.isPresent()) addRenderableWidget(new Card(number, slot.get(), x, y + ROW_LABEL_HEIGHT, cardWidth, cardHeight));
                else placeholders.add(new Placeholder(number, x, y + ROW_LABEL_HEIGHT, cardWidth, cardHeight));
                x += cardWidth + GAP;
            }
            y += ROW_LABEL_HEIGHT + cardHeight + GAP;
        }
        // Closed dimensions, greyed out: the gate's items, each marked known or missing.
        for (ClosedDimension closed : payload.closed()) {
            rowLabels.add(new RowLabel(Component.translatable(KEY + "closed", dimensionName(closed.dimension().location())), y + 2, 0x808080));
            rowLabels.add(new RowLabel(CandidateAreas.requirements(closed), y + 2 + ROW_LABEL_HEIGHT, 0x808080));
            y += CLOSED_ROW_HEIGHT;
        }
        addRenderableWidget(Button.builder(Component.translatable(KEY + "game_menu"), button -> minecraft.setScreen(new PauseScreen(true)))
                .bounds(width / 2 - 124, height - BOTTOM + 6, 120, 20).build());
        // The server decides: it withdraws the candidates and closes every screen, or ignores a late click.
        addRenderableWidget(Button.builder(Component.translatable(KEY + "cancel"),
                        button -> PacketDistributor.sendToServer(CancelPrestigePayload.INSTANCE))
                .bounds(width / 2 + 4, height - BOTTOM + 6, 120, 20)
                .tooltip(Tooltip.create(Component.translatable(KEY + "cancel.tooltip"))).build());
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        graphics.drawCenteredString(font, title, width / 2, 12, 0xFFFFFF);
        SearchProgress progress = payload.progress();
        graphics.drawCenteredString(font, Component.translatable(KEY + (progress.searching() ? "hint.searching" : "hint")),
                width / 2, 26, 0xA0A0A0);
        if (progress.searching()) {
            // The search's budget, filling up.
            int left = width / 2 - PROGRESS_WIDTH / 2;
            graphics.fill(left, PROGRESS_Y, left + PROGRESS_WIDTH, PROGRESS_Y + 3, 0xFF404040);
            graphics.fill(left, PROGRESS_Y, left + Math.round(PROGRESS_WIDTH * progress.budgetUsed()), PROGRESS_Y + 3, 0xFF60C060);
        }
        for (RowLabel label : rowLabels) graphics.drawCenteredString(font, label.name(), width / 2, label.y(), label.colour());
        for (Placeholder placeholder : placeholders) render(graphics, placeholder);
        // Last, so it is above the cards, labels and placeholders.
        if (cardTooltip != null) render(graphics, cardTooltip);
        cardTooltip = null;
    }

    /** The cut-off rest of a card's preview, in columns if need be, kept inside the window ({@link CardTooltipLayout}). */
    private void render(GuiGraphics graphics, CardTooltip tooltip) {
        int widest = 0;
        for (FormattedCharSequence line : tooltip.lines()) widest = Math.max(widest, font.width(line));
        CardTooltipLayout.Layout layout = CardTooltipLayout.layout(tooltip.lines().size(), widest, font.lineHeight, width, height,
                tooltip.anchorX(), tooltip.anchorY());
        graphics.pose().pushPose();
        graphics.drawManaged(() -> TooltipRenderUtil.renderTooltipBackground(graphics, layout.x(), layout.y(), layout.width(), layout.height(), 400));
        graphics.pose().translate(0, 0, 400);
        for (int i = 0; i < layout.shown(); i++) {
            graphics.drawString(font, tooltip.lines().get(i), layout.lineX(i), layout.lineY(i, font.lineHeight), 0xFFFFFF);
        }
        if (layout.ellipsis()) {
            graphics.drawString(font, CommonComponents.ELLIPSIS, layout.lineX(layout.shown()), layout.lineY(layout.shown(), font.lineHeight), 0xA0A0A0);
        }
        graphics.pose().popPose();
    }

    /** A row's label: its dimension, and while the search runs, what it is doing there ("checking area 5..."). */
    private Component rowLabel(ResourceKey<Level> dimension) {
        Component name = dimensionName(dimension.location());
        if (!payload.progress().searching()) return name;
        return payload.progress().dimensions().stream().filter(status -> status.dimension().equals(dimension)).findFirst()
                .<Component>map(status -> status.done() ? Component.translatable(KEY + "status.done", name)
                        : Component.translatable(KEY + "status.checking", name, status.previewed() + 1))
                .orElse(name);
    }

    /** Where a slot the search hasn't filled yet is drawn. */
    private record Placeholder(int number, int x, int y, int width, int height) {}

    private final List<Placeholder> placeholders = new ArrayList<>();

    private void render(GuiGraphics graphics, Placeholder placeholder) {
        graphics.fill(placeholder.x(), placeholder.y(), placeholder.x() + placeholder.width(), placeholder.y() + placeholder.height(), 0x60101018);
        graphics.renderOutline(placeholder.x(), placeholder.y(), placeholder.width(), placeholder.height(), 0xFF404050);
        graphics.drawString(font, Component.translatable(KEY + "searching", placeholder.number()), placeholder.x() + 4,
                placeholder.y() + 4, 0x808080);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        // Chat (and commands, e.g. /prestige choose) stays usable; the screen comes back when chat closes. Opened on
        // the next frame, as vanilla does, so this key's typed character doesn't land in the chat box.
        if (minecraft.options.keyChat.matches(keyCode, scanCode)) {
            minecraft.tell(() -> minecraft.setScreen(new ChatScreen("")));
            return true;
        }
        if (minecraft.options.keyCommand.matches(keyCode, scanCode)) {
            minecraft.tell(() -> minecraft.setScreen(new ChatScreen("/")));
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    static Component dimensionName(ResourceLocation dimension) {
        return Component.translatableWithFallback(KEY + "dimension." + dimension.getNamespace() + "." + dimension.getPath(),
                dimension.toString());
    }

    static Component biomeName(CandidatePreview preview) {
        return preview.biome()
                .<Component>map(id -> Component.translatable(Util.makeDescriptionId("biome", id)))
                .orElseGet(() -> Component.literal("?"));
    }

    /**
     * GT vein ids are their main material's id, so a vein is named after that material ("Magnetite vein (Gold (new),
     * Magnetite)"), with the materials the preview marks new in green.
     */
    static Component veinText(OreVein vein, CandidatePreview preview) {
        MutableComponent materials = Component.empty();
        for (int i = 0; i < vein.materials().size(); i++) {
            if (i > 0) materials.append(", ");
            ResourceLocation material = vein.materials().get(i);
            materials.append(preview.isNew(material) ? CandidateAreas.newMark(materialName(material)) : materialName(material));
        }
        return Component.translatable(CandidateAreas.VEIN_KEY, materialName(vein.type()), materials);
    }

    /** GT's material names are under {@code material.<namespace>.<name>}. */
    static Component materialName(ResourceLocation material) {
        return Component.translatableWithFallback(material.toLanguageKey("material"), material.getPath());
    }

    static Component structureName(ResourceLocation structure) {
        return Component.literal(structure.getPath().replace('_', ' '));
    }

    /** Every line of a candidate's card, in order. */
    static List<Component> lines(int number, CandidateArea candidate) {
        CandidatePreview preview = candidate.preview();
        List<Component> lines = new ArrayList<>();
        lines.add(Component.translatable(KEY + "candidate", number, biomeName(preview)).withStyle(ChatFormatting.BOLD));
        // Right under the title, so a card cut short (it ends in "...", the tooltip has the rest) still shows it.
        if (!preview.newBlocks().isEmpty()) {
            lines.add(Component.translatable(KEY + "undiscovered", CandidateAreas.blockNames(preview.newBlocks()))
                    .withStyle(ChatFormatting.GREEN));
        }
        lines.add(Component.translatable(KEY + "veins").withStyle(ChatFormatting.GOLD));
        if (preview.veins().isEmpty()) lines.add(Component.translatable(CandidateAreas.NONE_KEY).withStyle(ChatFormatting.DARK_GRAY));
        for (OreVein vein : preview.veins()) lines.add(veinText(vein, preview));
        lines.add(Component.translatable(KEY + "structures").withStyle(ChatFormatting.AQUA));
        if (preview.structures().isEmpty()) lines.add(Component.translatable(CandidateAreas.NONE_KEY).withStyle(ChatFormatting.DARK_GRAY));
        for (ResourceLocation structure : preview.structures()) lines.add(structureName(structure));
        return lines;
    }

    /** One Candidate area's card: its preview, clickable to choose it. */
    private class Card extends AbstractWidget {
        private static final int PADDING = 4;
        private final int number;
        private final List<Component> lines;

        Card(int number, CandidateArea candidate, int x, int y, int width, int height) {
            super(x, y, width, height, Component.translatable(KEY + "choose", number));
            this.number = number;
            this.lines = lines(number, candidate);
        }

        @Override
        protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
            graphics.fill(getX(), getY(), getX() + width, getY() + height, isHoveredOrFocused() ? 0xC0303848 : 0xA0101018);
            graphics.renderOutline(getX(), getY(), width, height, isHoveredOrFocused() ? 0xFFFFFFFF : 0xFF606070);
            List<FormattedCharSequence> wrapped = new ArrayList<>();
            for (Component line : lines) wrapped.addAll(font.split(line, width - 2 * PADDING));
            CardTooltipLayout.Cut cut = CardTooltipLayout.cut(wrapped.size(), (height - 2 * PADDING) / font.lineHeight);
            int y = getY() + PADDING;
            for (int i = 0; i < cut.shown(); i++, y += font.lineHeight) graphics.drawString(font, wrapped.get(i), getX() + PADDING, y, 0xFFFFFF);
            if (!cut.cut()) return;
            graphics.drawString(font, CommonComponents.ELLIPSIS, getX() + PADDING, y, 0xA0A0A0);
            // Only what the card cut off goes in the tooltip, at the cursor, or under the card when chosen with the keyboard.
            List<FormattedCharSequence> rest = wrapped.subList(cut.remainderStart(), wrapped.size());
            if (isHovered()) cardTooltip = new CardTooltip(rest, mouseX, mouseY);
            else if (isFocused() && minecraft.getLastInputType().isKeyboard()) {
                cardTooltip = new CardTooltip(rest, getX(), getBottom() + CardTooltipLayout.MOUSE_OFFSET);
            }
        }

        @Override
        public void onClick(double mouseX, double mouseY) {
            PacketDistributor.sendToServer(new ChooseCandidatePayload(number));
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput output) {
            defaultButtonNarrationText(output);
            output.add(NarratedElementType.HINT, narrationText());
        }

        /** The whole preview, cut or not. */
        private Component narrationText() {
            MutableComponent all = Component.empty();
            for (Component line : lines) all.append(line).append(". ");
            return all;
        }
    }
}
