package com.allenwdk.multiworldextra.mixin;

import com.allenwdk.multiworldextra.PortalDestinationConfig;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.PlayerSpawnFinder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Relative;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.EndPortalBlock;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.portal.PortalShape;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.level.storage.LevelData;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(EndPortalBlock.class)
abstract class EndPortalBlockMixin {
    @Inject(method = "getPortalDestination", at = @At("HEAD"), cancellable = true)
    private void multiworldExtra$resolveDestination(ServerLevel source, Entity entity, BlockPos pos,
                                                   CallbackInfoReturnable<TeleportTransition> cir,
                                                   @Share("destination") LocalRef<ServerLevel> destination) {
        ServerLevel configured = PortalDestinationConfig.destination(source, PortalDestinationConfig.PortalType.END);
        if (configured == null) return;

        if (configured.dimension() == Level.END || configured.dimensionType().skybox() == DimensionType.Skybox.END) {
            destination.set(configured);
        } else {
            cir.setReturnValue(multiworldExtra$exitTo(configured, entity));
        }
    }

    // 前往末地型目标时进入原版的平台分支，包括从默认末地出发的情况。
    @ModifyVariable(method = "getPortalDestination", at = @At("STORE"), ordinal = 0)
    private boolean multiworldExtra$selectReturnBranch(boolean vanilla,
                                                     @Share("destination") LocalRef<ServerLevel> destination) {
        return vanilla && destination.get() == null;
    }

    @ModifyArg(method = "getPortalDestination", at = @At(value = "INVOKE", target =
        "Lnet/minecraft/server/MinecraftServer;getLevel(Lnet/minecraft/resources/ResourceKey;)Lnet/minecraft/server/level/ServerLevel;"), index = 0)
    private ResourceKey<Level> multiworldExtra$selectDimension(ResourceKey<Level> vanillaKey,
                                                              @Share("destination") LocalRef<ServerLevel> destination) {
        ServerLevel configured = destination.get();
        return configured == null ? vanillaKey : configured.dimension();
    }

    @WrapOperation(method = "entityInside", at = @At(value = "INVOKE", target =
        "Lnet/minecraft/server/level/ServerPlayer;showEndCredits()V"))
    private void multiworldExtra$useConfiguredExit(ServerPlayer player, Operation<Void> original,
                                                  @Local(argsOnly = true) BlockPos pos) {
        if (PortalDestinationConfig.destination(player.level(), PortalDestinationConfig.PortalType.END) != null) {
            player.setAsInsidePortal((EndPortalBlock) (Object) this, pos);
        } else {
            original.call(player);
        }
    }

    @Unique
    private static TeleportTransition multiworldExtra$exitTo(ServerLevel target, Entity entity) {
        if (entity instanceof ServerPlayer player) {
            ServerPlayer.RespawnConfig respawn = player.getRespawnConfig();
            if (respawn != null && respawn.respawnData().dimension() == target.dimension()) {
                TeleportTransition transition = player.findRespawnPositionAndUseSpawnBlock(false, TeleportTransition.DO_NOTHING);
                if (transition.newLevel() == target && !transition.missingRespawnBlock()) return transition;
            }
        }

        // 出生坐标由存档共享，在目标维度的边界和地形中寻找落点。
        LevelData.RespawnData spawn = target.getWorldBorderAdjustedRespawnData(target.getRespawnData());
        var spawnSearch = PlayerSpawnFinder.findSpawn(target, spawn.pos());
        target.getServer().managedBlock(spawnSearch::isDone);
        Vec3 position = spawnSearch.join();
        if (!(entity instanceof ServerPlayer)) {
            position = PortalShape.findCollisionFreePosition(position, target, entity, entity.getDimensions(entity.getPose()));
        }

        return new TeleportTransition(target, position, Vec3.ZERO, spawn.yaw(), spawn.pitch(),
            Relative.union(Relative.DELTA, Relative.ROTATION),
            TeleportTransition.PLAY_PORTAL_SOUND.then(TeleportTransition.PLACE_PORTAL_TICKET));
    }
}
