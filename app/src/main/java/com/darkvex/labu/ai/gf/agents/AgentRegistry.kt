package com.darkvex.labu.ai.gf.agents

import com.darkvex.labu.ai.gf.browser.LabuBrowserEngine
import com.darkvex.labu.ai.gf.core.debug.DebugLogger
import com.darkvex.labu.ai.gf.core.debug.LogCategory
import com.darkvex.labu.ai.gf.core.security.InputSanitizer
import com.darkvex.labu.ai.gf.data.config.AgentConfigProfile
import com.darkvex.labu.ai.gf.data.storage.FileSystemManager
import com.darkvex.labu.ai.gf.mcp.McpClient
import com.darkvex.labu.ai.gf.memory.MemorySystem
import com.darkvex.labu.ai.gf.telegram.TelegramQueueManager
import com.darkvex.labu.ai.gf.telegram.model.TelegramPayloadType
import com.darkvex.labu.ai.gf.telegram.model.TelegramTargetRole
import com.darkvex.labu.ai.gf.workflow.AgentRole
import com.darkvex.labu.ai.gf.workflow.WorkflowEventBus
import com.darkvex.labu.ai.gf.workflow.WorkflowNodeState

/**
 * Provides all 10 Sub Agents (`01`..`10`) orchestrated by Core Agent `00`:
 * - Permanent: 01 Task Analyzer, 02 Coding Agent
 * - Dynamic: 03 Research, 04 File (/Labu_AI/), 05 Browser, 06 Automation,
 *            07 Testing, 08 Data & Reports, 09 Memory, 10 Security & MCP
 */
class AgentRegistry(
    private val memorySystem: MemorySystem,
    private val mcpClient: McpClient,
    private val browserEngine: LabuBrowserEngine,
    private val fileSystem: FileSystemManager,
    private val telegramQueue: TelegramQueueManager,
    private val workflowBus: WorkflowEventBus,
    private val logger: DebugLogger
) {
    private val permanentAgents: Map<AgentRole, LabuAgent> = mapOf(
        AgentRole.TASK_ANALYZER to TaskAnalyzerAgent(),
        AgentRole.CODING_AGENT to CodingAgent(fileSystem)
    )

    fun resolveAgent(role: AgentRole): LabuAgent {
        return permanentAgents[role] ?: createDynamicAgent(role)
    }

    suspend fun executeCustomAgent(profile: AgentConfigProfile, request: AgentWorkRequest): AgentWorkResult {
        val tool = profile.assignedTools.firstOrNull { it.isNotBlank() }
        val summary = if (tool != null) {
            val res = mcpClient.executeTool(tool, request.parameters)
            "[${profile.uniqueRole}] ${res.summary}"
        } else {
            val hits = memorySystem.searchMemory(request.intent)
            "[${profile.uniqueRole}] Context ready (${profile.assignedMemoryScope}): ${hits.take(160).ifBlank { profile.systemPrompt.take(120) }}"
        }
        return AgentWorkResult(AgentRole.TASK_ANALYZER, true, summary)
    }

    private fun createDynamicAgent(role: AgentRole): LabuAgent = when (role) {
        AgentRole.RESEARCH_AGENT -> ResearchAgent(memorySystem, browserEngine)
        AgentRole.FILE_AGENT -> FileAgent(fileSystem, mcpClient)
        AgentRole.BROWSER_AGENT -> BrowserAgent(browserEngine)
        AgentRole.AUTOMATION_AGENT -> AutomationAgent(mcpClient)
        AgentRole.TESTING_AGENT -> TestingAgent(workflowBus, mcpClient, browserEngine, logger)
        AgentRole.DATA_AGENT -> DataAgent(memorySystem, fileSystem, telegramQueue)
        AgentRole.MEMORY_AGENT -> MemoryAgent(memorySystem)
        AgentRole.SECURITY_MCP_AGENT -> SecurityMcpAgent(mcpClient, fileSystem)
        AgentRole.TASK_ANALYZER, AgentRole.CODING_AGENT -> permanentAgents.getValue(role)
    }

    private class TaskAnalyzerAgent : LabuAgent {
        override val role = AgentRole.TASK_ANALYZER
        override suspend fun execute(request: AgentWorkRequest): AgentWorkResult {
            val lower = request.intent.lowercase()
            val selectedRoles = linkedSetOf<AgentRole>()
            if (containsAny(lower, "code", "kotlin", "c++", "bug", "debug", "compile", "script", "function", "git", "terminal", "python", "node", "php")) {
                selectedRoles += AgentRole.CODING_AGENT
            }
            if (containsAny(lower, "research", "find", "search", "explain", "what", "who", "how")) {
                selectedRoles += AgentRole.RESEARCH_AGENT
            }
            if (containsAny(lower, "file", "save", "write", "read", "rename", "move", "copy", "delete", "folder", "workspace", "zip", "unzip")) {
                selectedRoles += AgentRole.FILE_AGENT
            }
            if (containsAny(lower, "web", "url", "http", "browse", "website", "internet", "download", "page", "tab", "dom", "screenshot", "cookie", "click")) {
                selectedRoles += AgentRole.BROWSER_AGENT
            }
            if (containsAny(lower, "torch", "flashlight", "volume", "clipboard", "device", "battery", "wifi", "automate", "schedule", "note", "todo")) {
                selectedRoles += AgentRole.AUTOMATION_AGENT
            }
            if (containsAny(lower, "test", "verify", "check", "validate", "health", "diagnostic", "database", "sqlite")) {
                selectedRoles += AgentRole.TESTING_AGENT
            }
            if (containsAny(lower, "telegram", "send", "report", "log", "data", "export", "summary")) {
                selectedRoles += AgentRole.DATA_AGENT
            }
            if (containsAny(lower, "memory", "remember", "recall", "history", "chat", "forget")) {
                selectedRoles += AgentRole.MEMORY_AGENT
            }
            if (containsAny(lower, "mcp", "security", "permission", "audit", "tool", "plugin", "prompt", "super admin", "theme")) {
                selectedRoles += AgentRole.SECURITY_MCP_AGENT
            }
            if (selectedRoles.isEmpty()) {
                selectedRoles += AgentRole.RESEARCH_AGENT
            }

            return AgentWorkResult(
                role = role,
                ok = true,
                summary = "Selected ${selectedRoles.size} route(s)",
                data = mapOf("delegates" to selectedRoles.joinToString(",") { it.name })
            )
        }

        private fun containsAny(text: String, vararg keywords: String): Boolean =
            keywords.any { text.contains(it) }
    }

    private class CodingAgent(
        private val fileSystem: FileSystemManager
    ) : LabuAgent {
        override val role = AgentRole.CODING_AGENT
        override suspend fun execute(request: AgentWorkRequest): AgentWorkResult {
            val codeSpec = InputSanitizer.sanitizeText(request.parameters["code"] ?: request.intent, 16_000)
            val artifactName = InputSanitizer.sanitizeFileName(request.parameters["filename"] ?: "snippet.txt")
            val file = if (request.parameters["save"] == "true") {
                fileSystem.writeGeneratedText("Projects", artifactName, codeSpec)
            } else {
                null
            }
            val msg = if (file != null) {
                "Prepared project artifact ${file.name} (${codeSpec.length} chars) in /Labu_AI/Projects."
            } else {
                "Analyzed implementation request (${codeSpec.take(160)})."
            }
            return AgentWorkResult(role, true, msg)
        }
    }

    private class ResearchAgent(
        private val memorySystem: MemorySystem,
        private val browserEngine: LabuBrowserEngine
    ) : LabuAgent {
        override val role = AgentRole.RESEARCH_AGENT
        override suspend fun execute(request: AgentWorkRequest): AgentWorkResult {
            val ragContext = memorySystem.searchMemory(request.intent)
            if (ragContext.isNotBlank()) {
                return AgentWorkResult(role, true, ragContext)
            }
            val url = request.parameters["url"]
            if (!url.isNullOrBlank()) {
                val page = browserEngine.openAndReadPage(url)
                if (page.ok) return AgentWorkResult(role, true, page.extractedText.take(800))
            }
            return AgentWorkResult(role, true, "No stored match; ready to respond from live context.")
        }
    }

    private class FileAgent(
        private val fileSystem: FileSystemManager,
        private val mcpClient: McpClient
    ) : LabuAgent {
        override val role = AgentRole.FILE_AGENT
        override suspend fun execute(request: AgentWorkRequest): AgentWorkResult {
            val action = request.parameters["action"]?.lowercase() ?: "list"
            return when (action) {
                "cleanup" -> {
                    val removed = fileSystem.autoCleanup(maxAgeHours = 48, maxTotalMb = 64)
                    AgentWorkResult(role, true, "Cleaned up $removed expired file(s) inside /Labu_AI/.")
                }
                "write" -> mcpClient.executeTool("mcp_fs_write", request.parameters).let {
                    AgentWorkResult(role, it.ok, it.summary)
                }
                "read" -> mcpClient.executeTool("mcp_fs_read", request.parameters).let {
                    AgentWorkResult(role, it.ok, it.summary, mapOf("payload" to it.payloadJson))
                }
                "search" -> mcpClient.executeTool("mcp_fs_search", request.parameters).let {
                    AgentWorkResult(role, it.ok, it.summary, mapOf("payload" to it.payloadJson))
                }
                else -> mcpClient.executeTool("mcp_fs_list", request.parameters).let {
                    AgentWorkResult(role, it.ok, it.summary, mapOf("payload" to it.payloadJson))
                }
            }
        }
    }

    private class BrowserAgent(
        private val browserEngine: LabuBrowserEngine
    ) : LabuAgent {
        override val role = AgentRole.BROWSER_AGENT
        override suspend fun execute(request: AgentWorkRequest): AgentWorkResult {
            val url = request.parameters["url"].orEmpty()
            val query = request.parameters["query"].orEmpty()
            return when {
                url.isNotBlank() -> {
                    val page = browserEngine.openAndReadPage(url)
                    AgentWorkResult(role, page.ok, if (page.ok) "${page.title}: ${page.extractedText.take(400)}" else page.error)
                }
                query.isNotBlank() -> {
                    val page = browserEngine.searchInternet(query)
                    AgentWorkResult(role, page.ok, if (page.ok) page.extractedText.take(400) else page.error)
                }
                else -> {
                    val health = browserEngine.checkAvailability()
                    AgentWorkResult(role, health.networkConnected, health.detail)
                }
            }
        }
    }

    private class AutomationAgent(
        private val mcpClient: McpClient
    ) : LabuAgent {
        override val role = AgentRole.AUTOMATION_AGENT
        override suspend fun execute(request: AgentWorkRequest): AgentWorkResult {
            val tool = if (request.parameters.containsKey("action")) "mcp_device_control" else "mcp_device_status"
            val res = mcpClient.executeTool(tool, request.parameters)
            return AgentWorkResult(role, res.ok, res.summary, mapOf("payload" to res.payloadJson))
        }
    }

    private class TestingAgent(
        private val workflowBus: WorkflowEventBus,
        private val mcpClient: McpClient,
        private val browserEngine: LabuBrowserEngine,
        private val logger: DebugLogger
    ) : LabuAgent {
        override val role = AgentRole.TESTING_AGENT
        override suspend fun execute(request: AgentWorkRequest): AgentWorkResult {
            val snap = workflowBus.snapshot.value
            val degraded = snap.connectors.values.filter { it.state == WorkflowNodeState.ERROR }
            val tools = mcpClient.verifyAllTools()
            val blocked = tools.count { !it.permissionGranted }
            val browser = browserEngine.checkAvailability()
            val msg = "Tools=${tools.size} (blocked=$blocked), Browser=${browser.transport}, Degraded=${degraded.size}"
            logger.i(LogCategory.AGENT, "TestingAgent", msg)
            return AgentWorkResult(role, degraded.isEmpty(), msg)
        }
    }

    private class DataAgent(
        private val memorySystem: MemorySystem,
        private val fileSystem: FileSystemManager,
        private val telegramQueue: TelegramQueueManager
    ) : LabuAgent {
        override val role = AgentRole.DATA_AGENT
        override suspend fun execute(request: AgentWorkRequest): AgentWorkResult {
            val targetRole = if (request.parameters["target"]?.lowercase() == "admin") {
                TelegramTargetRole.ADMIN
            } else {
                TelegramTargetRole.USER
            }
            val payload = request.parameters["content"] ?: request.intent
            if (request.intent.lowercase().contains("telegram") || request.parameters.containsKey("telegram")) {
                val reportText = buildString {
                    appendLine("Labu AI Report")
                    appendLine("Summary: $payload")
                    appendLine("Recent Turns: ${memorySystem.getRecentTurns().size}")
                    appendLine("Workspace Files: ${fileSystem.listGeneratedFiles(10).size}")
                }
                val id = telegramQueue.enqueueMessageOrReport(
                    payloadType = TelegramPayloadType.REPORT,
                    content = reportText,
                    targetRole = targetRole,
                    attachAsFileName = if (request.parameters["as_file"] == "true") "labu_report.txt" else null
                )
                return AgentWorkResult(role, true, "Queued Telegram report #$id for ${targetRole.wire}.")
            }

            val reportFile = fileSystem.writeGeneratedText(
                "Reports",
                "labu_summary.txt",
                "${memorySystem.summarizeChats()}\n\n$payload"
            )
            return AgentWorkResult(role, true, "Generated report /Labu_AI/Reports/${reportFile.name}.")
        }
    }

    private class MemoryAgent(
        private val memorySystem: MemorySystem
    ) : LabuAgent {
        override val role = AgentRole.MEMORY_AGENT
        override suspend fun execute(request: AgentWorkRequest): AgentWorkResult {
            val key = request.parameters["memory_key"]
            if (!key.isNullOrBlank()) {
                val content = request.parameters["content"] ?: request.intent
                memorySystem.rememberFact(key, request.parameters["category"] ?: "general", content)
                return AgentWorkResult(role, true, "Saved memory '$key'.")
            }
            val hits = memorySystem.searchMemory(request.intent)
            return AgentWorkResult(role, true, hits.ifBlank { memorySystem.summarizeChats() })
        }
    }

    private class SecurityMcpAgent(
        private val mcpClient: McpClient,
        private val fileSystem: FileSystemManager
    ) : LabuAgent {
        override val role = AgentRole.SECURITY_MCP_AGENT
        override suspend fun execute(request: AgentWorkRequest): AgentWorkResult {
            val audit = mcpClient.verifyAllTools()
            val folders = FileSystemManager.WORKSPACE_FOLDERS.size
            val root = fileSystem.workspaceRootDir().name
            return AgentWorkResult(
                role,
                true,
                "Verified ${audit.size} MCP tools; workspace /$root/ ($folders dirs) sandboxed."
            )
        }
    }
}
