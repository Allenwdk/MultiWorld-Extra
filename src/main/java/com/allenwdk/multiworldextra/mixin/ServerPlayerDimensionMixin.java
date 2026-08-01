package com.allenwdk.multiworldextra.mixin;

import com.allenwdk.multiworldextra.ModComponents;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Fallback for respawn copy — CCA's RespawnCopyStrategy.ALWAYS_COPY handles it,
 * but this extra reliability layer ensures data survives death.
 */
@Mixin(ServerPlayer.class)
public class ServerPlayerDimensionMixin {

    @Inject(at = @At("TAIL"), method = "restoreFrom(Lnet/minecraft/server/level/ServerPlayer;Z)V")
    private void onCopyFrom(ServerPlayer oldPlayer, boolean keepInventory, CallbackInfo ci) {
        ServerPlayer newPlayer = (ServerPlayer) (Object) this;
        try {
            var newComp = ModComponents.COMPONENT_KEY.get(newPlayer);
            var oldComp = ModComponents.COMPONENT_KEY.get(oldPlayer);
            newComp.copyFrom(oldComp, newPlayer.level().registryAccess());
        } catch (Exception ignored) {}
    }
}
