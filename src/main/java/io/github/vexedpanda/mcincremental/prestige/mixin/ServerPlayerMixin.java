package io.github.vexedpanda.mcincremental.prestige.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import io.github.vexedpanda.mcincremental.prestige.run.RunDimensionLock;
import net.minecraft.server.level.ServerPlayer;

/**
 * Shuts the End's exit portal during a Run ({@link RunDimensionLock#stopsEndCredits}): for a player who hasn't seen
 * the credits, {@code EndPortalBlock.entityInside} calls {@code showEndCredits()}, which takes the player out of the
 * End without going through {@code changeDimension}, so no NeoForge event can stop it.
 */
@Mixin(ServerPlayer.class)
public abstract class ServerPlayerMixin {
    @Inject(method = "showEndCredits", at = @At("HEAD"), cancellable = true)
    private void mcincremental_prestige$stayDuringRun(CallbackInfo ci) {
        if (RunDimensionLock.stopsEndCredits((ServerPlayer) (Object) this)) ci.cancel();
    }
}
