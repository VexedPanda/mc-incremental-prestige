package io.github.vexedpanda.mcincremental.prestige.gametest;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;

import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import io.github.vexedpanda.mcincremental.prestige.controller.CandidateArea;
import io.github.vexedpanda.mcincremental.prestige.controller.CandidateAreas;
import io.github.vexedpanda.mcincremental.prestige.emc.WorldEmc;
import io.github.vexedpanda.mcincremental.prestige.preview.CandidatePreview;
import io.github.vexedpanda.mcincremental.prestige.run.RunArea;
import moze_intel.projecte.api.proxy.IEMCProxy;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * A Candidate area's undiscovered blocks are only the resources GregTech recipes use: a block counts only when its own
 * item is a direct input of a GT machine recipe, recycling recipes aside (VexedPanda/Mc-incremental#128). The test
 * places blocks underground in the chunks of the next re-roll's candidates, with only the superflat terrain known.
 */
@GameTestHolder(McIncrementalPrestige.MODID)
@PrefixGameTestTemplate(false)
public class GregTechUndiscoveredBlocksGameTests {
    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "candidates_undiscovered_gt", timeoutTicks = 400)
    public static void onlyBlocksGtRecipesUseAreUndiscovered(GameTestHelper helper) {
        List<BlockState> used = List.of(Blocks.SUGAR_CANE.defaultBlockState(), Blocks.OAK_LOG.defaultBlockState());
        List<BlockState> unused = new ArrayList<>();
        withBlocksInFirstCandidate(helper, 128, () -> {
            // Surface rock is picked once the EMC map is built.
            unused.addAll(List.of(surfaceRock(helper).defaultBlockState(), Blocks.TUFF.defaultBlockState(),
                    Blocks.OAK_LEAVES.defaultBlockState().setValue(LeavesBlock.PERSISTENT, true)));
            List<BlockState> all = new ArrayList<>(used);
            all.addAll(unused);
            return all;
        }, preview -> {
            // Oak logs are a tag input (#minecraft:logs), so this also covers tag ingredients.
            for (BlockState state : used) {
                helper.assertTrue(preview.newBlocks().contains(id(state)),
                        id(state) + " is a GT recipe input, so it should be undiscovered, got " + preview.newBlocks());
            }
            for (BlockState state : unused) {
                helper.assertFalse(preview.newBlocks().contains(id(state)),
                        id(state) + " is no GT recipe input, so it shouldn't be undiscovered, got " + preview.newBlocks());
            }
        });
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "candidates_undiscovered_gt_recycling", timeoutTicks = 400)
    public static void aBlockOnlyGtRecyclingUsesIsNotUndiscovered(GameTestHelper helper) {
        withBlocksInFirstCandidate(helper, 129, () -> List.of(Blocks.BONE_BLOCK.defaultBlockState()), preview ->
                helper.assertFalse(preview.newBlocks().contains(id(Blocks.BONE_BLOCK.defaultBlockState())),
                        "Only GT recycling recipes use bone blocks, so they shouldn't be undiscovered, got " + preview.newBlocks()));
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "candidates_undiscovered_gt_bias", timeoutTicks = 400)
    public static void anAreaWhoseOnlyNewBlocksNoGtRecipeUsesOffersNothingNew(GameTestHelper helper) {
        GameTests.rebuildEmcMap(helper);
        MinecraftServer server = helper.getLevel().getServer();
        long seed = 130;
        helper.startSequence()
                .thenWaitUntil(() -> GameTests.assertEmcMapBuilt(helper))
                .thenExecute(() -> PrestigeGameTests.withWorldRestored(helper, () -> {
                    PrestigeGameTests.runPrestigeCommand(helper); // an offer, so the next Prestige re-rolls
                    List<RunArea> tries = CandidateAreaGameTests.predictReRoll(server, seed, 4);
                    // Tuff and leaves (no GT recipe uses them) in candidate 1, and clay (one does) in the 4th area
                    // tried. Were tuff and leaves new, the bias would keep candidate 2 and replace candidate 3 by
                    // the 4th area; as nothing in the first 3 is new, the bias is waived and they are offered.
                    List<Runnable> undo = new ArrayList<>();
                    undo.add(place(server.overworld(), tries.get(0), List.of(Blocks.TUFF.defaultBlockState(),
                            Blocks.OAK_LEAVES.defaultBlockState().setValue(LeavesBlock.PERSISTENT, true))));
                    undo.add(place(server.overworld(), tries.get(3), List.of(Blocks.CLAY.defaultBlockState())));
                    try {
                        GameTests.withKnowledge(server, List.of(), () -> CandidateAreaGameTests.reRoll(helper, seed));
                        List<CandidateArea> offered = CandidateAreas.offered(server);
                        CandidatePreview first = offered.get(0).preview();
                        helper.assertTrue(first.blocks().contains(id(Blocks.TUFF.defaultBlockState())),
                                "Precondition: candidate 1 holds tuff, got " + first.blocks());
                        helper.assertTrue(first.newBlocks().isEmpty(),
                                "Candidate 1's only new blocks are used by no GT recipe, so it has none, got " + first.newBlocks());
                        helper.assertFalse(first.offersSomethingNew(), "Candidate 1 offers nothing new: " + first);
                        List<RunArea> areas = offered.stream().map(CandidateArea::area).toList();
                        helper.assertTrue(areas.equals(tries.subList(0, 3)),
                                "With nothing new in the first 3 areas the bias is waived, offering " + tries.subList(0, 3)
                                        + ", got " + areas);
                    } finally {
                        undo.forEach(Runnable::run);
                    }
                }))
                .thenSucceed();
    }

    /**
     * Places the states {@code placing} gives (once the EMC map is built) underground in the first candidate a re-roll with this seed offers, re-rolls with only the
     * superflat terrain known, checks each state is in that candidate's blocks, has EMC and isn't known (so a block
     * missing from the undiscovered list is missing for the rule's sake), and hands its preview to {@code check}.
     */
    private static void withBlocksInFirstCandidate(GameTestHelper helper, long seed, Supplier<List<BlockState>> placing,
            Consumer<CandidatePreview> check) {
        GameTests.rebuildEmcMap(helper);
        MinecraftServer server = helper.getLevel().getServer();
        helper.startSequence()
                .thenWaitUntil(() -> GameTests.assertEmcMapBuilt(helper))
                .thenExecute(() -> PrestigeGameTests.withWorldRestored(helper, () -> {
                    List<BlockState> states = placing.get();
                    PrestigeGameTests.runPrestigeCommand(helper); // an offer, so the next Prestige re-rolls
                    List<RunArea> predicted = CandidateAreaGameTests.predictReRoll(server, seed);
                    Runnable undo = place(server.overworld(), predicted.get(0), states);
                    try {
                        GameTests.withKnowledge(server, List.of(), () -> {
                            CandidateAreaGameTests.reRoll(helper, seed);
                            List<CandidateArea> offered = CandidateAreas.offered(server);
                            helper.assertTrue(offered.get(0).area().equals(predicted.get(0)),
                                    "The re-roll should offer " + predicted.get(0) + " first, got " + offered);
                            CandidatePreview preview = offered.get(0).preview();
                            for (BlockState state : states) {
                                ItemStack stack = new ItemStack(state.getBlock());
                                helper.assertTrue(preview.blocks().contains(id(state)),
                                        "Precondition: candidate 1 holds " + id(state) + ", got " + preview.blocks());
                                helper.assertTrue(IEMCProxy.INSTANCE.hasValue(stack), "Precondition: " + id(state) + " has EMC");
                                helper.assertFalse(WorldEmc.knows(server, stack), "Precondition: " + id(state) + " isn't known");
                            }
                            check.accept(preview);
                        });
                    } finally {
                        undo.run();
                    }
                }))
                .thenSucceed();
    }

    /**
     * Places the states underground in the area's centre chunk, 2 blocks apart so none updates another's shape.
     * @return what puts the blocks back
     */
    private static Runnable place(ServerLevel level, RunArea area, List<BlockState> states) {
        BlockPos start = new BlockPos(area.centre().getMinBlockX() + 1, level.getMinBuildHeight() + 10, area.centre().getMinBlockZ() + 1);
        Map<BlockPos, BlockState> was = new java.util.LinkedHashMap<>();
        for (int i = 0; i < states.size(); i++) {
            BlockPos at = start.east(2 * (i % 7)).south(2 * (i / 7));
            was.put(at, level.getBlockState(at));
            level.setBlock(at, states.get(i), 2);
        }
        return () -> was.forEach((at, state) -> level.setBlock(at, state, 2));
    }

    /**
     * A GT surface rock ({@code gtceu:*_indicator}) with EMC: a GT crafting recipe makes them, but nothing uses them.
     * Which ones have EMC depends on what their material is worth, so this takes the first (by id) that has any.
     */
    private static Block surfaceRock(GameTestHelper helper) {
        Block found = BuiltInRegistries.BLOCK.keySet().stream().sorted()
                .filter(id -> id.getNamespace().equals("gtceu") && id.getPath().endsWith("_indicator"))
                .map(BuiltInRegistries.BLOCK::get)
                .filter(block -> block.asItem() != Items.AIR && IEMCProxy.INSTANCE.hasValue(new ItemStack(block)))
                .findFirst().orElse(null);
        helper.assertTrue(found != null, "Precondition: some GT surface rock has EMC");
        return found;
    }

    private static ResourceLocation id(BlockState state) {
        return BuiltInRegistries.ITEM.getKey(state.getBlock().asItem());
    }
}
