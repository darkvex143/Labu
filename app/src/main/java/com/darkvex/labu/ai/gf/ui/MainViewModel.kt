package com.darkvex.labu.ai.gf.ui

import android.app.Application
import android.widget.FrameLayout
import androidx.compose.runtime.Immutable
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.darkvex.labu.ai.gf.LabuApplication
import com.darkvex.labu.ai.gf.agents.TaskPriority
import com.darkvex.labu.ai.gf.brain.AgentMessageRecord
import com.darkvex.labu.ai.gf.brain.JarvisTaskRecord
import com.darkvex.labu.ai.gf.brain.SystemKnowledgeSnapshot
import com.darkvex.labu.ai.gf.browser.BrowserPageResult
import com.darkvex.labu.ai.gf.browser.WebViewBrowserSnapshot
import com.darkvex.labu.ai.gf.core.debug.DebugLogEntry
import com.darkvex.labu.ai.gf.core.debug.LogCategory
import com.darkvex.labu.ai.gf.core.security.InputSanitizer
import com.darkvex.labu.ai.gf.core.telemetry.SystemTelemetry
import com.darkvex.labu.ai.gf.data.config.ConnectorAnimationConfig
import com.darkvex.labu.ai.gf.data.config.LabuConfig
import com.darkvex.labu.ai.gf.data.config.McpConnectorConfig
import com.darkvex.labu.ai.gf.data.storage.ConversationTurnRecord
import com.darkvex.labu.ai.gf.data.storage.LongTermMemoryEntry
import com.darkvex.labu.ai.gf.live.LiveSessionState
import com.darkvex.labu.ai.gf.mcp.McpServerOverview
import com.darkvex.labu.ai.gf.mcp.ToolVerificationItem
import com.darkvex.labu.ai.gf.nativebridge.AudioFrameTelemetry
import com.darkvex.labu.ai.gf.service.LabuVoiceService
import com.darkvex.labu.ai.gf.telegram.model.TelegramQueueStatus
import com.darkvex.labu.ai.gf.ui.components.LabuOsUiController
import com.darkvex.labu.ai.gf.workflow.AgentRole
import com.darkvex.labu.ai.gf.workflow.WorkflowSnapshot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID

@Immutable
data class LabuUiState(
    val sessionState: LiveSessionState = LiveSessionState.DISCONNECTED,
    val statusDetail: String = "Online",
    val micMuted: Boolean = false,
    val workflow: WorkflowSnapshot = WorkflowSnapshot(),
    val telegramStatus: TelegramQueueStatus = TelegramQueueStatus(),
    val telegramConnectionStatus: String = "Disconnected",
    val systemTelemetry: SystemTelemetry = SystemTelemetry(),
    val config: LabuConfig = LabuConfig(),
    val recentChatCount: Int = 0,
    val hasGeminiKey: Boolean = false,
    val hasMicPermission: Boolean = false,
    val lastDiagnosticMessage: String = ""
)

class MainViewModel(application: Application) : AndroidViewModel(application), LabuOsUiController {

    private val container = (application as LabuApplication).container
    private val micPermissionGranted = MutableStateFlow(container.permissionGuard.hasMicrophonePermission())
    private val diagnosticNote = MutableStateFlow("")

    val audioTelemetryFlow: StateFlow<AudioFrameTelemetry> = container.liveSessionManager.telemetry
    val debugLogsFlow: StateFlow<List<DebugLogEntry>> = container.debugLogger.entries
    override val webViewSnapshotFlow: StateFlow<WebViewBrowserSnapshot> = container.webViewController.snapshot
    override val jarvisQueueFlow: StateFlow<List<JarvisTaskRecord>> = container.coreBrain.taskQueue
    override val agentMessagesFlow: StateFlow<List<AgentMessageRecord>> = container.coreBrain.agentMessages
    override val hotReloadEpochFlow: StateFlow<Long> = container.pluginManager.hotReloadEpoch

    private val _mcpServers = MutableStateFlow<List<McpServerOverview>>(container.mcpClient.listServerOverviews())
    override val mcpServers: StateFlow<List<McpServerOverview>> = _mcpServers

    private val _promptDocContent = MutableStateFlow("")
    override val promptDocContent: StateFlow<String> = _promptDocContent

    private val _promptBackups = MutableStateFlow<List<String>>(emptyList())
    override val promptBackups: StateFlow<List<String>> = _promptBackups

    private val _memories = MutableStateFlow<List<LongTermMemoryEntry>>(emptyList())
    val memories: StateFlow<List<LongTermMemoryEntry>> = _memories

    private val _recentTurns = MutableStateFlow<List<ConversationTurnRecord>>(emptyList())
    val recentTurns: StateFlow<List<ConversationTurnRecord>> = _recentTurns

    private val _browserPage = MutableStateFlow<BrowserPageResult?>(null)
    val browserPage: StateFlow<BrowserPageResult?> = _browserPage

    private val _toolAudit = MutableStateFlow<List<ToolVerificationItem>>(emptyList())
    val toolAudit: StateFlow<List<ToolVerificationItem>> = _toolAudit

    private val _systemKnowledge = MutableStateFlow<SystemKnowledgeSnapshot?>(null)
    val systemKnowledge: StateFlow<SystemKnowledgeSnapshot?> = _systemKnowledge

    val uiState: StateFlow<LabuUiState> = combine(
        container.liveSessionManager.state,
        container.liveSessionManager.statusDetail,
        container.liveSessionManager.micMuted,
        container.workflowBus.snapshot,
        container.telegramQueue.status,
        container.telegramQueue.connectionStatus,
        container.systemTelemetryMonitor.telemetry,
        container.configStore.configFlow,
        container.memorySystem.recentChatCount,
        micPermissionGranted,
        diagnosticNote
    ) { values ->
        val sessionState = values[0] as LiveSessionState
        val statusDetail = values[1] as String
        val micMuted = values[2] as Boolean
        val workflow = values[3] as WorkflowSnapshot
        val tgStatus = values[4] as TelegramQueueStatus
        val tgConn = values[5] as String
        val sysTelemetry = values[6] as SystemTelemetry
        val cfg = values[7] as LabuConfig
        val chatCount = values[8] as Int
        val hasMic = values[9] as Boolean
        val note = values[10] as String

        LabuUiState(
            sessionState = sessionState,
            statusDetail = statusDetail,
            micMuted = micMuted,
            workflow = workflow,
            telegramStatus = tgStatus,
            telegramConnectionStatus = tgConn,
            systemTelemetry = sysTelemetry,
            config = cfg,
            recentChatCount = chatCount,
            hasGeminiKey = container.configStore.hasAnyConfiguredApiKey(),
            hasMicPermission = hasMic,
            lastDiagnosticMessage = note
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = LabuUiState(
            hasMicPermission = container.permissionGuard.hasMicrophonePermission(),
            hasGeminiKey = container.configStore.hasAnyConfiguredApiKey(),
            config = container.configStore.current
        )
    )

    fun requiredPermissions(): Array<String> =
        container.permissionGuard.requiredRuntimePermissions().toTypedArray()

    fun refreshPermissions() {
        micPermissionGranted.value = container.permissionGuard.hasMicrophonePermission()
    }

    fun startVoiceSession() {
        refreshPermissions()
        LabuVoiceService.start(getApplication())
    }

    fun stopVoiceSession() {
        LabuVoiceService.stop(getApplication())
    }

    fun toggleSystemPower() {
        val current = uiState.value.sessionState
        val isActive = current != LiveSessionState.DISCONNECTED && current != LiveSessionState.ERROR
        if (isActive) stopVoiceSession() else startVoiceSession()
    }

    fun toggleMute() = container.liveSessionManager.toggleMute()
    fun interruptSpeaking() = container.liveSessionManager.interruptNow()

    // --- Multi-API Key & Settings ---
    fun addGeminiApiKey(label: String, apiKey: String) {
        viewModelScope.launch {
            val slot = container.configStore.addGeminiApiKey(label, apiKey)
            diagnosticNote.value = if (slot != null) {
                container.debugLogger.i(LogCategory.API, "Settings", "Added Gemini key slot '${slot.label}'")
                "Added API key '${slot.label}' (${slot.maskedPreview})"
            } else {
                "Enter a valid API key"
            }
        }
    }

    fun removeGeminiApiKey(id: String) {
        viewModelScope.launch {
            container.configStore.removeGeminiApiKey(id)
            diagnosticNote.value = "Removed API key"
        }
    }

    fun setActiveGeminiApiKey(id: String) {
        viewModelScope.launch {
            container.configStore.setActiveGeminiApiKey(id)
            diagnosticNote.value = "Switched active API key"
        }
    }

    fun toggleGeminiApiKey(id: String, enabled: Boolean) {
        viewModelScope.launch { container.configStore.toggleGeminiApiKey(id, enabled) }
    }

    fun updateVoiceAndRotation(voiceName: String, autoRotate: Boolean) {
        viewModelScope.launch {
            container.configStore.update {
                it.copy(
                    voiceName = voiceName.trim().ifBlank { "Aoede" },
                    autoRotateApiKeys = autoRotate
                )
            }
            diagnosticNote.value = "Voice & rotation settings saved"
        }
    }

    fun updateConnectorAnimationConfig(config: ConnectorAnimationConfig) {
        viewModelScope.launch {
            container.configStore.updateConnectorAnimation { config }
            diagnosticNote.value = "Connector animation JSON config saved"
        }
    }

    // --- Super Admin, Prompts, Plugins, 14 MCPs, Bridge & WebView Controls ---
    override fun loadSuperAdminPrompts(format: String) {
        viewModelScope.launch {
            _promptDocContent.value = container.superAdminController.getPromptDocument(format)
            _promptBackups.value = container.superAdminController.listPromptBackups()
        }
    }

    override fun saveSuperAdminPrompt(newPrompt: String, format: String) {
        viewModelScope.launch {
            container.superAdminController.updateSystemPrompt(newPrompt, format)
            _promptDocContent.value = container.superAdminController.getPromptDocument(format)
            _promptBackups.value = container.superAdminController.listPromptBackups()
            diagnosticNote.value = "Updated Super Admin system prompt ($format) with backup"
        }
    }

    override fun writeRawPromptFile(format: String, rawContent: String) {
        viewModelScope.launch {
            val res = container.superAdminController.writeRawPromptFile(format, rawContent)
            _promptDocContent.value = container.superAdminController.getPromptDocument(format)
            _promptBackups.value = container.superAdminController.listPromptBackups()
            diagnosticNote.value = res["result"]?.toString() ?: res["error"]?.toString() ?: "Prompt saved"
        }
    }

    override fun backupSuperAdminPrompt(format: String) {
        viewModelScope.launch {
            container.superAdminController.backupPromptSnapshot(format)
            _promptBackups.value = container.superAdminController.listPromptBackups()
            diagnosticNote.value = "Created $format prompt backup snapshot"
        }
    }

    override fun restorePromptBackup(filename: String, format: String) {
        viewModelScope.launch {
            container.superAdminController.restorePromptBackup(filename)
            _promptDocContent.value = container.superAdminController.getPromptDocument(format)
            diagnosticNote.value = "Restored prompt backup $filename"
        }
    }

    override fun updateRuntimePermissions(allowDevice: Boolean, allowNet: Boolean, allowTg: Boolean, superAdminOn: Boolean) {
        viewModelScope.launch {
            container.superAdminController.updateToolPermissions(allowDevice, allowNet, allowTg, superAdminOn)
            refreshToolsAudit()
            diagnosticNote.value = "Updated AI Core runtime permissions"
        }
    }

    override fun updateHybridBridge(enabled: Boolean, baseUrl: String) {
        viewModelScope.launch {
            container.configStore.updateHybridBridge { prev ->
                prev.copy(enabled = enabled, bridgeBaseUrl = baseUrl.trim().ifBlank { prev.bridgeBaseUrl })
            }
            val probe = container.termuxBridge.checkHealth()
            diagnosticNote.value = probe.summary
        }
    }

    override fun updateWakeWordAndTts(wakeWordEnabled: Boolean, wakePhrase: String, ttsFallback: Boolean) {
        viewModelScope.launch {
            container.configStore.updateWakeWordTts { prev ->
                prev.copy(
                    wakeWordEnabled = wakeWordEnabled,
                    wakePhrase = wakePhrase.trim().ifBlank { "hey labu" },
                    androidTtsFallbackEnabled = ttsFallback
                )
            }
            diagnosticNote.value = "Saved Wake Word & TTS settings"
        }
    }

    override fun installPlugin(name: String, category: String, description: String) {
        viewModelScope.launch {
            val p = container.pluginManager.installPlugin(name, category, description)
            refreshToolsAudit()
            diagnosticNote.value = "Installed & Hot Reloaded '${p.name}' (${p.category})"
        }
    }

    override fun togglePlugin(id: String, enabled: Boolean) {
        viewModelScope.launch {
            container.pluginManager.setPluginEnabled(id, enabled)
            diagnosticNote.value = "Hot Reloaded plugin state"
        }
    }

    override fun removePlugin(id: String) {
        viewModelScope.launch {
            container.pluginManager.uninstallPlugin(id)
            diagnosticNote.value = "Removed plugin & Hot Reloaded"
        }
    }

    override fun hotReloadPlugins() {
        val epoch = container.pluginManager.hotReload("User trigger")
        diagnosticNote.value = "Hot Reload #$epoch complete"
    }

    override fun addMcpServerExtended(name: String, url: String, transport: String, bearer: String, command: String) {
        viewModelScope.launch {
            val res = container.superAdminController.addMcpServer(name, url, transport, bearer, command)
            container.mcpClient.discoverExternalTools()
            refreshToolsAudit()
            diagnosticNote.value = if (res["ok"].toString() == "true") "Added $transport MCP '$name'" else res["error"].toString()
        }
    }

    override fun removeMcpServer(id: String) {
        viewModelScope.launch {
            container.superAdminController.removeMcpServer(id)
            container.mcpClient.discoverExternalTools()
            refreshToolsAudit()
            diagnosticNote.value = "Removed MCP server"
        }
    }

    override fun restartMcpServer(id: String) {
        viewModelScope.launch {
            val res = container.mcpClient.restartExternalServer(id)
            refreshToolsAudit()
            diagnosticNote.value = res.summary
        }
    }

    // Live WebView Browser actions
    override fun attachBrowserHost(containerView: FrameLayout) {
        viewModelScope.launch { container.webViewController.attachHost(containerView) }
    }

    override fun detachBrowserHost() {
        viewModelScope.launch { container.webViewController.detachHost() }
    }

    override fun openNewBrowserTab(url: String) {
        viewModelScope.launch { container.webViewController.openTab(url, switchTo = true) }
    }

    override fun switchBrowserTab(tabId: String) {
        viewModelScope.launch { container.webViewController.switchTab(tabId) }
    }

    override fun closeBrowserTab(tabId: String) {
        viewModelScope.launch { container.webViewController.closeTab(tabId) }
    }

    override fun navigateWebView(urlOrQuery: String) {
        viewModelScope.launch { container.webViewController.navigate(urlOrQuery) }
    }

    override fun browserGoBack() {
        viewModelScope.launch { container.webViewController.goBack() }
    }

    override fun browserReload() {
        viewModelScope.launch { container.webViewController.reload() }
    }

    override fun browserScreenshot() {
        viewModelScope.launch {
            container.webViewController.captureScreenshot().fold(
                onSuccess = { f -> diagnosticNote.value = "Captured WebView screenshot: /Labu_AI/Images/${f.name}" },
                onFailure = { e -> diagnosticNote.value = "Screenshot failed: ${e.message}" }
            )
        }
    }

    override fun browserEvalJs(script: String) {
        viewModelScope.launch {
            val res = container.webViewController.evalJs(script)
            diagnosticNote.value = "JS Result: ${res.take(180)}"
        }
    }

    fun resetSettings() {
        viewModelScope.launch {
            container.configStore.resetSettingsPreservingSecrets()
            diagnosticNote.value = "Settings reset to safe defaults (secrets preserved)"
        }
    }

    // --- Agent Manager ---
    fun createCustomAgent(
        name: String,
        roleTitle: String,
        prompt: String,
        toolsCsv: String,
        permissionsCsv: String,
        memoryScope: String,
        priority: Int
    ) {
        viewModelScope.launch {
            val tools = toolsCsv.split(",").map { it.trim() }.filter { it.isNotBlank() }
            val perms = permissionsCsv.split(",").map { it.trim() }.filter { it.isNotBlank() }
            val created = container.configStore.createCustomAgent(
                name, roleTitle, prompt, tools, perms, memoryScope, priority
            )
            container.debugLogger.i(LogCategory.AGENT, "AgentManager", "Created agent ${created.code} (${created.displayName})")
            diagnosticNote.value = "Created Agent ${created.code}: ${created.displayName}"
        }
    }

    fun deleteCustomAgent(id: String) {
        viewModelScope.launch {
            container.configStore.deleteCustomAgent(id)
            diagnosticNote.value = "Deleted custom agent"
        }
    }

    fun updateAgentProfile(
        id: String,
        newRoleTitle: String,
        newPrompt: String,
        newToolsCsv: String,
        newPermsCsv: String,
        newMemoryScope: String,
        newTask: String
    ) {
        viewModelScope.launch {
            container.configStore.updateAgentProfile(id) { prev ->
                prev.copy(
                    uniqueRole = newRoleTitle.ifBlank { prev.uniqueRole },
                    displayName = newRoleTitle.ifBlank { prev.displayName },
                    systemPrompt = newPrompt.ifBlank { prev.systemPrompt },
                    assignedTools = newToolsCsv.split(",").map { it.trim() }.filter { it.isNotBlank() }
                        .ifEmpty { prev.assignedTools },
                    assignedPermissions = newPermsCsv.split(",").map { it.trim() }.filter { it.isNotBlank() }
                        .ifEmpty { prev.assignedPermissions },
                    assignedMemoryScope = newMemoryScope.ifBlank { prev.assignedMemoryScope },
                    assignedTask = newTask
                )
            }
            if (newTask.isNotBlank()) {
                dispatchBrainTask(newTask)
            } else {
                diagnosticNote.value = "Updated agent configuration"
            }
        }
    }

    fun toggleAgentEnabled(idOrRole: String, enabled: Boolean) {
        viewModelScope.launch {
            val builtIn = AgentRole.entries.firstOrNull { it.name == idOrRole || it.id == idOrRole }
            if (builtIn != null) {
                container.configStore.setAgentEnabled(builtIn, enabled)
            } else {
                container.configStore.updateAgentProfile(idOrRole) { it.copy(enabled = enabled) }
            }
            diagnosticNote.value = "Agent ${if (enabled) "enabled" else "disabled"}"
        }
    }

    fun dispatchBrainTask(intent: String) {
        if (intent.isBlank()) return
        viewModelScope.launch {
            val outcome = container.coreBrain.dispatchTask(intent, priority = TaskPriority.HIGH)
            diagnosticNote.value = outcome.finalOutput
        }
    }

    // --- Memory & Chat History ---
    fun refreshMemoryAndChats() {
        viewModelScope.launch {
            _memories.value = container.memorySystem.getLongTermSnapshot()
            _recentTurns.value = container.memorySystem.getRecentTurns()
        }
    }

    fun saveMemoryFact(key: String, category: String, value: String) {
        viewModelScope.launch {
            container.memorySystem.rememberFact(key, category, value)
            _memories.value = container.memorySystem.getLongTermSnapshot()
            diagnosticNote.value = "Saved memory '$key'"
        }
    }

    fun deleteMemoryFact(key: String) {
        viewModelScope.launch {
            container.memorySystem.deleteMemoryFact(key)
            _memories.value = container.memorySystem.getLongTermSnapshot()
            diagnosticNote.value = "Deleted memory '$key'"
        }
    }

    fun exportChatHistory(): String {
        val text = buildString {
            appendLine("=== LABU AI CHAT HISTORY EXPORT ===")
            _recentTurns.value.forEachIndexed { idx, t ->
                appendLine("${idx + 1}. User: ${t.userUtterance}")
                appendLine("   Labu: ${t.assistantSummary}")
            }
        }
        val file = container.fileSystem.writeGeneratedText("Exports", "chat_history.txt", text)
        diagnosticNote.value = "Exported chats to /Labu_AI/Exports/${file.name}"
        return file.name
    }

    // --- Built-in Browser ---
    fun openBrowserUrlOrSearch(input: String) {
        val trimmed = input.trim()
        if (trimmed.isBlank()) return
        viewModelScope.launch {
            val res = if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
                container.browserEngine.openAndReadPage(trimmed)
            } else if (trimmed.contains(".") && !trimmed.contains(" ")) {
                container.browserEngine.openAndReadPage("https://$trimmed")
            } else {
                container.browserEngine.searchInternet(trimmed)
            }
            _browserPage.value = res
        }
    }

    fun downloadBrowserUrl(url: String) {
        viewModelScope.launch {
            val res = container.browserEngine.downloadFile(url)
            diagnosticNote.value = res.fold(
                onSuccess = { "Downloaded /Labu_AI/Downloads/${it.name}" },
                onFailure = { "Download error: ${it.message}" }
            )
        }
    }

    // --- Tools & MCP ---
    fun refreshToolsAudit() {
        viewModelScope.launch {
            _mcpServers.value = container.mcpClient.listServerOverviews()
            _toolAudit.value = container.mcpClient.verifyAllTools()
        }
    }

    fun addMcpConnector(name: String, url: String, bearerToken: String) {
        val validUrl = InputSanitizer.validateUrl(url) ?: run {
            diagnosticNote.value = "Invalid MCP connector URL"
            return
        }
        viewModelScope.launch {
            val encrypted = if (bearerToken.isBlank()) "" else container.vault.encrypt(bearerToken.trim())
            val newConn = McpConnectorConfig(
                id = "mcp_${UUID.randomUUID().toString().take(6)}",
                name = InputSanitizer.sanitizeText(name, 48).ifBlank { "Connector" },
                endpointUrl = validUrl,
                encryptedBearerToken = encrypted,
                enabled = true
            )
            container.configStore.update { cfg -> cfg.copy(mcpConnectors = cfg.mcpConnectors + newConn) }
            container.mcpClient.discoverExternalTools()
            _toolAudit.value = container.mcpClient.verifyAllTools()
            diagnosticNote.value = "Added MCP connector ${newConn.name}"
        }
    }

    // --- Telegram Settings ---
    fun saveTelegramConfig(botToken: String, userChatId: String, adminChatId: String) {
        viewModelScope.launch {
            container.configStore.setTelegramConfig(botToken, userChatId, adminChatId)
            diagnosticNote.value = "Telegram settings saved"
        }
    }

    fun testTelegramConnection() {
        viewModelScope.launch {
            val res = container.telegramQueue.testConnection()
            diagnosticNote.value = res.getOrElse { it.message ?: "Telegram connection failed" }
        }
    }

    fun reconnectTelegram() {
        viewModelScope.launch {
            container.telegramQueue.reconnect()
            diagnosticNote.value = "Telegram reconnected"
        }
    }

    fun disconnectTelegram() {
        viewModelScope.launch {
            container.telegramQueue.disconnect()
            diagnosticNote.value = "Telegram disconnected"
        }
    }

    // --- Reports & Logs ---
    fun refreshSystemKnowledgeAndReport(saveToFile: Boolean = false) {
        viewModelScope.launch {
            _systemKnowledge.value = container.systemKnowledge.captureSnapshot()
            _toolAudit.value = container.mcpClient.verifyAllTools()
            if (saveToFile) {
                val file = container.systemKnowledge.generateFullReport()
                diagnosticNote.value = "Saved report /Labu_AI/Reports/${file.name}"
            }
        }
    }

    fun clearDebugLogs() {
        container.debugLogger.clear()
    }

    fun exportDebugLogs() {
        viewModelScope.launch {
            val text = container.debugLogger.exportAsText()
            val file = container.fileSystem.writeGeneratedText("Logs", "debug_console_export.log", text)
            diagnosticNote.value = "Exported logs to /Labu_AI/Logs/${file.name}"
        }
    }

    fun runCoreBrainSelfCheck() {
        viewModelScope.launch {
            val outcome = container.coreBrain.dispatchTask(
                rawIntent = "Run system health check and verify tools and browser",
                priority = TaskPriority.HIGH
            )
            _systemKnowledge.value = container.systemKnowledge.captureSnapshot()
            diagnosticNote.value = outcome.finalOutput
        }
    }
}
