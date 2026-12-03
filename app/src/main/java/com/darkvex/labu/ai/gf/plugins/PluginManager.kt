package com.darkvex.labu.ai.gf.plugins

import com.darkvex.labu.ai.gf.core.debug.DebugLogger
import com.darkvex.labu.ai.gf.core.debug.LogCategory
import com.darkvex.labu.ai.gf.core.security.InputSanitizer
import com.darkvex.labu.ai.gf.data.config.LabuConfigStore
import com.darkvex.labu.ai.gf.data.config.PluginManifestConfig
import com.darkvex.labu.ai.gf.data.storage.FileSystemManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/**
 * Manages the built-in Plugin Store (`/Labu_AI/Plugins/` + `labu_config.json`)
 * supporting Hot Reload for Tools, MCPs, Agents, Themes, Automations, and Skills.
 */
class PluginManager(
    private val configStore: LabuConfigStore,
    private val fileSystem: FileSystemManager,
    private val logger: DebugLogger
) {
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true }

    private val _hotReloadEpoch = MutableStateFlow(0L)
    val hotReloadEpoch: StateFlow<Long> = _hotReloadEpoch.asStateFlow()

    fun listPlugins(): List<PluginManifestConfig> = configStore.current.plugins

    suspend fun installPlugin(
        name: String,
        category: String,
        description: String,
        entryConfigJson: String = "{}",
        version: String = "1.0.0"
    ): PluginManifestConfig = withContext(Dispatchers.IO) {
        val cleanName = InputSanitizer.sanitizeText(name, 64).trim().ifBlank { "Custom Plugin" }
        val cleanCat = category.uppercase().takeIf {
            it in setOf("TOOL", "MCP", "AGENT", "THEME", "AUTOMATION", "SKILL")
        } ?: "SKILL"
        val plugin = PluginManifestConfig(
            id = "plugin_${UUID.randomUUID().toString().take(8)}",
            name = cleanName,
            category = cleanCat,
            version = InputSanitizer.sanitizeText(version, 24).ifBlank { "1.0.0" },
            description = InputSanitizer.sanitizeText(description, 256),
            entryConfigJson = InputSanitizer.sanitizeText(entryConfigJson, 4096).ifBlank { "{}" },
            enabled = true,
            hotReloadable = true,
            installedAtMs = System.currentTimeMillis()
        )
        configStore.installOrUpdatePlugin(plugin)
        File(fileSystem.pluginsDir(), "${plugin.id}.json").writeText(json.encodeToString(plugin))
        hotReload("Installed plugin '${plugin.name}'")
        plugin
    }

    suspend fun setPluginEnabled(pluginId: String, enabled: Boolean) {
        configStore.togglePlugin(pluginId, enabled)
        hotReload("Toggled plugin '$pluginId' enabled=$enabled")
    }

    suspend fun uninstallPlugin(pluginId: String) = withContext(Dispatchers.IO) {
        configStore.removePlugin(pluginId)
        File(fileSystem.pluginsDir(), "$pluginId.json").delete()
        hotReload("Removed plugin '$pluginId'")
    }

    fun hotReload(reason: String = "Manual hot reload"): Long {
        val next = _hotReloadEpoch.value + 1L
        _hotReloadEpoch.value = next
        logger.i(LogCategory.STARTUP, "PluginManager", "Hot Reload #$next ($reason), active=${configStore.current.plugins.count { it.enabled }}")
        return next
    }
}
