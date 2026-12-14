package io.github.vexedpanda.mcincremental.prestige.controller;

import java.util.List;
import java.util.Optional;

import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import io.github.vexedpanda.mcincremental.prestige.preview.CandidatePreview;
import io.github.vexedpanda.mcincremental.prestige.preview.CandidatePreviews;
import io.github.vexedpanda.mcincremental.prestige.preview.NewBlocks;
import io.github.vexedpanda.mcincremental.prestige.preview.NewOres;
import io.github.vexedpanda.mcincremental.prestige.run.RunArea;
import io.github.vexedpanda.mcincremental.prestige.run.RunAreas;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

/**
 * {@code /undiscovered}: lists what the current Run area still holds that the world's Knowledge lacks, read from the
 * area's blocks as they are now, by the same rules as a Candidate area's preview ({@link NewOres}, {@link NewBlocks}):
 * <ul>
 * <li><b>ores:</b> every GT ore material whose ore blocks are still in the area and that is new (the Knowledge lacks
 * it, or every end product of its processing, and holds a pickaxe that can mine it, or a GT miner);</li>
 * <li><b>blocks:</b> every block in the area whose item has EMC, the Knowledge lacks it, and a GT machine recipe uses
 * it.</li>
 * </ul>
 * Read-only, so every player may use it (no permission level), as may the server console.
 */
@EventBusSubscriber(modid = McIncrementalPrestige.MODID)
public final class UndiscoveredCommand {
    private static final String KEY = "commands." + McIncrementalPrestige.MODID + ".undiscovered";
    /** Reply heading: the Run number. */
    public static final String HEADING_KEY = KEY + ".heading";
    /** Reply line for the undiscovered ores. */
    public static final String ORES_KEY = KEY + ".ores";
    /** Reply line for the undiscovered blocks. */
    public static final String BLOCKS_KEY = KEY + ".blocks";
    /** Reply when nothing in the Run area is undiscovered. */
    public static final String NOTHING_KEY = KEY + ".nothing";
    /** Failure when no Run has started. */
    public static final String NO_RUN_KEY = KEY + ".no_run";

    /** What the current Run area holds that the world hasn't discovered, sorted ids. */
    public record Undiscovered(List<ResourceLocation> ores, List<ResourceLocation> blocks) {
        public int count() {
            return ores.size() + blocks.size();
        }
    }

    private UndiscoveredCommand() {}

    @SubscribeEvent
    static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("undiscovered").executes(context -> {
            CommandSourceStack source = context.getSource();
            MinecraftServer server = source.getServer();
            Optional<Undiscovered> found = find(server);
            if (found.isEmpty()) {
                source.sendFailure(Component.translatable(NO_RUN_KEY));
                return 0;
            }
            Undiscovered undiscovered = found.get();
            source.sendSuccess(() -> Component.translatable(HEADING_KEY, RunAreas.runNumber(server)), false);
            if (undiscovered.count() == 0) {
                source.sendSuccess(() -> Component.translatable(NOTHING_KEY), false);
                return 0;
            }
            if (!undiscovered.ores().isEmpty()) {
                source.sendSuccess(() -> Component.translatable(ORES_KEY, materialNames(undiscovered.ores())), false);
            }
            if (!undiscovered.blocks().isEmpty()) {
                source.sendSuccess(() -> Component.translatable(BLOCKS_KEY,
                        CandidateAreas.blockNames(undiscovered.blocks()).withStyle(ChatFormatting.GREEN)), false);
            }
            return undiscovered.count();
        }));
    }

    /**
     * What the current Run area holds that the world's Knowledge lacks, as both stand now; empty before the first Run.
     * Reads every block of the area's chunks (loading them if they aren't).
     */
    public static Optional<Undiscovered> find(MinecraftServer server) {
        Optional<RunArea> current = RunAreas.current(server);
        if (current.isEmpty()) return Optional.empty();
        ServerLevel level = RunAreas.level(server, current.get());
        CandidatePreview preview = NewBlocks.mark(server, CandidatePreviews.read(level, current.get()));
        NewOres newOres = NewOres.of(level);
        // Every ore material still in the area, in a vein centred there or not.
        List<ResourceLocation> ores = preview.ores().stream().filter(newOres::isNew).toList();
        return Optional.of(new Undiscovered(ores, preview.newBlocks()));
    }

    /** GT ore materials' names, comma-separated, in green. */
    private static MutableComponent materialNames(List<ResourceLocation> materials) {
        MutableComponent text = Component.empty();
        for (int i = 0; i < materials.size(); i++) {
            if (i > 0) text.append(", ");
            // GT's material names are under material.<namespace>.<name>.
            text.append(Component.translatable(materials.get(i).toLanguageKey("material")));
        }
        return text.withStyle(ChatFormatting.GREEN);
    }
}
