package com.darkvex.labu.ai.gf.brain

import com.darkvex.labu.ai.gf.core.debug.DebugLogger
import com.darkvex.labu.ai.gf.core.debug.LogCategory
import com.darkvex.labu.ai.gf.core.security.InputSanitizer
import com.darkvex.labu.ai.gf.core.security.SecureVault
import com.darkvex.labu.ai.gf.data.config.LabuConfigStore
import com.darkvex.labu.ai.gf.data.config.McpConnectorConfig
import com.darkvex.labu.ai.gf.data.config.PromptFileManager
import com.darkvex.labu.ai.gf.memory.MemorySystem
import com.darkvex.labu.ai.gf.plugins.PluginManager
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.UUID

/**
 * AI Core Super Admin Controller:
 * Gives Core Agent 00 audited self-modification rights over:
 * - Own System Prompt & JSON/YAML Prompt files (+ automatic backups & restore)
 * - Sub-Agent Configs (01..10 & custom dynamic agents)
 * - Tool / Device / Network / Telegram Permissions
 * - Runtime Memory across scopes (short, long, project, user, agent, conversation)
 * - Plugin Install / Toggle / Remove with Hot Reload
 * - Dynamic MCP Server Add / Remove / Restart
 */
class SuperAdminController(
    private val configStore: LabuConfigStore,
    private val promptFiles: PromptFileManager,
    private val memorySystem: MemorySystem,
    private val pluginManager: PluginManager,
    private val vault: SecureVault,
    private val logger: DebugLogger
) {
    suspend fun initializePromptFiles(defaultPrompt: String) {
        promptFiles.ensureInitialized(defaultPrompt)
    }

    suspend fun getPromptDocument(format: String): String = promptFiles.readPromptRaw(format)

    suspend fun listPromptBackups(): List<String> = promptFiles.listBackups().map { it.name }

    suspend fun updateSystemPrompt(newPrompt: String, format: String = configStore.current.superAdmin.promptFormat): JsonObject {
        if (!configStore.current.superAdmin.superAdminEnabled) {
            return errorJson("Super Admin mode is currently disabled in settings.")
        }
        val res = promptFiles.updateSystemPromptText(newPrompt, format)
        return res.fold(
            onSuccess = { doc ->
                configStore.updateSuperAdmin { prev ->
                    prev.copy(
                        promptFormat = if (format.equals("YAML", true)) "YAML" else "JSON",
                        activeSystemPromptOverride = doc.systemPrompt,
                        promptVersion = doc.version,
                        lastModifiedAtMs = System.currentTimeMillis()
                    )
                }
                logger.i(LogCategory.AGENT, "SuperAdmin", "Updated System Prompt v${doc.version} (${doc.systemPrompt.length} chars)")
                buildJsonObject {
                    put("ok", true)
                    put("version", doc.version)
                    put("result", "System prompt updated (v${doc.version}) with automatic backup.")
                }
            },
            onFailure = { err -> errorJson(err.message ?: "Prompt update failed") }
        )
    }

    suspend fun writeRawPromptFile(format: String, rawContent: String): JsonObject {
        if (!configStore.current.superAdmin.superAdminEnabled) {
            return errorJson("Super Admin mode is disabled.")
        }
        val res = promptFiles.writePromptRaw(format, rawContent, createBackupFirst = true)
        return res.fold(
            onSuccess = { file ->
                logger.i(LogCategory.AGENT, "SuperAdmin", "Edited ${file.name}")
                buildJsonObject {
                    put("ok", true)
                    put("file", file.name)
                    put("result", "Saved ${file.name} and created backup snapshot.")
                }
            },
            onFailure = { err -> errorJson(err.message ?: "Invalid prompt file content") }
        )
    }

    suspend fun backupPromptSnapshot(format: String): JsonObject {
        val file = promptFiles.createBackupSnapshot(format)
        return buildJsonObject {
            put("ok", true)
            put("backupFile", file.name)
            put("result", "Created prompt backup ${file.name}")
        }
    }

    suspend fun restorePromptBackup(filename: String): JsonObject {
        val res = promptFiles.restoreBackup(filename)
        return res.fold(
            onSuccess = { content ->
                logger.i(LogCategory.AGENT, "SuperAdmin", "Restored prompt backup $filename")
                buildJsonObject {
                    put("ok", true)
                    put("length", content.length)
                    put("result", "Restored prompt backup $filename")
                }
            },
            onFailure = { err -> errorJson(err.message ?: "Restore failed") }
        )
    }

    suspend fun updateToolPermissions(
        allowDeviceControl: Boolean? = null,
        allowExternalConnectors: Boolean? = null,
        allowTelegramDispatch: Boolean? = null,
        superAdminEnabled: Boolean? = null
    ): JsonObject {
        val updated = configStore.update { cfg ->
            cfg.copy(
                allowDeviceControl = allowDeviceControl ?: cfg.allowDeviceControl,
                allowExternalConnectors = allowExternalConnectors ?: cfg.allowExternalConnectors,
                allowTelegramDispatch = allowTelegramDispatch ?: cfg.allowTelegramDispatch,
                superAdmin = cfg.superAdmin.copy(
                    superAdminEnabled = superAdminEnabled ?: cfg.superAdmin.superAdminEnabled
                )
            )
        }
        logger.i(LogCategory.PERMISSION, "SuperAdmin", "Updated runtime tool permissions")
        return buildJsonObject {
            put("ok", true)
            put("allowDeviceControl", updated.allowDeviceControl)
            put("allowExternalConnectors", updated.allowExternalConnectors)
            put("allowTelegramDispatch", updated.allowTelegramDispatch)
            put("superAdminEnabled", updated.superAdmin.superAdminEnabled)
        }
    }

    suspend fun writeRuntimeMemory(scope: String, key: String, value: String): JsonObject {
        val cleanScope = scope.lowercase().takeIf {
            it in setOf("short", "long", "project", "user", "agent", "conversation")
        } ?: "long"
        memorySystem.rememberFact(key = key, category = cleanScope, value = value)
        return buildJsonObject {
            put("ok", true)
            put("scope", cleanScope)
            put("key", key)
            put("result", "Runtime memory saved under scope '$cleanScope'.")
        }
    }

    suspend fun addMcpServer(
        name: String,
        endpointUrl: String,
        transportType: String = "HTTP",
        bearerToken: String = "",
        command: String = ""
    ): JsonObject {
        val validUrl = InputSanitizer.validateUrl(endpointUrl)
        if (validUrl == null && !transportType.equals("STDIO_BRIDGE", true)) {
            return errorJson("Valid HTTP/HTTPS URL required for $transportType connector")
        }
        val encrypted = if (bearerToken.isBlank()) "" else vault.encrypt(bearerToken.trim())
        val connector = McpConnectorConfig(
            id = "mcp_${UUID.randomUUID().toString().take(6)}",
            name = InputSanitizer.sanitizeText(name, 48).ifBlank { "Custom MCP" },
            endpointUrl = validUrl ?: "http://127.0.0.1:8765/mcp/stdio",
            encryptedBearerToken = encrypted,
            enabled = true,
            transportType = transportType.uppercase().takeIf { it in setOf("HTTP", "SSE", "STDIO_BRIDGE") } ?: "HTTP",
            command = InputSanitizer.sanitizeText(command, 256)
        )
        configStore.upsertMcpConnector(connector)
        logger.i(LogCategory.TOOL, "SuperAdmin", "Added MCP server '${connector.name}' (${connector.transportType})")
        return buildJsonObject {
            put("ok", true)
            put("id", connector.id)
            put("name", connector.name)
            put("transport", connector.transportType)
        }
    }

    suspend fun removeMcpServer(idOrName: String): JsonObject {
        val target = configStore.current.mcpConnectors.firstOrNull {
            it.id == idOrName || it.name.equals(idOrName, true)
        } ?: return errorJson("MCP server '$idOrName' not found")
        configStore.removeMcpConnector(target.id)
        logger.i(LogCategory.TOOL, "SuperAdmin", "Removed MCP server '${target.name}'")
        return buildJsonObject {
            put("ok", true)
            put("result", "Removed MCP server '${target.name}'")
        }
    }

    suspend fun installPluginWithHotReload(
        name: String,
        category: String,
        description: String,
        entryConfigJson: String = "{}"
    ): JsonObject {
        val installed = pluginManager.installPlugin(name, category, description, entryConfigJson)
        return buildJsonObject {
            put("ok", true)
            put("pluginId", installed.id)
            put("category", installed.category)
            put("hotReloadEpoch", pluginManager.hotReloadEpoch.value)
        }
    }

    suspend fun removePluginWithHotReload(idOrName: String): JsonObject {
        val target = configStore.current.plugins.firstOrNull {
            it.id == idOrName || it.name.equals(idOrName, true)
        } ?: return errorJson("Plugin '$idOrName' not found")
        pluginManager.uninstallPlugin(target.id)
        return buildJsonObject {
            put("ok", true)
            put("result", "Uninstalled plugin '${target.name}' and hot-reloaded registry.")
        }
    }

    private fun errorJson(msg: String): JsonObject = buildJsonObject {
        put("ok", false)
        put("error", InputSanitizer.sanitizeText(msg, 240))
    }
}
