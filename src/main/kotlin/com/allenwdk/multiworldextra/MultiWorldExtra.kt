package com.allenwdk.multiworldextra

import net.fabricmc.fabric.api.entity.event.v1.ServerEntityLevelChangeEvents
import net.fabricmc.api.ModInitializer
import org.slf4j.LoggerFactory

class MultiWorldExtra : ModInitializer {
    private val LOGGER = LoggerFactory.getLogger("multiworld-extra")

    override fun onInitialize() {
        // Dimension switch event: save origin → apply game mode → conditionally load destination.
        ServerEntityLevelChangeEvents.AFTER_PLAYER_CHANGE_LEVEL.register { player, originLevel, destLevel ->
            val comp = ModComponents.COMPONENT_KEY.get(player)
            val originDim = InventorySwap.getEffectiveDimensionKey(originLevel.dimension())
            val destDim = InventorySwap.getEffectiveDimensionKey(destLevel.dimension())

            LOGGER.info("[MWE-KT] DIM SWITCH: player={} from {} → {}",
                player.gameProfile.name, originDim.toString(), destDim.toString())
            LOGGER.info("[MWE-KT] Before save — memory has {} dimensions", comp.getInventoryCount())

            // Always save the origin dimension's inventory to memory.
            comp.saveInventory(player, originDim)
            LOGGER.info("[MWE-KT] After saveInventory — memory now has {} dimensions", comp.getInventoryCount())

            // Apply game mode for the destination dimension (based on actual dim, not normalized).
            DimGameModeConfig.applyGameMode(player, destLevel.dimension())

            // Only load destination if it differs from origin (shared dims keep inventory).
            if (originDim != destDim) {
                comp.loadInventory(player, destDim)
                LOGGER.info("[MWE-KT] After loadInventory — memory still has {} dimensions", comp.getInventoryCount())
            } else {
                LOGGER.info("[MWE-KT] Same dimension (shared), skipping load")
            }
        }
    }
}
