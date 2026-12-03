package com.darkvex.labu.ai.gf.telegram

import com.darkvex.labu.ai.gf.data.config.LabuConfigStore
import com.darkvex.labu.ai.gf.data.storage.FileSystemManager
import com.darkvex.labu.ai.gf.data.storage.LabuCoreDatabase
import com.darkvex.labu.ai.gf.telegram.model.TelegramPayloadType
import com.darkvex.labu.ai.gf.telegram.model.TelegramQueueStatus
import com.darkvex.labu.ai.gf.telegram.model.TelegramTargetRole
import com.darkvex.labu.ai.gf.workflow.ConnectorKind
import com.darkvex.labu.ai.gf.workflow.WorkflowEventBus
import com.darkvex.labu.ai.gf.workflow.WorkflowNodeState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.math.min

/**
 * Persistent background Telegram queue with exponential-backoff retries.
 */
class TelegramQueueManager(
    private val database: LabuCoreDatabase,
    private val configStore: LabuConfigStore,
    private val fileSystem: FileSystemManager,
    private val client: TelegramClient,
    private val workflowBus: WorkflowEventBus,
    private val scope: CoroutineScope
) {
    private val _status = MutableStateFlow(TelegramQueueStatus())
    val status: StateFlow<TelegramQueueStatus> = _status.asStateFlow()

    private val _connectionStatus = MutableStateFlow(
        if (configStore.current.telegramConnected && configStore.getDecryptedTelegramBotToken().isNotBlank()) {
            "Connected"
        } else {
            "Disconnected"
        }
    )
    val connectionStatus: StateFlow<String> = _connectionStatus.asStateFlow()

    private var workerJob: Job? = null
    private val wakeChannel = Channel<Unit>(Channel.CONFLATED)

    fun startWorker() {
        if (!configStore.current.telegramConnected) {
            _connectionStatus.value = "Disconnected"
            return
        }
        if (workerJob?.isActive == true) return
        workerJob = scope.launch {
            while (isActive) {
                if (configStore.current.telegramConnected) {
                    processPendingQueue()
                }
                val pending = database.countPendingTelegramItems()
                if (pending > 0 && configStore.current.telegramConnected) {
                    withTimeoutOrNull(15_000L) { wakeChannel.receive() }
                } else {
                    wakeChannel.receive() // Zero CPU/battery polling when queue is idle
                }
            }
        }
    }

    suspend fun testConnection(): Result<String> {
        _connectionStatus.value = "Testing..."
        val token = configStore.getDecryptedTelegramBotToken()
        val res = client.testConnection(token)
        _connectionStatus.value = res.fold(
            onSuccess = {
                workflowBus.updateConnector(ConnectorKind.TELEGRAM_BOT, WorkflowNodeState.COMPLETED, "Verified")
                "Connected"
            },
            onFailure = { err ->
                workflowBus.updateConnector(ConnectorKind.TELEGRAM_BOT, WorkflowNodeState.ERROR, err.message ?: "Error")
                "Error: ${err.message}"
            }
        )
        return res
    }

    suspend fun reconnect() {
        configStore.setTelegramConnected(true)
        _connectionStatus.value = "Reconnecting..."
        startWorker()
        testConnection()
    }

    suspend fun disconnect() {
        configStore.setTelegramConnected(false)
        stopWorker()
        _connectionStatus.value = "Disconnected"
        workflowBus.updateConnector(ConnectorKind.TELEGRAM_BOT, WorkflowNodeState.IDLE, "Disconnected")
    }

    fun stopWorker() {
        workerJob?.cancel()
        workerJob = null
    }

    suspend fun enqueueMessageOrReport(
        payloadType: TelegramPayloadType,
        content: String,
        targetRole: TelegramTargetRole,
        attachAsFileName: String? = null
    ): Long {
        val filePath = if (!attachAsFileName.isNullOrBlank()) {
            fileSystem.writeGeneratedText("Exports", attachAsFileName, content).absolutePath
        } else {
            ""
        }
        val id = database.enqueueTelegramItem(
            payloadType = payloadType.wire,
            filePath = filePath,
            caption = if (filePath.isNotBlank()) "Labu AI ${payloadType.wire}" else content,
            targetRole = targetRole.wire
        )
        refreshPendingCount("Queued #${id}")
        wakeChannel.trySend(Unit)
        return id
    }

    suspend fun enqueueFile(
        payloadType: TelegramPayloadType,
        file: File,
        caption: String,
        targetRole: TelegramTargetRole
    ): Long {
        val id = database.enqueueTelegramItem(
            payloadType = payloadType.wire,
            filePath = file.absolutePath,
            caption = caption,
            targetRole = targetRole.wire
        )
        refreshPendingCount("Queued file #${id}")
        wakeChannel.trySend(Unit)
        return id
    }

    suspend fun processPendingQueue() {
        val dueItems = database.fetchDueTelegramItems()
        if (dueItems.isEmpty()) {
            refreshPendingCount(null)
            return
        }

        val botToken = configStore.getDecryptedTelegramBotToken()
        val cfg = configStore.current
        if (botToken.isBlank()) {
            workflowBus.updateConnector(ConnectorKind.TELEGRAM_BOT, WorkflowNodeState.IDLE, "Bot token unset")
            refreshPendingCount("Waiting for Bot Token")
            return
        }

        workflowBus.updateConnector(ConnectorKind.TELEGRAM_BOT, WorkflowNodeState.ACTIVE, "Sending ${dueItems.size} item(s)")

        for (item in dueItems) {
            val chatId = when (item.targetRole) {
                TelegramTargetRole.ADMIN.wire -> cfg.telegramAdminChatId.ifBlank { cfg.telegramUserChatId }
                else -> cfg.telegramUserChatId.ifBlank { cfg.telegramAdminChatId }
            }
            val type = TelegramPayloadType.entries.firstOrNull { it.wire == item.payloadType } ?: TelegramPayloadType.MESSAGE
            val file = item.filePath.takeIf { it.isNotBlank() }?.let(::File)

            val result = client.dispatch(botToken, chatId, type, item.caption, file)
            if (result.isSuccess) {
                database.updateTelegramItemStatus(item.id, "SENT", item.retryCount, 0L)
                workflowBus.recordTransfer(
                    channel = "telegram:${item.targetRole}",
                    direction = "OUT",
                    bytes = file?.length() ?: item.caption.length.toLong(),
                    state = WorkflowNodeState.COMPLETED
                )
                refreshPendingCount("Sent #${item.id}")
            } else {
                val nextRetry = item.retryCount + 1
                if (nextRetry >= MAX_RETRIES) {
                    database.updateTelegramItemStatus(item.id, "FAILED", nextRetry, Long.MAX_VALUE)
                    workflowBus.updateConnector(
                        ConnectorKind.TELEGRAM_BOT,
                        WorkflowNodeState.ERROR,
                        result.exceptionOrNull()?.message ?: "Delivery failed"
                    )
                    refreshPendingCount("Failed #${item.id}")
                } else {
                    val backoffMs = min(300_000L, 5_000L * (1L shl min(nextRetry, 6)))
                    database.updateTelegramItemStatus(
                        item.id,
                        "PENDING",
                        nextRetry,
                        System.currentTimeMillis() + backoffMs
                    )
                    refreshPendingCount("Retry #$nextRetry scheduled")
                }
            }
        }

        val remaining = database.countPendingTelegramItems()
        if (remaining == 0) {
            workflowBus.updateConnector(ConnectorKind.TELEGRAM_BOT, WorkflowNodeState.COMPLETED, "Queue clear")
        }
    }

    private suspend fun refreshPendingCount(note: String?) {
        val pending = database.countPendingTelegramItems()
        _status.value = TelegramQueueStatus(
            pendingCount = pending,
            lastResult = note ?: _status.value.lastResult
        )
    }

    companion object {
        private const val MAX_RETRIES = 6
    }
}
