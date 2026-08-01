package com.allenwdk.multiworldextra

import net.minecraft.nbt.CompoundTag
import net.minecraft.resources.ResourceKey
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.Level

object InventorySwap {

    private val SHARED_DIMENSIONS: Set<ResourceKey<Level>> = setOf(
        Level.OVERWORLD,
        Level.NETHER,
        Level.END
    )

    /**
     * Normalize a dimension resource key to a ResourceKey used as the inventory-swap cache key.
     * Shared dimensions (overworld/nether/end) all map to OVERWORLD.
     */
    @JvmStatic
    fun getEffectiveDimensionKey(dimension: ResourceKey<Level>): ResourceKey<Level> {
        return if (dimension in SHARED_DIMENSIONS) Level.OVERWORLD else dimension
    }

    /** Parse a NBT byte-string back to a CompoundTag */
    @JvmStatic
    fun parseTag(json: String): CompoundTag? = try {
        val bytes = json.toByteArray(Charsets.UTF_8)
        val stream = java.io.DataInputStream(java.io.ByteArrayInputStream(bytes))
        net.minecraft.nbt.NbtIo.read(stream, net.minecraft.nbt.NbtAccounter.defaultQuota())
    } catch (_: Exception) { null }

    /** Set shoulder entity via direct field access (avoids setter-triggered state updates) */
    @JvmStatic
    fun setShoulderEntityField(player: ServerPlayer, tag: CompoundTag?, isLeft: Boolean) {
        try {
            val fieldName = "shoulderEntity${if (isLeft) "Left" else "Right"}"
            val field = ServerPlayer::class.java.getDeclaredField(fieldName)
            @Suppress("UNCHECKED_CAST")
            (field as java.lang.reflect.Field).setAccessible(true)
            field.set(player, tag ?: CompoundTag())
        } catch (_: Exception) { /* ignore */ }
    }
}
