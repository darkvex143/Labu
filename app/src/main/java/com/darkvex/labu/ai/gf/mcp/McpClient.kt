package com.darkvex.labu.ai.gf.mcp

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.BitmapFactory
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.provider.AlarmClock
import com.darkvex.labu.ai.gf.browser.LabuBrowserEngine
import com.darkvex.labu.ai.gf.browser.WebViewBrowserController
import com.darkvex.labu.ai.gf.core.debug.DebugLogger
import com.darkvex.labu.ai.gf.core.debug.LogCategory
import com.darkvex.labu.ai.gf.core.security.InputSanitizer
import com.darkvex.labu.ai.gf.core.security.PermissionGuard
import com.darkvex.labu.ai.gf.core.security.ToolCapability
import com.darkvex.labu.ai.gf.data.config.LabuConfigStore
import com.darkvex.labu.ai.gf.data.config.McpConnectorConfig
import com.darkvex.labu.ai.gf.data.storage.AutomationRuleRecord
import com.darkvex.labu.ai.gf.data.storage.FileSystemManager
import com.darkvex.labu.ai.gf.data.storage.LabuCoreDatabase
import com.darkvex.labu.ai.gf.mcp.protocol.McpExecutionResult
import com.darkvex.labu.ai.gf.mcp.protocol.McpJsonRpcRequest
import com.darkvex.labu.ai.gf.mcp.protocol.McpJsonRpcResponse
import com.darkvex.labu.ai.gf.mcp.protocol.McpToolDescriptor
import com.darkvex.labu.ai.gf.memory.MemorySystem
import com.darkvex.labu.ai.gf.plugins.PluginManager
import com.darkvex.labu.ai.gf.voice.WakeWordAndTtsHelper
import com.darkvex.labu.ai.gf.workflow.ConnectorKind
import com.darkvex.labu.ai.gf.workflow.WorkflowEventBus
import com.darkvex.labu.ai.gf.workflow.WorkflowNodeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class ToolVerificationItem(
    val toolName: String,
    val registered: Boolean,
    val accessible: Boolean,
    val permissionGranted: Boolean,
    val status: String,
    val serverName: String = "Local MCP"
)

/**
 * Unified 14-Server Built-in MCP Client + Dynamic External HTTP / SSE / STDIO_BRIDGE MCP Router.
 */
class McpClient(
    private val context: Context,
    private val httpClient: OkHttpClient,
    private val configStore: LabuConfigStore,
    private val fileSystem: FileSystemManager,
    private val database: LabuCoreDatabase,
    private val memorySystem: MemorySystem,
    private val pluginManager: PluginManager,
    private val browserEngine: LabuBrowserEngine,
    private val webViewController: WebViewBrowserController,
    private val termuxBridge: TermuxBridgeClient,
    private val wakeWordTts: WakeWordAndTtsHelper,
    private val permissionGuard: PermissionGuard,
    private val workflowBus: WorkflowEventBus,
    private val logger: DebugLogger
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val externalToolRoutes = ConcurrentHashMap<String, McpConnectorConfig>()

    fun listBuiltInTools(): List<McpToolDescriptor> = listOf(
        // Browser MCP
        localTool("mcp_browser_open", "Open & extract text from a web URL", BuiltInMcpServer.BROWSER_MCP),
        localTool("mcp_browser_search", "Search the internet and extract snippets", BuiltInMcpServer.BROWSER_MCP),
        localTool("mcp_browser_download", "Download file into /Labu_AI/Downloads", BuiltInMcpServer.BROWSER_MCP),
        localTool("mcp_browser_tab_open", "Open a new live WebView tab", BuiltInMcpServer.BROWSER_MCP),
        localTool("mcp_browser_tab_switch", "Switch active live WebView tab", BuiltInMcpServer.BROWSER_MCP),
        localTool("mcp_browser_tab_close", "Close a live WebView tab", BuiltInMcpServer.BROWSER_MCP),
        localTool("mcp_browser_click", "Click element by CSS selector in active WebView", BuiltInMcpServer.BROWSER_MCP),
        localTool("mcp_browser_scroll", "Scroll active WebView by dx/dy pixels", BuiltInMcpServer.BROWSER_MCP),
        localTool("mcp_browser_type", "Type or submit text into a CSS selector input", BuiltInMcpServer.BROWSER_MCP),
        localTool("mcp_browser_eval_js", "Execute JavaScript in active WebView tab", BuiltInMcpServer.BROWSER_MCP),
        localTool("mcp_browser_dom", "Read structured DOM text, links & interactive elements", BuiltInMcpServer.BROWSER_MCP),
        localTool("mcp_browser_screenshot", "Capture live WebView screenshot to /Labu_AI/Images", BuiltInMcpServer.BROWSER_MCP),
        localTool("mcp_browser_console", "Read WebView JS console logs", BuiltInMcpServer.BROWSER_MCP),
        localTool("mcp_browser_network", "Read captured WebView network requests", BuiltInMcpServer.BROWSER_MCP),
        localTool("mcp_browser_cookies", "Read, set, or clear WebView cookies", BuiltInMcpServer.BROWSER_MCP),
        localTool("mcp_browser_local_storage", "Read, set, or clear page localStorage", BuiltInMcpServer.BROWSER_MCP),
        localTool("mcp_browser_media", "Play, pause, mute, or toggle HTML5 video/audio", BuiltInMcpServer.BROWSER_MCP),

        // File MCP
        localTool("mcp_fs_write", "Create/write file inside /Labu_AI/", BuiltInMcpServer.FILE_MCP),
        localTool("mcp_fs_read", "Read file inside /Labu_AI/", BuiltInMcpServer.FILE_MCP),
        localTool("mcp_fs_edit", "Append or edit file inside /Labu_AI/", BuiltInMcpServer.FILE_MCP),
        localTool("mcp_fs_rename", "Rename file inside /Labu_AI/", BuiltInMcpServer.FILE_MCP),
        localTool("mcp_fs_move", "Move file inside /Labu_AI/", BuiltInMcpServer.FILE_MCP),
        localTool("mcp_fs_copy", "Copy file inside /Labu_AI/", BuiltInMcpServer.FILE_MCP),
        localTool("mcp_fs_delete", "Delete file inside /Labu_AI/", BuiltInMcpServer.FILE_MCP),
        localTool("mcp_fs_search", "Search files inside /Labu_AI/", BuiltInMcpServer.FILE_MCP),
        localTool("mcp_fs_list", "List files inside /Labu_AI/", BuiltInMcpServer.FILE_MCP),
        localTool("mcp_fs_zip", "Compress file or folder inside /Labu_AI/ to ZIP", BuiltInMcpServer.FILE_MCP),
        localTool("mcp_fs_unzip", "Extract ZIP archive inside /Labu_AI/", BuiltInMcpServer.FILE_MCP),

        // Terminal MCP
        localTool("mcp_terminal_health", "Check Hybrid Termux/Local Bridge daemon status", BuiltInMcpServer.TERMINAL_MCP),
        localTool("mcp_terminal_exec", "Execute shell/server command via Hybrid Bridge", BuiltInMcpServer.TERMINAL_MCP),

        // Android MCP
        localTool("mcp_device_status", "Read battery, network, and audio state", BuiltInMcpServer.ANDROID_MCP),
        localTool("mcp_device_control", "Toggle flashlight, media volume, or clipboard", BuiltInMcpServer.ANDROID_MCP),
        localTool("native_datetime", "Read current local date, time, day, and timezone", BuiltInMcpServer.ANDROID_MCP),
        localTool("native_open_url", "Launch a URL in external Android browser", BuiltInMcpServer.ANDROID_MCP),
        localTool("native_share_text", "Open Android share sheet with text", BuiltInMcpServer.ANDROID_MCP),
        localTool("native_set_alarm_timer", "Set an Android alarm or countdown timer", BuiltInMcpServer.ANDROID_MCP),

        // Notes MCP
        localTool("mcp_notes_upsert", "Create or update Note or Todo in labu_core.db", BuiltInMcpServer.NOTES_MCP),
        localTool("mcp_notes_list", "List saved Notes and Todos", BuiltInMcpServer.NOTES_MCP),
        localTool("mcp_notes_delete", "Delete Note or Todo by ID", BuiltInMcpServer.NOTES_MCP),

        // Database MCP
        localTool("mcp_database_inspect", "Inspect SQLite tables and row counts in labu_core.db", BuiltInMcpServer.DATABASE_MCP),

        // Plugin MCP
        localTool("mcp_plugin_list", "List installed plugins and capabilities", BuiltInMcpServer.PLUGIN_MCP),
        localTool("mcp_plugin_install", "Install plugin and trigger Hot Reload", BuiltInMcpServer.PLUGIN_MCP),
        localTool("mcp_plugin_toggle", "Enable/disable plugin with Hot Reload", BuiltInMcpServer.PLUGIN_MCP),
        localTool("mcp_plugin_remove", "Uninstall plugin and Hot Reload", BuiltInMcpServer.PLUGIN_MCP),
        localTool("mcp_plugin_reload", "Trigger manual Hot Reload", BuiltInMcpServer.PLUGIN_MCP),

        // Theme MCP
        localTool("mcp_theme_set", "Switch UI solid theme preset (NEBULA_LIGHT | SLATE_DARK | ROYAL_INDIGO)", BuiltInMcpServer.THEME_MCP),

        // Git MCP
        localTool("mcp_git_status", "Inspect git HEAD/branch status inside /Labu_AI/Projects or run via Bridge", BuiltInMcpServer.GIT_MCP),
        localTool("mcp_git_bridge", "Run git clone/commit/pull/push via Hybrid Bridge", BuiltInMcpServer.GIT_MCP),

        // Network MCP
        localTool("mcp_http_get", "Perform sanitized HTTP GET request", BuiltInMcpServer.NETWORK_MCP),
        localTool("mcp_http_post", "Perform sanitized HTTP POST JSON request", BuiltInMcpServer.NETWORK_MCP),

        // Automation MCP
        localTool("mcp_automation_list", "List registered automation rules", BuiltInMcpServer.AUTOMATION_MCP),
        localTool("mcp_automation_upsert", "Create/update automation schedule or watch rule", BuiltInMcpServer.AUTOMATION_MCP),

        // Voice MCP
        localTool("mcp_voice_speak_tts", "Speak text locally via Android TextToSpeech fallback", BuiltInMcpServer.VOICE_MCP),
        localTool("mcp_voice_config", "Update wake-word or local TTS/STT fallback settings", BuiltInMcpServer.VOICE_MCP),

        // Memory MCP
        localTool("mcp_memory_save", "Save scoped memory (short/long/project/user/agent/conversation)", BuiltInMcpServer.MEMORY_MCP),
        localTool("mcp_memory_search", "Search memories & BM25 RAG index", BuiltInMcpServer.MEMORY_MCP),
        localTool("mcp_memory_delete", "Delete memory fact by key", BuiltInMcpServer.MEMORY_MCP),

        // Image MCP
        localTool("mcp_image_download", "Download an image URL into /Labu_AI/Images", BuiltInMcpServer.IMAGE_MCP),
        localTool("mcp_image_upload", "Upload an image from /Labu_AI/ to HTTP endpoint", BuiltInMcpServer.IMAGE_MCP),
        localTool("mcp_image_info", "Inspect image dimensions and metadata inside /Labu_AI/", BuiltInMcpServer.IMAGE_MCP)
    )

    fun listServerOverviews(): List<McpServerOverview> {
        val builtInTools = listBuiltInTools()
        val builtIns = BuiltInMcpServer.entries.map { srv ->
            McpServerOverview(
                id = srv.id,
                name = srv.displayName,
                transport = srv.transport,
                builtIn = true,
                enabled = true,
                toolCount = builtInTools.count { it.serverId == srv.id },
                description = srv.description,
                endpointOrCommand = "Built-in (${srv.category})"
            )
        }
        val externals = configStore.current.mcpConnectors.map { conn ->
            McpServerOverview(
                id = conn.id,
                name = conn.name,
                transport = conn.transportType,
                builtIn = false,
                enabled = conn.enabled,
                toolCount = if (externalToolRoutes.containsKey("${conn.id}_remote")) 1 else 0,
                description = "External ${conn.transportType} MCP Server",
                endpointOrCommand = if (conn.transportType == "STDIO_BRIDGE" && conn.command.isNotBlank()) conn.command else conn.endpointUrl
            )
        }
        return builtIns + externals
    }

    fun listAllTools(): List<McpToolDescriptor> =
        listBuiltInTools() + externalToolRoutes.values.map { conn ->
            McpToolDescriptor(
                name = "${conn.id}_remote",
                description = "External ${conn.transportType} MCP connector ${conn.name}",
                serverId = conn.id,
                isLocal = false,
                serverName = conn.name,
                transport = conn.transportType
            )
        }

    fun verifyAllTools(): List<ToolVerificationItem> {
        val cfg = configStore.current
        return listAllTools().map { tool ->
            val cap = capabilityFor(tool.name)
            val policy = permissionGuard.authorizeTool(
                toolName = tool.name,
                capability = cap,
                allowDeviceControl = cfg.allowDeviceControl,
                allowExternalConnectors = cfg.allowExternalConnectors,
                allowTelegramDispatch = cfg.allowTelegramDispatch
            )
            ToolVerificationItem(
                toolName = tool.name,
                registered = true,
                accessible = true,
                permissionGranted = policy.allowed,
                status = if (policy.allowed) "READY" else "BLOCKED: ${policy.reason}",
                serverName = tool.serverName
            )
        }
    }

    suspend fun discoverExternalTools(): List<McpToolDescriptor> = withContext(Dispatchers.IO) {
        val cfg = configStore.current
        externalToolRoutes.clear()
        if (!cfg.allowExternalConnectors) return@withContext emptyList()
        val enabledConnectors = cfg.mcpConnectors.filter { it.enabled }
        if (enabledConnectors.isEmpty()) {
            workflowBus.updateConnector(ConnectorKind.MCP_CLIENT, WorkflowNodeState.IDLE, "14 Built-in MCPs ready")
            return@withContext emptyList()
        }

        workflowBus.updateConnector(ConnectorKind.MCP_CLIENT, WorkflowNodeState.ACTIVE, "Syncing ${enabledConnectors.size} MCP connector(s)")
        val discovered = mutableListOf<McpToolDescriptor>()
        for (connector in enabledConnectors) {
            val toolName = "${connector.id}_remote"
            if (connector.transportType.equals("STDIO_BRIDGE", true)) {
                externalToolRoutes[toolName] = connector
                discovered += McpToolDescriptor(
                    name = toolName,
                    description = "STDIO Bridge MCP ${connector.name}",
                    serverId = connector.id,
                    isLocal = false,
                    serverName = connector.name,
                    transport = "STDIO_BRIDGE"
                )
                continue
            }

            val validUrl = InputSanitizer.validateUrl(connector.endpointUrl) ?: continue
            val reqBody = json.encodeToString(
                McpJsonRpcRequest(
                    id = UUID.randomUUID().toString(),
                    method = "tools/list",
                    params = buildJsonObject { }
                )
            )
            val request = buildConnectorRequest(validUrl, connector, reqBody)
            runCatching {
                httpClient.newCall(request).execute().use { resp ->
                    if (!resp.isSuccessful) error("HTTP ${resp.code}")
                    val raw = resp.body.string()
                    val parsed = runCatching { json.decodeFromString<McpJsonRpcResponse>(raw) }.getOrNull()
                    val toolsArr = (parsed?.result as? JsonObject)?.get("tools")
                    externalToolRoutes[toolName] = connector
                    discovered += McpToolDescriptor(
                        name = toolName,
                        description = "External ${connector.transportType} MCP ${connector.name} (${toolsArr != null})",
                        serverId = connector.id,
                        isLocal = false,
                        serverName = connector.name,
                        transport = connector.transportType
                    )
                }
            }.onFailure { err ->
                // Register route anyway so restart/calls can report explicit error when invoked
                externalToolRoutes[toolName] = connector
                logger.w(LogCategory.TOOL, "McpDiscover", "Connector ${connector.name} probe: ${err.message}", throwable = err)
            }
        }
        workflowBus.updateConnector(ConnectorKind.MCP_CLIENT, WorkflowNodeState.COMPLETED, "Ready (14 local + ${discovered.size} external)")
        discovered
    }

    suspend fun restartExternalServer(connectorId: String): McpExecutionResult {
        val target = configStore.current.mcpConnectors.firstOrNull { it.id == connectorId || it.name.equals(connectorId, true) }
            ?: return McpExecutionResult(false, "Connector '$connectorId' not found", """{"ok":false,"error":"not_found"}""")
        configStore.toggleMcpConnector(target.id, true)
        discoverExternalTools()
        return McpExecutionResult(true, "Restarted ${target.name} (${target.transportType})", """{"ok":true,"id":"${target.id}"}""")
    }

    suspend fun executeTool(toolName: String, args: Map<String, String>): McpExecutionResult =
        withContext(Dispatchers.IO) {
            val start = System.currentTimeMillis()
            val cfg = configStore.current
            val capability = capabilityFor(toolName)

            val policy = permissionGuard.authorizeTool(
                toolName = toolName,
                capability = capability,
                allowDeviceControl = cfg.allowDeviceControl,
                allowExternalConnectors = cfg.allowExternalConnectors,
                allowTelegramDispatch = cfg.allowTelegramDispatch
            )
            if (!policy.allowed) {
                logger.w(LogCategory.PERMISSION, "McpClient", "Blocked $toolName: ${policy.reason}")
                return@withContext McpExecutionResult(false, policy.reason, """{"error":"${policy.reason}"}""")
            }

            workflowBus.updateConnector(ConnectorKind.MCP_CLIENT, WorkflowNodeState.ACTIVE, "Running $toolName")
            val result = when (toolName) {
                // Android MCP
                "mcp_device_status" -> readDeviceStatus()
                "mcp_device_control" -> controlDevice(args)
                "native_datetime" -> readNativeDateTime()
                "native_open_url" -> openExternalUrl(args)
                "native_share_text" -> shareTextIntent(args)
                "native_set_alarm_timer" -> setAlarmOrTimer(args)

                // File MCP
                "mcp_fs_write" -> writeWorkspaceFile(args, append = false)
                "mcp_fs_edit" -> writeWorkspaceFile(args, append = true)
                "mcp_fs_read" -> readWorkspaceFile(args)
                "mcp_fs_rename", "mcp_fs_move" -> renameOrMoveWorkspaceFile(args)
                "mcp_fs_copy" -> copyWorkspaceFile(args)
                "mcp_fs_delete" -> deleteWorkspaceFile(args)
                "mcp_fs_search" -> searchWorkspaceFiles(args)
                "mcp_fs_list" -> listWorkspaceFiles()
                "mcp_fs_zip" -> zipWorkspaceTarget(args)
                "mcp_fs_unzip" -> unzipWorkspaceArchive(args)

                // Browser MCP
                "mcp_browser_open" -> {
                    val page = browserEngine.openAndReadPage(args["url"].orEmpty())
                    McpExecutionResult(page.ok, page.title.ifBlank { page.error }, buildJsonObject {
                        put("ok", page.ok); put("title", page.title)
                        put("text", page.extractedText.take(4000)); put("error", page.error)
                    }.toString())
                }
                "mcp_browser_search" -> {
                    val page = browserEngine.searchInternet(args["query"] ?: args["q"].orEmpty())
                    McpExecutionResult(page.ok, page.title.ifBlank { page.error }, buildJsonObject {
                        put("ok", page.ok); put("title", page.title)
                        put("text", page.extractedText.take(4000)); put("error", page.error)
                    }.toString())
                }
                "mcp_browser_download" -> {
                    val dl = browserEngine.downloadFile(args["url"].orEmpty(), args["filename"])
                    dl.fold(
                        onSuccess = { f -> McpExecutionResult(true, "Downloaded ${f.name}", """{"file":"${f.name}"}""") },
                        onFailure = { e -> McpExecutionResult(false, e.message ?: "Download failed", """{"error":"${e.message}"}""") }
                    )
                }
                "mcp_browser_tab_open" -> {
                    val tab = webViewController.openTab(args["url"].orEmpty().ifBlank { "https://duckduckgo.com" }, switchTo = true)
                    McpExecutionResult(true, "Opened tab ${tab.id}", """{"ok":true,"tabId":"${tab.id}","url":"${tab.url}"}""")
                }
                "mcp_browser_tab_switch" -> {
                    val ok = webViewController.switchTab(args["tab_id"].orEmpty())
                    McpExecutionResult(ok, if (ok) "Switched tab" else "Tab not found", """{"ok":$ok}""")
                }
                "mcp_browser_tab_close" -> {
                    val ok = webViewController.closeTab(args["tab_id"].orEmpty())
                    McpExecutionResult(ok, if (ok) "Closed tab" else "Tab not found", """{"ok":$ok}""")
                }
                "mcp_browser_click" -> {
                    val res = webViewController.clickElement(args["selector"].orEmpty())
                    McpExecutionResult(res.contains("\"ok\":true"), "Browser click executed", res)
                }
                "mcp_browser_scroll" -> {
                    val dx = args["dx"]?.toIntOrNull() ?: 0
                    val dy = args["dy"]?.toIntOrNull() ?: 450
                    val res = webViewController.scrollBy(dx, dy)
                    McpExecutionResult(true, "Scrolled ($dx, $dy)", res)
                }
                "mcp_browser_type" -> {
                    val res = webViewController.typeIntoElement(
                        selector = args["selector"].orEmpty(),
                        text = args["text"] ?: args["value"].orEmpty(),
                        submit = args["submit"]?.equals("true", true) == true
                    )
                    McpExecutionResult(res.contains("\"ok\":true"), "Typed into element", res)
                }
                "mcp_browser_eval_js" -> {
                    val res = webViewController.evalJs(args["script"] ?: args["js"].orEmpty())
                    McpExecutionResult(true, "Executed JS", res)
                }
                "mcp_browser_dom" -> {
                    val dom = webViewController.readDom()
                    McpExecutionResult(true, "Read WebView DOM", dom)
                }
                "mcp_browser_screenshot" -> {
                    webViewController.captureScreenshot().fold(
                        onSuccess = { f -> McpExecutionResult(true, "Screenshot saved /Labu_AI/Images/${f.name}", """{"ok":true,"file":"${f.name}"}""") },
                        onFailure = { e -> McpExecutionResult(false, e.message ?: "Screenshot failed", """{"ok":false,"error":"${e.message}"}""") }
                    )
                }
                "mcp_browser_console" -> {
                    val logs = webViewController.getConsoleLogs().takeLast(30)
                    val jsonArr = buildJsonArray {
                        logs.forEach { l -> add(JsonPrimitive("[${l.level}] ${l.message}")) }
                    }
                    McpExecutionResult(true, "${logs.size} console log(s)", jsonArr.toString())
                }
                "mcp_browser_network" -> {
                    val logs = webViewController.getNetworkLogs().takeLast(30)
                    val jsonArr = buildJsonArray {
                        logs.forEach { l -> add(JsonPrimitive("${l.method} ${l.url}")) }
                    }
                    McpExecutionResult(true, "${logs.size} network log(s)", jsonArr.toString())
                }
                "mcp_browser_cookies" -> {
                    val out = webViewController.manageCookies(args["action"] ?: "get", args["url"].orEmpty(), args["value"].orEmpty())
                    McpExecutionResult(true, "Cookie operation completed", out)
                }
                "mcp_browser_local_storage" -> {
                    val out = webViewController.manageLocalStorage(args["action"] ?: "list", args["key"].orEmpty(), args["value"].orEmpty())
                    McpExecutionResult(true, "LocalStorage operation completed", out)
                }
                "mcp_browser_media" -> {
                    val out = webViewController.controlMedia(args["action"] ?: "toggle")
                    McpExecutionResult(true, "Media command executed", out)
                }

                // Terminal MCP
                "mcp_terminal_health" -> termuxBridge.checkHealth()
                "mcp_terminal_exec" -> termuxBridge.executeBridgeAction(
                    "exec",
                    mapOf("command" to (args["command"] ?: args["cmd"].orEmpty()), "cwd" to (args["cwd"] ?: ""))
                )

                // Notes MCP
                "mcp_notes_upsert" -> upsertNoteOrTodo(args)
                "mcp_notes_list" -> listNotesAndTodos(args)
                "mcp_notes_delete" -> deleteNoteOrTodo(args)

                // Database MCP
                "mcp_database_inspect" -> inspectDatabase()

                // Plugin MCP
                "mcp_plugin_list" -> listPluginsResult()
                "mcp_plugin_install" -> installPluginResult(args)
                "mcp_plugin_toggle" -> togglePluginResult(args)
                "mcp_plugin_remove" -> removePluginResult(args)
                "mcp_plugin_reload" -> {
                    val epoch = pluginManager.hotReload("MCP reload")
                    McpExecutionResult(true, "Hot Reload #$epoch complete", """{"ok":true,"epoch":$epoch}""")
                }

                // Theme MCP
                "mcp_theme_set" -> {
                    val updated = configStore.updateThemePreset(args["preset"] ?: args["theme"].orEmpty())
                    McpExecutionResult(true, "Theme preset set to ${updated.themePreset}", """{"ok":true,"themePreset":"${updated.themePreset}"}""")
                }

                // Git MCP
                "mcp_git_status" -> inspectGitStatus(args)
                "mcp_git_bridge" -> termuxBridge.executeBridgeAction(
                    "git",
                    mapOf("subcommand" to (args["action"] ?: "status"), "args" to (args["args"] ?: ""))
                )

                // Network MCP
                "mcp_http_get" -> httpGetConnector(args)
                "mcp_http_post" -> httpPostConnector(args)

                // Automation MCP
                "mcp_automation_list" -> listAutomationRules()
                "mcp_automation_upsert" -> upsertAutomationRule(args)

                // Voice MCP
                "mcp_voice_speak_tts" -> {
                    val text = InputSanitizer.sanitizeText(args["text"] ?: args["content"].orEmpty(), 1000)
                    wakeWordTts.speakFallback(text)
                    McpExecutionResult(true, "Local TTS spoke message", """{"ok":true,"chars":${text.length}}""")
                }
                "mcp_voice_config" -> updateVoiceMcpConfig(args)

                // Memory MCP
                "mcp_memory_save" -> {
                    val scope = args["scope"] ?: args["category"] ?: "long"
                    val key = args["key"].orEmpty()
                    val value = args["value"].orEmpty()
                    memorySystem.rememberFact(key, scope, value)
                    McpExecutionResult(true, "Saved memory '$key' ($scope)", """{"ok":true,"key":"$key","scope":"$scope"}""")
                }
                "mcp_memory_search" -> {
                    val hits = memorySystem.searchMemory(args["query"].orEmpty())
                    McpExecutionResult(true, "Memory search completed", buildJsonObject {
                        put("ok", true); put("result", hits.ifBlank { "No matches." })
                    }.toString())
                }
                "mcp_memory_delete" -> {
                    val deleted = memorySystem.deleteMemoryFact(args["key"].orEmpty())
                    McpExecutionResult(deleted, if (deleted) "Deleted memory" else "Memory key not found", """{"ok":$deleted}""")
                }

                // Image MCP
                "mcp_image_download" -> downloadImage(args)
                "mcp_image_upload" -> uploadImage(args)
                "mcp_image_info" -> inspectImageInfo(args)

                else -> callExternalConnector(toolName, args)
            }

            val elapsed = System.currentTimeMillis() - start
            logger.i(
                LogCategory.TOOL,
                "McpClient.$toolName",
                "ok=${result.ok} ${result.summary}",
                durationMs = elapsed,
                payload = result.payloadJson
            )
            workflowBus.updateConnector(
                ConnectorKind.MCP_CLIENT,
                if (result.ok) WorkflowNodeState.COMPLETED else WorkflowNodeState.ERROR,
                result.summary
            )
            result
        }

    private fun localTool(name: String, desc: String, srv: BuiltInMcpServer): McpToolDescriptor =
        McpToolDescriptor(
            name = name,
            description = desc,
            serverId = srv.id,
            isLocal = true,
            serverName = srv.displayName,
            transport = srv.transport
        )

    private fun capabilityFor(toolName: String): ToolCapability = when (toolName) {
        "mcp_device_control", "native_open_url", "native_share_text", "native_set_alarm_timer" ->
            ToolCapability.DEVICE_CONTROL
        "mcp_fs_write", "mcp_fs_edit", "mcp_fs_rename", "mcp_fs_move", "mcp_fs_copy", "mcp_fs_delete",
        "mcp_fs_zip", "mcp_fs_unzip", "mcp_browser_screenshot" ->
            ToolCapability.FILE_WRITE
        "mcp_image_download", "mcp_image_upload", "mcp_http_get", "mcp_http_post",
        "mcp_browser_open", "mcp_browser_search", "mcp_browser_download", "mcp_terminal_exec", "mcp_git_bridge" ->
            ToolCapability.NETWORK_CONNECTOR
        else -> if (externalToolRoutes.containsKey(toolName)) ToolCapability.NETWORK_CONNECTOR else ToolCapability.READ_ONLY
    }

    private fun readNativeDateTime(): McpExecutionResult {
        val now = Date()
        val iso = SimpleDateFormat("yyyy-MM-dd HH:mm:ss EEEE", Locale.US).format(now)
        val tz = TimeZone.getDefault().id
        return McpExecutionResult(true, "$iso ($tz)", buildJsonObject {
            put("datetime", iso); put("timezone", tz); put("epochMs", now.time)
        }.toString())
    }

    private fun openExternalUrl(args: Map<String, String>): McpExecutionResult {
        val ok = browserEngine.launchExternalBrowser(args["url"].orEmpty())
        return McpExecutionResult(ok, if (ok) "Opened URL in external browser" else "Failed to launch URL", """{"opened":$ok}""")
    }

    private fun shareTextIntent(args: Map<String, String>): McpExecutionResult {
        val text = InputSanitizer.sanitizeText(args["text"] ?: args["content"].orEmpty(), 4000)
        if (text.isBlank()) return McpExecutionResult(false, "Nothing to share", """{"error":"empty_text"}""")
        return runCatching {
            val send = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, text) }
            val chooser = Intent.createChooser(send, "Share via Labu AI").apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            context.startActivity(chooser)
            McpExecutionResult(true, "Opened share sheet", """{"shared":true}""")
        }.getOrElse { McpExecutionResult(false, it.message ?: "Share failed", """{"error":"${it.message}"}""") }
    }

    private fun setAlarmOrTimer(args: Map<String, String>): McpExecutionResult {
        val seconds = args["seconds"]?.toIntOrNull()
        val hour = args["hour"]?.toIntOrNull()
        val minute = args["minute"]?.toIntOrNull() ?: 0
        val label = InputSanitizer.sanitizeText(args["label"] ?: "Labu AI", 64)
        return runCatching {
            val intent = when {
                seconds != null && seconds > 0 -> Intent(AlarmClock.ACTION_SET_TIMER).apply {
                    putExtra(AlarmClock.EXTRA_LENGTH, seconds); putExtra(AlarmClock.EXTRA_MESSAGE, label)
                    putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                }
                hour != null && hour in 0..23 -> Intent(AlarmClock.ACTION_SET_ALARM).apply {
                    putExtra(AlarmClock.EXTRA_HOUR, hour); putExtra(AlarmClock.EXTRA_MINUTES, minute.coerceIn(0, 59))
                    putExtra(AlarmClock.EXTRA_MESSAGE, label); putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                }
                else -> error("Provide 'seconds' for timer or 'hour' (0-23) for alarm")
            }
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            McpExecutionResult(true, "Configured clock '$label'", """{"ok":true}""")
        }.getOrElse { McpExecutionResult(false, it.message ?: "Alarm/timer unavailable", """{"error":"${it.message}"}""") }
    }

    private fun readDeviceStatus(): McpExecutionResult {
        val batteryIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pct = if (level >= 0 && scale > 0) (level * 100) / scale else -1

        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val caps = cm?.activeNetwork?.let { cm.getNetworkCapabilities(it) }
        val networkType = when {
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true -> "wifi"
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true -> "cellular"
            else -> "offline"
        }

        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val mediaVol = am?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0
        val mediaMax = am?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: 15

        val payload = buildJsonObject {
            put("batteryPercent", pct); put("network", networkType)
            put("mediaVolume", "$mediaVol/$mediaMax"); put("sdkInt", Build.VERSION.SDK_INT)
        }.toString()
        return McpExecutionResult(true, "Battery $pct%, network $networkType", payload)
    }

    private fun controlDevice(args: Map<String, String>): McpExecutionResult {
        val action = InputSanitizer.sanitizeText(args["action"].orEmpty(), 64).lowercase()
        val value = InputSanitizer.sanitizeText(args["value"].orEmpty(), 512)
        return when (action) {
            "flashlight" -> runCatching {
                val camMgr = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
                val camId = camMgr.cameraIdList.firstOrNull() ?: error("No camera found")
                val enable = value == "on" || value == "true" || value == "1"
                camMgr.setTorchMode(camId, enable)
                McpExecutionResult(true, "Flashlight ${if (enable) "on" else "off"}", """{"flashlight":$enable}""")
            }.getOrElse { McpExecutionResult(false, it.message ?: "Flashlight unavailable", """{"error":"${it.message}"}""") }
            "volume" -> runCatching {
                val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                val targetPct = value.toIntOrNull()?.coerceIn(0, 100) ?: 60
                am.setStreamVolume(AudioManager.STREAM_MUSIC, (max * targetPct) / 100, 0)
                McpExecutionResult(true, "Media volume set to $targetPct%", """{"volumePercent":$targetPct}""")
            }.getOrElse { McpExecutionResult(false, it.message ?: "Volume error", """{"error":"volume_failed"}""") }
            "clipboard" -> runCatching {
                val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cb.setPrimaryClip(ClipData.newPlainText("Labu AI", value))
                McpExecutionResult(true, "Copied text to clipboard", """{"copied":true}""")
            }.getOrElse { McpExecutionResult(false, it.message ?: "Clipboard error", """{"error":"clipboard_failed"}""") }
            else -> McpExecutionResult(false, "Unsupported device action: $action", """{"error":"unsupported_action"}""")
        }
    }

    private fun writeWorkspaceFile(args: Map<String, String>, append: Boolean): McpExecutionResult {
        val relPath = args["path"] ?: run {
            val folder = args["folder"] ?: "Workspace"
            val name = InputSanitizer.sanitizeFileName(args["filename"] ?: "note.txt")
            "$folder/$name"
        }
        val content = InputSanitizer.sanitizeText(args["content"].orEmpty(), 64_000)
        val written = fileSystem.createOrEditWorkspaceFile(relPath, content, append)
            ?: return McpExecutionResult(false, "Path blocked outside /Labu_AI/", """{"error":"path_blocked"}""")
        workflowBus.recordTransfer("mcp_fs", "WRITE", written.length(), WorkflowNodeState.COMPLETED)
        val rel = written.relativeTo(fileSystem.workspaceRootDir()).path
        return McpExecutionResult(true, "Saved /Labu_AI/$rel", """{"path":"$rel","bytes":${written.length()}}""")
    }

    private fun readWorkspaceFile(args: Map<String, String>): McpExecutionResult {
        val relPath = args["path"].orEmpty()
        val text = fileSystem.readWorkspaceFile(relPath)
            ?: return McpExecutionResult(false, "File not found inside /Labu_AI/", """{"error":"not_found"}""")
        return McpExecutionResult(true, "Read $relPath (${text.length} chars)", buildJsonObject {
            put("path", relPath); put("content", text)
        }.toString())
    }

    private fun renameOrMoveWorkspaceFile(args: Map<String, String>): McpExecutionResult {
        val src = args["path"] ?: args["source"].orEmpty()
        val dst = args["dest"] ?: args["target"].orEmpty()
        val moved = fileSystem.renameOrMoveWorkspaceFile(src, dst)
            ?: return McpExecutionResult(false, "Move/rename failed inside /Labu_AI/", """{"error":"move_failed"}""")
        return McpExecutionResult(true, "Moved to ${moved.name}", """{"path":"${moved.relativeTo(fileSystem.workspaceRootDir()).path}"}""")
    }

    private fun copyWorkspaceFile(args: Map<String, String>): McpExecutionResult {
        val src = fileSystem.resolveWorkspacePath(args["path"] ?: args["source"].orEmpty())?.takeIf { it.isFile }
            ?: return McpExecutionResult(false, "Source file not found in /Labu_AI/", """{"error":"source_not_found"}""")
        val dst = fileSystem.resolveWorkspacePath(args["dest"] ?: args["target"].orEmpty())
            ?: return McpExecutionResult(false, "Destination blocked outside /Labu_AI/", """{"error":"dest_blocked"}""")
        dst.parentFile?.mkdirs()
        src.copyTo(dst, overwrite = true)
        return McpExecutionResult(true, "Copied to ${dst.name}", """{"ok":true,"dest":"${dst.relativeTo(fileSystem.workspaceRootDir()).path}"}""")
    }

    private fun deleteWorkspaceFile(args: Map<String, String>): McpExecutionResult {
        val relPath = args["path"].orEmpty()
        val deleted = fileSystem.deleteWorkspaceFile(relPath)
        return McpExecutionResult(deleted, if (deleted) "Deleted $relPath" else "Cannot delete $relPath", """{"deleted":$deleted}""")
    }

    private fun searchWorkspaceFiles(args: Map<String, String>): McpExecutionResult {
        val files = fileSystem.searchWorkspaceFiles(args["query"].orEmpty(), 25)
        val root = fileSystem.workspaceRootDir()
        val arr = buildJsonArray { files.forEach { add(JsonPrimitive(it.relativeTo(root).path)) } }
        return McpExecutionResult(true, "${files.size} match(es)", buildJsonObject { put("files", arr) }.toString())
    }

    private fun listWorkspaceFiles(): McpExecutionResult {
        val files = fileSystem.listGeneratedFiles(30)
        val root = fileSystem.workspaceRootDir()
        val arr = buildJsonArray { files.forEach { add(JsonPrimitive(it.relativeTo(root).path)) } }
        return McpExecutionResult(true, "${files.size} workspace file(s)", buildJsonObject { put("files", arr) }.toString())
    }

    private fun zipWorkspaceTarget(args: Map<String, String>): McpExecutionResult {
        val src = fileSystem.resolveWorkspacePath(args["path"].orEmpty())
            ?: return McpExecutionResult(false, "Invalid source path in /Labu_AI/", """{"error":"invalid_path"}""")
        if (!src.exists()) return McpExecutionResult(false, "Source not found", """{"error":"not_found"}""")
        val zipRel = args["dest"]?.takeIf { it.isNotBlank() } ?: "Exports/${InputSanitizer.sanitizeFileName(src.name)}.zip"
        val outZip = fileSystem.resolveWorkspacePath(zipRel)
            ?: return McpExecutionResult(false, "Invalid ZIP destination", """{"error":"invalid_dest"}""")
        outZip.parentFile?.mkdirs()

        return runCatching {
            ZipOutputStream(FileOutputStream(outZip)).use { zos ->
                val base = if (src.isDirectory) src else src.parentFile ?: fileSystem.workspaceRootDir()
                src.walkTopDown().filter { it.isFile }.forEach { f ->
                    val entryName = f.relativeTo(base).path
                    zos.putNextEntry(ZipEntry(entryName))
                    f.inputStream().use { it.copyTo(zos) }
                    zos.closeEntry()
                }
            }
            McpExecutionResult(true, "Created archive ${outZip.name}", """{"ok":true,"archive":"${outZip.relativeTo(fileSystem.workspaceRootDir()).path}"}""")
        }.getOrElse { McpExecutionResult(false, it.message ?: "ZIP failed", """{"error":"${it.message}"}""") }
    }

    private fun unzipWorkspaceArchive(args: Map<String, String>): McpExecutionResult {
        val archive = fileSystem.resolveWorkspacePath(args["path"].orEmpty())?.takeIf { it.isFile }
            ?: return McpExecutionResult(false, "Archive not found in /Labu_AI/", """{"error":"not_found"}""")
        val destRoot = fileSystem.resolveWorkspacePath(args["dest"]?.takeIf { it.isNotBlank() } ?: "Workspace/extracted")
            ?: return McpExecutionResult(false, "Invalid extract directory", """{"error":"invalid_dest"}""")
        destRoot.mkdirs()

        return runCatching {
            var count = 0
            ZipInputStream(FileInputStream(archive)).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory) {
                        val safeOut = InputSanitizer.resolveInsideJail(destRoot, entry.name)
                            ?: error("Blocked unsafe ZIP entry path: ${entry.name}")
                        safeOut.parentFile?.mkdirs()
                        FileOutputStream(safeOut).use { zis.copyTo(it) }
                        count++
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
            McpExecutionResult(true, "Extracted $count file(s) to ${destRoot.name}", """{"ok":true,"filesExtracted":$count}""")
        }.getOrElse { McpExecutionResult(false, it.message ?: "Unzip failed", """{"error":"${it.message}"}""") }
    }

    private suspend fun upsertNoteOrTodo(args: Map<String, String>): McpExecutionResult {
        val kind = if (args["kind"]?.equals("TODO", true) == true) "TODO" else "NOTE"
        val title = InputSanitizer.sanitizeText(args["title"] ?: args["filename"] ?: "Quick Note", 120)
        val body = InputSanitizer.sanitizeText(args["body"] ?: args["content"].orEmpty(), 4000)
        val done = args["completed"]?.equals("true", true) == true
        val id = database.upsertNoteOrTodo(args["id"]?.toLongOrNull(), kind, title, body, done)
        return McpExecutionResult(true, "Saved $kind #$id: $title", """{"ok":true,"id":$id,"kind":"$kind"}""")
    }

    private suspend fun listNotesAndTodos(args: Map<String, String>): McpExecutionResult {
        val items = database.listNotesAndTodos(args["kind"])
        val jsonArr = buildJsonArray {
            items.forEach { n ->
                add(buildJsonObject {
                    put("id", n.id); put("kind", n.kind); put("title", n.title)
                    put("completed", n.completed); put("body", n.body.take(240))
                })
            }
        }
        return McpExecutionResult(true, "${items.size} note/todo item(s)", jsonArr.toString())
    }

    private suspend fun deleteNoteOrTodo(args: Map<String, String>): McpExecutionResult {
        val id = args["id"]?.toLongOrNull() ?: return McpExecutionResult(false, "Missing numeric id", """{"ok":false}""")
        val ok = database.deleteNoteOrTodo(id)
        return McpExecutionResult(ok, if (ok) "Deleted note/todo #$id" else "Not found", """{"ok":$ok}""")
    }

    private suspend fun inspectDatabase(): McpExecutionResult {
        val counts = database.inspectDatabaseTables()
        val obj = buildJsonObject {
            counts.forEach { (table, rows) -> put(table, rows) }
        }
        return McpExecutionResult(true, "Inspected ${counts.size} SQLite table(s)", obj.toString())
    }

    private fun listPluginsResult(): McpExecutionResult {
        val list = pluginManager.listPlugins()
        val arr = buildJsonArray {
            list.forEach { p ->
                add(buildJsonObject {
                    put("id", p.id); put("name", p.name); put("category", p.category)
                    put("enabled", p.enabled); put("version", p.version)
                })
            }
        }
        return McpExecutionResult(true, "${list.size} plugin(s)", arr.toString())
    }

    private suspend fun installPluginResult(args: Map<String, String>): McpExecutionResult {
        val p = pluginManager.installPlugin(
            name = args["name"].orEmpty(),
            category = args["category"] ?: "SKILL",
            description = args["description"].orEmpty(),
            entryConfigJson = args["config"] ?: "{}"
        )
        return McpExecutionResult(true, "Installed plugin ${p.name} (${p.category})", """{"ok":true,"id":"${p.id}"}""")
    }

    private suspend fun togglePluginResult(args: Map<String, String>): McpExecutionResult {
        val id = args["id"].orEmpty()
        val en = args["enabled"]?.equals("true", true) != false
        pluginManager.setPluginEnabled(id, en)
        return McpExecutionResult(true, "Plugin $id enabled=$en (Hot Reloaded)", """{"ok":true,"enabled":$en}""")
    }

    private suspend fun removePluginResult(args: Map<String, String>): McpExecutionResult {
        val id = args["id"].orEmpty()
        pluginManager.uninstallPlugin(id)
        return McpExecutionResult(true, "Removed plugin $id (Hot Reloaded)", """{"ok":true}""")
    }

    private suspend fun inspectGitStatus(args: Map<String, String>): McpExecutionResult {
        val repoRel = args["path"] ?: "Projects"
        val dir = fileSystem.resolveWorkspacePath(repoRel)
        val headFile = dir?.let { File(it, ".git/HEAD") }
        return if (headFile != null && headFile.isFile) {
            val head = headFile.readText().trim()
            McpExecutionResult(true, "Git HEAD: $head", """{"ok":true,"head":${JSONObject.quote(head)}}""")
        } else {
            termuxBridge.executeBridgeAction("git", mapOf("subcommand" to "status", "args" to repoRel))
        }
    }

    private suspend fun listAutomationRules(): McpExecutionResult {
        val rules = database.listAutomationRules()
        val arr = buildJsonArray {
            rules.forEach { r ->
                add(buildJsonObject {
                    put("id", r.id); put("name", r.name); put("trigger", "${r.triggerType}:${r.triggerSpec}")
                    put("intent", r.actionIntent); put("enabled", r.enabled)
                })
            }
        }
        return McpExecutionResult(true, "${rules.size} automation rule(s)", arr.toString())
    }

    private suspend fun upsertAutomationRule(args: Map<String, String>): McpExecutionResult {
        val rule = AutomationRuleRecord(
            id = args["id"]?.takeIf { it.isNotBlank() } ?: "auto_${UUID.randomUUID().toString().take(6)}",
            name = InputSanitizer.sanitizeText(args["name"] ?: "Workflow Rule", 64),
            triggerType = args["trigger_type"] ?: "SCHEDULE",
            triggerSpec = InputSanitizer.sanitizeText(args["trigger_spec"] ?: "manual", 120),
            actionIntent = InputSanitizer.sanitizeText(args["intent"] ?: "Run system health check", 512),
            enabled = args["enabled"]?.equals("false", true) != true,
            lastRunAt = 0L
        )
        database.upsertAutomationRule(rule)
        return McpExecutionResult(true, "Saved automation '${rule.name}'", """{"ok":true,"id":"${rule.id}"}""")
    }

    private suspend fun updateVoiceMcpConfig(args: Map<String, String>): McpExecutionResult {
        val updated = configStore.updateWakeWordTts { prev ->
            prev.copy(
                wakeWordEnabled = args["wake_word"]?.lowercase()?.let { it == "true" } ?: prev.wakeWordEnabled,
                wakePhrase = args["wake_phrase"]?.takeIf { it.isNotBlank() } ?: prev.wakePhrase,
                androidTtsFallbackEnabled = args["tts_fallback"]?.lowercase()?.let { it == "true" } ?: prev.androidTtsFallbackEnabled
            )
        }
        return McpExecutionResult(
            true,
            "Voice MCP updated (wakeWord=${updated.wakeWordTts.wakeWordEnabled})",
            """{"ok":true,"wakeWordEnabled":${updated.wakeWordTts.wakeWordEnabled}}"""
        )
    }

    private fun inspectImageInfo(args: Map<String, String>): McpExecutionResult {
        val rel = args["path"].orEmpty()
        val f = fileSystem.resolveWorkspacePath(rel)?.takeIf { it.isFile }
            ?: return McpExecutionResult(false, "Image not found inside /Labu_AI/", """{"error":"not_found"}""")
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.absolutePath, opts)
        return McpExecutionResult(
            true,
            "${f.name}: ${opts.outWidth}x${opts.outHeight}",
            """{"ok":true,"width":${opts.outWidth},"height":${opts.outHeight},"mime":"${opts.outMimeType ?: "unknown"}","bytes":${f.length()}}"""
        )
    }

    private fun downloadImage(args: Map<String, String>): McpExecutionResult {
        val validUrl = InputSanitizer.validateUrl(args["url"].orEmpty())
            ?: return McpExecutionResult(false, "Invalid or blocked image URL", """{"error":"invalid_url"}""")
        val fileName = args["filename"] ?: "downloaded_image.jpg"
        return runCatching {
            val req = Request.Builder().url(validUrl).get().build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code}")
                val contentType = resp.header("Content-Type").orEmpty().lowercase()
                if (contentType.isNotBlank() && !contentType.startsWith("image/")) {
                    error("Blocked non-image content-type: $contentType")
                }
                val bytes = resp.body.bytes()
                if (bytes.isEmpty() || bytes.size > MAX_IMAGE_BYTES) error("Invalid image size")
                val saved = fileSystem.writeGeneratedArtifact("Images", fileName, bytes)
                workflowBus.recordTransfer("mcp_image", "DOWN", bytes.size.toLong(), WorkflowNodeState.COMPLETED)
                McpExecutionResult(true, "Downloaded ${saved.name}", """{"file":"${saved.name}","bytes":${bytes.size}}""")
            }
        }.getOrElse { McpExecutionResult(false, it.message ?: "Image download failed", """{"error":"${it.message}"}""") }
    }

    private fun uploadImage(args: Map<String, String>): McpExecutionResult {
        val validUrl = InputSanitizer.validateUrl(args["url"].orEmpty())
            ?: return McpExecutionResult(false, "Invalid upload URL", """{"error":"invalid_url"}""")
        val target = fileSystem.resolveWorkspacePath(args["path"].orEmpty())?.takeIf { it.isFile }
            ?: return McpExecutionResult(false, "Image not found inside /Labu_AI/", """{"error":"file_not_found"}""")
        return runCatching {
            val body = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart("file", target.name, target.asRequestBody("image/*".toMediaType()))
                .build()
            val req = Request.Builder().url(validUrl).post(body).build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code}")
                workflowBus.recordTransfer("mcp_image", "UP", target.length(), WorkflowNodeState.COMPLETED)
                McpExecutionResult(true, "Uploaded ${target.name}", """{"uploaded":true,"status":${resp.code}}""")
            }
        }.getOrElse { McpExecutionResult(false, it.message ?: "Upload failed", """{"error":"${it.message}"}""") }
    }

    private fun httpGetConnector(args: Map<String, String>): McpExecutionResult {
        val validUrl = InputSanitizer.validateUrl(args["url"].orEmpty())
            ?: return McpExecutionResult(false, "Invalid or blocked URL", """{"error":"invalid_url"}""")
        return runCatching {
            val req = Request.Builder().url(validUrl).get().build()
            httpClient.newCall(req).execute().use { resp ->
                val text = InputSanitizer.sanitizeText(resp.body.string(), 8_192)
                workflowBus.recordTransfer("mcp_http", "DOWN", text.length.toLong(), WorkflowNodeState.COMPLETED)
                McpExecutionResult(resp.isSuccessful, "HTTP ${resp.code}", buildJsonObject {
                    put("status", resp.code); put("body", text)
                }.toString())
            }
        }.getOrElse { McpExecutionResult(false, it.message ?: "HTTP GET error", """{"error":"${it.message}"}""") }
    }

    private fun httpPostConnector(args: Map<String, String>): McpExecutionResult {
        val validUrl = InputSanitizer.validateUrl(args["url"].orEmpty())
            ?: return McpExecutionResult(false, "Invalid or blocked URL", """{"error":"invalid_url"}""")
        val payload = InputSanitizer.sanitizeText(args["body"] ?: args["content"] ?: "{}", 16_000)
        return runCatching {
            val req = Request.Builder()
                .url(validUrl)
                .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val text = InputSanitizer.sanitizeText(resp.body.string(), 8_192)
                McpExecutionResult(resp.isSuccessful, "POST HTTP ${resp.code}", buildJsonObject {
                    put("status", resp.code); put("body", text)
                }.toString())
            }
        }.getOrElse { McpExecutionResult(false, it.message ?: "HTTP POST error", """{"error":"${it.message}"}""") }
    }

    private suspend fun callExternalConnector(toolName: String, args: Map<String, String>): McpExecutionResult {
        val connector = externalToolRoutes[toolName]
            ?: return McpExecutionResult(false, "Unknown MCP tool: $toolName", """{"error":"unknown_tool"}""")

        if (connector.transportType.equals("STDIO_BRIDGE", true)) {
            return termuxBridge.executeBridgeAction(
                "mcp/stdio",
                mapOf(
                    "command" to connector.command,
                    "method" to "tools/call",
                    "tool" to (args["remoteToolName"] ?: toolName),
                    "argumentsJson" to JSONObject(args).toString()
                )
            )
        }

        val validUrl = InputSanitizer.validateUrl(connector.endpointUrl)
            ?: return McpExecutionResult(false, "Invalid MCP endpoint URL", """{"error":"invalid_endpoint"}""")

        val params = buildJsonObject {
            put("name", args["remoteToolName"] ?: toolName)
            put("arguments", buildJsonObject {
                args.forEach { (k, v) ->
                    if (k != "remoteToolName") put(k, JsonPrimitive(InputSanitizer.sanitizeText(v, 4096)))
                }
            })
        }
        val rpcBody = json.encodeToString(
            McpJsonRpcRequest(
                id = UUID.randomUUID().toString(),
                method = "tools/call",
                params = params
            )
        )
        return runCatching {
            val req = buildConnectorRequest(validUrl, connector, rpcBody)
            httpClient.newCall(req).execute().use { resp ->
                val raw = resp.body.string()
                if (!resp.isSuccessful) error("HTTP ${resp.code}: ${raw.take(200)}")
                if (connector.transportType.equals("SSE", true) || raw.contains("data:")) {
                    val lastData = raw.lineSequence()
                        .filter { it.startsWith("data:") }
                        .map { it.removePrefix("data:").trim() }
                        .lastOrNull() ?: raw
                    McpExecutionResult(true, "SSE MCP $toolName ok", lastData)
                } else {
                    val rpc = json.decodeFromString<McpJsonRpcResponse>(raw)
                    if (rpc.error != null) error("MCP ${rpc.error.code}: ${rpc.error.message}")
                    McpExecutionResult(true, "External MCP $toolName ok", rpc.result?.toString() ?: "{}")
                }
            }
        }.getOrElse { McpExecutionResult(false, it.message ?: "External MCP failure", """{"error":"${it.message}"}""") }
    }

    private fun buildConnectorRequest(url: String, connector: McpConnectorConfig, jsonBody: String): Request {
        val acceptHeader = if (connector.transportType.equals("SSE", true)) {
            "text/event-stream, application/json"
        } else {
            "application/json"
        }
        val builder = Request.Builder()
            .url(url)
            .post(jsonBody.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .header("Accept", acceptHeader)
        val bearer = configStore.decryptConnectorToken(connector)
        if (bearer.isNotBlank()) {
            builder.header("Authorization", "Bearer $bearer")
        }
        return builder.build()
    }

    companion object {
        private const val MAX_IMAGE_BYTES = 10 * 1024 * 1024
    }
}
