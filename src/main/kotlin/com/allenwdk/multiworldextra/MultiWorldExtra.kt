package com.allenwdk.multiworldextra

import net.fabricmc.fabric.api.entity.event.v1.ServerEntityLevelChangeEvents
import net.fabricmc.api.ModInitializer
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents
import org.slf4j.LoggerFactory

class MultiWorldExtra : ModInitializer {
    companion object {
        private val LOGGER = LoggerFactory.getLogger("multiworld-extra")
    }

    override fun onInitialize() {
        ServerLifecycleEvents.SERVER_STARTED.register(PortalDestinationConfig::load)
        ServerLifecycleEvents.END_DATA_PACK_RELOAD.register { server, _, success ->
            if (success) PortalDestinationConfig.load(server)
        }
        ServerLifecycleEvents.SERVER_STOPPED.register(PortalDestinationConfig::clear)

        // 维度切换：保存源维度 → 按配置处理游戏模式 → 目标维度不同时加载。
        ServerEntityLevelChangeEvents.AFTER_PLAYER_CHANGE_LEVEL.register { player, originLevel, destLevel ->
            try {
                val comp = ModComponents.COMPONENT_KEY.get(player)
                val originDim = InventorySwap.getEffectiveDimensionKey(originLevel.dimension())
                val destDim = InventorySwap.getEffectiveDimensionKey(destLevel.dimension())

                LOGGER.debug("[MWE-KT] DIM SWITCH: player={} {} → {}",
                    player.gameProfile.name, originDim, destDim)

                comp.saveInventory(player, originDim)
                DimGameModeConfig.applyGameModeForSwitch(player, originLevel.dimension(), destLevel.dimension())

                // 共享维度归一化后相同则不加载，保持当前背包。
                if (originDim != destDim) {
                    comp.loadInventory(player, destDim)
                }
            } catch (e: Exception) {
                // 事件处理器抛异常会直接崩服，这里兜底并记录。
                LOGGER.error("[MWE-KT] dimension switch handling failed for {}", player.gameProfile.name, e)
            }
        }
    }
}
