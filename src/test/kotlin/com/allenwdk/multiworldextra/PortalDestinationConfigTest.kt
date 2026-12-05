package com.allenwdk.multiworldextra

import com.allenwdk.multiworldextra.PortalDestinationConfig.PortalType.END
import com.allenwdk.multiworldextra.PortalDestinationConfig.PortalType.NETHER
import net.minecraft.core.registries.Registries
import net.minecraft.resources.Identifier
import net.minecraft.resources.ResourceKey
import net.minecraft.world.level.Level
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PortalDestinationConfigTest {
    @Test
    fun `旧配置或空映射没有传送门规则`() {
        assertTrue(PortalDestinationConfig.parse(null).isEmpty())
        assertTrue(PortalDestinationConfig.parse(emptyMap<String, Any>()).isEmpty())
    }

    @Test
    fun `来源维度和传送门类型分别配置且允许覆盖原版维度`() {
        val routes = PortalDestinationConfig.parse(mapOf(
            "world1:overworld" to mapOf("nether" to "world1:the_nether", "end" to "world1:the_end"),
            "minecraft:the_end" to mapOf("end" to "world1:overworld")
        ))

        assertEquals(mapOf(
            dimension("world1:overworld") to mapOf(NETHER to dimension("world1:the_nether"), END to dimension("world1:the_end")),
            Level.END to mapOf(END to dimension("world1:overworld"))
        ), routes)
    }

    @Test
    fun `跳过无效规则并保留同一维度下有效的规则`() {
        val routes = PortalDestinationConfig.parse(mapOf(
            "world1:overworld" to mapOf("nether" to "world1:the_nether", "end" to "world1:无效", "gateway" to "world1:the_end"),
            "world1:Bad" to mapOf("end" to "world1:the_end"),
            "world1:the_end" to false
        ))

        assertEquals(mapOf(dimension("world1:overworld") to mapOf(NETHER to dimension("world1:the_nether"))), routes)
    }

    private fun dimension(id: String): ResourceKey<Level> = ResourceKey.create(Registries.DIMENSION, Identifier.parse(id))
}
