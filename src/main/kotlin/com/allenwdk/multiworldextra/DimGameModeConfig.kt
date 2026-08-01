package com.allenwdk.multiworldextra

import net.fabricmc.loader.api.FabricLoader
import net.minecraft.resources.ResourceKey
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.level.GameType
import net.minecraft.world.level.Level
import org.slf4j.LoggerFactory
import org.yaml.snakeyaml.Yaml
import java.io.FileInputStream

/**
 * YAML config loader for per-dimension game mode settings.
 * Reads [configDir]/multiworld-extra.yml and provides game mode lookup by dimension.
 */
object DimGameModeConfig {

    private val LOGGER = LoggerFactory.getLogger("multiworld-extra")
    private const val CONFIG_FILE_NAME = "multiworld-extra.yml"

    private var defaultMode: GameType = GameType.SURVIVAL
    private val dimensionModes = mutableMapOf<String, GameType>()
    private var loaded = false

    /** Lazily load the config file from the Fabric config directory. */
    private fun ensureLoaded() {
        if (loaded) return
        val path = FabricLoader.getInstance().configDir.resolve(CONFIG_FILE_NAME)

        try {
            if (!path.toFile().exists()) {
                LOGGER.info("[MWE-KT] Config not found, creating default: {}", path)
                path.toFile().writeText(buildDefaultConfig())
            }

            val yaml = Yaml()
            val data = yaml.load<Map<String, Any>>(FileInputStream(path.toFile()))
                ?: emptyMap()

            // Parse default mode.
            val defaultStr = (data["default_mode"] as? String)?.lowercase() ?: "survival"
            defaultMode = parseGameType(defaultStr) ?: GameType.SURVIVAL

            // Parse per-dimension modes.
            dimensionModes.clear()
            @Suppress("UNCHECKED_CAST")
            val dimModes = data["dimension_modes"] as? Map<String, String> ?: emptyMap()
            for ((dimKey, modeStr) in dimModes) {
                val gt = parseGameType(modeStr.lowercase())
                if (gt != null) {
                    dimensionModes[dimKey] = gt
                } else {
                    LOGGER.warn("[MWE-KT] Invalid game mode '{}' for dimension '{}', skipping", modeStr, dimKey)
                }
            }

            LOGGER.info("[MWE-KT] Config loaded: default={}, {} dimension overrides",
                defaultMode, dimensionModes.size)
        } catch (e: Exception) {
            LOGGER.warn("[MWE-KT] Failed to load config, falling back to defaults", e)
            defaultMode = GameType.SURVIVAL
            dimensionModes.clear()
        }

        loaded = true
    }

    /** Build the default YAML content. */
    private fun buildDefaultConfig(): String =
        """
        |# Default game mode when a dimension is not explicitly configured.
        |# Valid values: survival, creative, adventure, spectator
        |default_mode: survival
        |
        |# Per-dimension game mode overrides.
        |# Key format: "namespace:path" (dimension Identifier string)
        |dimension_modes:
        |  "minecraft:overworld": survival
        |  "minecraft:the_nether": adventure
        |  "minecraft:the_end": spectator
        """.trimMargin()

    /** Parse a game mode string to GameType. Returns null on invalid input. */
    private fun parseGameType(name: String): GameType? = try {
        GameType.byName(name)
    } catch (_: Exception) {
        null
    }

    /**
     * Look up the configured game mode for a dimension.
     * Falls back to [defaultMode] if the dimension is not explicitly configured.
     */
    @JvmStatic
    fun getGameModeForDimension(dimension: ResourceKey<Level>): GameType {
        ensureLoaded()
        val dimStr = dimension.identifier().toString()
        return dimensionModes[dimStr] ?: defaultMode
    }

    /**
     * Apply the configured game mode to a player for the given destination dimension.
     * Called after dimension switch, before/after inventory load.
     */
    @JvmStatic
    fun applyGameMode(player: ServerPlayer, dimension: ResourceKey<Level>) {
        val gameType = getGameModeForDimension(dimension)
        LOGGER.info("[MWE-KT] Applying game mode {} for dimension {}",
            gameType, dimension.identifier())
        player.setGameMode(gameType)
    }
}