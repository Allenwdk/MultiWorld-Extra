package com.allenwdk.multiworldextra

import net.fabricmc.loader.api.FabricLoader
import net.minecraft.resources.ResourceKey
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.level.GameType
import net.minecraft.world.level.Level
import org.slf4j.LoggerFactory
import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.constructor.SafeConstructor
import java.io.FileInputStream

/**
 * 按维度配置游戏模式的 YAML 配置加载器。
 * 读取 [configDir]/multiworld-extra.yml，按文件修改时间自动热重载。
 */
object DimGameModeConfig {

    private val LOGGER = LoggerFactory.getLogger("multiworld-extra")
    private const val CONFIG_FILE_NAME = "multiworld-extra.yml"

    private var defaultMode: GameType = GameType.SURVIVAL
    private val dimensionModes = mutableMapOf<String, GameType>()
    private var lastModified = 0L

    /** 按文件 mtime 检测变更并（重）加载；单条坏配置只跳过该条，不影响整份配置。 */
    private fun ensureLoaded() {
        val file = FabricLoader.getInstance().configDir.resolve(CONFIG_FILE_NAME).toFile()
        if (!file.exists()) {
            try {
                file.writeText(defaultConfigText())
                LOGGER.info("[MWE-KT] Config not found, created default: {}", file)
            } catch (e: Exception) {
                LOGGER.warn("[MWE-KT] Failed to create default config", e)
            }
        }

        val mtime = file.lastModified()
        if (mtime != 0L && mtime == lastModified) return

        try {
            // SafeConstructor 禁止 YAML 实例化任意 Java 对象。
            val yaml = Yaml(SafeConstructor(LoaderOptions()))
            val data = FileInputStream(file).use { yaml.load<Any>(it) }
            val map = data as? Map<*, *> ?: emptyMap<Any, Any>()

            val defaultStr = (map["default_mode"] as? String)?.lowercase() ?: "survival"
            defaultMode = parseGameType(defaultStr) ?: GameType.SURVIVAL

            dimensionModes.clear()
            val dimModes = map["dimension_modes"] as? Map<*, *>
            if (dimModes != null) {
                for ((k, v) in dimModes) {
                    val dimKey = k as? String
                    val modeStr = v as? String
                    if (dimKey == null || modeStr == null) {
                        LOGGER.warn("[MWE-KT] Invalid dimension_modes entry ({}: {}), skipping", k, v)
                        continue
                    }
                    val gt = parseGameType(modeStr.lowercase())
                    if (gt != null) {
                        dimensionModes[dimKey] = gt
                    } else {
                        LOGGER.warn("[MWE-KT] Invalid game mode '{}' for dimension '{}', skipping", modeStr, dimKey)
                    }
                }
            }

            lastModified = mtime
            LOGGER.info("[MWE-KT] Config loaded: default={}, {} dimension overrides",
                defaultMode, dimensionModes.size)
        } catch (e: Exception) {
            LOGGER.warn("[MWE-KT] Failed to load config, falling back to defaults", e)
            defaultMode = GameType.SURVIVAL
            dimensionModes.clear()
            // 记录 mtime：坏文件不会每次调用都重试，修复保存后自动重载。
            lastModified = mtime
        }
    }

    /** 默认配置以打包资源 multiworld-extra.yml 为唯一来源。 */
    private fun defaultConfigText(): String =
        DimGameModeConfig::class.java.getResourceAsStream("/$CONFIG_FILE_NAME")?.use {
            it.readBytes().toString(Charsets.UTF_8)
        } ?: "default_mode: survival\n"

    private fun parseGameType(name: String): GameType? = try {
        GameType.byName(name)
    } catch (_: Exception) {
        null
    }

    @JvmStatic
    fun getGameModeForDimension(dimension: ResourceKey<Level>): GameType {
        ensureLoaded()
        return dimensionModes[dimension.identifier().toString()] ?: defaultMode
    }

    /**
     * 维度切换时应用游戏模式：源/目标维度配置的模式相同则保持玩家当前模式
     * （不覆盖管理员手动设置的模式），不同才切换为目标维度的配置模式。
     */
    @JvmStatic
    fun applyGameModeForSwitch(player: ServerPlayer, origin: ResourceKey<Level>, destination: ResourceKey<Level>) {
        val originMode = getGameModeForDimension(origin)
        val destMode = getGameModeForDimension(destination)
        if (originMode == destMode) {
            LOGGER.debug("[MWE-KT] Same configured mode {} for {} → {} — keeping current mode",
                originMode, origin.identifier(), destination.identifier())
            return
        }
        LOGGER.debug("[MWE-KT] Applying game mode {} for dimension {}", destMode, destination.identifier())
        player.setGameMode(destMode)
    }
}