package io.github.vexedpanda.mcincremental.prestige.client;

import java.util.Optional;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;

import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import io.github.vexedpanda.mcincremental.prestige.run.BorderPlacement;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

/**
 * The client side of {@link BorderPlacement}: a right-click aimed at the world border's wall with a block in hand
 * places it at the Run area position touching the wall, and that position is outlined as vanilla outlines the block
 * under the crosshair. The normal pick wins whenever it hits an entity or a block inside the border.
 */
@EventBusSubscriber(modid = McIncrementalPrestige.MODID, value = Dist.CLIENT)
public final class ClientBorderPlacement {
    private ClientBorderPlacement() {}

    @SubscribeEvent
    static void onUse(InputEvent.InteractionKeyMappingTriggered event) {
        if (!event.isUseItem()) return;
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.gameMode == null) return;
        InteractionHand hand = event.getHand();
        Optional<BlockHitResult> hit = BorderPlacement.placement(player, hand, minecraft.hitResult);
        if (hit.isEmpty() && hand == InteractionHand.MAIN_HAND && minecraft.hitResult instanceof BlockHitResult picked
                && picked.getType() == HitResult.Type.BLOCK
                && !player.level().getWorldBorder().isWithinBounds(picked.getBlockPos())) {
            // Vanilla stops at the main hand when it clicks a block outside the border, so the off hand never gets
            // its turn: give it one here, as it would get when clicking a block inside.
            hand = InteractionHand.OFF_HAND;
            hit = BorderPlacement.placement(player, hand, picked);
        }
        if (hit.isEmpty()) return;
        int count = player.getItemInHand(hand).getCount();
        InteractionResult result = minecraft.gameMode.useItemOn(player, hand, hit.get());
        if (!result.consumesAction()) return;
        // As vanilla's startUseItem after a consumed useItemOn: swing, and stop before the other hand.
        event.setCanceled(true);
        // Swing here: the event would swing its own hand, which may not be the one that placed.
        event.setSwingHand(false);
        if (result.shouldSwing()) {
            player.swing(hand);
            if (player.getItemInHand(hand).getCount() != count || minecraft.gameMode.hasInfiniteItems()) {
                minecraft.gameRenderer.itemInHandRenderer.itemUsed(hand);
            }
        }
    }

    @SubscribeEvent
    static void onRender(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_BLOCK_ENTITIES) return;
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.options.hideGui) return;
        Optional<BlockHitResult> hit = BorderPlacement.placement(player, InteractionHand.MAIN_HAND, minecraft.hitResult)
                .or(() -> BorderPlacement.placement(player, InteractionHand.OFF_HAND, minecraft.hitResult));
        if (hit.isEmpty()) return;
        // Vanilla's block outline: black at 40% over the block that would be placed, in camera-relative coordinates.
        Vec3 camera = event.getCamera().getPosition();
        AABB box = new AABB(hit.get().getBlockPos()).move(-camera.x, -camera.y, -camera.z);
        PoseStack pose = event.getPoseStack();
        MultiBufferSource.BufferSource buffers = minecraft.renderBuffers().bufferSource();
        VertexConsumer lines = buffers.getBuffer(RenderType.lines());
        LevelRenderer.renderLineBox(pose, lines, box, 0.0F, 0.0F, 0.0F, 0.4F);
        buffers.endBatch(RenderType.lines());
    }
}
