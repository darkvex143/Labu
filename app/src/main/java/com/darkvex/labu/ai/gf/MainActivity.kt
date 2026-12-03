package com.darkvex.labu.ai.gf

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.darkvex.labu.ai.gf.ui.LabuAppShell
import com.darkvex.labu.ai.gf.ui.MainViewModel

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            val state by viewModel.uiState.collectAsStateWithLifecycle()
            val memories by viewModel.memories.collectAsStateWithLifecycle()
            val recentTurns by viewModel.recentTurns.collectAsStateWithLifecycle()
            val browserPage by viewModel.browserPage.collectAsStateWithLifecycle()
            val toolAudit by viewModel.toolAudit.collectAsStateWithLifecycle()
            val systemKnowledge by viewModel.systemKnowledge.collectAsStateWithLifecycle()

            val permissionLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestMultiplePermissions()
            ) {
                viewModel.refreshPermissions()
            }

            MaterialTheme {
                LabuAppShell(
                    state = state,
                    audioTelemetryFlow = viewModel.audioTelemetryFlow,
                    debugLogsFlow = viewModel.debugLogsFlow,
                    memories = memories,
                    recentTurns = recentTurns,
                    browserPage = browserPage,
                    toolAudit = toolAudit,
                    systemKnowledge = systemKnowledge,
                    osController = viewModel,
                    onRequestPermissions = {
                        permissionLauncher.launch(viewModel.requiredPermissions())
                    },
                    onToggleSystemPower = viewModel::toggleSystemPower,
                    onToggleMute = viewModel::toggleMute,
                    onInterrupt = viewModel::interruptSpeaking,
                    onAddApiKey = viewModel::addGeminiApiKey,
                    onRemoveApiKey = viewModel::removeGeminiApiKey,
                    onSelectApiKey = viewModel::setActiveGeminiApiKey,
                    onToggleApiKey = viewModel::toggleGeminiApiKey,
                    onSaveVoiceAndRotation = viewModel::updateVoiceAndRotation,
                    onUpdateConnectorAnimation = viewModel::updateConnectorAnimationConfig,
                    onResetSettings = viewModel::resetSettings,
                    onCreateCustomAgent = viewModel::createCustomAgent,
                    onDeleteCustomAgent = viewModel::deleteCustomAgent,
                    onUpdateAgentProfile = viewModel::updateAgentProfile,
                    onToggleAgent = viewModel::toggleAgentEnabled,
                    onRunCoreTask = viewModel::dispatchBrainTask,
                    onRefreshMemory = viewModel::refreshMemoryAndChats,
                    onSaveMemory = viewModel::saveMemoryFact,
                    onDeleteMemory = viewModel::deleteMemoryFact,
                    onExportChats = viewModel::exportChatHistory,
                    onOpenBrowser = viewModel::openBrowserUrlOrSearch,
                    onDownloadBrowserUrl = viewModel::downloadBrowserUrl,
                    onVerifyTools = viewModel::refreshToolsAudit,
                    onAddMcpConnector = viewModel::addMcpConnector,
                    onSaveTelegram = viewModel::saveTelegramConfig,
                    onTestTelegram = viewModel::testTelegramConnection,
                    onReconnectTelegram = viewModel::reconnectTelegram,
                    onDisconnectTelegram = viewModel::disconnectTelegram,
                    onClearLogs = viewModel::clearDebugLogs,
                    onExportLogs = viewModel::exportDebugLogs,
                    onRefreshReports = viewModel::refreshSystemKnowledgeAndReport
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshPermissions()
    }
}
