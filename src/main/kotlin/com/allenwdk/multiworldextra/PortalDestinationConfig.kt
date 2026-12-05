package com.allenwdk.multiworldextra

import net.minecraft.core.registries.Registries
import net.minecraft.resources.Identifier
import net.minecraft.resources.ResourceKey
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.Level
import org.slf4j.LoggerFactory

object PortalDestinationConfig {
    private val LOGGER = LoggerFactory.getLogger("multiworld-extra")
    private const val SECTION = "portal_destinations"

    enum class PortalType(val configKey: String) {
        NETHER("nether"),
        END("end")
    }

    private data class Routes(
        val server: MinecraftServer,
        val destinations: Map<ResourceKey<Level>, Map<PortalType, ServerLevel>>
    )

    @Volatile
    private var routes: Routes? = null

    internal fun load(server: MinecraftServer) {
        val configured = try {
            parse(MultiWorldConfig.read(MultiWorldConfig.file())[SECTION])
        } catch (e: Exception) {
            LOGGER.warn("[MWE-KT] 无法读取传送门配置，将沿用原版传送", e)
            emptyMap()
        }

        val destinations = buildMap {
            for ((source, portals) in configured) {
                if (server.getLevel(source) == null) {
                    LOGGER.warn("[MWE-KT] 传送门来源维度 {} 未加载，已跳过", source.identifier())
                    continue
                }

                val loaded = buildMap {
                    for ((type, target) in portals) {
                        val level = server.getLevel(target)
                        if (level == null) {
                            LOGGER.warn("[MWE-KT] {} 的 {} 传送门目标维度 {} 未加载，已跳过",
                                source.identifier(), type.configKey, target.identifier())
                        } else {
                            put(type, level)
                        }
                    }
                }
                if (loaded.isNotEmpty()) put(source, loaded)
            }
        }
        routes = Routes(server, destinations)
        LOGGER.info("[MWE-KT] 已加载 {} 条传送门路由", destinations.values.sumOf { it.size })
    }

    internal fun clear(server: MinecraftServer) {
        if (routes?.server === server) routes = null
    }

    @JvmStatic
    fun destination(source: ServerLevel, type: PortalType): ServerLevel? {
        val current = routes ?: return null
        if (current.server !== source.server) return null
        return current.destinations[source.dimension()]?.get(type)
    }

    internal fun parse(value: Any?): Map<ResourceKey<Level>, Map<PortalType, ResourceKey<Level>>> {
        if (value == null) return emptyMap()
        if (value !is Map<*, *>) {
            LOGGER.warn("[MWE-KT] {} 必须是维度映射，已跳过", SECTION)
            return emptyMap()
        }

        return buildMap {
            for ((sourceId, portals) in value) {
                val source = parseDimension(sourceId)
                if (source == null || portals !is Map<*, *>) {
                    LOGGER.warn("[MWE-KT] {} 中的来源维度或传送门映射无效，已跳过 {}", SECTION, sourceId)
                    continue
                }

                val destinations = buildMap {
                    for ((name, targetId) in portals) {
                        val type = PortalType.entries.firstOrNull { it.configKey == name }
                        val target = parseDimension(targetId)
                        if (type == null || target == null) {
                            LOGGER.warn("[MWE-KT] {} 的传送门规则 {} → {} 无效，已跳过", sourceId, name, targetId)
                        } else {
                            put(type, target)
                        }
                    }
                }
                if (destinations.isNotEmpty()) put(source, destinations)
            }
        }
    }

    private fun parseDimension(value: Any?): ResourceKey<Level>? {
        val id = (value as? String)?.let(Identifier::tryParse) ?: return null
        return ResourceKey.create(Registries.DIMENSION, id)
    }
}
