package com.allenwdk.multiworldextra.mixin;

import com.allenwdk.multiworldextra.PortalDestinationConfig;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.NetherPortalBlock;
import net.minecraft.world.level.dimension.BuiltinDimensionTypes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(NetherPortalBlock.class)
abstract class NetherPortalBlockMixin {
    @WrapOperation(method = "getPortalDestination", at = @At(value = "INVOKE", target =
        "Lnet/minecraft/server/MinecraftServer;getLevel(Lnet/minecraft/resources/ResourceKey;)Lnet/minecraft/server/level/ServerLevel;"))
    private ServerLevel multiworldExtra$selectDestination(MinecraftServer server, ResourceKey<Level> vanillaKey,
                                                         Operation<ServerLevel> original,
                                                         @Local(argsOnly = true) ServerLevel source,
                                                         @Share("destination") LocalRef<ServerLevel> destination) {
        ServerLevel configured = PortalDestinationConfig.destination(source, PortalDestinationConfig.PortalType.NETHER);
        destination.set(configured);
        return original.call(server, configured == null ? vanillaKey : configured.dimension());
    }

    @ModifyArg(method = "getPortalDestination", at = @At(value = "INVOKE", target =
        "Lnet/minecraft/world/level/block/NetherPortalBlock;getExitPortal(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/entity/Entity;Lnet/minecraft/core/BlockPos;Lnet/minecraft/core/BlockPos;ZLnet/minecraft/world/level/border/WorldBorder;)Lnet/minecraft/world/level/portal/TeleportTransition;"), index = 4)
    private boolean multiworldExtra$useNetherSearchRadius(boolean vanilla,
                                                         @Share("destination") LocalRef<ServerLevel> destination) {
        ServerLevel configured = destination.get();
        return vanilla || (configured != null && configured.dimensionTypeRegistration().is(BuiltinDimensionTypes.NETHER));
    }
}
