package io.github.vexedpanda.mcincremental.prestige.gametest;

import static io.github.vexedpanda.mcincremental.prestige.gametest.PrestigeSweepGameTests.level;
import static io.github.vexedpanda.mcincremental.prestige.gametest.PrestigeSweepGameTests.startRun;

import java.util.ArrayList;
import java.util.List;

import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import io.github.vexedpanda.mcincremental.prestige.controller.UndiscoveredCommand;
import io.github.vexedpanda.mcincremental.prestige.run.RunArea;
import io.github.vexedpanda.mcincremental.prestige.run.RunAreas;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * {@code /undiscovered} lists the current Run area's undiscovered blocks and ores, by the Candidate preview's rules, for
 * any player.
 */
@GameTestHolder(McIncrementalPrestige.MODID)
@PrefixGameTestTemplate(false)
public class UndiscoveredCommandGameTests {
    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "undiscovered_command", timeoutTicks = 400)
    public static void anyPlayerCanListTheRunAreasUndiscoveredBlocks(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        MinecraftServer server = helper.getLevel().getServer();
        helper.startSequence()
                .thenWaitUntil(() -> GameTests.assertEmcMapBuilt(helper))
                .thenExecute(() -> PrestigeGameTests.withWorldRestored(helper, () -> {
                    RunArea area = startRun(helper);
                    ServerLevel level = level(helper);
                    // Clay and obsidian, which superflat never generates, underground in the Run area's centre chunk.
                    BlockPos clayAt = new BlockPos(area.centre().getMiddleBlockX(), level.getMinBuildHeight() + 10,
                            area.centre().getMiddleBlockZ());
                    BlockPos obsidianAt = clayAt.east();
                    BlockState clayWas = level.getBlockState(clayAt), obsidianWas = level.getBlockState(obsidianAt);
                    level.setBlock(clayAt, Blocks.CLAY.defaultBlockState(), 2);
                    level.setBlock(obsidianAt, Blocks.OBSIDIAN.defaultBlockState(), 2);
                    List<Component> messages = new ArrayList<>();
                    ServerPlayer player = GameTests.joinedRecordingPlayer(helper, "curious", messages);
                    try {
                        GameTests.withKnowledge(server, List.of(new ItemStack(Items.OBSIDIAN)), () -> {
                            UndiscoveredCommand.Undiscovered found = UndiscoveredCommand.find(server).orElseThrow();
                            helper.assertTrue(found.blocks().contains(id(Items.CLAY)),
                                    "Clay should be undiscovered in the Run area, got " + found.blocks());
                            helper.assertFalse(found.blocks().contains(id(Items.OBSIDIAN)),
                                    "Known obsidian isn't undiscovered, got " + found.blocks());
                            helper.assertFalse(found.blocks().contains(id(Items.DIRT)),
                                    "Known dirt isn't undiscovered, got " + found.blocks());
                            helper.assertFalse(found.blocks().contains(id(Items.BEDROCK)),
                                    "Bedrock has no EMC, so it isn't undiscovered, got " + found.blocks());
                            helper.assertTrue(found.ores().isEmpty(), "No pickaxe known, so no ore is new, got " + found.ores());

                            // A non-operator player can run it.
                            int result = run(server, player.createCommandSourceStack().withPermission(0));
                            helper.assertTrue(result == found.count(), "The command should return the count, got " + result);
                        });
                        Component blocks = withKey(messages, UndiscoveredCommand.BLOCKS_KEY);
                        String clayName = new ItemStack(Items.CLAY).getHoverName().getString();
                        helper.assertTrue(blocks != null && blocks.getString().contains(clayName),
                                "The reply should list " + clayName + ", got " + messages);
                    } finally {
                        level.setBlock(clayAt, clayWas, 2);
                        level.setBlock(obsidianAt, obsidianWas, 2);
                        player.discard();
                    }
                }))
                .thenSucceed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "undiscovered_command_no_run")
    public static void beforeTheFirstRunThereIsNothingToList(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        List<RunArea> visited = RunAreas.visited(server);
        RunAreas.replaceVisited(server, List.of());
        try {
            helper.assertTrue(UndiscoveredCommand.find(server).isEmpty(), "No Run, so no Run area to read");
            int result = run(server, server.createCommandSourceStack());
            helper.assertTrue(result == 0, "The command should fail with no Run, got " + result);
        } finally {
            RunAreas.replaceVisited(server, visited);
        }
        helper.succeed();
    }

    /** Runs {@code /undiscovered} as {@code source}: its result, 0 on failure. */
    private static int run(MinecraftServer server, net.minecraft.commands.CommandSourceStack source) {
        try {
            return server.getCommands().getDispatcher().execute("undiscovered", source);
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException e) {
            throw new IllegalStateException(e);
        }
    }

    private static ResourceLocation id(net.minecraft.world.item.Item item) {
        return BuiltInRegistries.ITEM.getKey(item);
    }

    private static Component withKey(List<Component> messages, String key) {
        return messages.stream()
                .filter(m -> m.getContents() instanceof TranslatableContents t && t.getKey().equals(key))
                .findFirst().orElse(null);
    }
}
