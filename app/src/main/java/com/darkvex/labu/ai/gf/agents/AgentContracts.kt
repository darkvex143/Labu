package com.darkvex.labu.ai.gf.agents

import com.darkvex.labu.ai.gf.workflow.AgentRole

enum class TaskPriority(val level: Int) {
    LOW(0),
    NORMAL(1),
    HIGH(2),
    CRITICAL(3)
}

data class AgentWorkRequest(
    val taskId: String,
    val intent: String,
    val parameters: Map<String, String> = emptyMap(),
    val priority: TaskPriority = TaskPriority.NORMAL,
    val epoch: Long
)

data class AgentWorkResult(
    val role: AgentRole,
    val ok: Boolean,
    val summary: String,
    val data: Map<String, String> = emptyMap()
)

interface LabuAgent {
    val role: AgentRole
    val isPermanent: Boolean get() = role.isPermanent
    suspend fun execute(request: AgentWorkRequest): AgentWorkResult
}
