package com.allenwdk.multiworldextra.mixin;

import com.allenwdk.multiworldextra.ModComponents;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 重生拷贝兜底：CCA 的 ALWAYS_COPY 已处理常规重生，
 * 此注入覆盖其他直接调用 restoreFrom 的路径（copyFrom 为幂等深拷贝）。
 */
@Mixin(ServerPlayer.class)
public class ServerPlayerDimensionMixin {

    private static final Logger LOGGER = LoggerFactory.getLogger("multiworld-extra");

    @Inject(at = @At("TAIL"), method = "restoreFrom(Lnet/minecraft/server/level/ServerPlayer;Z)V")
    private void onCopyFrom(ServerPlayer oldPlayer, boolean keepInventory, CallbackInfo ci) {
        ServerPlayer newPlayer = (ServerPlayer) (Object) this;
        try {
            var newComp = ModComponents.COMPONENT_KEY.get(newPlayer);
            var oldComp = ModComponents.COMPONENT_KEY.get(oldPlayer);
            newComp.copyFrom(oldComp, newPlayer.level().registryAccess());
        } catch (Exception e) {
            LOGGER.error("[MWE-MC] restoreFrom fallback copy failed", e);
        }
    }
}