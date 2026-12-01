package io.github.vexedpanda.mcincremental.prestige.run;

import java.util.Optional;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Placing blocks against the world border, which is fitted to the Run area. Vanilla refuses any use of a block
 * outside the border (client and server check the clicked block's position), so a player could not place the Run
 * area's outermost blocks against the terrain beyond the border, nor against the border itself where there is air
 * beyond it. Here the border's wall acts as a solid face for placement: aiming at it within block reach with a
 * block in hand places that block at the Run area position touching the wall.
 * <p>
 * The client turns such an aim into a plain {@link BlockHitResult} on that inside position (an air or replaceable
 * block, which a {@link BlockItem} replaces), so the server sees an ordinary placement inside the border and needs
 * no change: nothing outside the border is ever clicked, used, broken or placed in. The client also outlines the
 * block that would be placed.
 */
public final class BorderPlacement {
    /** How far inside the wall the hit point is nudged to find the inside block. */
    private static final double NUDGE = 1.0E-4;

    private BorderPlacement() {}

    /**
     * The placement {@code player} would make with {@code hand} by aiming at the border's wall, or empty when the
     * normal pick ({@code pick}) should be used: the pick hit an entity or a block inside the border, the item in
     * {@code hand} isn't a block, the wall isn't within block reach, or the position touching the wall is taken.
     */
    public static Optional<BlockHitResult> placement(Player player, InteractionHand hand, HitResult pick) {
        ItemStack stack = player.getItemInHand(hand);
        if (!(stack.getItem() instanceof BlockItem)) return Optional.empty();
        return wallHit(player, pick).filter(hit -> new BlockPlaceContext(player, hand, stack, hit).replacingClickedOnBlock());
    }

    /**
     * Where the player's aim crosses the border's wall, as a hit on the Run area position touching the wall with the
     * face pointing back into the area, or empty when the normal pick wins (see {@link #placement}) or the wall is
     * out of block reach. Doesn't look at the held item or at what is at that position.
     */
    public static Optional<BlockHitResult> wallHit(Player player, HitResult pick) {
        Level level = player.level();
        WorldBorder border = level.getWorldBorder();
        if (pick != null && pick.getType() == HitResult.Type.ENTITY) return Optional.empty();
        if (pick != null && pick.getType() == HitResult.Type.BLOCK
                && border.isWithinBounds(((BlockHitResult) pick).getBlockPos())) {
            return Optional.empty();
        }
        Vec3 eye = player.getEyePosition();
        Vec3 look = player.getViewVector(1.0F);
        if (!border.isWithinBounds(eye.x, eye.z)) return Optional.empty();

        double tx = look.x > 0 ? (border.getMaxX() - eye.x) / look.x
                : look.x < 0 ? (border.getMinX() - eye.x) / look.x : Double.POSITIVE_INFINITY;
        double tz = look.z > 0 ? (border.getMaxZ() - eye.z) / look.z
                : look.z < 0 ? (border.getMinZ() - eye.z) / look.z : Double.POSITIVE_INFINITY;
        double t = Math.min(tx, tz);
        if (!(t <= player.blockInteractionRange())) return Optional.empty();
        // The face of the (real or imagined) block beyond the wall: it points back into the area.
        Direction inward = tx <= tz
                ? (look.x > 0 ? Direction.WEST : Direction.EAST)
                : (look.z > 0 ? Direction.NORTH : Direction.SOUTH);
        Vec3 point = eye.add(look.scale(t));
        BlockPos inside = BlockPos.containing(point.x + inward.getStepX() * NUDGE, point.y,
                point.z + inward.getStepZ() * NUDGE);
        if (level.isOutsideBuildHeight(inside) || !border.isWithinBounds(inside)) return Optional.empty();
        return Optional.of(new BlockHitResult(point, inward, inside, false));
    }
}
