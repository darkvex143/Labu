package com.darkvex.labu.ai.gf.brain

import android.content.Context
import android.os.Build
import com.darkvex.labu.ai.gf.browser.LabuBrowserEngine
import com.darkvex.labu.ai.gf.core.debug.DebugLogger
import com.darkvex.labu.ai.gf.core.debug.LogCategory
import com.darkvex.labu.ai.gf.core.security.PermissionGuard
import com.darkvex.labu.ai.gf.data.config.LabuConfig
import com.darkvex.labu.ai.gf.data.config.LabuConfigStore
import com.darkvex.labu.ai.gf.data.storage.FileSystemManager
import com.darkvex.labu.ai.gf.live.protocol.GeminiLiveProtocol
import com.darkvex.labu.ai.gf.mcp.McpClient
import com.darkvex.labu.ai.gf.memory.MemorySystem
import com.darkvex.labu.ai.gf.workflow.WorkflowEventBus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class SystemKnowledgeSnapshot(
    val coreIdentity: String,
    val coreRole: String,
    val modelId: String,
    val activeApiKeyLabel: String,
    val totalApiKeys: Int,
    val micPermission: Boolean,
    val notificationPermission: Boolean,
    val browserStatus: String,
    val mcpToolCount: Int,
    val mcpReadyCount: Int,
    val workspacePath: String,
    val workspaceFileCount: Int,
    val longTermMemoryCount: Int,
    val shortTermTurnCount: Int,
    val activeSubAgentsCount: Int,
    val totalSubAgentsCount: Int,
    val summaryText: String
)

/**
 * Provides Core Agent (Agent 00) complete live self-awareness and system inspection
 * across identity, prompts, APIs, tools, browser, MCP, filesystem, memories, sub-agents,
 * permissions, device capabilities, and health reports.
 */
class SystemKnowledgeRegistry(
    private val context: Context,
    private val configStore: LabuConfigStore,
    private val permissionGuard: PermissionGuard,
    private val mcpClient: McpClient,
    private val browserEngine: LabuBrowserEngine,
    private val fileSystem: FileSystemManager,
    private val memorySystem: MemorySystem,
    private val workflowBus: WorkflowEventBus,
    private val logger: DebugLogger
) {
    suspend fun captureSnapshot(): SystemKnowledgeSnapshot = withContext(Dispatchers.IO) {
        val cfg = configStore.current
        val (activeKey, _) = configStore.resolveBestApiKey()
        val browser = browserEngine.checkAvailability()
        val tools = mcpClient.verifyAllTools()
        val ltm = memorySystem.getLongTermSnapshot()
        val stm = memorySystem.getRecentTurns()
        val wsFiles = fileSystem.listGeneratedFiles(100)
        val enabledAgents = cfg.agentProfiles.count { it.enabled }

        val summary = buildString {
            appendLine("=== LABU CORE AGENT (00) SYSTEM KNOWLEDGE ===")
            appendLine("Identity: Labu AI Core Brain (Agent 00)")
            appendLine("Package: ${context.packageName} | Android SDK: ${Build.VERSION.SDK_INT} (${Build.MODEL})")
            appendLine("Gemini Live Model: ${LabuConfig.STRICT_GEMINI_LIVE_MODEL} (Audio-to-Audio ONLY)")
            appendLine("API Keys: ${cfg.geminiApiKeys.size} slot(s), active=${activeKey?.label ?: "none"}")
            appendLine("Permissions: RECORD_AUDIO=${permissionGuard.hasMicrophonePermission()}, POST_NOTIFICATIONS=${permissionGuard.hasNotificationPermission()}")
            appendLine("Browser: WebView=${browser.webViewAvailable}, Network=${browser.networkConnected} (${browser.transport})")
            appendLine("MCP Tools: ${tools.count { it.permissionGranted }}/${tools.size} ready, externalConnectors=${cfg.mcpConnectors.size}")
            appendLine("Workspace: ${fileSystem.workspaceRootDir().absolutePath} (${wsFiles.size} file(s), ${FileSystemManager.WORKSPACE_FOLDERS.size} folders)")
            appendLine("Memory: LongTerm=${ltm.size}, ShortTerm=${stm.size}/10")
            appendLine("Sub-Agents: $enabledAgents/${cfg.agentProfiles.size} enabled")
            appendLine(
                "Connector Animation JSON: enabled=${cfg.connectorAnimation.enabled}, onlyWhenActive=${cfg.connectorAnimation.onlyWhenActive}, " +
                    "speedMs=${cfg.connectorAnimation.speedMs}, particles=${cfg.connectorAnimation.particleCount}, orbPulse=${cfg.connectorAnimation.orbPulseEnabled}"
            )
            appendLine("Active Workflow Tasks: ${workflowBus.snapshot.value.activeTaskCount}")
            appendLine("Sub-Agent Configs:")
            cfg.agentProfiles.forEach { p ->
                appendLine("  [${p.code}] ${p.uniqueRole}: enabled=${p.enabled}, anim=${p.connectorAnimationEnabled}, color=${p.connectorColorHex}, tools=${p.assignedTools.joinToString(",")}")
            }
        }.trim()

        logger.d(LogCategory.PERFORMANCE, "SystemKnowledge", "Captured self-awareness snapshot")

        SystemKnowledgeSnapshot(
            coreIdentity = "Labu AI Core Brain (Agent 00)",
            coreRole = "Central Orchestrator, Self-Aware System Controller",
            modelId = cfg.geminiModel,
            activeApiKeyLabel = activeKey?.label ?: "Unconfigured",
            totalApiKeys = cfg.geminiApiKeys.size,
            micPermission = permissionGuard.hasMicrophonePermission(),
            notificationPermission = permissionGuard.hasNotificationPermission(),
            browserStatus = browser.detail,
            mcpToolCount = tools.size,
            mcpReadyCount = tools.count { it.permissionGranted },
            workspacePath = fileSystem.workspaceRootDir().absolutePath,
            workspaceFileCount = wsFiles.size,
            longTermMemoryCount = ltm.size,
            shortTermTurnCount = stm.size,
            activeSubAgentsCount = enabledAgents,
            totalSubAgentsCount = cfg.agentProfiles.size,
            summaryText = summary
        )
    }

    suspend fun generateFullReport(): File = withContext(Dispatchers.IO) {
        val snap = captureSnapshot()
        val tools = mcpClient.verifyAllTools()
        val memCtx = memorySystem.buildSessionContextBlock()
        val recentLogs = logger.entries.value.takeLast(30)

        val reportBody = buildString {
            appendLine(snap.summaryText)
            appendLine()
            appendLine("--- CORE SYSTEM PROMPT (v${configStore.current.superAdmin.promptVersion}) ---")
            appendLine(GeminiLiveProtocol.buildLabuSystemInstruction(memCtx, configStore.current.superAdmin.activeSystemPromptOverride))
            appendLine()
            appendLine("--- REGISTERED TOOLS (${tools.size}) ---")
            tools.forEach { t ->
                appendLine("• ${t.toolName}: reg=${t.registered}, access=${t.accessible}, perm=${t.permissionGranted}, status=${t.status}")
            }
            appendLine()
            appendLine("--- RECENT DEBUG EVENTS (${recentLogs.size}) ---")
            recentLogs.forEach { e ->
                appendLine("[${e.timeText}] [${e.level}] [${e.category}] ${e.source}: ${e.message}")
            }
        }
        val file = fileSystem.writeGeneratedText("Reports", "labu_system_report.txt", reportBody)
        logger.i(LogCategory.STARTUP, "SystemReport", "Generated report ${file.name}")
        file
    }
}
