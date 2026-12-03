package com.darkvex.labu.ai.gf.data.config

import com.darkvex.labu.ai.gf.workflow.AgentRole
import kotlinx.serialization.Serializable

@Serializable
data class McpConnectorConfig(
    val id: String,
    val name: String,
    val endpointUrl: String,
    val encryptedBearerToken: String = "",
    val enabled: Boolean = true,
    val transportType: String = "HTTP", // HTTP | SSE | STDIO_BRIDGE
    val command: String = "",
    val autoRestart: Boolean = true
)

@Serializable
data class SuperAdminPromptConfig(
    val superAdminEnabled: Boolean = true,
    val promptFormat: String = "JSON", // JSON | YAML
    val activeSystemPromptOverride: String = "",
    val promptVersion: Int = 1,
    val lastModifiedAtMs: Long = 0L
)

@Serializable
data class HybridBridgeConfig(
    val enabled: Boolean = true,
    val bridgeBaseUrl: String = "http://127.0.0.1:8765",
    val encryptedBridgeToken: String = "",
    val timeoutMs: Int = 12_000
)

@Serializable
data class WakeWordTtsConfig(
    val wakeWordEnabled: Boolean = false,
    val wakePhrase: String = "hey labu",
    val androidTtsFallbackEnabled: Boolean = true,
    val androidSttFallbackEnabled: Boolean = true
)

@Serializable
data class PluginManifestConfig(
    val id: String,
    val name: String,
    val category: String, // TOOL | MCP | AGENT | THEME | AUTOMATION | SKILL
    val version: String = "1.0.0",
    val description: String = "",
    val entryConfigJson: String = "{}",
    val enabled: Boolean = true,
    val hotReloadable: Boolean = true,
    val installedAtMs: Long = System.currentTimeMillis()
)

@Serializable
data class GeminiApiKeySlot(
    val id: String,
    val label: String,
    val encryptedKey: String,
    val maskedPreview: String,
    val enabled: Boolean = true,
    val failureCount: Int = 0,
    val cooldownUntilMs: Long = 0L,
    val lastError: String = "",
    val lastUsedAtMs: Long = 0L
)

@Serializable
data class ConnectorAnimationConfig(
    val enabled: Boolean = true,
    val onlyWhenActive: Boolean = true,
    val speedMs: Int = 1100,
    val particleCount: Int = 2,
    val orbPulseEnabled: Boolean = true,
    val coreColorHex: String = "#6C47FF",
    val activeColorHex: String = "#1FA2FF",
    val idleColorHex: String = "#CBD3EC"
)

@Serializable
data class AgentConfigProfile(
    val id: String = "",
    val code: String = "",
    val roleName: String,
    val displayName: String,
    val uniqueRole: String = "",
    val systemPrompt: String = "",
    val assignedTools: List<String> = emptyList(),
    val assignedPermissions: List<String> = listOf("WORKSPACE_READ_WRITE"),
    val assignedMemoryScope: String = "shared",
    val assignedTask: String = "",
    val priority: Int = 1,
    val enabled: Boolean = true,
    val isBuiltIn: Boolean = true,
    val connectorAnimationEnabled: Boolean = true,
    val connectorColorHex: String = ""
)

@Serializable
data class LabuConfig(
    val version: Int = 5,
    val geminiModel: String = STRICT_GEMINI_LIVE_MODEL,
    val disableThinkingForSpeed: Boolean = true,
    val encryptedGeminiApiKey: String = "",
    val geminiApiKeys: List<GeminiApiKeySlot> = emptyList(),
    val activeApiKeyId: String = "",
    val voiceName: String = "Aoede",
    val noiseGateDb: Float = -46f,
    val vadThresholdDb: Float = -36f,
    val agcEnabled: Boolean = true,
    val autoReconnect: Boolean = true,
    val autoRotateApiKeys: Boolean = true,
    val maxParallelAgents: Int = 4,
    val allowDeviceControl: Boolean = true,
    val allowExternalConnectors: Boolean = true,
    val allowTelegramDispatch: Boolean = true,
    val telegramConnected: Boolean = true,
    val encryptedTelegramBotToken: String = "",
    val telegramUserChatId: String = "",
    val telegramAdminChatId: String = "",
    val generatedFileMaxAgeHours: Int = 48,
    val generatedStorageMaxMb: Int = 64,
    val themePreset: String = "NEBULA_LIGHT",
    val superAdmin: SuperAdminPromptConfig = SuperAdminPromptConfig(),
    val hybridBridge: HybridBridgeConfig = HybridBridgeConfig(),
    val wakeWordTts: WakeWordTtsConfig = WakeWordTtsConfig(),
    val plugins: List<PluginManifestConfig> = defaultPlugins(),
    val connectorAnimation: ConnectorAnimationConfig = ConnectorAnimationConfig(),
    val mcpConnectors: List<McpConnectorConfig> = emptyList(),
    val agentProfiles: List<AgentConfigProfile> = defaultAgentProfiles()
) {
    companion object {
        const val STRICT_GEMINI_LIVE_MODEL = "gemini-3.1-flash-live-preview"

        fun defaultPlugins(): List<PluginManifestConfig> = listOf(
            PluginManifestConfig(
                id = "plugin_jarvis_telemetry",
                name = "Jarvis Workflow Telemetry",
                category = "SKILL",
                version = "1.0.0",
                description = "Adds live multi-agent orchestration metrics & self-diagnostic skills.",
                enabled = true
            ),
            PluginManifestConfig(
                id = "plugin_web_inspector",
                name = "Browser DOM & Console MCP Pack",
                category = "MCP",
                version = "1.0.0",
                description = "Enables full WebView DOM inspection, screenshot, cookie & localStorage MCP control.",
                enabled = true
            ),
            PluginManifestConfig(
                id = "plugin_midnight_solid",
                name = "Solid Midnight Slate Theme Pack",
                category = "THEME",
                version = "1.0.0",
                description = "High-contrast solid slate palette option with zero glass/blur overhead.",
                enabled = true
            )
        )

        fun defaultAgentProfiles(): List<AgentConfigProfile> = AgentRole.entries.map { role ->
            AgentConfigProfile(
                id = role.id,
                code = role.code,
                roleName = role.name,
                displayName = role.displayName,
                uniqueRole = role.displayName,
                systemPrompt = role.defaultPrompt,
                assignedTools = role.defaultTools,
                assignedPermissions = listOf("WORKSPACE_READ_WRITE", "MEMORY_READ"),
                assignedMemoryScope = "shared",
                assignedTask = "",
                priority = if (role.isPermanent) 2 else 1,
                enabled = true,
                isBuiltIn = true,
                connectorAnimationEnabled = true,
                connectorColorHex = if (role.ordinal % 2 == 0) "#6C47FF" else "#1FA2FF"
            )
        }
    }
}
