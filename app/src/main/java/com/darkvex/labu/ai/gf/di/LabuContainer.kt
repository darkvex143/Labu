package com.darkvex.labu.ai.gf.di

import android.content.Context
import com.darkvex.labu.ai.gf.agents.AgentRegistry
import com.darkvex.labu.ai.gf.brain.CoreBrain
import com.darkvex.labu.ai.gf.brain.SuperAdminController
import com.darkvex.labu.ai.gf.brain.SystemKnowledgeRegistry
import com.darkvex.labu.ai.gf.browser.LabuBrowserEngine
import com.darkvex.labu.ai.gf.browser.WebViewBrowserController
import com.darkvex.labu.ai.gf.core.debug.DebugLogger
import com.darkvex.labu.ai.gf.core.debug.LogCategory
import com.darkvex.labu.ai.gf.core.security.PermissionGuard
import com.darkvex.labu.ai.gf.core.security.SecureVault
import com.darkvex.labu.ai.gf.core.telemetry.SystemTelemetryMonitor
import com.darkvex.labu.ai.gf.data.config.LabuConfigStore
import com.darkvex.labu.ai.gf.data.config.PromptFileManager
import com.darkvex.labu.ai.gf.data.storage.FileSystemManager
import com.darkvex.labu.ai.gf.data.storage.LabuCoreDatabase
import com.darkvex.labu.ai.gf.live.GeminiLiveClient
import com.darkvex.labu.ai.gf.live.LiveSessionManager
import com.darkvex.labu.ai.gf.live.protocol.GeminiLiveProtocol
import com.darkvex.labu.ai.gf.mcp.McpClient
import com.darkvex.labu.ai.gf.mcp.TermuxBridgeClient
import com.darkvex.labu.ai.gf.memory.MemorySystem
import com.darkvex.labu.ai.gf.plugins.PluginManager
import com.darkvex.labu.ai.gf.telegram.TelegramClient
import com.darkvex.labu.ai.gf.telegram.TelegramQueueManager
import com.darkvex.labu.ai.gf.tools.FunctionCallDispatcher
import com.darkvex.labu.ai.gf.voice.WakeWordAndTtsHelper
import com.darkvex.labu.ai.gf.workflow.ConnectorKind
import com.darkvex.labu.ai.gf.workflow.WorkflowEventBus
import com.darkvex.labu.ai.gf.workflow.WorkflowNodeState
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * Lightweight manual DI container using lazy singletons for fast cold startup and zero ANR risk.
 */
class LabuContainer(context: Context) {

    private val appContext = context.applicationContext

    val debugLogger: DebugLogger by lazy { DebugLogger() }

    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        debugLogger.e(LogCategory.CRASH, "CoroutineScope", throwable.message ?: "Unhandled coroutine error", throwable = throwable)
    }
    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default + exceptionHandler)

    val workflowBus: WorkflowEventBus by lazy { WorkflowEventBus() }
    val systemTelemetryMonitor: SystemTelemetryMonitor by lazy {
        SystemTelemetryMonitor(appContext, appScope)
    }
    val vault: SecureVault by lazy { SecureVault() }
    val permissionGuard: PermissionGuard by lazy { PermissionGuard(appContext) }
    val fileSystem: FileSystemManager by lazy { FileSystemManager(appContext) }
    val configStore: LabuConfigStore by lazy { LabuConfigStore(fileSystem, vault) }
    val promptFileManager: PromptFileManager by lazy { PromptFileManager(fileSystem) }
    val database: LabuCoreDatabase by lazy { LabuCoreDatabase(appContext, fileSystem) }
    val memorySystem: MemorySystem by lazy { MemorySystem(database) }
    val pluginManager: PluginManager by lazy { PluginManager(configStore, fileSystem, debugLogger) }
    val wakeWordTts: WakeWordAndTtsHelper by lazy { WakeWordAndTtsHelper(appContext, debugLogger) }

    val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS) // Required for persistent WebSocket streams
            .writeTimeout(15, TimeUnit.SECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    val termuxBridge: TermuxBridgeClient by lazy {
        TermuxBridgeClient(httpClient, configStore, vault, debugLogger)
    }

    val browserEngine: LabuBrowserEngine by lazy {
        LabuBrowserEngine(appContext, httpClient, fileSystem, workflowBus, debugLogger)
    }

    val webViewController: WebViewBrowserController by lazy {
        WebViewBrowserController(appContext, fileSystem, workflowBus, debugLogger)
    }

    val mcpClient: McpClient by lazy {
        McpClient(
            context = appContext,
            httpClient = httpClient,
            configStore = configStore,
            fileSystem = fileSystem,
            database = database,
            memorySystem = memorySystem,
            pluginManager = pluginManager,
            browserEngine = browserEngine,
            webViewController = webViewController,
            termuxBridge = termuxBridge,
            wakeWordTts = wakeWordTts,
            permissionGuard = permissionGuard,
            workflowBus = workflowBus,
            logger = debugLogger
        )
    }

    val superAdminController: SuperAdminController by lazy {
        SuperAdminController(configStore, promptFileManager, memorySystem, pluginManager, vault, debugLogger)
    }

    val telegramClient: TelegramClient by lazy { TelegramClient(httpClient) }
    val telegramQueue: TelegramQueueManager by lazy {
        TelegramQueueManager(database, configStore, fileSystem, telegramClient, workflowBus, appScope)
    }

    val agentRegistry: AgentRegistry by lazy {
        AgentRegistry(memorySystem, mcpClient, browserEngine, fileSystem, telegramQueue, workflowBus, debugLogger)
    }

    val coreBrain: CoreBrain by lazy {
        CoreBrain(agentRegistry, database, configStore, workflowBus, debugLogger, appScope)
    }

    val systemKnowledge: SystemKnowledgeRegistry by lazy {
        SystemKnowledgeRegistry(
            context = appContext,
            configStore = configStore,
            permissionGuard = permissionGuard,
            mcpClient = mcpClient,
            browserEngine = browserEngine,
            fileSystem = fileSystem,
            memorySystem = memorySystem,
            workflowBus = workflowBus,
            logger = debugLogger
        )
    }

    val functionDispatcher: FunctionCallDispatcher by lazy {
        FunctionCallDispatcher(
            coreBrain = coreBrain,
            superAdmin = superAdminController,
            systemKnowledge = systemKnowledge,
            memorySystem = memorySystem,
            mcpClient = mcpClient,
            webViewController = webViewController,
            telegramQueue = telegramQueue,
            permissionGuard = permissionGuard,
            configStore = configStore,
            logger = debugLogger,
            scope = appScope
        )
    }

    val liveClient: GeminiLiveClient by lazy { GeminiLiveClient(httpClient, workflowBus, debugLogger) }

    val liveSessionManager: LiveSessionManager by lazy {
        LiveSessionManager(
            context = appContext,
            configStore = configStore,
            memorySystem = memorySystem,
            permissionGuard = permissionGuard,
            liveClient = liveClient,
            functionDispatcher = functionDispatcher,
            workflowBus = workflowBus,
            logger = debugLogger,
            scope = appScope
        )
    }

    fun warmUpAsync() {
        systemTelemetryMonitor.start()
        appScope.launch(Dispatchers.IO) {
            val start = System.currentTimeMillis()
            fileSystem.ensureWorkspaceDirectories()
            debugLogger.attachLogDirectory(fileSystem.logsDir())
            debugLogger.i(LogCategory.STARTUP, "LabuContainer", "Workspace /Labu_AI/ initialized at ${fileSystem.workspaceRootDir().absolutePath}")

            val cfg = configStore.current
            superAdminController.initializePromptFiles(GeminiLiveProtocol.buildLabuSystemInstruction(""))
            wakeWordTts.warmUp()
            val cleaned = fileSystem.autoCleanup(cfg.generatedFileMaxAgeHours, cfg.generatedStorageMaxMb)
            memorySystem.warmCache()
            workflowBus.updateConnector(ConnectorKind.CORE_STORAGE, WorkflowNodeState.COMPLETED, "DB & /Labu_AI/ ready")
            telegramQueue.startWorker()
            mcpClient.discoverExternalTools()
            browserEngine.checkAvailability()
            debugLogger.i(
                LogCategory.STARTUP,
                "LabuContainer",
                "Warm-up completed (cleaned=$cleaned, keys=${cfg.geminiApiKeys.size}, model=${cfg.geminiModel})",
                durationMs = System.currentTimeMillis() - start
            )
        }
    }
}
