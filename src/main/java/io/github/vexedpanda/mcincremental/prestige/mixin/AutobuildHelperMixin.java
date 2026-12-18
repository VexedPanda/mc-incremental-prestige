package io.github.vexedpanda.mcincremental.prestige.mixin;

import java.math.BigInteger;
import java.util.Map;
import java.util.function.BiFunction;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.gregtechceu.gtceu.api.multiblock.util.AutobuildHelper;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;

import io.github.vexedpanda.mcincremental.prestige.emc.TerminalEmc;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The GregTech Terminal's auto-build pays for blocks the player lacks from the world's EMC balance ({@link
 * TerminalEmc}). In {@code AutobuildHelper.autobuild}, each structure position to fill takes one block from what was
 * fetched from the inventory ({@code whatWeHave.merge(item, -1, sum)}), then from AE2 ({@code whatWeHaveAE.merge}, the
 * method's third {@code Map.merge} call); a negative count means none is left and the position is skipped. Where AE2
 * has none either, the block is taken from the inventory's other slots, else bought from the balance, and the count
 * reported as 0 so GregTech places it. If {@code placeAsPlayer} then fails, a bought block is refunded and its stack
 * emptied, so GregTech's give-back ({@code placeItemBackInInventory}) hands over nothing. The bought blocks are listed
 * just before GregTech's list of placed blocks (the method's second {@code printBlockList} call).
 *
 * <p>Targets the Pack's pinned GregTech build (4b71606); GregTech is a required dependency, so a mismatch fails loudly.
 */
@Mixin(value = AutobuildHelper.class, remap = false)
public abstract class AutobuildHelperMixin {
    private static final String AUTOBUILD = "autobuild";

    @WrapOperation(method = AUTOBUILD, at = @At(value = "INVOKE", ordinal = 2,
            target = "Ljava/util/Map;merge(Ljava/lang/Object;Ljava/lang/Object;Ljava/util/function/BiFunction;)Ljava/lang/Object;"))
    private static Object mcincremental_prestige$payFromEmc(Map<Object, Object> fromAe, Object item, Object minusOne,
            BiFunction<Object, Object, Object> sum, Operation<Object> original, @Local(argsOnly = true) ServerPlayer player,
            @Share("emcPaid") LocalRef<BigInteger> emcPaid) {
        Object left = original.call(fromAe, item, minusOne, sum);
        if (!(left instanceof Integer count) || count >= 0 || !(item instanceof Item block)) return left;
        if (TerminalEmc.takeFromInventory(player, block)) return 0;
        BigInteger paid = TerminalEmc.pay(player, block);
        if (paid == null) return left;
        emcPaid.set(paid);
        return 0;
    }

    @WrapOperation(method = AUTOBUILD, at = @At(value = "INVOKE",
            target = "Lcom/gregtechceu/gtceu/api/multiblock/util/AutobuildHelper;placeAsPlayer(Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/item/ItemStack;)Z"))
    private static boolean mcincremental_prestige$refundIfNotPlaced(ServerPlayer player, BlockPos pos, BlockState state,
            ItemStack stack, Operation<Boolean> original, @Share("emcPaid") LocalRef<BigInteger> emcPaid,
            @Share("emcPurchases") LocalRef<TerminalEmc.Purchases> purchases) {
        boolean placed = original.call(player, pos, state, stack);
        BigInteger paid = emcPaid.get();
        if (paid == null) return placed;
        emcPaid.set(null);
        if (placed) {
            if (purchases.get() == null) purchases.set(new TerminalEmc.Purchases());
            purchases.get().placed(stack.getItem(), paid);
        } else {
            TerminalEmc.refund(player, paid);
            stack.setCount(0);
        }
        return placed;
    }

    @Inject(method = AUTOBUILD, at = @At(value = "INVOKE", ordinal = 1,
            target = "Lcom/gregtechceu/gtceu/api/multiblock/util/AutobuildHelper;printBlockList(Lnet/minecraft/network/chat/Component;Ljava/util/Map;Lnet/minecraft/world/entity/player/Player;)V"))
    private static void mcincremental_prestige$reportEmcPurchases(CallbackInfo ci, @Local(argsOnly = true) ServerPlayer player,
            @Share("emcPurchases") LocalRef<TerminalEmc.Purchases> purchases) {
        if (purchases.get() != null) purchases.get().report(player);
    }
}
