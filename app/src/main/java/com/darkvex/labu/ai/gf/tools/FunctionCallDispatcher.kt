package com.darkvex.labu.ai.gf.tools

import com.darkvex.labu.ai.gf.agents.TaskPriority
import com.darkvex.labu.ai.gf.brain.CoreBrain
import com.darkvex.labu.ai.gf.brain.SuperAdminController
import com.darkvex.labu.ai.gf.brain.SystemKnowledgeRegistry
import com.darkvex.labu.ai.gf.browser.WebViewBrowserController
import com.darkvex.labu.ai.gf.core.debug.DebugLogger
import com.darkvex.labu.ai.gf.core.debug.LogCategory
import com.darkvex.labu.ai.gf.core.security.InputSanitizer
import com.darkvex.labu.ai.gf.core.security.PermissionGuard
import com.darkvex.labu.ai.gf.core.security.ToolCapability
import com.darkvex.labu.ai.gf.data.config.LabuConfigStore
import com.darkvex.labu.ai.gf.mcp.McpClient
import com.darkvex.labu.ai.gf.memory.MemorySystem
import com.darkvex.labu.ai.gf.telegram.TelegramQueueManager
import com.darkvex.labu.ai.gf.telegram.model.TelegramPayloadType
import com.darkvex.labu.ai.gf.telegram.model.TelegramTargetRole
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.util.concurrent.ConcurrentHashMap

data class ToolCallSpec(
    val id: String,
    val name: String,
    val args: Map<String, String>
)

data class ToolResponseSpec(
    val id: String,
    val name: String,
    val responseJson: JsonObject
)

/**
 * Handles Gemini Live function calling with full DebugLogger visibility.
 */
class FunctionCallDispatcher(
    private val coreBrain: CoreBrain,
    private val superAdmin: SuperAdminController,
    private val systemKnowledge: SystemKnowledgeRegistry,
    private val memorySystem: MemorySystem,
    private val mcpClient: McpClient,
    private val webViewController: WebViewBrowserController,
    private val telegramQueue: TelegramQueueManager,
    private val permissionGuard: PermissionGuard,
    private val configStore: LabuConfigStore,
    private val logger: DebugLogger,
    private val scope: CoroutineScope
) {
    private val inFlightJobs = ConcurrentHashMap<String, Job>()

    fun buildGeminiToolDeclarations(): JsonArray = buildJsonArray {
        add(
            buildJsonObject {
                put("functionDeclarations", buildJsonArray {
                    add(
                        functionDecl(
                            name = "run_core_brain_task",
                            description = "Delegate a multi-step engineering, coding, research, file, browser, device, or data task to Labu Core Brain.",
                            params = mapOf(
                                "intent" to "Clear description of the task to perform",
                                "priority" to "low, normal, high, or critical",
                                "supersede_previous" to "true if this cancels older tasks"
                            ),
                            required = listOf("intent")
                        )
                    )
                    add(
                        functionDecl(
                            name = "inspect_system_knowledge",
                            description = "Inspect Core Agent self-awareness, sub-agents, connector animation JSON config, tools, browser, MCP, memory, permissions, and /Labu_AI/.",
                            params = emptyMap(),
                            required = emptyList()
                        )
                    )
                    add(
                        functionDecl(
                            name = "configure_sub_agent",
                            description = "Configure a sub-agent (01..10 or custom) inside labu_config.json: enable/disable, rename role, system prompt, tools, permissions, memory scope, priority, or connector color.",
                            params = mapOf(
                                "agent_id" to "Agent code (01..10) or id/roleName",
                                "enabled" to "true or false",
                                "role_name" to "New display/role title",
                                "system_prompt" to "Updated system prompt",
                                "tools_csv" to "Comma-separated tool names",
                                "permissions_csv" to "Comma-separated permission names",
                                "memory_scope" to "shared, project, or private",
                                "priority" to "0, 1, 2, or 3",
                                "connector_animation" to "true or false",
                                "connector_color" to "Hex color like #6C47FF"
                            ),
                            required = listOf("agent_id")
                        )
                    )
                    add(
                        functionDecl(
                            name = "configure_connector_animation",
                            description = "Configure the orb & sub-agent connector animations inside labu_config.json.",
                            params = mapOf(
                                "enabled" to "true or false",
                                "only_when_active" to "true or false",
                                "speed_ms" to "Animation cycle duration in ms (400..4000)",
                                "particle_count" to "Number of particles per active connector (1..4)",
                                "orb_pulse_enabled" to "true or false",
                                "core_color" to "Hex color for core orb",
                                "active_color" to "Hex color for active connector",
                                "idle_color" to "Hex color for idle connector"
                            ),
                            required = emptyMap<String, String>().keys.toList()
                        )
                    )
                    add(
                        functionDecl(
                            name = "research_topic",
                            description = "Research a topic using Memory/RAG and live internet search/page reading.",
                            params = mapOf(
                                "query" to "Research question or topic",
                                "url" to "Optional specific URL to read"
                            ),
                            required = listOf("query")
                        )
                    )
                    add(
                        functionDecl(
                            name = "remember_user_fact",
                            description = "Save a user preference, setting, conversation note, or project knowledge to memory.",
                            params = mapOf(
                                "key" to "Short identifier for the fact",
                                "category" to "preference, setting, project, conversation, or history",
                                "value" to "The fact to remember"
                            ),
                            required = listOf("key", "value")
                        )
                    )
                    add(
                        functionDecl(
                            name = "recall_memory",
                            description = "Search Labu's long-term, short-term, and RAG memory.",
                            params = mapOf("query" to "Search query"),
                            required = listOf("query")
                        )
                    )
                    add(
                        functionDecl(
                            name = "super_admin_control",
                            description = "Super Admin self-configuration: read/update system prompt, edit JSON/YAML prompt files, backup/restore prompts, update permissions, write runtime memory, install/remove plugins (hot reload), and add/remove/restart MCP servers.",
                            params = mapOf(
                                "action" to "get_prompt | set_prompt | write_prompt_file | backup_prompt | restore_prompt | update_permissions | write_memory | install_plugin | remove_plugin | add_mcp | remove_mcp | restart_mcp",
                                "format" to "JSON or YAML",
                                "content" to "Prompt text, raw JSON/YAML content, or memory value",
                                "key" to "Memory key or filename",
                                "scope" to "Memory scope: short | long | project | user | agent | conversation",
                                "name" to "Plugin or MCP server name",
                                "category" to "Plugin category: TOOL | MCP | AGENT | THEME | AUTOMATION | SKILL",
                                "url" to "MCP server URL",
                                "transport" to "HTTP | SSE | STDIO_BRIDGE",
                                "command" to "STDIO bridge command",
                                "allow_device" to "true or false",
                                "allow_network" to "true or false",
                                "allow_telegram" to "true or false"
                            ),
                            required = listOf("action")
                        )
                    )
                    add(
                        functionDecl(
                            name = "browser_control",
                            description = "Full Interactive WebView Browser MCP: open_tab, switch_tab, close_tab, list_tabs, navigate, click, scroll, type, eval_js, read_dom, screenshot, console_logs, network_logs, cookies, local_storage, media.",
                            params = mapOf(
                                "action" to "open_tab | switch_tab | close_tab | list_tabs | navigate | click | scroll | type | eval_js | read_dom | screenshot | console_logs | network_logs | cookies | local_storage | media",
                                "url" to "Target URL",
                                "tab_id" to "Tab ID for switch/close",
                                "selector" to "CSS selector for click/type",
                                "text" to "Input text or JS script",
                                "submit" to "true to submit form",
                                "dx" to "Horizontal scroll px",
                                "dy" to "Vertical scroll px",
                                "sub_action" to "get | set | clear | remove | play | pause | mute | toggle",
                                "key" to "localStorage key",
                                "value" to "localStorage or cookie value"
                            ),
                            required = listOf("action")
                        )
                    )
                    add(
                        functionDecl(
                            name = "jarvis_agent_control",
                            description = "Manage Jarvis Multi-Agent Hub: create dynamic agent, list task queue, inspect/post shared agent messages.",
                            params = mapOf(
                                "action" to "create_agent | queue_status | post_message",
                                "name" to "Agent display name or sender",
                                "role" to "Unique role or recipient",
                                "prompt" to "Agent system prompt or message body",
                                "tools_csv" to "Comma-separated tool names",
                                "memory_scope" to "shared | project | private",
                                "priority" to "0..3"
                            ),
                            required = listOf("action")
                        )
                    )
                    add(
                        functionDecl(
                            name = "mcp_execute",
                            description = "Execute any tool from the 14 Built-in MCP servers (Browser, File+ZIP, Terminal Bridge, Android Device, Notes/Todo, Database, Plugin, Theme, Git, Network GET/POST, Automation, Voice TTS/Wake, Memory, Image) or external MCP connectors.",
                            params = mapOf(
                                "tool_name" to "Tool name (e.g. mcp_notes_upsert, mcp_fs_zip, mcp_terminal_exec, mcp_database_inspect, mcp_theme_set, mcp_git_status, mcp_automation_upsert, mcp_voice_speak_tts, mcp_device_control)",
                                "action" to "Optional action parameter",
                                "value" to "Optional action value",
                                "url" to "Optional URL",
                                "query" to "Optional search query",
                                "path" to "Optional /Labu_AI/ relative file path",
                                "dest" to "Optional destination path inside /Labu_AI/",
                                "filename" to "Optional filename",
                                "title" to "Optional note/todo title",
                                "content" to "Optional content or JSON body",
                                "command" to "Optional terminal command for Hybrid Bridge",
                                "preset" to "Optional theme preset (NEBULA_LIGHT | SLATE_DARK | ROYAL_INDIGO)",
                                "seconds" to "Optional timer seconds",
                                "hour" to "Optional alarm hour 0-23",
                                "minute" to "Optional alarm minute 0-59",
                                "label" to "Optional alarm/timer label"
                            ),
                            required = listOf("tool_name")
                        )
                    )
                    add(
                        functionDecl(
                            name = "send_telegram_update",
                            description = "Send a message, report, or log to the user or admin via Telegram Bot.",
                            params = mapOf(
                                "target" to "user or admin",
                                "payload_type" to "message, report, or log",
                                "content" to "Message or report content",
                                "filename" to "Optional filename to attach as document"
                            ),
                            required = listOf("content")
                        )
                    )
                })
            }
        )
    }

    fun dispatchAsync(
        calls: List<ToolCallSpec>,
        onResponsesReady: suspend (List<ToolResponseSpec>) -> Unit
    ) {
        if (calls.isEmpty()) return
        val batchJob = scope.launch {
            val responses = coroutineScope {
                calls.map { call ->
                    async { executeSingle(call) }
                }.awaitAll()
            }
            onResponsesReady(responses)
        }
        calls.forEach { call ->
            inFlightJobs[call.id] = batchJob
        }
        batchJob.invokeOnCompletion {
            calls.forEach { call -> inFlightJobs.remove(call.id, batchJob) }
        }
    }

    fun cancelCalls(ids: List<String>) {
        ids.forEach { id ->
            inFlightJobs.remove(id)?.cancel(CancellationException("Cancelled by server toolCallCancellation"))
            logger.w(LogCategory.TOOL, "ToolCancel", "Cancelled tool call id=$id")
        }
    }

    private suspend fun executeSingle(call: ToolCallSpec): ToolResponseSpec {
        val cleanName = InputSanitizer.sanitizeText(call.name, 128).trim()
        val cfg = configStore.current
        val started = System.currentTimeMillis()
        logger.i(LogCategory.TOOL, "ToolCall", "Executing $cleanName id=${call.id}", payload = call.args.toString())

        val resultJson = runCatching {
            when (cleanName) {
                "run_core_brain_task" -> {
                    val intent = call.args["intent"].orEmpty()
                    val priority = when (call.args["priority"]?.lowercase()) {
                        "low" -> TaskPriority.LOW
                        "high" -> TaskPriority.HIGH
                        "critical" -> TaskPriority.CRITICAL
                        else -> TaskPriority.NORMAL
                    }
                    val supersede = call.args["supersede_previous"]?.lowercase() == "true"
                    val outcome = coreBrain.dispatchTask(intent, call.args, priority, supersede)
                    buildJsonObject {
                        put("ok", outcome.ok)
                        put("result", outcome.finalOutput)
                    }
                }
                "inspect_system_knowledge" -> {
                    val snap = systemKnowledge.captureSnapshot()
                    buildJsonObject {
                        put("ok", true)
                        put("summary", snap.summaryText)
                    }
                }
                "configure_sub_agent" -> {
                    val agentKey = call.args["agent_id"].orEmpty().trim()
                    val matched = configStore.current.agentProfiles.firstOrNull {
                        it.code == agentKey || it.id.equals(agentKey, true) || it.roleName.equals(agentKey, true)
                    }
                    if (matched == null) {
                        buildJsonObject {
                            put("ok", false)
                            put("error", "Sub-agent '$agentKey' not found")
                        }
                    } else {
                        configStore.updateAgentProfile(matched.id.ifBlank { matched.roleName }) { prev ->
                            prev.copy(
                                enabled = call.args["enabled"]?.lowercase()?.let { it == "true" } ?: prev.enabled,
                                uniqueRole = call.args["role_name"]?.takeIf { it.isNotBlank() } ?: prev.uniqueRole,
                                displayName = call.args["role_name"]?.takeIf { it.isNotBlank() } ?: prev.displayName,
                                systemPrompt = call.args["system_prompt"]?.takeIf { it.isNotBlank() } ?: prev.systemPrompt,
                                assignedTools = call.args["tools_csv"]?.split(",")?.map { it.trim() }?.filter { it.isNotBlank() }
                                    ?.takeIf { it.isNotEmpty() } ?: prev.assignedTools,
                                assignedPermissions = call.args["permissions_csv"]?.split(",")?.map { it.trim() }?.filter { it.isNotBlank() }
                                    ?.takeIf { it.isNotEmpty() } ?: prev.assignedPermissions,
                                assignedMemoryScope = call.args["memory_scope"]?.takeIf { it.isNotBlank() } ?: prev.assignedMemoryScope,
                                priority = call.args["priority"]?.toIntOrNull()?.coerceIn(0, 3) ?: prev.priority,
                                connectorAnimationEnabled = call.args["connector_animation"]?.lowercase()?.let { it == "true" }
                                    ?: prev.connectorAnimationEnabled,
                                connectorColorHex = call.args["connector_color"]?.takeIf { it.startsWith("#") } ?: prev.connectorColorHex
                            )
                        }
                        buildJsonObject {
                            put("ok", true)
                            put("result", "Updated agent ${matched.code} in labu_config.json")
                        }
                    }
                }
                "configure_connector_animation" -> {
                    val updated = configStore.updateConnectorAnimation { prev ->
                        prev.copy(
                            enabled = call.args["enabled"]?.lowercase()?.let { it == "true" } ?: prev.enabled,
                            onlyWhenActive = call.args["only_when_active"]?.lowercase()?.let { it == "true" } ?: prev.onlyWhenActive,
                            speedMs = call.args["speed_ms"]?.toIntOrNull()?.coerceIn(400, 4000) ?: prev.speedMs,
                            particleCount = call.args["particle_count"]?.toIntOrNull()?.coerceIn(1, 4) ?: prev.particleCount,
                            orbPulseEnabled = call.args["orb_pulse_enabled"]?.lowercase()?.let { it == "true" } ?: prev.orbPulseEnabled,
                            coreColorHex = call.args["core_color"]?.takeIf { it.startsWith("#") } ?: prev.coreColorHex,
                            activeColorHex = call.args["active_color"]?.takeIf { it.startsWith("#") } ?: prev.activeColorHex,
                            idleColorHex = call.args["idle_color"]?.takeIf { it.startsWith("#") } ?: prev.idleColorHex
                        )
                    }
                    buildJsonObject {
                        put("ok", true)
                        put("result", "Connector animation updated in labu_config.json (speed=${updated.connectorAnimation.speedMs}ms, particles=${updated.connectorAnimation.particleCount})")
                    }
                }
                "research_topic" -> {
                    val query = call.args["query"].orEmpty()
                    val mem = memorySystem.searchMemory(query)
                    val webTool = if (!call.args["url"].isNullOrBlank()) "mcp_browser_open" else "mcp_browser_search"
                    val web = mcpClient.executeTool(webTool, call.args)
                    buildJsonObject {
                        put("ok", true)
                        put("memory", mem)
                        put("web", web.payloadJson)
                    }
                }
                "remember_user_fact" -> {
                    memorySystem.rememberFact(
                        key = call.args["key"].orEmpty(),
                        category = call.args["category"] ?: "preference",
                        value = call.args["value"].orEmpty()
                    )
                    buildJsonObject {
                        put("ok", true)
                        put("result", "Saved to memory.")
                    }
                }
                "recall_memory" -> {
                    val hits = memorySystem.searchMemory(call.args["query"].orEmpty())
                    buildJsonObject {
                        put("ok", true)
                        put("result", hits.ifBlank { "No matching memories found." })
                    }
                }
                "super_admin_control" -> handleSuperAdmin(call.args)
                "browser_control" -> handleBrowserControl(call.args)
                "jarvis_agent_control" -> handleJarvisAgentControl(call.args)
                "mcp_execute" -> {
                    val tool = call.args["tool_name"].orEmpty()
                    val res = mcpClient.executeTool(tool, call.args)
                    buildJsonObject {
                        put("ok", res.ok)
                        put("summary", res.summary)
                        put("payload", res.payloadJson)
                    }
                }
                "send_telegram_update" -> {
                    val policy = permissionGuard.authorizeTool(
                        toolName = cleanName,
                        capability = ToolCapability.TELEGRAM_DISPATCH,
                        allowDeviceControl = cfg.allowDeviceControl,
                        allowExternalConnectors = cfg.allowExternalConnectors,
                        allowTelegramDispatch = cfg.allowTelegramDispatch
                    )
                    if (!policy.allowed) {
                        buildJsonObject {
                            put("ok", false)
                            put("error", policy.reason)
                        }
                    } else {
                        val target = if (call.args["target"]?.lowercase() == "admin") {
                            TelegramTargetRole.ADMIN
                        } else {
                            TelegramTargetRole.USER
                        }
                        val type = when (call.args["payload_type"]?.lowercase()) {
                            "report" -> TelegramPayloadType.REPORT
                            "log" -> TelegramPayloadType.LOG
                            else -> TelegramPayloadType.MESSAGE
                        }
                        val queueId = telegramQueue.enqueueMessageOrReport(
                            payloadType = type,
                            content = call.args["content"].orEmpty(),
                            targetRole = target,
                            attachAsFileName = call.args["filename"]
                        )
                        buildJsonObject {
                            put("ok", true)
                            put("queuedId", queueId)
                            put("result", "Queued for Telegram ${target.wire}.")
                        }
                    }
                }
                else -> {
                    buildJsonObject {
                        put("ok", false)
                        put("error", "Unknown function: $cleanName")
                    }
                }
            }
        }.getOrElse { err ->
            logger.e(LogCategory.TOOL, "ToolError.$cleanName", err.message ?: "Execution failed", throwable = err)
            buildJsonObject {
                put("ok", false)
                put("error", InputSanitizer.sanitizeText(err.message ?: "Tool execution error", 512))
            }
        }

        logger.d(
            LogCategory.TOOL,
            "ToolDone.$cleanName",
            "Completed id=${call.id}",
            durationMs = System.currentTimeMillis() - started,
            payload = resultJson.toString()
        )
        return ToolResponseSpec(call.id, cleanName, resultJson)
    }

    private suspend fun handleSuperAdmin(args: Map<String, String>): JsonObject {
        val action = args["action"]?.lowercase().orEmpty()
        val format = args["format"] ?: configStore.current.superAdmin.promptFormat
        return when (action) {
            "get_prompt" -> buildJsonObject {
                put("ok", true)
                put("format", format)
                put("content", superAdmin.getPromptDocument(format))
            }
            "set_prompt" -> superAdmin.updateSystemPrompt(args["content"].orEmpty(), format)
            "write_prompt_file" -> superAdmin.writeRawPromptFile(format, args["content"].orEmpty())
            "backup_prompt" -> superAdmin.backupPromptSnapshot(format)
            "restore_prompt" -> superAdmin.restorePromptBackup(args["key"].orEmpty())
            "update_permissions" -> superAdmin.updateToolPermissions(
                allowDeviceControl = args["allow_device"]?.lowercase()?.let { it == "true" },
                allowExternalConnectors = args["allow_network"]?.lowercase()?.let { it == "true" },
                allowTelegramDispatch = args["allow_telegram"]?.lowercase()?.let { it == "true" }
            )
            "write_memory" -> superAdmin.writeRuntimeMemory(
                scope = args["scope"] ?: "long",
                key = args["key"].orEmpty(),
                value = args["content"].orEmpty()
            )
            "install_plugin" -> superAdmin.installPluginWithHotReload(
                name = args["name"].orEmpty(),
                category = args["category"] ?: "SKILL",
                description = args["content"].orEmpty()
            )
            "remove_plugin" -> superAdmin.removePluginWithHotReload(args["name"] ?: args["key"].orEmpty())
            "add_mcp" -> superAdmin.addMcpServer(
                name = args["name"].orEmpty(),
                endpointUrl = args["url"].orEmpty(),
                transportType = args["transport"] ?: "HTTP",
                command = args["command"].orEmpty()
            ).also { mcpClient.discoverExternalTools() }
            "remove_mcp" -> superAdmin.removeMcpServer(args["name"] ?: args["key"].orEmpty())
                .also { mcpClient.discoverExternalTools() }
            "restart_mcp" -> {
                val res = mcpClient.restartExternalServer(args["name"] ?: args["key"].orEmpty())
                buildJsonObject { put("ok", res.ok); put("summary", res.summary) }
            }
            else -> buildJsonObject { put("ok", false); put("error", "Unknown super_admin action: $action") }
        }
    }

    private suspend fun handleBrowserControl(args: Map<String, String>): JsonObject {
        val action = args["action"]?.lowercase().orEmpty()
        val mappedTool = when (action) {
            "open_tab" -> "mcp_browser_tab_open"
            "switch_tab" -> "mcp_browser_tab_switch"
            "close_tab" -> "mcp_browser_tab_close"
            "click" -> "mcp_browser_click"
            "scroll" -> "mcp_browser_scroll"
            "type" -> "mcp_browser_type"
            "eval_js" -> "mcp_browser_eval_js"
            "read_dom" -> "mcp_browser_dom"
            "screenshot" -> "mcp_browser_screenshot"
            "console_logs" -> "mcp_browser_console"
            "network_logs" -> "mcp_browser_network"
            "cookies" -> "mcp_browser_cookies"
            "local_storage" -> "mcp_browser_local_storage"
            "media" -> "mcp_browser_media"
            "navigate" -> {
                val nav = webViewController.navigate(args["url"].orEmpty())
                return buildJsonObject { put("ok", true); put("tabId", nav.id); put("url", nav.url) }
            }
            "list_tabs" -> {
                val tabs = webViewController.snapshot.value.tabs
                return buildJsonObject {
                    put("ok", true)
                    put("count", tabs.size)
                    put("tabs", tabs.joinToString("; ") { "${it.id}:${it.title}(${it.url})" })
                }
            }
            else -> return buildJsonObject { put("ok", false); put("error", "Unknown browser_control action: $action") }
        }
        val remappedArgs = args.toMutableMap().apply {
            args["sub_action"]?.let { put("action", it) }
            args["text"]?.let { put("script", it) }
        }
        val res = mcpClient.executeTool(mappedTool, remappedArgs)
        return buildJsonObject {
            put("ok", res.ok)
            put("summary", res.summary)
            put("payload", res.payloadJson)
        }
    }

    private suspend fun handleJarvisAgentControl(args: Map<String, String>): JsonObject {
        return when (args["action"]?.lowercase().orEmpty()) {
            "create_agent" -> {
                val created = configStore.createCustomAgent(
                    displayName = args["name"].orEmpty(),
                    uniqueRole = args["role"].orEmpty(),
                    systemPrompt = args["prompt"].orEmpty(),
                    tools = args["tools_csv"]?.split(",")?.map { it.trim() }?.filter { it.isNotBlank() }.orEmpty(),
                    permissions = listOf("WORKSPACE_READ_WRITE"),
                    memoryScope = args["memory_scope"] ?: "shared",
                    priority = args["priority"]?.toIntOrNull()?.coerceIn(0, 3) ?: 1
                )
                buildJsonObject { put("ok", true); put("code", created.code); put("id", created.id) }
            }
            "queue_status" -> {
                val queue = coreBrain.taskQueue.value
                buildJsonObject {
                    put("ok", true)
                    put("count", queue.size)
                    put("queue", queue.take(10).joinToString(" | ") { "${it.taskId}[${it.status}]:${it.intent}" })
                }
            }
            "post_message" -> {
                coreBrain.postAgentMessage(
                    fromAgent = args["name"] ?: "Agent 00",
                    toAgent = args["role"] ?: "All Agents",
                    message = args["prompt"].orEmpty()
                )
                buildJsonObject { put("ok", true); put("result", "Posted inter-agent message.") }
            }
            else -> buildJsonObject { put("ok", false); put("error", "Unknown jarvis_agent_control action") }
        }
    }

    private fun functionDecl(
        name: String,
        description: String,
        params: Map<String, String>,
        required: List<String>
    ): JsonObject = buildJsonObject {
        put("name", name)
        put("description", description)
        put("parameters", buildJsonObject {
            put("type", "OBJECT")
            put("properties", buildJsonObject {
                params.forEach { (paramName, desc) ->
                    put(paramName, buildJsonObject {
                        put("type", "STRING")
                        put("description", desc)
                    })
                }
            })
            put("required", buildJsonArray {
                required.forEach { add(JsonPrimitive(it)) }
            })
        })
    }

    companion object {
        fun flattenArgs(argsObj: JsonObject?): Map<String, String> {
            if (argsObj == null) return emptyMap()
            val out = LinkedHashMap<String, String>(argsObj.size)
            for ((k, v) in argsObj) {
                out[k] = runCatching { v.jsonPrimitive.contentOrNull ?: v.toString() }.getOrElse { v.toString() }
            }
            return out
        }
    }
}
