package io.github.vexedpanda.mcincremental.prestige.gametest;

import java.util.Optional;

import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import io.github.vexedpanda.mcincremental.prestige.run.BorderPlacement;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Placing blocks against the world border ({@link BorderPlacement}): the outermost Run area blocks can be placed
 * against the border's wall on every side, whether air or a block lies beyond it, and the server takes the
 * placement as vanilla while still refusing any use of a block outside the border. The test shrinks the world border
 * to a 7x7 square, so it has its own batch and puts the border back.
 */
@GameTestHolder(McIncrementalPrestige.MODID)
@PrefixGameTestTemplate(false)
public class BorderPlacementGameTests {
    private static final int SIZE = 7;

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "border_placement", timeoutTicks = 100)
    public static void theOutermostRunAreaBlocksCanBePlacedAgainstTheBorder(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        WorldBorder border = level.getWorldBorder();
        double borderX = border.getCenterX(), borderZ = border.getCenterZ(), borderSize = border.getSize();
        BlockPos base = helper.absolutePos(BlockPos.ZERO);
        int x0 = base.getX(), y0 = base.getY(), z0 = base.getZ();
        int x1 = x0 + SIZE - 1, z1 = z0 + SIZE - 1, mid = SIZE / 2, y = y0 + 2;
        ServerPlayer player = null;
        try {
            border.setCenter(x0 + SIZE / 2.0, z0 + SIZE / 2.0);
            border.setSize(SIZE);
            for (int dx = -1; dx <= SIZE; dx++) {
                for (int dz = -1; dz <= SIZE; dz++) {
                    level.setBlockAndUpdate(new BlockPos(x0 + dx, y0, z0 + dz), Blocks.STONE.defaultBlockState());
                    for (int dy = 1; dy <= 3; dy++) level.removeBlock(new BlockPos(x0 + dx, y0 + dy, z0 + dz), false);
                }
            }
            player = GameTests.joinedPlayer(helper, "builder");
            player.moveTo(x0 + SIZE / 2.0, y0 + 1, z0 + SIZE / 2.0, 0, 0);
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STONE, 64));

            // A real block just outside the east border, its west face pointing into the Run area.
            BlockPos outside = new BlockPos(x1 + 1, y, z0 + mid);
            level.setBlockAndUpdate(outside, Blocks.STONE.defaultBlockState());
            BlockPos eastEdge = new BlockPos(x1, y, z0 + mid);
            aim(player, -90);
            BlockHitResult onOutside = new BlockHitResult(
                    new Vec3(x1 + 1, player.getEyeY(), z0 + SIZE / 2.0), Direction.WEST, outside, false);
            // Vanilla refuses to use a block outside the border, so the server never places against it.
            use(player, onOutside);
            helper.assertTrue(level.getBlockState(eastEdge).isAir(),
                    "The server should refuse a use of a block outside the border");
            expectPlaced(helper, player, onOutside, eastEdge, Direction.WEST);

            // Air beyond the border: the border's wall itself is the face placed against.
            expectPlaced(helper, player, aim(player, 90), new BlockPos(x0, y, z0 + mid), Direction.EAST);
            expectPlaced(helper, player, aim(player, 0), new BlockPos(x0 + mid, y, z1), Direction.NORTH);
            expectPlaced(helper, player, aim(player, 180), new BlockPos(x0 + mid, y, z0), Direction.SOUTH);

            // Never: when the position touching the wall is taken, with no block in hand, when the pick hits a block
            // inside the border first, or when the wall is out of reach.
            HitResult north = aim(player, 180);
            helper.assertTrue(BorderPlacement.placement(player, InteractionHand.MAIN_HAND, north).isEmpty(),
                    "A taken position touching the wall should not be placed into again");
            level.removeBlock(new BlockPos(x0 + mid, y, z0), false);
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STICK));
            helper.assertTrue(BorderPlacement.placement(player, InteractionHand.MAIN_HAND, north).isEmpty(),
                    "Only a block in hand should be placed against the wall");
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STONE, 64));
            BlockHitResult inside = new BlockHitResult(Vec3.atCenterOf(new BlockPos(x0 + mid, y0, z0 + 1)),
                    Direction.UP, new BlockPos(x0 + mid, y0, z0 + 1), false);
            helper.assertTrue(BorderPlacement.placement(player, InteractionHand.MAIN_HAND, inside).isEmpty(),
                    "A block hit inside the border should win over the wall");
            helper.assertTrue(BorderPlacement.wallHit(player, aim(player, 180, -80)).isEmpty(),
                    "A wall out of block reach should not be placed against");
        } finally {
            if (player != null) player.discard();
            for (int dx = -1; dx <= SIZE; dx++) {
                for (int dz = -1; dz <= SIZE; dz++) {
                    for (int dy = 1; dy <= 3; dy++) level.removeBlock(new BlockPos(x0 + dx, y0 + dy, z0 + dz), false);
                }
            }
            border.setCenter(borderX, borderZ);
            border.setSize(borderSize);
        }
        helper.succeed();
    }

    /** Turns the player level to {@code yaw} and returns its pick as a miss (nothing but air within reach). */
    private static HitResult aim(ServerPlayer player, float yaw) {
        return aim(player, yaw, 0);
    }

    /** As {@link #aim(ServerPlayer, float)}, also pitched; the head is turned too, as the view follows the head. */
    private static HitResult aim(ServerPlayer player, float yaw, float pitch) {
        player.setYRot(yaw);
        player.setYHeadRot(yaw);
        player.yHeadRotO = yaw;
        player.setXRot(pitch);
        return miss(player);
    }

    private static HitResult miss(ServerPlayer player) {
        Vec3 look = player.getViewVector(1.0F);
        Vec3 end = player.getEyePosition().add(look.scale(player.blockInteractionRange()));
        return BlockHitResult.miss(end, Direction.getNearest(look.x, look.y, look.z), BlockPos.containing(end));
    }

    private static void expectPlaced(GameTestHelper helper, ServerPlayer player, HitResult pick, BlockPos expected,
            Direction inward) {
        Optional<BlockHitResult> hit = BorderPlacement.placement(player, InteractionHand.MAIN_HAND, pick);
        helper.assertTrue(hit.isPresent(), "Aiming at the wall should place at " + expected);
        helper.assertTrue(hit.get().getBlockPos().equals(expected) && hit.get().getDirection() == inward,
                "Expected a placement at " + expected + " facing " + inward + ", got " + hit.get().getBlockPos()
                        + " facing " + hit.get().getDirection());
        use(player, hit.get());
        helper.assertTrue(player.level().getBlockState(expected).is(Blocks.STONE),
                "The server should place the block at " + expected);
    }

    /** The packet a client sends for a right-click on {@code hit} with the main hand. */
    private static void use(ServerPlayer player, BlockHitResult hit) {
        player.connection.handleUseItemOn(new ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND, hit, 0));
    }
}
