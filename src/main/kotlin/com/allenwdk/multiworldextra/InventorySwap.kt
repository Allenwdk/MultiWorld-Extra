package com.allenwdk.multiworldextra

import net.minecraft.resources.ResourceKey
import net.minecraft.world.level.Level

object InventorySwap {

    private val SHARED_DIMENSIONS: Set<ResourceKey<Level>> = setOf(
        Level.OVERWORLD,
        Level.NETHER,
        Level.END
    )

    /** 共享维度（主世界/下界/末地）归一化为 OVERWORLD 作为库存缓存键。 */
    @JvmStatic
    fun getEffectiveDimensionKey(dimension: ResourceKey<Level>): ResourceKey<Level> {
        return if (dimension in SHARED_DIMENSIONS) Level.OVERWORLD else dimension
    }
}