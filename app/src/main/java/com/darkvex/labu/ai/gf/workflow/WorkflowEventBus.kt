package com.darkvex.labu.ai.gf.workflow

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicLong

/**
 * Real-time backend status publisher for agents, connectors, task progress, and data transfers.
 */
class WorkflowEventBus {

    private val transferSeq = AtomicLong(0L)
    private val _snapshot = MutableStateFlow(WorkflowSnapshot())
    val snapshot: StateFlow<WorkflowSnapshot> = _snapshot.asStateFlow()

    private val _events = MutableSharedFlow<WorkflowEvent>(
        replay = 0,
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val events: SharedFlow<WorkflowEvent> = _events.asSharedFlow()

    fun updateAgent(
        role: AgentRole,
        state: WorkflowNodeState,
        taskId: String? = null,
        progress: Float = 0f,
        detail: String = ""
    ) {
        val now = System.currentTimeMillis()
        val status = AgentStatusSnapshot(
            role = role,
            state = state,
            currentTaskId = taskId,
            progress = progress.coerceIn(0f, 1f),
            detail = detail,
            updatedAtMs = now
        )
        _snapshot.update { current ->
            val nextAgents = current.agents.toMutableMap().apply { put(role, status) }
            val activeAgents = nextAgents.values.filter { it.state == WorkflowNodeState.ACTIVE }
            val avgProgress = if (activeAgents.isEmpty()) {
                if (nextAgents.values.any { it.state == WorkflowNodeState.COMPLETED }) 1f else 0f
            } else {
                activeAgents.map { it.progress }.average().toFloat()
            }
            current.copy(
                agents = nextAgents,
                activeTaskCount = activeAgents.size,
                overallProgress = avgProgress
            )
        }
        _events.tryEmit(WorkflowEvent.AgentChanged(status, now))
    }

    fun updateConnector(
        connector: ConnectorKind,
        state: WorkflowNodeState,
        detail: String = ""
    ) {
        val now = System.currentTimeMillis()
        val status = ConnectorStatusSnapshot(
            connector = connector,
            state = state,
            detail = detail,
            updatedAtMs = now
        )
        _snapshot.update { current ->
            val next = current.connectors.toMutableMap().apply { put(connector, status) }
            current.copy(connectors = next)
        }
        _events.tryEmit(WorkflowEvent.ConnectorChanged(status, now))
    }

    fun emitTaskProgress(taskId: String, state: WorkflowNodeState, progress: Float) {
        _events.tryEmit(
            WorkflowEvent.TaskProgressChanged(
                taskId = taskId,
                state = state,
                progress = progress.coerceIn(0f, 1f)
            )
        )
    }

    fun recordTransfer(
        channel: String,
        direction: String,
        bytes: Long,
        state: WorkflowNodeState
    ) {
        val event = DataTransferEvent(
            id = transferSeq.incrementAndGet(),
            channel = channel,
            direction = direction,
            bytes = bytes,
            state = state,
            timestampMs = System.currentTimeMillis()
        )
        _snapshot.update { it.copy(lastTransfer = event) }
        _events.tryEmit(WorkflowEvent.TransferRecorded(event))
    }
}
