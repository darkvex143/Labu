package com.darkvex.labu.ai.gf.mcp

import androidx.compose.runtime.Immutable

enum class BuiltInMcpServer(
    val id: String,
    val displayName: String,
    val category: String,
    val description: String,
    val transport: String = "LOCAL"
) {
    BROWSER_MCP("mcp_srv_browser", "Browser MCP", "Web & DOM", "Multi-tab WebView automation, JS eval, DOM, cookies, screenshots, console & network."),
    FILE_MCP("mcp_srv_file", "File MCP", "Storage", "Sandboxed /Labu_AI/ read, write, edit, rename, move, delete, copy, search, ZIP."),
    TERMINAL_MCP("mcp_srv_terminal", "Terminal MCP", "Runtime", "Hybrid command runner via Termux/Local Bridge & safe JVM telemetry."),
    ANDROID_MCP("mcp_srv_android", "Android MCP", "Device", "Battery, network, flashlight, volume, clipboard, share sheet, alarms, intents."),
    NOTES_MCP("mcp_srv_notes", "Notes MCP", "Productivity", "SQLite-backed Notes & Todo CRUD manager."),
    DATABASE_MCP("mcp_srv_database", "Database MCP", "SQLite", "Safe table/schema & row-count inspection for labu_core.db."),
    PLUGIN_MCP("mcp_srv_plugin", "Plugin MCP", "Extensibility", "Install, toggle, remove & Hot Reload Tool/MCP/Agent/Theme/Automation/Skill plugins."),
    THEME_MCP("mcp_srv_theme", "Theme MCP", "Appearance", "Switch solid zero-lag theme presets & connector colors."),
    GIT_MCP("mcp_srv_git", "Git MCP", "VCS", "Inspect .git metadata inside /Labu_AI/ or run clone/commit/push/pull via Hybrid Bridge."),
    NETWORK_MCP("mcp_srv_network", "Network MCP", "HTTP & API", "Sanitized HTTP GET/POST API tester, queue & health diagnostics."),
    AUTOMATION_MCP("mcp_srv_automation", "Automation MCP", "Workflows", "Manage scheduled triggers, file watch rules & workflow automation."),
    VOICE_MCP("mcp_srv_voice", "Voice MCP", "Audio", "Control mic mute, barge-in, DSP gate, TTS fallback & wake-word toggle."),
    MEMORY_MCP("mcp_srv_memory", "Memory MCP", "Knowledge", "Manage Short, Long, Project, User, Agent, Conversation memories & RAG search."),
    IMAGE_MCP("mcp_srv_image", "Image MCP", "Vision & Media", "Download, upload, analyze & capture images inside /Labu_AI/Images.")
}

@Immutable
data class McpServerOverview(
    val id: String,
    val name: String,
    val transport: String,
    val builtIn: Boolean,
    val enabled: Boolean,
    val toolCount: Int,
    val description: String,
    val endpointOrCommand: String = "built-in"
)
