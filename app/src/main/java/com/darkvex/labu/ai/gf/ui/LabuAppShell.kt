package com.darkvex.labu.ai.gf.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.darkvex.labu.ai.gf.brain.SystemKnowledgeSnapshot
import com.darkvex.labu.ai.gf.browser.BrowserPageResult
import com.darkvex.labu.ai.gf.core.debug.DebugLogEntry
import com.darkvex.labu.ai.gf.data.config.ConnectorAnimationConfig
import com.darkvex.labu.ai.gf.data.storage.ConversationTurnRecord
import com.darkvex.labu.ai.gf.data.storage.LongTermMemoryEntry
import com.darkvex.labu.ai.gf.live.LiveSessionState
import com.darkvex.labu.ai.gf.mcp.ToolVerificationItem
import com.darkvex.labu.ai.gf.nativebridge.AudioFrameTelemetry
import com.darkvex.labu.ai.gf.ui.components.AiChipIcon
import com.darkvex.labu.ai.gf.ui.components.BellIcon
import com.darkvex.labu.ai.gf.ui.components.ChatBubbleIcon
import com.darkvex.labu.ai.gf.ui.components.DatabaseStackIcon
import com.darkvex.labu.ai.gf.ui.components.GearIcon
import com.darkvex.labu.ai.gf.ui.components.LabuAvatarBadge
import com.darkvex.labu.ai.gf.ui.components.LabuColors
import com.darkvex.labu.ai.gf.ui.components.LabuOsUiController
import com.darkvex.labu.ai.gf.ui.components.LabuPopupHost
import com.darkvex.labu.ai.gf.ui.components.LabuPopupKind
import com.darkvex.labu.ai.gf.ui.components.MicIcon
import com.darkvex.labu.ai.gf.ui.components.PowerSymbolIcon
import com.darkvex.labu.ai.gf.ui.components.RadialAgentHub
import com.darkvex.labu.ai.gf.ui.components.ShieldCheckIcon
import com.darkvex.labu.ai.gf.ui.components.VideoCamIcon
import com.darkvex.labu.ai.gf.workflow.AgentRole
import kotlinx.coroutines.flow.StateFlow

/**
 * High-performance 60-90 FPS Labu AI dashboard:
 * - Zero glassmorphism / zero translucent glass effects / zero heavy shadows or blurs
 * - Solid opaque UI surfaces with smooth spring press & state-color animations on all buttons
 * - 11-Agent constellation (Core 00 + compact numbered sub-agents 01..10)
 * - Isolated waveform & telemetry redraws for zero UI lag
 */
@Composable
fun LabuAppShell(
    state: LabuUiState,
    audioTelemetryFlow: StateFlow<AudioFrameTelemetry>,
    debugLogsFlow: StateFlow<List<DebugLogEntry>>,
    memories: List<LongTermMemoryEntry>,
    recentTurns: List<ConversationTurnRecord>,
    browserPage: BrowserPageResult?,
    toolAudit: List<ToolVerificationItem>,
    systemKnowledge: SystemKnowledgeSnapshot?,
    osController: LabuOsUiController,
    onRequestPermissions: () -> Unit,
    onToggleSystemPower: () -> Unit,
    onToggleMute: () -> Unit,
    onInterrupt: () -> Unit,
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
    onRefreshMemory: () -> Unit,
    onSaveMemory: (String, String, String) -> Unit,
    onDeleteMemory: (String) -> Unit,
    onExportChats: () -> Unit,
    onOpenBrowser: (String) -> Unit,
    onDownloadBrowserUrl: (String) -> Unit,
    onVerifyTools: () -> Unit,
    onAddMcpConnector: (String, String, String) -> Unit,
    onSaveTelegram: (String, String, String) -> Unit,
    onTestTelegram: () -> Unit,
    onReconnectTelegram: () -> Unit,
    onDisconnectTelegram: () -> Unit,
    onClearLogs: () -> Unit,
    onExportLogs: () -> Unit,
    onRefreshReports: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    var activePopup by rememberSaveable { mutableStateOf(LabuPopupKind.NONE) }
    var focusedAgent by remember { mutableStateOf<AgentRole?>(null) }

    val debugLogs by debugLogsFlow.collectAsStateWithLifecycle()

    val isSystemActive = state.sessionState != LiveSessionState.DISCONNECTED &&
        state.sessionState != LiveSessionState.ERROR

    val bgBrush = remember {
        Brush.verticalGradient(listOf(LabuColors.BgTop, LabuColors.BgMid, LabuColors.BgBottom))
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(bgBrush)
            .windowInsetsPadding(WindowInsets.statusBars)
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(horizontal = 14.dp, vertical = 8.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            HeaderBar(
                state = state,
                isOnline = isSystemActive || state.hasGeminiKey,
                onStatusClick = { activePopup = LabuPopupKind.SETTINGS },
                onBrowserClick = { activePopup = LabuPopupKind.BROWSER },
                onLogsClick = { activePopup = LabuPopupKind.LOGS },
                onSettingsClick = { activePopup = LabuPopupKind.SETTINGS }
            )

            RadialAgentHub(
                agents = state.workflow.agents,
                agentProfiles = state.config.agentProfiles,
                animationConfig = state.config.connectorAnimation,
                sessionState = state.sessionState,
                onCoreAgentClick = {
                    focusedAgent = null
                    activePopup = LabuPopupKind.AGENT_MANAGER
                },
                onSubAgentClick = { role ->
                    focusedAgent = role
                    activePopup = LabuPopupKind.AGENT_MANAGER
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            )

            ActionSolidDock(
                onChatHistory = {
                    onRefreshMemory()
                    activePopup = LabuPopupKind.CHAT_HISTORY
                },
                onToolsAndMcp = {
                    onVerifyTools()
                    activePopup = LabuPopupKind.TOOLS
                },
                onMemory = {
                    onRefreshMemory()
                    activePopup = LabuPopupKind.MEMORY
                },
                onReports = {
                    onRefreshReports(false)
                    activePopup = LabuPopupKind.REPORTS
                }
            )

            Spacer(Modifier.height(10.dp))

            VoiceControlDeck(
                isSystemActive = isSystemActive,
                micMuted = state.micMuted,
                hasMicPermission = state.hasMicPermission,
                hasGeminiKey = state.hasGeminiKey,
                audioTelemetryFlow = audioTelemetryFlow,
                onMicOnClick = {
                    if (!state.hasMicPermission) {
                        onRequestPermissions()
                    } else if (!state.hasGeminiKey) {
                        activePopup = LabuPopupKind.SETTINGS
                    } else if (!isSystemActive) {
                        onToggleSystemPower()
                    } else if (state.micMuted) {
                        onToggleMute()
                    }
                },
                onSystemPowerClick = {
                    if (!state.hasMicPermission) {
                        onRequestPermissions()
                    } else if (!state.hasGeminiKey) {
                        activePopup = LabuPopupKind.SETTINGS
                    } else {
                        onToggleSystemPower()
                    }
                },
                onMuteMicClick = {
                    if (state.sessionState == LiveSessionState.SPEAKING) {
                        onInterrupt()
                    } else {
                        onToggleMute()
                    }
                }
            )

            Spacer(Modifier.height(10.dp))

            SystemTelemetryPill(
                state = state,
                onClick = {
                    onRefreshReports(false)
                    activePopup = LabuPopupKind.REPORTS
                }
            )

            Spacer(Modifier.height(6.dp))

            Box(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .width(56.dp)
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF4549CA))
            )
        }
    }

    LabuPopupHost(
        popupKind = activePopup,
        state = state,
        memories = memories,
        recentTurns = recentTurns,
        browserPage = browserPage,
        toolAudit = toolAudit,
        debugLogs = debugLogs,
        systemKnowledge = systemKnowledge,
        focusedAgent = focusedAgent,
        osController = osController,
        onSwitchPopup = { activePopup = it },
        onDismiss = { activePopup = LabuPopupKind.NONE },
        onAddApiKey = onAddApiKey,
        onRemoveApiKey = onRemoveApiKey,
        onSelectApiKey = onSelectApiKey,
        onToggleApiKey = onToggleApiKey,
        onSaveVoiceAndRotation = onSaveVoiceAndRotation,
        onUpdateConnectorAnimation = onUpdateConnectorAnimation,
        onResetSettings = onResetSettings,
        onCreateCustomAgent = onCreateCustomAgent,
        onDeleteCustomAgent = onDeleteCustomAgent,
        onUpdateAgentProfile = onUpdateAgentProfile,
        onToggleAgent = onToggleAgent,
        onRunCoreTask = onRunCoreTask,
        onSaveMemory = onSaveMemory,
        onDeleteMemory = onDeleteMemory,
        onExportChats = onExportChats,
        onOpenBrowser = onOpenBrowser,
        onDownloadBrowserUrl = onDownloadBrowserUrl,
        onAddMcpConnector = onAddMcpConnector,
        onVerifyTools = onVerifyTools,
        onSaveTelegram = onSaveTelegram,
        onTestTelegram = onTestTelegram,
        onReconnectTelegram = onReconnectTelegram,
        onDisconnectTelegram = onDisconnectTelegram,
        onClearLogs = onClearLogs,
        onExportLogs = onExportLogs,
        onGenerateReport = { onRefreshReports(true) }
    )
}

@Composable
private fun HeaderBar(
    state: LabuUiState,
    isOnline: Boolean,
    onStatusClick: () -> Unit,
    onBrowserClick: () -> Unit,
    onLogsClick: () -> Unit,
    onSettingsClick: () -> Unit
) {
    val activeKeyCount = state.config.geminiApiKeys.count { it.enabled }
    val subtitleText = remember(state.recentChatCount, activeKeyCount) {
        if (activeKeyCount > 1) {
            "Agent 00 • ${state.recentChatCount} chats • $activeKeyCount keys"
        } else {
            "Agent 00 • ${state.recentChatCount} chats"
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
            LabuAvatarBadge(isOnline = isOnline, size = 44.dp)
            Spacer(Modifier.width(10.dp))
            Column {
                Text(
                    text = buildAnnotatedString {
                        withStyle(SpanStyle(color = LabuColors.InkDark, fontWeight = FontWeight.ExtraBold)) {
                            append("Labu ")
                        }
                        withStyle(SpanStyle(color = LabuColors.PrimaryBlue, fontWeight = FontWeight.ExtraBold)) {
                            append("AI")
                        }
                    },
                    fontSize = 20.sp,
                    maxLines = 1
                )
                Text(
                    text = subtitleText,
                    fontSize = 11.sp,
                    color = LabuColors.InkMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val badgeLabel = when (state.sessionState) {
                LiveSessionState.DISCONNECTED -> if (state.hasGeminiKey) "Online" else "Add Key"
                LiveSessionState.CONNECTING -> "Sync"
                LiveSessionState.LISTENING -> "Live"
                LiveSessionState.PROCESSING -> "Think"
                LiveSessionState.SPEAKING -> "Speak"
                LiveSessionState.INTERRUPTED -> "Barge"
                LiveSessionState.ERROR -> "Error"
            }
            val dotColor = when (state.sessionState) {
                LiveSessionState.ERROR -> LabuColors.CoralRed
                LiveSessionState.CONNECTING -> Color(0xFFFFB74D)
                else -> if (state.hasGeminiKey) LabuColors.GreenOnline else Color(0xFFFF9800)
            }

            val pillInteraction = remember { MutableInteractionSource() }
            val pillPressed by pillInteraction.collectIsPressedAsState()
            val pillScale by animateFloatAsState(if (pillPressed) 0.93f else 1f, label = "pill_s")

            Row(
                modifier = Modifier
                    .graphicsLayer { scaleX = pillScale; scaleY = pillScale }
                    .clip(CircleShape)
                    .background(LabuColors.SolidCard)
                    .border(1.dp, LabuColors.SolidBorder, CircleShape)
                    .clickable(interactionSource = pillInteraction, indication = null, onClick = onStatusClick)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(dotColor)
                )
                Spacer(Modifier.width(5.dp))
                Text(badgeLabel, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = LabuColors.InkDark)
            }

            SolidCircleButton(onClick = onBrowserClick) {
                VideoCamIcon(tint = LabuColors.InkDark, modifier = Modifier.size(16.dp))
            }
            SolidCircleButton(onClick = onLogsClick) {
                BellIcon(tint = LabuColors.InkDark, modifier = Modifier.size(16.dp))
            }
            SolidCircleButton(onClick = onSettingsClick) {
                GearIcon(tint = LabuColors.InkDark, modifier = Modifier.size(16.dp))
            }
        }
    }
}

@Composable
private fun SolidCircleButton(
    onClick: () -> Unit,
    content: @Composable () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.88f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "circle_btn_scale"
    )

    Box(
        modifier = Modifier
            .size(32.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(CircleShape)
            .background(LabuColors.SolidCard)
            .border(1.dp, LabuColors.SolidBorder, CircleShape)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        content()
    }
}

@Composable
private fun ActionSolidDock(
    onChatHistory: () -> Unit,
    onToolsAndMcp: () -> Unit,
    onMemory: () -> Unit,
    onReports: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(LabuColors.SolidCard)
            .border(1.dp, LabuColors.SolidBorder, RoundedCornerShape(22.dp))
            .padding(vertical = 10.dp, horizontal = 8.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        DockTile(label = "Chat\nHistory", onClick = onChatHistory, modifier = Modifier.weight(1f)) {
            ChatBubbleIcon(modifier = Modifier.size(24.dp))
        }
        DockTile(label = "Tools &\nMCP", onClick = onToolsAndMcp, modifier = Modifier.weight(1f)) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(Color(0xFFEDE8FF)),
                contentAlignment = Alignment.Center
            ) {
                GearIcon(tint = Color(0xFF6B39F7), modifier = Modifier.size(18.dp))
            }
        }
        DockTile(label = "Memory", onClick = onMemory, modifier = Modifier.weight(1f)) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(Color(0xFFE7EEFF)),
                contentAlignment = Alignment.Center
            ) {
                DatabaseStackIcon(tint = LabuColors.PrimaryBlue, modifier = Modifier.size(18.dp))
            }
        }
        DockTile(label = "Reports", onClick = onReports, modifier = Modifier.weight(1f)) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(Color(0xFFE6F8ED)),
                contentAlignment = Alignment.Center
            ) {
                ShieldCheckIcon(tint = LabuColors.GreenOnline, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun DockTile(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: @Composable () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.92f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "dock_scale"
    )

    Column(
        modifier = modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(RoundedCornerShape(14.dp))
            .background(LabuColors.SolidCard)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        icon()
        Spacer(Modifier.height(4.dp))
        Text(
            text = label,
            fontSize = 10.sp,
            lineHeight = 12.sp,
            fontWeight = FontWeight.Medium,
            color = LabuColors.InkDark,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun VoiceControlDeck(
    isSystemActive: Boolean,
    micMuted: Boolean,
    hasMicPermission: Boolean,
    hasGeminiKey: Boolean,
    audioTelemetryFlow: StateFlow<AudioFrameTelemetry>,
    onMicOnClick: () -> Unit,
    onSystemPowerClick: () -> Unit,
    onMuteMicClick: () -> Unit
) {
    val micInteraction = remember { MutableInteractionSource() }
    val micPressed by micInteraction.collectIsPressedAsState()
    val micScale by animateFloatAsState(
        targetValue = if (micPressed) 0.91f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "mic_scale"
    )
    val micActive = isSystemActive && !micMuted
    val micBg by animateColorAsState(
        targetValue = if (micActive) LabuColors.PrimaryBlue else LabuColors.SolidCard,
        label = "mic_bg"
    )
    val micFg by animateColorAsState(
        targetValue = if (micActive) Color.White else LabuColors.PrimaryBlue,
        label = "mic_fg"
    )

    val powerInteraction = remember { MutableInteractionSource() }
    val powerPressed by powerInteraction.collectIsPressedAsState()
    val powerScale by animateFloatAsState(
        targetValue = if (powerPressed) 0.91f else if (isSystemActive) 1.04f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMedium, dampingRatio = 0.7f),
        label = "power_scale"
    )
    val powerBg by animateColorAsState(
        targetValue = when {
            isSystemActive -> LabuColors.PurpleGlow
            !hasGeminiKey -> Color(0xFF4C567A)
            else -> LabuColors.PrimaryBlue
        },
        label = "power_bg"
    )

    val muteInteraction = remember { MutableInteractionSource() }
    val mutePressed by muteInteraction.collectIsPressedAsState()
    val muteScale by animateFloatAsState(
        targetValue = if (mutePressed) 0.91f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "mute_scale"
    )
    val muteBg by animateColorAsState(
        targetValue = if (micMuted) LabuColors.CoralRed else LabuColors.SolidCard,
        label = "mute_bg"
    )
    val muteFg by animateColorAsState(
        targetValue = if (micMuted) Color.White else LabuColors.CoralRed,
        label = "mute_fg"
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        AudioWaveformBars(
            telemetryFlow = audioTelemetryFlow,
            isActive = micActive,
            barColor = LabuColors.PurpleGlow,
            modifier = Modifier.width(28.dp).height(34.dp)
        )

        // Solid Animated Mic On Button
        Column(
            modifier = Modifier
                .width(88.dp)
                .graphicsLayer { scaleX = micScale; scaleY = micScale }
                .clip(RoundedCornerShape(24.dp))
                .background(micBg)
                .border(1.5.dp, LabuColors.PrimaryBlue, RoundedCornerShape(24.dp))
                .clickable(interactionSource = micInteraction, indication = null, onClick = onMicOnClick)
                .padding(vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            MicIcon(tint = micFg, muted = false, modifier = Modifier.size(20.dp))
            Spacer(Modifier.height(4.dp))
            Text(
                text = if (!hasMicPermission) "Allow Mic" else if (micActive) "Mic Live" else "Mic On",
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = micFg
            )
        }

        // Solid Animated System ON/OFF Button
        Box(
            modifier = Modifier
                .size(90.dp)
                .graphicsLayer { scaleX = powerScale; scaleY = powerScale }
                .clip(CircleShape)
                .background(powerBg)
                .border(3.dp, Color.White, CircleShape)
                .clickable(interactionSource = powerInteraction, indication = null, onClick = onSystemPowerClick),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                PowerSymbolIcon(tint = Color.White, modifier = Modifier.size(26.dp))
                Spacer(Modifier.height(2.dp))
                Text(
                    text = if (isSystemActive) "System ON" else "System OFF",
                    color = Color.White,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        // Solid Animated Mute Mic Button
        Column(
            modifier = Modifier
                .width(88.dp)
                .graphicsLayer { scaleX = muteScale; scaleY = muteScale }
                .clip(RoundedCornerShape(24.dp))
                .background(muteBg)
                .border(1.5.dp, LabuColors.CoralRed, RoundedCornerShape(24.dp))
                .clickable(interactionSource = muteInteraction, indication = null, onClick = onMuteMicClick)
                .padding(vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            MicIcon(tint = muteFg, muted = true, modifier = Modifier.size(20.dp))
            Spacer(Modifier.height(4.dp))
            Text(
                text = if (micMuted) "Muted" else "Mute Mic",
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = muteFg
            )
        }

        AudioWaveformBars(
            telemetryFlow = audioTelemetryFlow,
            isActive = micActive,
            barColor = LabuColors.CyanGlow,
            modifier = Modifier.width(28.dp).height(34.dp)
        )
    }
}

@Composable
private fun AudioWaveformBars(
    telemetryFlow: StateFlow<AudioFrameTelemetry>,
    isActive: Boolean,
    barColor: Color,
    modifier: Modifier = Modifier
) {
    val telemetry by telemetryFlow.collectAsStateWithLifecycle()
    val normLevel = if (isActive) {
        ((telemetry.inputRmsDb + 64f) / 48f).coerceIn(0.15f, 1f)
    } else {
        0.22f
    }

    Canvas(modifier = modifier) {
        val weights = floatArrayOf(0.45f, 0.85f, 1.0f, 0.72f, 0.40f)
        val barWidth = 2.6.dp.toPx()
        val gap = (size.width - weights.size * barWidth) / (weights.size - 1)
        val cy = size.height * 0.5f

        for (i in weights.indices) {
            val h = size.height * weights[i] * normLevel
            val x = i * (barWidth + gap)
            drawRoundRect(
                color = barColor,
                topLeft = Offset(x, cy - h * 0.5f),
                size = Size(barWidth, h),
                cornerRadius = CornerRadius(barWidth, barWidth)
            )
        }
    }
}

@Composable
private fun SystemTelemetryPill(
    state: LabuUiState,
    onClick: () -> Unit
) {
    val sys = state.systemTelemetry
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(LabuColors.SolidCard)
            .border(1.dp, LabuColors.SolidBorder, RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AiChipIcon(tint = LabuColors.GreenOnline, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Column {
                Text("CPU", fontSize = 9.sp, color = LabuColors.InkMuted)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${sys.cpuPercent}%", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = LabuColors.InkDark)
                    Spacer(Modifier.width(4.dp))
                    CpuSparkline(sys.cpuHistory, modifier = Modifier.width(24.dp).height(10.dp))
                }
            }
        }

        Column(modifier = Modifier.width(72.dp)) {
            Text("RAM", fontSize = 9.sp, color = LabuColors.InkMuted)
            Text(sys.ramLabel, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = LabuColors.InkDark)
            MiniBar(fraction = sys.ramFraction, color = LabuColors.PurpleGlow)
        }

        Column(modifier = Modifier.width(60.dp)) {
            Text("Storage", fontSize = 9.sp, color = LabuColors.InkMuted)
            Text("${sys.storageFreeGb} GB", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = LabuColors.InkDark)
            MiniBar(fraction = sys.storageFraction, color = LabuColors.PrimaryBlue)
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            ShieldCheckIcon(tint = LabuColors.GreenOnline, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text(
                text = if (sys.isSecure) "Secure" else "Alert",
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = LabuColors.InkDark
            )
        }
    }
}

@Composable
private fun CpuSparkline(points: List<Float>, modifier: Modifier = Modifier) {
    val path = remember { Path() }
    Canvas(modifier = modifier) {
        if (points.size < 2) return@Canvas
        path.reset()
        val dx = size.width / (points.size - 1)
        points.forEachIndexed { idx, v ->
            val x = idx * dx
            val y = size.height * (1f - v.coerceIn(0.05f, 1f))
            if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(
            path = path,
            color = LabuColors.GreenOnline,
            style = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
}

@Composable
private fun MiniBar(fraction: Float, color: Color) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(3.dp)
            .clip(CircleShape)
            .background(Color(0xFFE0E5F5))
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(fraction.coerceIn(0.08f, 1f))
                .fillMaxHeight()
                .clip(CircleShape)
                .background(color)
        )
    }
}
