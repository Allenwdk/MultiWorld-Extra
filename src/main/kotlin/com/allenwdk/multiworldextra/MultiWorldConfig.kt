package com.allenwdk.multiworldextra

import net.fabricmc.loader.api.FabricLoader
import org.slf4j.LoggerFactory
import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.constructor.SafeConstructor
import java.io.File

internal object MultiWorldConfig {
    private val LOGGER = LoggerFactory.getLogger("multiworld-extra")
    private const val FILE_NAME = "multiworld-extra.yml"

    fun file(): File {
        val file = FabricLoader.getInstance().configDir.resolve(FILE_NAME).toFile()
        if (!file.exists()) {
            try {
                val defaults = checkNotNull(javaClass.getResource("/$FILE_NAME"))
                file.writeText(defaults.readText())
                LOGGER.info("[MWE-KT] 已创建默认配置 {}", file)
            } catch (e: Exception) {
                LOGGER.warn("[MWE-KT] 无法创建默认配置", e)
            }
        }
        return file
    }

    fun read(file: File): Map<*, *> {
        val yaml = Yaml(SafeConstructor(LoaderOptions()))
        return file.inputStream().use { yaml.load<Any>(it) } as? Map<*, *> ?: emptyMap<Any, Any>()
    }
}
