package com.darkvex.labu.ai.gf.data.config

import com.darkvex.labu.ai.gf.core.security.InputSanitizer
import com.darkvex.labu.ai.gf.core.security.SecureVault
import com.darkvex.labu.ai.gf.data.storage.FileSystemManager
import com.darkvex.labu.ai.gf.workflow.AgentRole
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/**
 * Manages the single main JSON configuration file (`filesDir/core/labu_config.json`).
 */
class LabuConfigStore(
    private val fileSystem: FileSystemManager,
    private val vault: SecureVault
) {
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val writeMutex = Mutex()
    private val _configFlow = MutableStateFlow(loadOrInitSync())
    val configFlow: StateFlow<LabuConfig> = _configFlow.asStateFlow()

    val current: LabuConfig
        get() = _configFlow.value

    suspend fun update(transform: (LabuConfig) -> LabuConfig): LabuConfig = withContext(Dispatchers.IO) {
        writeMutex.withLock {
            val updated = normalize(transform(_configFlow.value))
            persistAtomic(updated)
            _configFlow.value = updated
            updated
        }
    }

    suspend fun resetSettingsPreservingSecrets(): LabuConfig = update { prev ->
        LabuConfig(
            encryptedGeminiApiKey = prev.encryptedGeminiApiKey,
            geminiApiKeys = prev.geminiApiKeys,
            activeApiKeyId = prev.activeApiKeyId,
            encryptedTelegramBotToken = prev.encryptedTelegramBotToken,
            telegramUserChatId = prev.telegramUserChatId,
            telegramAdminChatId = prev.telegramAdminChatId
        )
    }

    suspend fun addGeminiApiKey(label: String, plainKey: String): GeminiApiKeySlot? {
        val trimmed = plainKey.trim()
        if (trimmed.isBlank()) return null
        val encrypted = vault.encrypt(trimmed)
        val masked = InputSanitizer.maskSecret(trimmed)
        val cleanLabel = InputSanitizer.sanitizeText(label, 36).trim().ifBlank {
            "Key ${_configFlow.value.geminiApiKeys.size + 1}"
        }
        val slot = GeminiApiKeySlot(
            id = "key_${UUID.randomUUID().toString().take(8)}",
            label = cleanLabel,
            encryptedKey = encrypted,
            maskedPreview = masked,
            enabled = true
        )
        update { cfg ->
            val nextList = cfg.geminiApiKeys + slot
            val nextActive = cfg.activeApiKeyId.ifBlank { slot.id }
            cfg.copy(
                geminiApiKeys = nextList,
                activeApiKeyId = nextActive,
                encryptedGeminiApiKey = if (cfg.encryptedGeminiApiKey.isBlank()) encrypted else cfg.encryptedGeminiApiKey
            )
        }
        return slot
    }

    suspend fun removeGeminiApiKey(id: String) {
        update { cfg ->
            val remaining = cfg.geminiApiKeys.filterNot { it.id == id }
            val nextActive = if (cfg.activeApiKeyId == id) {
                remaining.firstOrNull { it.enabled }?.id ?: remaining.firstOrNull()?.id.orEmpty()
            } else {
                cfg.activeApiKeyId
            }
            val activeSlot = remaining.firstOrNull { it.id == nextActive }
            cfg.copy(
                geminiApiKeys = remaining,
                activeApiKeyId = nextActive,
                encryptedGeminiApiKey = activeSlot?.encryptedKey.orEmpty()
            )
        }
    }

    suspend fun setActiveGeminiApiKey(id: String) {
        update { cfg ->
            val slot = cfg.geminiApiKeys.firstOrNull { it.id == id } ?: return@update cfg
            cfg.copy(
                activeApiKeyId = slot.id,
                encryptedGeminiApiKey = slot.encryptedKey
            )
        }
    }

    suspend fun toggleGeminiApiKey(id: String, enabled: Boolean) {
        update { cfg ->
            cfg.copy(
                geminiApiKeys = cfg.geminiApiKeys.map { slot ->
                    if (slot.id == id) slot.copy(enabled = enabled, cooldownUntilMs = 0L, failureCount = 0) else slot
                }
            )
        }
    }

    suspend fun setGeminiApiKey(plainKey: String) {
        val trimmed = plainKey.trim()
        if (trimmed.isBlank()) return
        val cfg = _configFlow.value
        if (cfg.geminiApiKeys.isEmpty()) {
            addGeminiApiKey("Primary Key", trimmed)
        } else {
            val encrypted = vault.encrypt(trimmed)
            val masked = InputSanitizer.maskSecret(trimmed)
            val targetId = cfg.activeApiKeyId.ifBlank { cfg.geminiApiKeys.first().id }
            update { c ->
                c.copy(
                    encryptedGeminiApiKey = encrypted,
                    activeApiKeyId = targetId,
                    geminiApiKeys = c.geminiApiKeys.map { slot ->
                        if (slot.id == targetId) {
                            slot.copy(
                                encryptedKey = encrypted,
                                maskedPreview = masked,
                                failureCount = 0,
                                cooldownUntilMs = 0L,
                                lastError = ""
                            )
                        } else {
                            slot
                        }
                    }
                )
            }
        }
    }

    fun resolveBestApiKey(nowMs: Long = System.currentTimeMillis()): Pair<GeminiApiKeySlot?, String> {
        val cfg = _configFlow.value
        val enabled = cfg.geminiApiKeys.filter { it.enabled }
        if (enabled.isNotEmpty()) {
            val active = enabled.firstOrNull { it.id == cfg.activeApiKeyId && it.cooldownUntilMs <= nowMs }
            val candidate = active
                ?: enabled.firstOrNull { it.cooldownUntilMs <= nowMs }
                ?: enabled.minByOrNull { it.cooldownUntilMs }
            if (candidate != null) {
                val plain = vault.decrypt(candidate.encryptedKey)
                if (plain.isNotBlank()) return candidate to plain
            }
        }
        val legacy = vault.decrypt(cfg.encryptedGeminiApiKey)
        return null to legacy
    }

    fun getDecryptedGeminiApiKey(): String = resolveBestApiKey().second

    fun hasAnyConfiguredApiKey(): Boolean {
        val cfg = _configFlow.value
        return cfg.geminiApiKeys.any { it.enabled && it.encryptedKey.isNotBlank() } ||
            cfg.encryptedGeminiApiKey.isNotBlank()
    }

    suspend fun markApiKeySuccess(keyId: String?) {
        if (keyId.isNullOrBlank()) return
        update { cfg ->
            cfg.copy(
                geminiApiKeys = cfg.geminiApiKeys.map { slot ->
                    if (slot.id == keyId) {
                        slot.copy(
                            failureCount = 0,
                            cooldownUntilMs = 0L,
                            lastError = "",
                            lastUsedAtMs = System.currentTimeMillis()
                        )
                    } else {
                        slot
                    }
                }
            )
        }
    }

    suspend fun markApiKeyFailureAndRotate(keyId: String?, reason: String): GeminiApiKeySlot? {
        if (keyId.isNullOrBlank()) return null
        val now = System.currentTimeMillis()
        var rotatedSlot: GeminiApiKeySlot? = null

        update { cfg ->
            val updatedKeys = cfg.geminiApiKeys.map { slot ->
                if (slot.id == keyId) {
                    val failures = slot.failureCount + 1
                    val cooldownMs = (15_000L * (1 shl failures.coerceAtMost(4))).coerceAtMost(300_000L)
                    slot.copy(
                        failureCount = failures,
                        cooldownUntilMs = now + cooldownMs,
                        lastError = InputSanitizer.sanitizeText(reason, 160),
                        lastUsedAtMs = now
                    )
                } else {
                    slot
                }
            }

            val nextBest = if (cfg.autoRotateApiKeys) {
                updatedKeys.firstOrNull { it.enabled && it.id != keyId && it.cooldownUntilMs <= now }
                    ?: updatedKeys.firstOrNull { it.enabled && it.id != keyId }
            } else {
                null
            }
            rotatedSlot = nextBest

            cfg.copy(
                geminiApiKeys = updatedKeys,
                activeApiKeyId = nextBest?.id ?: cfg.activeApiKeyId,
                encryptedGeminiApiKey = nextBest?.encryptedKey ?: cfg.encryptedGeminiApiKey
            )
        }
        return rotatedSlot
    }

    suspend fun updateConnectorAnimation(transform: (ConnectorAnimationConfig) -> ConnectorAnimationConfig): LabuConfig =
        update { cfg -> cfg.copy(connectorAnimation = transform(cfg.connectorAnimation)) }

    suspend fun updateSuperAdmin(transform: (SuperAdminPromptConfig) -> SuperAdminPromptConfig): LabuConfig =
        update { cfg -> cfg.copy(superAdmin = transform(cfg.superAdmin)) }

    suspend fun updateHybridBridge(transform: (HybridBridgeConfig) -> HybridBridgeConfig): LabuConfig =
        update { cfg -> cfg.copy(hybridBridge = transform(cfg.hybridBridge)) }

    suspend fun updateWakeWordTts(transform: (WakeWordTtsConfig) -> WakeWordTtsConfig): LabuConfig =
        update { cfg -> cfg.copy(wakeWordTts = transform(cfg.wakeWordTts)) }

    suspend fun updateThemePreset(preset: String): LabuConfig =
        update { cfg -> cfg.copy(themePreset = InputSanitizer.sanitizeText(preset, 48).ifBlank { "NEBULA_LIGHT" }) }

    suspend fun installOrUpdatePlugin(plugin: PluginManifestConfig): LabuConfig = update { cfg ->
        val existing = cfg.plugins.indexOfFirst { it.id == plugin.id }
        val next = if (existing >= 0) {
            cfg.plugins.toMutableList().apply { set(existing, plugin) }
        } else {
            cfg.plugins + plugin
        }
        cfg.copy(plugins = next)
    }

    suspend fun togglePlugin(pluginId: String, enabled: Boolean): LabuConfig = update { cfg ->
        cfg.copy(plugins = cfg.plugins.map { if (it.id == pluginId) it.copy(enabled = enabled) else it })
    }

    suspend fun removePlugin(pluginId: String): LabuConfig = update { cfg ->
        cfg.copy(plugins = cfg.plugins.filterNot { it.id == pluginId })
    }

    suspend fun upsertMcpConnector(connector: McpConnectorConfig): LabuConfig = update { cfg ->
        val idx = cfg.mcpConnectors.indexOfFirst { it.id == connector.id }
        val next = if (idx >= 0) {
            cfg.mcpConnectors.toMutableList().apply { set(idx, connector) }
        } else {
            cfg.mcpConnectors + connector
        }
        cfg.copy(mcpConnectors = next)
    }

    suspend fun removeMcpConnector(connectorId: String): LabuConfig = update { cfg ->
        cfg.copy(mcpConnectors = cfg.mcpConnectors.filterNot { it.id == connectorId })
    }

    suspend fun toggleMcpConnector(connectorId: String, enabled: Boolean): LabuConfig = update { cfg ->
        cfg.copy(mcpConnectors = cfg.mcpConnectors.map {
            if (it.id == connectorId) it.copy(enabled = enabled) else it
        })
    }

    suspend fun createCustomAgent(
        displayName: String,
        uniqueRole: String,
        systemPrompt: String,
        tools: List<String>,
        permissions: List<String>,
        memoryScope: String,
        priority: Int
    ): AgentConfigProfile {
        val nextNum = (_configFlow.value.agentProfiles.size + 1).toString().padStart(2, '0')
        val cleanName = InputSanitizer.sanitizeText(displayName, 48).ifBlank { "Custom Agent $nextNum" }
        val profile = AgentConfigProfile(
            id = "custom_${UUID.randomUUID().toString().take(8)}",
            code = nextNum,
            roleName = "CUSTOM_$nextNum",
            displayName = cleanName,
            uniqueRole = InputSanitizer.sanitizeText(uniqueRole, 64).ifBlank { cleanName },
            systemPrompt = InputSanitizer.sanitizeText(systemPrompt, 1024),
            assignedTools = tools,
            assignedPermissions = permissions.ifEmpty { listOf("WORKSPACE_READ_WRITE") },
            assignedMemoryScope = memoryScope.ifBlank { "shared" },
            assignedTask = "",
            priority = priority.coerceIn(0, 3),
            enabled = true,
            isBuiltIn = false
        )
        update { cfg -> cfg.copy(agentProfiles = cfg.agentProfiles + profile) }
        return profile
    }

    suspend fun updateAgentProfile(id: String, transform: (AgentConfigProfile) -> AgentConfigProfile) {
        update { cfg ->
            cfg.copy(
                agentProfiles = cfg.agentProfiles.map { p ->
                    if (p.id == id || p.roleName == id) transform(p) else p
                }
            )
        }
    }

    suspend fun deleteCustomAgent(id: String) {
        update { cfg ->
            cfg.copy(
                agentProfiles = cfg.agentProfiles.filterNot { !it.isBuiltIn && it.id == id }
            )
        }
    }

    suspend fun setAgentEnabled(role: AgentRole, enabled: Boolean) {
        if (role.isPermanent) return
        update { cfg ->
            cfg.copy(
                agentProfiles = cfg.agentProfiles.map { p ->
                    if (p.roleName == role.name) p.copy(enabled = enabled) else p
                }
            )
        }
    }

    fun isAgentEnabled(role: AgentRole): Boolean {
        if (role.isPermanent) return true
        return _configFlow.value.agentProfiles.firstOrNull { it.roleName == role.name }?.enabled ?: true
    }

    suspend fun setTelegramConfig(botToken: String, userChatId: String, adminChatId: String) {
        val encryptedToken = if (botToken.isBlank()) {
            _configFlow.value.encryptedTelegramBotToken
        } else {
            vault.encrypt(botToken.trim())
        }
        update {
            it.copy(
                encryptedTelegramBotToken = encryptedToken,
                telegramUserChatId = userChatId.trim(),
                telegramAdminChatId = adminChatId.trim()
            )
        }
    }

    suspend fun setTelegramConnected(connected: Boolean) {
        update { it.copy(telegramConnected = connected) }
    }

    fun getDecryptedTelegramBotToken(): String =
        vault.decrypt(_configFlow.value.encryptedTelegramBotToken)

    fun decryptConnectorToken(connector: McpConnectorConfig): String =
        vault.decrypt(connector.encryptedBearerToken)

    private fun loadOrInitSync(): LabuConfig {
        val file = fileSystem.mainConfigFile()
        if (!file.exists()) {
            val initial = LabuConfig()
            persistAtomic(initial)
            return initial
        }
        return runCatching {
            val parsed = json.decodeFromString<LabuConfig>(file.readText())
            normalize(parsed)
        }.getOrElse {
            val fallback = LabuConfig()
            persistAtomic(fallback)
            fallback
        }
    }

    private fun normalize(cfg: LabuConfig): LabuConfig {
        var keys = cfg.geminiApiKeys
        if (keys.isEmpty() && cfg.encryptedGeminiApiKey.isNotBlank()) {
            val plain = vault.decrypt(cfg.encryptedGeminiApiKey)
            val slot = GeminiApiKeySlot(
                id = "key_primary",
                label = "Primary Key",
                encryptedKey = cfg.encryptedGeminiApiKey,
                maskedPreview = if (plain.isNotBlank()) InputSanitizer.maskSecret(plain) else "Configured"
            )
            keys = listOf(slot)
        }

        val existingByRole = cfg.agentProfiles.associateBy { it.roleName }
        val builtIns = AgentRole.entries.map { role ->
            val p = existingByRole[role.name]
            AgentConfigProfile(
                id = role.id,
                code = role.code,
                roleName = role.name,
                displayName = p?.displayName?.ifBlank { role.displayName } ?: role.displayName,
                uniqueRole = p?.uniqueRole?.ifBlank { role.displayName } ?: role.displayName,
                systemPrompt = p?.systemPrompt?.ifBlank { role.defaultPrompt } ?: role.defaultPrompt,
                assignedTools = if (p?.assignedTools?.isNotEmpty() == true) p.assignedTools else role.defaultTools,
                assignedPermissions = if (p?.assignedPermissions?.isNotEmpty() == true) p.assignedPermissions else listOf("WORKSPACE_READ_WRITE", "MEMORY_READ"),
                assignedMemoryScope = p?.assignedMemoryScope?.ifBlank { "shared" } ?: "shared",
                assignedTask = p?.assignedTask.orEmpty(),
                priority = p?.priority ?: if (role.isPermanent) 2 else 1,
                enabled = if (role.isPermanent) true else (p?.enabled ?: true),
                isBuiltIn = true,
                connectorAnimationEnabled = p?.connectorAnimationEnabled ?: true,
                connectorColorHex = p?.connectorColorHex?.ifBlank {
                    if (role.ordinal % 2 == 0) "#6C47FF" else "#1FA2FF"
                } ?: if (role.ordinal % 2 == 0) "#6C47FF" else "#1FA2FF"
            )
        }
        val customs = cfg.agentProfiles.filter { !it.isBuiltIn }

        val activeId = if (keys.any { it.id == cfg.activeApiKeyId }) {
            cfg.activeApiKeyId
        } else {
            keys.firstOrNull { it.enabled }?.id ?: keys.firstOrNull()?.id.orEmpty()
        }

        return cfg.copy(
            version = 5,
            geminiModel = LabuConfig.STRICT_GEMINI_LIVE_MODEL,
            geminiApiKeys = keys,
            activeApiKeyId = activeId,
            plugins = cfg.plugins.ifEmpty { LabuConfig.defaultPlugins() },
            agentProfiles = builtIns + customs
        )
    }

    private fun persistAtomic(config: LabuConfig) {
        val target = fileSystem.mainConfigFile()
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, ".labu_config.tmp")
        tmp.writeText(json.encodeToString(config))
        if (!tmp.renameTo(target)) {
            target.writeText(tmp.readText())
            tmp.delete()
        }
    }
}
