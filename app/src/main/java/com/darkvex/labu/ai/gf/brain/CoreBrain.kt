package com.darkvex.labu.ai.gf.brain

import com.darkvex.labu.ai.gf.agents.AgentRegistry
import com.darkvex.labu.ai.gf.agents.AgentWorkRequest
import com.darkvex.labu.ai.gf.agents.AgentWorkResult
import com.darkvex.labu.ai.gf.agents.TaskPriority
import com.darkvex.labu.ai.gf.core.debug.DebugLogger
import com.darkvex.labu.ai.gf.core.debug.LogCategory
import com.darkvex.labu.ai.gf.core.security.InputSanitizer
import com.darkvex.labu.ai.gf.data.config.LabuConfigStore
import com.darkvex.labu.ai.gf.data.storage.LabuCoreDatabase
import com.darkvex.labu.ai.gf.nativebridge.LabuNativeAudio
import com.darkvex.labu.ai.gf.workflow.AgentRole
import com.darkvex.labu.ai.gf.workflow.WorkflowEventBus
import com.darkvex.labu.ai.gf.workflow.WorkflowNodeState
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.nio.charset.StandardCharsets
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

@Immutable
data class JarvisTaskRecord(
    val taskId: String,
    val intent: String,
    val priority: String,
    val status: String, // QUEUED | RUNNING | COMPLETED | FAILED | CANCELLED
    val assignedAgents: List<String> = emptyList(),
    val progress: Float = 0f,
    val resultSummary: String = "",
    val createdAtMs: Long = System.currentTimeMillis(),
    val completedAtMs: Long = 0L
)

@Immutable
data class AgentMessageRecord(
    val id: String,
    val fromAgent: String,
    val toAgent: String,
    val message: String,
    val timestampMs: Long = System.currentTimeMillis()
)

data class CoreBrainOutcome(
    val taskId: String,
    val ok: Boolean,
    val finalOutput: String
)

/**
 * Central Core Brain controlling every multi-agent task:
 * - Analyzes intent via permanent Agent 1 (Task Analyzer)
 * - Delegates across the 8-agent pool in parallel with semaphore throttling
 * - Deduplicates identical in-flight tasks via FNV-1a 64-bit fingerprinting
 * - Cancels outdated lower-priority / superseded tasks when newer instructions arrive
 * - Retries transient agent failures with backoff
 * - Merges outputs and hides internal planning/agent dialogue
 */
class CoreBrain(
    private val agentRegistry: AgentRegistry,
    private val database: LabuCoreDatabase,
    private val configStore: LabuConfigStore,
    private val workflowBus: WorkflowEventBus,
    private val logger: DebugLogger,
    private val scope: CoroutineScope
) {
    private data class ActiveExecution(
        val taskId: String,
        val epoch: Long,
        val priority: TaskPriority,
        val cancelOnSupersede: Boolean,
        val deferred: Deferred<CoreBrainOutcome>
    )

    private val epochCounter = AtomicLong(0L)
    private val activeByFingerprint = ConcurrentHashMap<Long, ActiveExecution>()
    private val activeById = ConcurrentHashMap<String, ActiveExecution>()

    private val sharedContext = ConcurrentHashMap<String, String>()
    private val queueLock = Any()
    private val _taskQueue = MutableStateFlow<List<JarvisTaskRecord>>(emptyList())
    val taskQueue: StateFlow<List<JarvisTaskRecord>> = _taskQueue.asStateFlow()

    private val _agentMessages = MutableStateFlow<List<AgentMessageRecord>>(emptyList())
    val agentMessages: StateFlow<List<AgentMessageRecord>> = _agentMessages.asStateFlow()

    fun setSharedContext(key: String, value: String) {
        if (key.isNotBlank()) sharedContext[key] = value.take(2048)
    }

    fun getSharedContextSnapshot(): Map<String, String> = HashMap(sharedContext)

    fun postAgentMessage(fromAgent: String, toAgent: String, message: String) {
        val rec = AgentMessageRecord(
            id = "msg_${UUID.randomUUID().toString().take(6)}",
            fromAgent = fromAgent,
            toAgent = toAgent,
            message = InputSanitizer.sanitizeText(message, 512)
        )
        synchronized(queueLock) {
            _agentMessages.value = (_agentMessages.value + rec).takeLast(40)
        }
        logger.d(LogCategory.AGENT, "JarvisBus", "$fromAgent -> $toAgent: ${rec.message.take(100)}")
    }

    private fun upsertQueueRecord(record: JarvisTaskRecord) {
        synchronized(queueLock) {
            val current = _taskQueue.value.toMutableList()
            val idx = current.indexOfFirst { it.taskId == record.taskId }
            if (idx >= 0) current[idx] = record else current.add(0, record)
            _taskQueue.value = current.take(30)
        }
    }

    suspend fun dispatchTask(
        rawIntent: String,
        parameters: Map<String, String> = emptyMap(),
        priority: TaskPriority = TaskPriority.NORMAL,
        supersedePrevious: Boolean = false
    ): CoreBrainOutcome {
        val cleanIntent = InputSanitizer.sanitizeText(rawIntent, 4096).trim()
        if (cleanIntent.isBlank()) {
            return CoreBrainOutcome("invalid", false, "No actionable request was provided.")
        }

        val fingerprint = computeFingerprint(cleanIntent, parameters)

        // Prevent duplicate work: reuse identical in-flight execution
        activeByFingerprint[fingerprint]?.let { existing ->
            if (existing.deferred.isActive) {
                return existing.deferred.await()
            }
        }

        val currentEpoch = epochCounter.incrementAndGet()
        if (supersedePrevious) {
            cancelOutdatedTasks(currentEpoch, priority)
        }

        val taskId = "task_${UUID.randomUUID().toString().take(8)}"
        val createdAt = System.currentTimeMillis()
        upsertQueueRecord(
            JarvisTaskRecord(
                taskId = taskId,
                intent = cleanIntent.take(160),
                priority = priority.name,
                status = "QUEUED",
                createdAtMs = createdAt
            )
        )

        logger.i(LogCategory.AGENT, "CoreBrain", "Dispatching task=$taskId intent='${cleanIntent.take(120)}' priority=$priority")
        val deferred = scope.async {
            executeOrchestrated(taskId, cleanIntent, parameters, priority, currentEpoch, createdAt)
        }

        val record = ActiveExecution(
            taskId = taskId,
            epoch = currentEpoch,
            priority = priority,
            cancelOnSupersede = priority != TaskPriority.CRITICAL,
            deferred = deferred
        )
        activeByFingerprint[fingerprint] = record
        activeById[taskId] = record

        return try {
            deferred.await()
        } finally {
            activeByFingerprint.remove(fingerprint, record)
            activeById.remove(taskId, record)
        }
    }

    fun cancelTask(taskId: String) {
        activeById[taskId]?.let { exec ->
            exec.deferred.cancel(CancellationException("Cancelled by newer instruction or toolCallCancellation"))
        }
    }

    fun cancelOutdatedTasks(beforeEpoch: Long = Long.MAX_VALUE, minPriority: TaskPriority = TaskPriority.NORMAL) {
        activeById.values.forEach { exec ->
            if (exec.epoch < beforeEpoch && exec.cancelOnSupersede && exec.priority.level <= minPriority.level) {
                exec.deferred.cancel(CancellationException("Superseded by newer instruction"))
            }
        }
    }

    private suspend fun executeOrchestrated(
        taskId: String,
        intent: String,
        parameters: Map<String, String>,
        priority: TaskPriority,
        epoch: Long,
        createdAt: Long
    ): CoreBrainOutcome {
        workflowBus.emitTaskProgress(taskId, WorkflowNodeState.ACTIVE, 0.1f)
        val req = AgentWorkRequest(taskId, intent, parameters, priority, epoch)

        return try {
            // Stage 1: Permanent Task Analyzer (Agent 1)
            val planResult = runAgentWithRetry(AgentRole.TASK_ANALYZER, req, maxRetries = 1)
            val delegateNames = planResult.data["delegates"]
                ?.split(",")
                ?.filter { it.isNotBlank() }
                .orEmpty()
            val selectedRoles = delegateNames
                .mapNotNull { name -> AgentRole.entries.firstOrNull { it.name == name } }
                .filter { configStore.isAgentEnabled(it) }
                .ifEmpty {
                    listOf(
                        if (configStore.isAgentEnabled(AgentRole.RESEARCH_AGENT)) {
                            AgentRole.RESEARCH_AGENT
                        } else {
                            AgentRole.CODING_AGENT
                        }
                    )
                }

            workflowBus.emitTaskProgress(taskId, WorkflowNodeState.ACTIVE, 0.35f)
            val customMatches = configStore.current.agentProfiles.filter { prof ->
                !prof.isBuiltIn && prof.enabled && (
                    intent.contains(prof.displayName, ignoreCase = true) ||
                        intent.contains(prof.uniqueRole, ignoreCase = true) ||
                        (prof.assignedTask.isNotBlank() && intent.contains(prof.assignedTask.take(12), ignoreCase = true))
                    )
            }
            val assignedNames = selectedRoles.map { "${it.code} ${it.displayName}" } + customMatches.map { "${it.code} ${it.displayName}" }
            upsertQueueRecord(
                JarvisTaskRecord(
                    taskId = taskId,
                    intent = intent.take(160),
                    priority = priority.name,
                    status = "RUNNING",
                    assignedAgents = assignedNames,
                    progress = 0.35f,
                    createdAtMs = createdAt
                )
            )
            postAgentMessage("Agent 00 (Jarvis)", assignedNames.joinToString(","), "Delegating: ${intent.take(90)}")

            // Stage 2: Parallel execution across selected permanent/dynamic/custom agents
            val concurrency = configStore.current.maxParallelAgents.coerceIn(1, 8)
            val semaphore = Semaphore(concurrency)

            val results: List<AgentWorkResult> = supervisorScope {
                val builtInDeferreds = selectedRoles.map { role ->
                    async {
                        semaphore.withPermit {
                            runAgentWithRetry(role, req, maxRetries = 2)
                        }
                    }
                }
                val customDeferreds = customMatches.map { prof ->
                    async {
                        semaphore.withPermit {
                            agentRegistry.executeCustomAgent(prof, req)
                        }
                    }
                }
                (builtInDeferreds + customDeferreds).awaitAll()
            }

            // Stage 3: Merge clean final output (hide internal planning & agent names)
            val successfulOutputs = results.filter { it.ok && it.summary.isNotBlank() }
            val failedOutputs = results.filter { !it.ok && it.summary.isNotBlank() }

            val merged = when {
                successfulOutputs.isNotEmpty() -> successfulOutputs.joinToString(" ") { it.summary.trim() }
                failedOutputs.isNotEmpty() -> failedOutputs.joinToString(" ") { it.summary.trim() }
                else -> "Completed."
            }

            val allOk = results.any { it.ok }
            sharedContext["last_task_summary"] = merged.take(500)
            upsertQueueRecord(
                JarvisTaskRecord(
                    taskId = taskId,
                    intent = intent.take(160),
                    priority = priority.name,
                    status = if (allOk) "COMPLETED" else "FAILED",
                    assignedAgents = assignedNames,
                    progress = 1f,
                    resultSummary = merged.take(240),
                    createdAtMs = createdAt,
                    completedAtMs = System.currentTimeMillis()
                )
            )
            postAgentMessage(assignedNames.firstOrNull() ?: "Workers", "Agent 00 (Jarvis)", merged.take(100))
            workflowBus.emitTaskProgress(
                taskId,
                if (allOk) WorkflowNodeState.COMPLETED else WorkflowNodeState.ERROR,
                1f
            )
            database.recordTaskHistory(
                taskId = taskId,
                intent = intent.take(240),
                status = if (allOk) "COMPLETED" else "FAILED",
                resultSummary = merged.take(500),
                createdAt = createdAt
            )
            CoreBrainOutcome(taskId, allOk, merged)
        } catch (ce: CancellationException) {
            upsertQueueRecord(
                JarvisTaskRecord(
                    taskId = taskId,
                    intent = intent.take(160),
                    priority = priority.name,
                    status = "CANCELLED",
                    progress = 0f,
                    createdAtMs = createdAt,
                    completedAtMs = System.currentTimeMillis()
                )
            )
            workflowBus.emitTaskProgress(taskId, WorkflowNodeState.IDLE, 0f)
            throw ce
        } catch (t: Throwable) {
            upsertQueueRecord(
                JarvisTaskRecord(
                    taskId = taskId,
                    intent = intent.take(160),
                    priority = priority.name,
                    status = "FAILED",
                    progress = 1f,
                    resultSummary = t.message ?: "Interrupted",
                    createdAtMs = createdAt,
                    completedAtMs = System.currentTimeMillis()
                )
            )
            workflowBus.emitTaskProgress(taskId, WorkflowNodeState.ERROR, 1f)
            CoreBrainOutcome(taskId, false, t.message ?: "Task execution interrupted.")
        }
    }

    private suspend fun runAgentWithRetry(
        role: AgentRole,
        request: AgentWorkRequest,
        maxRetries: Int
    ): AgentWorkResult {
        val agent = agentRegistry.resolveAgent(role)
        val started = System.currentTimeMillis()
        workflowBus.updateAgent(role, WorkflowNodeState.ACTIVE, request.taskId, 0.25f, "Working")
        logger.d(LogCategory.AGENT, "Agent.${role.code}", "Started ${role.displayName} for ${request.taskId}")

        var attempt = 0
        var lastError: String? = null
        while (attempt <= maxRetries) {
            try {
                val res = agent.execute(request)
                if (res.ok || attempt == maxRetries) {
                    val dur = System.currentTimeMillis() - started
                    logger.i(
                        LogCategory.AGENT,
                        "Agent.${role.code}",
                        "Finished ok=${res.ok}: ${res.summary.take(160)}",
                        durationMs = dur
                    )
                    // Immediately return connector/sub-agent to idle so only active connectors animate
                    workflowBus.updateAgent(
                        role = role,
                        state = if (res.ok) WorkflowNodeState.IDLE else WorkflowNodeState.ERROR,
                        taskId = if (res.ok) null else request.taskId,
                        progress = if (res.ok) 0f else 1f,
                        detail = res.summary.take(80)
                    )
                    return res
                }
                lastError = res.summary
            } catch (ce: CancellationException) {
                workflowBus.updateAgent(role, WorkflowNodeState.IDLE, null, 0f, "Cancelled")
                throw ce
            } catch (t: Throwable) {
                lastError = t.message ?: "Agent error"
                logger.w(LogCategory.AGENT, "Agent.${role.code}", "Attempt $attempt failed: $lastError", throwable = t)
            }
            attempt++
            delay(150L * attempt)
        }

        workflowBus.updateAgent(role, WorkflowNodeState.ERROR, request.taskId, 1f, lastError ?: "Failed")
        return AgentWorkResult(role, false, lastError ?: "Failed")
    }

    private fun computeFingerprint(intent: String, parameters: Map<String, String>): Long {
        val canonical = buildString {
            append(intent.lowercase())
            parameters.toSortedMap().forEach { (k, v) ->
                append('|').append(k).append('=').append(v)
            }
        }
        return LabuNativeAudio.computeHash64(canonical.toByteArray(StandardCharsets.UTF_8))
    }
}
