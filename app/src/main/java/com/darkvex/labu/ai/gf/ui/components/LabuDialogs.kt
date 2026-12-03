package com.darkvex.labu.ai.gf.ui.components

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.darkvex.labu.ai.gf.brain.SystemKnowledgeSnapshot
import com.darkvex.labu.ai.gf.browser.BrowserPageResult
import com.darkvex.labu.ai.gf.core.debug.DebugLogEntry
import com.darkvex.labu.ai.gf.core.debug.LogCategory
import com.darkvex.labu.ai.gf.core.debug.LogLevel
import com.darkvex.labu.ai.gf.data.config.ConnectorAnimationConfig
import com.darkvex.labu.ai.gf.data.storage.ConversationTurnRecord
import com.darkvex.labu.ai.gf.data.storage.LongTermMemoryEntry
import com.darkvex.labu.ai.gf.mcp.ToolVerificationItem
import com.darkvex.labu.ai.gf.ui.LabuUiState
import com.darkvex.labu.ai.gf.workflow.AgentRole

enum class LabuPopupKind {
    NONE,
    MEMORY,
    CHAT_HISTORY,
    SETTINGS,
    TELEGRAM_SETTINGS,
    BROWSER,
    TOOLS,
    AGENT_MANAGER,
    LOGS,
    REPORTS
}

/**
 * Lightweight animated floating popup dialog container (replaces Bottom Sheets for 90Hz zero-lag UX).
 */
@Composable
fun LabuPopupHost(
    popupKind: LabuPopupKind,
    state: LabuUiState,
    memories: List<LongTermMemoryEntry>,
    recentTurns: List<ConversationTurnRecord>,
    browserPage: BrowserPageResult?,
    toolAudit: List<ToolVerificationItem>,
    debugLogs: List<DebugLogEntry>,
    systemKnowledge: SystemKnowledgeSnapshot?,
    focusedAgent: AgentRole?,
    osController: LabuOsUiController,
    onSwitchPopup: (LabuPopupKind) -> Unit,
    onDismiss: () -> Unit,
    onAddApiKey: (String, String) -> Unit,
    onRemoveApiKey: (String) -> Unit,
    onSelectApiKey: (String) -> Unit,
    onToggleApiKey: (String, Boolean) -> Unit,
    onSaveVoiceAndRotation: (String, Boolean) -> Unit,
    onUpdateConnectorAnimation: (ConnectorAnimationConfig) -> Unit,
    onResetSettings: () -> Unit,
    onCreateCustomAgent: (String, String, String, String, String, String, Int) -> Unit,
    onDeleteCustomAgent: (String) -> Unit,
    onUpdateAgentProfile: (String, String, String, String, String, String, String) -> Unit,
    onToggleAgent: (String, Boolean) -> Unit,
    onRunCoreTask: (String) -> Unit,
    onSaveMemory: (String, String, String) -> Unit,
    onDeleteMemory: (String) -> Unit,
    onExportChats: () -> Unit,
    onOpenBrowser: (String) -> Unit,
    onDownloadBrowserUrl: (String) -> Unit,
    onAddMcpConnector: (String, String, String) -> Unit,
    onVerifyTools: () -> Unit,
    onSaveTelegram: (String, String, String) -> Unit,
    onTestTelegram: () -> Unit,
    onReconnectTelegram: () -> Unit,
    onDisconnectTelegram: () -> Unit,
    onClearLogs: () -> Unit,
    onExportLogs: () -> Unit,
    onGenerateReport: () -> Unit
) {
    if (popupKind == LabuPopupKind.NONE) return

    var visible by remember(popupKind) { mutableStateOf(false) }
    LaunchedEffect(popupKind) { visible = true }

    val scale by animateFloatAsState(
        targetValue = if (visible) 1f else 0.94f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = 0.85f),
        label = "popup_scale"
    )
    val alpha by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        label = "popup_alpha"
    )

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.93f)
                .heightIn(max = 620.dp)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    this.alpha = alpha
                }
                .clip(RoundedCornerShape(26.dp))
                .background(LabuColors.SolidCard)
                .border(1.5.dp, LabuColors.SolidBorder, RoundedCornerShape(26.dp))
                .padding(18.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = popupTitle(popupKind),
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = LabuColors.InkDark
                )
                TextButton(onClick = onDismiss) {
                    Text("Close", fontWeight = FontWeight.SemiBold, color = LabuColors.PrimaryBlue)
                }
            }
            HorizontalDivider(color = Color(0xFFE3E7F7))
            Spacer(Modifier.height(10.dp))

            when (popupKind) {
                LabuPopupKind.MEMORY -> MemoryPopup(memories, onSaveMemory, onDeleteMemory)
                LabuPopupKind.CHAT_HISTORY -> ChatHistoryPopup(recentTurns, onExportChats)
                LabuPopupKind.SETTINGS -> SettingsPopup(
                    state = state,
                    onAddApiKey = onAddApiKey,
                    onRemoveApiKey = onRemoveApiKey,
                    onSelectApiKey = onSelectApiKey,
                    onToggleApiKey = onToggleApiKey,
                    onSaveVoiceAndRotation = onSaveVoiceAndRotation,
                    onSaveWakeWordTts = osController::updateWakeWordAndTts,
                    onUpdateConnectorAnimation = onUpdateConnectorAnimation,
                    onResetSettings = onResetSettings,
                    onOpenTelegramSettings = { onSwitchPopup(LabuPopupKind.TELEGRAM_SETTINGS) },
                    onOpenAgentSuperAdmin = { onSwitchPopup(LabuPopupKind.AGENT_MANAGER) }
                )
                LabuPopupKind.TELEGRAM_SETTINGS -> TelegramSettingsPopup(
                    state = state,
                    onSaveTelegram = onSaveTelegram,
                    onTestTelegram = onTestTelegram,
                    onReconnectTelegram = onReconnectTelegram,
                    onDisconnectTelegram = onDisconnectTelegram,
                    onBackToSettings = { onSwitchPopup(LabuPopupKind.SETTINGS) }
                )
                LabuPopupKind.BROWSER -> {
                    val webSnap by osController.webViewSnapshotFlow.collectAsStateWithLifecycle()
                    FullWebViewBrowserPopup(
                        snapshot = webSnap,
                        diagnosticNote = state.lastDiagnosticMessage,
                        onAttachHost = osController::attachBrowserHost,
                        onDetachHost = osController::detachBrowserHost,
                        onNewTab = osController::openNewBrowserTab,
                        onSwitchTab = osController::switchBrowserTab,
                        onCloseTab = osController::closeBrowserTab,
                        onNavigate = osController::navigateWebView,
                        onGoBack = osController::browserGoBack,
                        onReload = osController::browserReload,
                        onScreenshot = osController::browserScreenshot,
                        onEvalJs = osController::browserEvalJs,
                        onDownloadUrl = onDownloadBrowserUrl
                    )
                }
                LabuPopupKind.TOOLS -> {
                    val servers by osController.mcpServers.collectAsStateWithLifecycle()
                    McpServersAndToolsPopup(
                        state = state,
                        servers = servers,
                        toolAudit = toolAudit,
                        onVerifyTools = onVerifyTools,
                        onAddMcpServer = osController::addMcpServerExtended,
                        onRemoveMcpServer = osController::removeMcpServer,
                        onRestartMcpServer = osController::restartMcpServer,
                        onUpdateHybridBridge = osController::updateHybridBridge
                    )
                }
                LabuPopupKind.AGENT_MANAGER -> AgentManagerPopup(
                    state = state,
                    focusedAgent = focusedAgent,
                    osController = osController,
                    onCreateCustomAgent = onCreateCustomAgent,
                    onDeleteCustomAgent = onDeleteCustomAgent,
                    onUpdateAgentProfile = onUpdateAgentProfile,
                    onToggleAgent = onToggleAgent,
                    onRunCoreTask = onRunCoreTask
                )
                LabuPopupKind.LOGS -> DebugLogsPopup(debugLogs, onClearLogs, onExportLogs)
                LabuPopupKind.REPORTS -> ReportsPopup(systemKnowledge, state.lastDiagnosticMessage, onGenerateReport)
                LabuPopupKind.NONE -> Unit
            }
        }
    }
}

private fun popupTitle(kind: LabuPopupKind): String = when (kind) {
    LabuPopupKind.MEMORY -> "Memory System"
    LabuPopupKind.CHAT_HISTORY -> "Chat History"
    LabuPopupKind.SETTINGS -> "Settings & Multi-API Keys"
    LabuPopupKind.TELEGRAM_SETTINGS -> "Telegram Settings"
    LabuPopupKind.BROWSER -> "Live WebView Browser MCP"
    LabuPopupKind.TOOLS -> "14 Built-in MCPs & Connectors"
    LabuPopupKind.AGENT_MANAGER -> "Jarvis Multi-Agent & Super Admin"
    LabuPopupKind.LOGS -> "Debug Console"
    LabuPopupKind.REPORTS -> "System Knowledge & Reports"
    LabuPopupKind.NONE -> ""
}

@Composable
private fun SettingsPopup(
    state: LabuUiState,
    onAddApiKey: (String, String) -> Unit,
    onRemoveApiKey: (String) -> Unit,
    onSelectApiKey: (String) -> Unit,
    onToggleApiKey: (String, Boolean) -> Unit,
    onSaveVoiceAndRotation: (String, Boolean) -> Unit,
    onSaveWakeWordTts: (Boolean, String, Boolean) -> Unit,
    onUpdateConnectorAnimation: (ConnectorAnimationConfig) -> Unit,
    onResetSettings: () -> Unit,
    onOpenTelegramSettings: () -> Unit,
    onOpenAgentSuperAdmin: () -> Unit
) {
    var keyLabel by rememberSaveable { mutableStateOf("") }
    var newKey by rememberSaveable { mutableStateOf("") }
    var voiceName by rememberSaveable { mutableStateOf(state.config.voiceName) }
    var autoRotate by rememberSaveable { mutableStateOf(state.config.autoRotateApiKeys) }
    var wakeWordEnabled by rememberSaveable { mutableStateOf(state.config.wakeWordTts.wakeWordEnabled) }
    var wakePhrase by rememberSaveable { mutableStateOf(state.config.wakeWordTts.wakePhrase) }
    var ttsFallback by rememberSaveable { mutableStateOf(state.config.wakeWordTts.androidTtsFallbackEnabled) }
    var animEnabled by rememberSaveable { mutableStateOf(state.config.connectorAnimation.enabled) }
    var animOnlyActive by rememberSaveable { mutableStateOf(state.config.connectorAnimation.onlyWhenActive) }
    var animSpeedMs by rememberSaveable { mutableStateOf(state.config.connectorAnimation.speedMs.toString()) }
    var animParticles by rememberSaveable { mutableStateOf(state.config.connectorAnimation.particleCount.toString()) }
    var animCoreColor by rememberSaveable { mutableStateOf(state.config.connectorAnimation.coreColorHex) }
    var animActiveColor by rememberSaveable { mutableStateOf(state.config.connectorAnimation.activeColorHex) }

    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = onOpenTelegramSettings, modifier = Modifier.weight(1f)) {
                    Text("Telegram")
                }
                FilledTonalButton(onClick = onOpenAgentSuperAdmin, modifier = Modifier.weight(1f)) {
                    Text("Super Admin")
                }
                OutlinedButton(onClick = onResetSettings) {
                    Text("Reset")
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                "Model: ${state.config.geminiModel} · Audio-to-Audio ONLY",
                fontSize = 11.sp,
                color = LabuColors.InkMuted
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Auto-rotate keys on error", fontSize = 13.sp, color = LabuColors.InkDark)
                Switch(checked = autoRotate, onCheckedChange = { autoRotate = it })
            }
            OutlinedTextField(
                value = voiceName,
                onValueChange = { voiceName = it },
                label = { Text("Voice (Aoede, Kore, Zephyr, Puck)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(6.dp))
            Button(
                onClick = { onSaveVoiceAndRotation(voiceName, autoRotate) },
                colors = ButtonDefaults.buttonColors(containerColor = LabuColors.PrimaryBlue)
            ) {
                Text("Save Voice & Failover")
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            Text("Wake Word & Local TTS Fallback", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = LabuColors.InkDark)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Enable Wake Word ('hey labu')", fontSize = 12.sp, color = LabuColors.InkDark)
                Switch(checked = wakeWordEnabled, onCheckedChange = { wakeWordEnabled = it })
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Enable Android TTS Fallback", fontSize = 12.sp, color = LabuColors.InkDark)
                Switch(checked = ttsFallback, onCheckedChange = { ttsFallback = it })
            }
            OutlinedTextField(
                value = wakePhrase,
                onValueChange = { wakePhrase = it },
                label = { Text("Wake Phrase") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(4.dp))
            FilledTonalButton(onClick = { onSaveWakeWordTts(wakeWordEnabled, wakePhrase, ttsFallback) }) {
                Text("Save Wake Word & TTS")
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            Text("Orb & Connector Animation (JSON)", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = LabuColors.InkDark)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Enable connector animation", fontSize = 12.sp, color = LabuColors.InkDark)
                Switch(checked = animEnabled, onCheckedChange = { animEnabled = it })
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Animate ONLY while active", fontSize = 12.sp, color = LabuColors.InkDark)
                Switch(checked = animOnlyActive, onCheckedChange = { animOnlyActive = it })
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(animSpeedMs, { animSpeedMs = it }, label = { Text("Speed ms") }, singleLine = true, modifier = Modifier.weight(1f))
                OutlinedTextField(animParticles, { animParticles = it }, label = { Text("Particles") }, singleLine = true, modifier = Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(animCoreColor, { animCoreColor = it }, label = { Text("Orb Hex") }, singleLine = true, modifier = Modifier.weight(1f))
                OutlinedTextField(animActiveColor, { animActiveColor = it }, label = { Text("Active Hex") }, singleLine = true, modifier = Modifier.weight(1f))
            }
            Spacer(Modifier.height(6.dp))
            FilledTonalButton(
                onClick = {
                    onUpdateConnectorAnimation(
                        state.config.connectorAnimation.copy(
                            enabled = animEnabled,
                            onlyWhenActive = animOnlyActive,
                            speedMs = animSpeedMs.toIntOrNull()?.coerceIn(400, 4000) ?: 1100,
                            particleCount = animParticles.toIntOrNull()?.coerceIn(1, 4) ?: 2,
                            coreColorHex = animCoreColor.ifBlank { "#6C47FF" },
                            activeColorHex = animActiveColor.ifBlank { "#1FA2FF" }
                        )
                    )
                }
            ) {
                Text("Save Animation JSON")
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
        }

        item {
            Text("Add Gemini API Key", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = LabuColors.InkDark)
            OutlinedTextField(
                value = keyLabel,
                onValueChange = { keyLabel = it },
                label = { Text("Label (e.g. Primary, Backup 2)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(4.dp))
            OutlinedTextField(
                value = newKey,
                onValueChange = { newKey = it },
                label = { Text("Gemini API Key") },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(6.dp))
            Button(
                onClick = {
                    onAddApiKey(keyLabel, newKey)
                    keyLabel = ""
                    newKey = ""
                },
                colors = ButtonDefaults.buttonColors(containerColor = LabuColors.PrimaryBlue)
            ) {
                Text("Add Key to Pool")
            }
        }

        items(state.config.geminiApiKeys, key = { it.id }) { slot ->
            val isActive = slot.id == state.config.activeApiKeyId
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.White)
                    .border(
                        width = if (isActive) 1.5.dp else 1.dp,
                        color = if (isActive) LabuColors.PrimaryBlue else Color(0xFFE0E5F5),
                        shape = RoundedCornerShape(14.dp)
                    )
                    .clickable { onSelectApiKey(slot.id) }
                    .padding(10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "${slot.label}${if (isActive) " (Active)" else ""}",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        color = LabuColors.InkDark
                    )
                    Text("${slot.maskedPreview} · Failures: ${slot.failureCount}", fontSize = 11.sp, color = LabuColors.InkMuted)
                    if (slot.lastError.isNotBlank()) {
                        Text(slot.lastError, fontSize = 10.sp, color = LabuColors.CoralRed, maxLines = 1)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = slot.enabled, onCheckedChange = { onToggleApiKey(slot.id, it) })
                    TextButton(onClick = { onRemoveApiKey(slot.id) }) { Text("Del", color = LabuColors.CoralRed) }
                }
            }
        }
    }
}

@Composable
private fun TelegramSettingsPopup(
    state: LabuUiState,
    onSaveTelegram: (String, String, String) -> Unit,
    onTestTelegram: () -> Unit,
    onReconnectTelegram: () -> Unit,
    onDisconnectTelegram: () -> Unit,
    onBackToSettings: () -> Unit
) {
    var botToken by rememberSaveable { mutableStateOf("") }
    var adminId by rememberSaveable { mutableStateOf(state.config.telegramAdminChatId) }
    var defaultChatId by rememberSaveable { mutableStateOf(state.config.telegramUserChatId) }

    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Status: ${state.telegramConnectionStatus} · Queue: ${state.telegramStatus.pendingCount}",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = LabuColors.InkDark
                )
                TextButton(onClick = onBackToSettings) { Text("← Settings") }
            }
            OutlinedTextField(
                value = botToken,
                onValueChange = { botToken = it },
                label = { Text(if (state.config.encryptedTelegramBotToken.isNotBlank()) "Bot Token (Configured)" else "Bot Token") },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = adminId,
                onValueChange = { adminId = it },
                label = { Text("Admin ID") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = defaultChatId,
                onValueChange = { defaultChatId = it },
                label = { Text("Default Chat ID") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        onSaveTelegram(botToken, defaultChatId, adminId)
                        botToken = ""
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = LabuColors.PrimaryBlue)
                ) { Text("Save") }
                FilledTonalButton(onClick = onTestTelegram) { Text("Connection Test") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onReconnectTelegram) { Text("Reconnect") }
                OutlinedButton(onClick = onDisconnectTelegram) { Text("Disconnect", color = LabuColors.CoralRed) }
            }
            if (state.lastDiagnosticMessage.isNotBlank()) {
                Text(state.lastDiagnosticMessage, fontSize = 12.sp, color = LabuColors.InkMuted)
            }
        }
    }
}

@Composable
private fun AgentManagerPopup(
    state: LabuUiState,
    focusedAgent: AgentRole?,
    osController: LabuOsUiController,
    onCreateCustomAgent: (String, String, String, String, String, String, Int) -> Unit,
    onDeleteCustomAgent: (String) -> Unit,
    onUpdateAgentProfile: (String, String, String, String, String, String, String) -> Unit,
    onToggleAgent: (String, Boolean) -> Unit,
    onRunCoreTask: (String) -> Unit
) {
    var activeTab by rememberSaveable { mutableStateOf("AGENTS") } // AGENTS | QUEUE | ADMIN | PLUGINS
    var showCreate by rememberSaveable { mutableStateOf(false) }
    var newName by rememberSaveable { mutableStateOf("") }
    var newRole by rememberSaveable { mutableStateOf("") }
    var newPrompt by rememberSaveable { mutableStateOf("") }
    var newTools by rememberSaveable { mutableStateOf("mcp_fs_list,recall_memory") }
    var newPerms by rememberSaveable { mutableStateOf("WORKSPACE_READ_WRITE") }
    var newMemScope by rememberSaveable { mutableStateOf("shared") }
    var coreTask by rememberSaveable { mutableStateOf("") }
    var editingId by rememberSaveable { mutableStateOf(focusedAgent?.id ?: "") }

    val queue by osController.jarvisQueueFlow.collectAsStateWithLifecycle()
    val agentMessages by osController.agentMessagesFlow.collectAsStateWithLifecycle()
    val promptDoc by osController.promptDocContent.collectAsStateWithLifecycle()
    val promptBackups by osController.promptBackups.collectAsStateWithLifecycle()
    val hotEpoch by osController.hotReloadEpochFlow.collectAsStateWithLifecycle()

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            SolidTabChip("Agents (${state.config.agentProfiles.size})", activeTab == "AGENTS") { activeTab = "AGENTS" }
            SolidTabChip("Jarvis Queue (${queue.size})", activeTab == "QUEUE") { activeTab = "QUEUE" }
            SolidTabChip("Super Admin", activeTab == "ADMIN") { activeTab = "ADMIN" }
            SolidTabChip("Plugins (${state.config.plugins.size})", activeTab == "PLUGINS") { activeTab = "PLUGINS" }
        }

        when (activeTab) {
            "QUEUE" -> LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item { JarvisQueueListSection(queue, agentMessages) }
            }
            "ADMIN" -> SuperAdminAndPromptsPopup(
                state = state,
                promptDocContent = promptDoc,
                promptBackups = promptBackups,
                onLoadPromptDoc = osController::loadSuperAdminPrompts,
                onSaveSystemPrompt = osController::saveSuperAdminPrompt,
                onWriteRawPromptFile = osController::writeRawPromptFile,
                onBackupPrompt = osController::backupSuperAdminPrompt,
                onRestoreBackup = osController::restorePromptBackup,
                onUpdatePermissions = osController::updateRuntimePermissions
            )
            "PLUGINS" -> PluginsStorePopup(
                state = state,
                hotReloadEpoch = hotEpoch,
                onInstallPlugin = osController::installPlugin,
                onTogglePlugin = osController::togglePlugin,
                onRemovePlugin = osController::removePlugin,
                onHotReload = osController::hotReloadPlugins
            )
            else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            OutlinedTextField(
                value = coreTask,
                onValueChange = { coreTask = it },
                label = { Text("Delegate task via Core Agent 00") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { onRunCoreTask(coreTask); coreTask = "" },
                    colors = ButtonDefaults.buttonColors(containerColor = LabuColors.PrimaryBlue)
                ) { Text("Run Core Task") }
                FilledTonalButton(onClick = { showCreate = !showCreate }) {
                    Text(if (showCreate) "Cancel New" else "+ Create Agent")
                }
            }
            if (state.lastDiagnosticMessage.isNotBlank()) {
                Text(state.lastDiagnosticMessage, fontSize = 12.sp, color = LabuColors.InkDark)
            }
        }

        if (showCreate) {
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color.White)
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text("Create New Sub-Agent", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    OutlinedTextField(newName, { newName = it }, label = { Text("Unique Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(newRole, { newRole = it }, label = { Text("Unique Role") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(newPrompt, { newPrompt = it }, label = { Text("System Prompt") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(newTools, { newTools = it }, label = { Text("Assigned Tools (CSV)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(newPerms, { newPerms = it }, label = { Text("Permissions (CSV)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(newMemScope, { newMemScope = it }, label = { Text("Memory Scope") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Button(
                        onClick = {
                            onCreateCustomAgent(newName, newRole, newPrompt, newTools, newPerms, newMemScope, 1)
                            newName = ""; newRole = ""; newPrompt = ""; showCreate = false
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = LabuColors.PrimaryBlue)
                    ) { Text("Create Sub-Agent") }
                }
            }
        }

        items(state.config.agentProfiles, key = { it.id.ifBlank { it.roleName } }) { profile ->
            val agentId = profile.id.ifBlank { profile.roleName }
            val isEditing = editingId == agentId
            val isPermanent = profile.roleName == AgentRole.TASK_ANALYZER.name || profile.roleName == AgentRole.CODING_AGENT.name

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.White)
                    .border(
                        width = if (isEditing) 1.5.dp else 1.dp,
                        color = if (isEditing) LabuColors.PurpleGlow else Color(0xFFE0E5F5),
                        shape = RoundedCornerShape(14.dp)
                    )
                    .clickable { editingId = if (isEditing) "" else agentId }
                    .padding(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "[${profile.code}] ${profile.uniqueRole.ifBlank { profile.displayName }}",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp,
                            color = LabuColors.InkDark
                        )
                        Text(
                            "Tools: ${profile.assignedTools.joinToString(", ")}",
                            fontSize = 11.sp,
                            color = LabuColors.InkMuted,
                            maxLines = 1
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (!profile.isBuiltIn) {
                            TextButton(onClick = { onDeleteCustomAgent(agentId) }) {
                                Text("Del", color = LabuColors.CoralRed)
                            }
                        }
                        Switch(
                            checked = profile.enabled,
                            enabled = !isPermanent,
                            onCheckedChange = { onToggleAgent(agentId, it) }
                        )
                    }
                }

                if (isEditing) {
                    var editRole by rememberSaveable(agentId) { mutableStateOf(profile.uniqueRole) }
                    var editPrompt by rememberSaveable(agentId) { mutableStateOf(profile.systemPrompt) }
                    var editTools by rememberSaveable(agentId) { mutableStateOf(profile.assignedTools.joinToString(",")) }
                    var editPerms by rememberSaveable(agentId) { mutableStateOf(profile.assignedPermissions.joinToString(",")) }
                    var editMem by rememberSaveable(agentId) { mutableStateOf(profile.assignedMemoryScope) }
                    var editTask by rememberSaveable(agentId) { mutableStateOf(profile.assignedTask) }

                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(editRole, { editRole = it }, label = { Text("Rename Role") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(editPrompt, { editPrompt = it }, label = { Text("System Prompt") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(editTools, { editTools = it }, label = { Text("Assigned Tools") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(editPerms, { editPerms = it }, label = { Text("Permissions") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(editMem, { editMem = it }, label = { Text("Memory Scope") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(editTask, { editTask = it }, label = { Text("Assign Task") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(4.dp))
                    Button(
                        onClick = {
                            onUpdateAgentProfile(agentId, editRole, editPrompt, editTools, editPerms, editMem, editTask)
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = LabuColors.PrimaryBlue)
                    ) { Text("Apply & Assign") }
                }
            }
        }
    }
    }
    }
}

@Composable
private fun MemoryPopup(
    memories: List<LongTermMemoryEntry>,
    onSaveMemory: (String, String, String) -> Unit,
    onDeleteMemory: (String) -> Unit
) {
    var key by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf("preference") }
    var value by rememberSaveable { mutableStateOf("") }
    var searchQuery by rememberSaveable { mutableStateOf("") }

    val filtered = remember(memories, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isBlank()) memories else memories.filter {
            it.key.lowercase().contains(q) || it.value.lowercase().contains(q) || it.category.lowercase().contains(q)
        }
    }

    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            OutlinedTextField(searchQuery, { searchQuery = it }, label = { Text("Search Memory") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(key, { key = it }, label = { Text("Key") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(category, { category = it }, label = { Text("Category (preference, project, conversation)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value, { value = it }, label = { Text("Value") }, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(4.dp))
            Button(
                onClick = {
                    onSaveMemory(key, category, value)
                    key = ""; value = ""
                },
                colors = ButtonDefaults.buttonColors(containerColor = LabuColors.PrimaryBlue)
            ) { Text("Save / Update Memory") }
        }
        items(filtered, key = { it.key }) { entry ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.White)
                    .padding(10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("[${entry.category}] ${entry.key}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = LabuColors.InkDark)
                    Text(entry.value, fontSize = 12.sp, color = LabuColors.InkMuted)
                }
                TextButton(onClick = { onDeleteMemory(entry.key) }) {
                    Text("Del", color = LabuColors.CoralRed)
                }
            }
        }
    }
}

@Composable
private fun ChatHistoryPopup(
    turns: List<ConversationTurnRecord>,
    onExportChats: () -> Unit
) {
    var filter by rememberSaveable { mutableStateOf("") }
    val filtered = remember(turns, filter) {
        val q = filter.trim().lowercase()
        if (q.isBlank()) turns else turns.filter {
            it.userUtterance.lowercase().contains(q) || it.assistantSummary.lowercase().contains(q)
        }
    }

    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(filter, { filter = it }, label = { Text("Search Chats") }, singleLine = true, modifier = Modifier.weight(1f))
                FilledTonalButton(onClick = onExportChats) { Text("Export") }
            }
        }
        if (filtered.isEmpty()) {
            item { Text("No conversations recorded yet.", fontSize = 12.sp, color = LabuColors.InkMuted) }
        }
        items(filtered, key = { it.id }) { turn ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.White)
                    .padding(10.dp)
            ) {
                Text("User: ${turn.userUtterance}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = LabuColors.InkDark)
                Text("Labu: ${turn.assistantSummary}", fontSize = 12.sp, color = LabuColors.InkMuted)
            }
        }
    }
}

@Composable
private fun DebugLogsPopup(
    logs: List<DebugLogEntry>,
    onClearLogs: () -> Unit,
    onExportLogs: () -> Unit
) {
    var selectedCategory by rememberSaveable { mutableStateOf<LogCategory?>(null) }
    val filtered = remember(logs, selectedCategory) {
        val list = if (selectedCategory == null) logs else logs.filter { it.category == selectedCategory }
        list.asReversed()
    }

    Column {
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            FilterChipBtn("ALL", selectedCategory == null) { selectedCategory = null }
            for (cat in LogCategory.entries) {
                FilterChipBtn(cat.name, selectedCategory == cat) { selectedCategory = cat }
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(onClick = onExportLogs) { Text("Export /Labu_AI/Logs") }
            OutlinedButton(onClick = onClearLogs) { Text("Clear (${logs.size})") }
        }
        Spacer(Modifier.height(8.dp))

        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(filtered, key = { it.id }) { entry ->
                val badgeColor = when (entry.level) {
                    LogLevel.ERROR -> LabuColors.CoralRed
                    LogLevel.WARN -> Color(0xFFE68A00)
                    LogLevel.INFO -> LabuColors.PrimaryBlue
                    LogLevel.DEBUG -> LabuColors.InkMuted
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.White)
                        .padding(8.dp)
                ) {
                    Text(
                        text = "[${entry.timeText}] [${entry.level}] [${entry.category}] ${entry.source}${entry.durationMs?.let { " (${it}ms)" }.orEmpty()}",
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        color = badgeColor
                    )
                    Text(entry.message, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = LabuColors.InkDark)
                    if (entry.payload.isNotBlank()) {
                        Text(
                            entry.payload,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            color = LabuColors.InkMuted,
                            maxLines = 4
                        )
                    }
                    if (entry.stackTrace.isNotBlank()) {
                        Text(
                            entry.stackTrace,
                            fontSize = 9.sp,
                            fontFamily = FontFamily.Monospace,
                            color = LabuColors.CoralRed,
                            maxLines = 5
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FilterChipBtn(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(if (selected) LabuColors.PrimaryBlue else Color.White)
            .border(1.dp, if (selected) LabuColors.PrimaryBlue else Color(0xFFDCE2F5), CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp)
    ) {
        Text(
            label,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (selected) Color.White else LabuColors.InkDark
        )
    }
}

@Composable
private fun ReportsPopup(
    knowledge: SystemKnowledgeSnapshot?,
    statusNote: String,
    onGenerateReport: () -> Unit
) {
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Button(
                onClick = onGenerateReport,
                colors = ButtonDefaults.buttonColors(containerColor = LabuColors.PrimaryBlue)
            ) {
                Text("Generate & Save /Labu_AI/Reports/ Report")
            }
            if (statusNote.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(statusNote, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = LabuColors.GreenOnline)
            }
        }
        if (knowledge != null) {
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color.White)
                        .padding(12.dp)
                ) {
                    Text(
                        text = knowledge.summaryText,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = LabuColors.InkDark
                    )
                }
            }
        }
    }
}
