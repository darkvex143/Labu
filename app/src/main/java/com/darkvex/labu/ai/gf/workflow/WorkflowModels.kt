package com.darkvex.labu.ai.gf.workflow

import androidx.compose.runtime.Immutable

enum class WorkflowNodeState(val wireName: String) {
    IDLE("inactive"),
    ACTIVE("processing"),
    COMPLETED("finished"),
    ERROR("failed")
}

/**
 * 10 Sub-Agents (`01`..`10`) orchestrated by Agent 00 (Core).
 */
enum class AgentRole(
    val id: String,
    val code: String,
    val displayName: String,
    val isPermanent: Boolean,
    val defaultPrompt: String,
    val defaultTools: List<String>
) {
    TASK_ANALYZER(
        "agent_01", "01", "Task Analyzer", true,
        "Decompose user intents into prioritized sub-tasks and delegate strictly via Core Agent 00.",
        listOf("run_core_brain_task", "recall_memory")
    ),
    CODING_AGENT(
        "agent_02", "02", "Coding Agent", true,
        "Analyze, implement, debug, and store code artifacts inside /Labu_AI/Projects or Workspace.",
        listOf("mcp_fs_write", "mcp_fs_read", "mcp_fs_list")
    ),
    RESEARCH_AGENT(
        "agent_03", "03", "Research Agent", false,
        "Synthesize answers using memory, RAG chunks, and structured browser findings.",
        listOf("recall_memory", "browser_search", "browser_open")
    ),
    FILE_AGENT(
        "agent_04", "04", "File Agent", false,
        "Manage files strictly inside the approved /Labu_AI/ workspace.",
        listOf("mcp_fs_write", "mcp_fs_read", "mcp_fs_edit", "mcp_fs_rename", "mcp_fs_delete", "mcp_fs_move", "mcp_fs_search", "mcp_fs_list")
    ),
    BROWSER_AGENT(
        "agent_05", "05", "Browser Agent", false,
        "Open URLs, search the web, extract page content, and download files to /Labu_AI/Downloads.",
        listOf("browser_open", "browser_search", "browser_download", "mcp_http_get")
    ),
    AUTOMATION_AGENT(
        "agent_06", "06", "Automation Agent", false,
        "Execute safe Android device controls and system automations via MCP.",
        listOf("mcp_device_status", "mcp_device_control")
    ),
    TESTING_AGENT(
        "agent_07", "07", "Testing Agent", false,
        "Verify tools, APIs, browser connectivity, audio pipeline, and connector health.",
        listOf("verify_system_health", "mcp_device_status")
    ),
    DATA_AGENT(
        "agent_08", "08", "Data & Reports Agent", false,
        "Generate reports, summarize chat history, export logs, and handle Telegram dispatches.",
        listOf("generate_report", "export_chat_history", "send_telegram_update")
    ),
    MEMORY_AGENT(
        "agent_09", "09", "Memory Agent", false,
        "Maintain long-term, short-term, conversation, and project memories cleanly.",
        listOf("remember_user_fact", "recall_memory", "delete_memory")
    ),
    SECURITY_MCP_AGENT(
        "agent_10", "10", "Security & MCP Agent", false,
        "Audit permissions, sanitize inputs, manage MCP connectors, and guard /Labu_AI/.",
        listOf("mcp_list_tools", "verify_system_health")
    )
}

enum class ConnectorKind(val id: String, val displayName: String) {
    GEMINI_LIVE("conn_gemini_live", "Gemini Live"),
    NATIVE_AUDIO("conn_cpp_audio", "C++ Audio Engine"),
    MCP_CLIENT("conn_mcp_client", "MCP Client"),
    TELEGRAM_BOT("conn_telegram", "Telegram Bot"),
    CORE_STORAGE("conn_storage", "Unified Storage & RAG"),
    BROWSER_ENGINE("conn_browser", "Built-in Browser")
}

@Immutable
data class AgentStatusSnapshot(
    val role: AgentRole,
    val state: WorkflowNodeState = WorkflowNodeState.IDLE,
    val currentTaskId: String? = null,
    val progress: Float = 0f,
    val detail: String = "",
    val updatedAtMs: Long = 0L
)

@Immutable
data class ConnectorStatusSnapshot(
    val connector: ConnectorKind,
    val state: WorkflowNodeState = WorkflowNodeState.IDLE,
    val detail: String = "",
    val updatedAtMs: Long = 0L
)

@Immutable
data class DataTransferEvent(
    val id: Long,
    val channel: String,
    val direction: String,
    val bytes: Long,
    val state: WorkflowNodeState,
    val timestampMs: Long
)

@Immutable
data class WorkflowSnapshot(
    val agents: Map<AgentRole, AgentStatusSnapshot> = AgentRole.entries.associateWith {
        AgentStatusSnapshot(role = it)
    },
    val connectors: Map<ConnectorKind, ConnectorStatusSnapshot> = ConnectorKind.entries.associateWith {
        ConnectorStatusSnapshot(connector = it)
    },
    val activeTaskCount: Int = 0,
    val overallProgress: Float = 0f,
    val lastTransfer: DataTransferEvent? = null
)

sealed interface WorkflowEvent {
    val timestampMs: Long

    data class AgentChanged(
        val snapshot: AgentStatusSnapshot,
        override val timestampMs: Long = System.currentTimeMillis()
    ) : WorkflowEvent

    data class ConnectorChanged(
        val snapshot: ConnectorStatusSnapshot,
        override val timestampMs: Long = System.currentTimeMillis()
    ) : WorkflowEvent

    data class TaskProgressChanged(
        val taskId: String,
        val state: WorkflowNodeState,
        val progress: Float,
        override val timestampMs: Long = System.currentTimeMillis()
    ) : WorkflowEvent

    data class TransferRecorded(
        val event: DataTransferEvent,
        override val timestampMs: Long = event.timestampMs
    ) : WorkflowEvent
}
