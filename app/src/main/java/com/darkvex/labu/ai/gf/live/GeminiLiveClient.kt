package com.darkvex.labu.ai.gf.live

import com.darkvex.labu.ai.gf.core.debug.DebugLogger
import com.darkvex.labu.ai.gf.core.debug.LogCategory
import com.darkvex.labu.ai.gf.live.protocol.GeminiLiveProtocol
import com.darkvex.labu.ai.gf.live.protocol.LiveServerEvent
import com.darkvex.labu.ai.gf.tools.ToolResponseSpec
import com.darkvex.labu.ai.gf.workflow.ConnectorKind
import com.darkvex.labu.ai.gf.workflow.WorkflowEventBus
import com.darkvex.labu.ai.gf.workflow.WorkflowNodeState
import kotlinx.serialization.json.JsonArray
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Low-latency OkHttp WebSocket client for Gemini Live API (`BidiGenerateContent`).
 * Logs every handshake, request, server response, error, warning, and exception to [DebugLogger].
 */
class GeminiLiveClient(
    private val httpClient: OkHttpClient,
    private val workflowBus: WorkflowEventBus,
    private val logger: DebugLogger
) {
    interface Callbacks {
        fun onSetupComplete()
        fun onServerEvent(event: LiveServerEvent)
        fun onSocketClosed(code: Int, reason: String)
        fun onSocketFailure(error: String)
    }

    private var webSocket: WebSocket? = null
    private val setupSent = AtomicBoolean(false)
    private val setupComplete = AtomicBoolean(false)
    private val connectStartMs = AtomicLong(0L)
    private val audioChunksSent = AtomicLong(0L)

    val isReady: Boolean
        get() = webSocket != null && setupComplete.get()

    fun connect(
        apiKey: String,
        voiceName: String,
        systemInstruction: String,
        tools: JsonArray,
        resumptionHandle: String?,
        useAlphaEndpoint: Boolean = false,
        callbacks: Callbacks
    ) {
        disconnect(1000, "Replacing connection")
        setupSent.set(false)
        setupComplete.set(false)
        audioChunksSent.set(0L)
        connectStartMs.set(System.currentTimeMillis())

        val baseUrl = if (useAlphaEndpoint) GeminiLiveProtocol.WS_ALPHA_URL else GeminiLiveProtocol.WS_BASE_URL
        val url = "$baseUrl?key=$apiKey"
        val request = Request.Builder()
            .url(url)
            .header("x-goog-api-key", apiKey)
            .build()

        logger.i(
            LogCategory.API,
            "GeminiLiveClient",
            "Connecting WebSocket endpoint=${if (useAlphaEndpoint) "v1alpha" else "v1beta"}",
            payload = baseUrl
        )
        workflowBus.updateConnector(ConnectorKind.GEMINI_LIVE, WorkflowNodeState.ACTIVE, "Connecting WebSocket")

        webSocket = httpClient.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val elapsed = System.currentTimeMillis() - connectStartMs.get()
                logger.i(
                    LogCategory.GEMINI,
                    "WebSocket.onOpen",
                    "WebSocket opened (HTTP ${response.code})",
                    durationMs = elapsed
                )
                if (setupSent.compareAndSet(false, true)) {
                    val setupJson = GeminiLiveProtocol.buildSetupMessage(
                        voiceName = voiceName,
                        systemInstruction = systemInstruction,
                        tools = tools,
                        resumptionHandle = resumptionHandle
                    )
                    val ok = webSocket.send(setupJson)
                    logger.d(
                        LogCategory.API,
                        "GeminiLive.Setup",
                        "Sent BidiGenerateContentSetup (queued=$ok, bytes=${setupJson.length})",
                        payload = setupJson
                    )
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                handleIncomingPayload(text, callbacks)
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                handleIncomingPayload(bytes.string(StandardCharsets.UTF_8), callbacks)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                logger.w(LogCategory.GEMINI, "WebSocket.onClosing", "Server closing socket code=$code reason=$reason")
                webSocket.close(code, reason)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                setupComplete.set(false)
                logger.i(LogCategory.GEMINI, "WebSocket.onClosed", "Socket closed code=$code reason=$reason")
                workflowBus.updateConnector(ConnectorKind.GEMINI_LIVE, WorkflowNodeState.IDLE, "Closed ($code)")
                callbacks.onSocketClosed(code, reason)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                setupComplete.set(false)
                val httpInfo = if (response != null) {
                    val bodyPreview = runCatching { response.body.string() }.getOrDefault("")
                    "HTTP ${response.code} ${response.message} ${bodyPreview.take(240)}".trim()
                } else {
                    ""
                }
                val msg = listOfNotNull(t.message, httpInfo.takeIf { it.isNotBlank() }).joinToString(" | ")
                    .ifBlank { "WebSocket failure" }
                logger.e(
                    LogCategory.API,
                    "WebSocket.onFailure",
                    msg,
                    durationMs = System.currentTimeMillis() - connectStartMs.get(),
                    throwable = t
                )
                workflowBus.updateConnector(ConnectorKind.GEMINI_LIVE, WorkflowNodeState.ERROR, msg.take(64))
                callbacks.onSocketFailure(msg)
            }
        })
    }

    private fun handleIncomingPayload(payload: String, callbacks: Callbacks) {
        workflowBus.recordTransfer("gemini_live", "IN", payload.length.toLong(), WorkflowNodeState.ACTIVE)
        val events = GeminiLiveProtocol.parseServerMessage(payload)
        for (event in events) {
            when (event) {
                is LiveServerEvent.SetupComplete -> {
                    setupComplete.set(true)
                    val elapsed = System.currentTimeMillis() - connectStartMs.get()
                    logger.i(
                        LogCategory.GEMINI,
                        "SetupComplete",
                        "Gemini Live session ready",
                        durationMs = elapsed,
                        payload = payload
                    )
                    workflowBus.updateConnector(ConnectorKind.GEMINI_LIVE, WorkflowNodeState.COMPLETED, "Streaming ready")
                    callbacks.onSetupComplete()
                }
                is LiveServerEvent.AudioChunk -> {
                    logger.d(
                        LogCategory.AUDIO,
                        "GeminiAudioIn",
                        "Received 24kHz audio chunk (b64Len=${event.base64Pcm24k.length}, mime=${event.mimeType})"
                    )
                    callbacks.onServerEvent(event)
                }
                is LiveServerEvent.ServerError -> {
                    logger.e(
                        LogCategory.API,
                        "GeminiServerError",
                        "Server error ${event.code} (${event.status}): ${event.message}",
                        payload = payload
                    )
                    callbacks.onServerEvent(event)
                }
                is LiveServerEvent.Unknown -> {
                    logger.w(LogCategory.API, "GeminiUnknownEvent", "Unparsed server message", payload = event.rawPreview)
                    callbacks.onServerEvent(event)
                }
                else -> {
                    logger.d(
                        LogCategory.GEMINI,
                        "ServerEvent",
                        event::class.simpleName ?: "Event",
                        payload = payload.take(512)
                    )
                    callbacks.onServerEvent(event)
                }
            }
        }
    }

    fun sendAudioChunk(base64Pcm16k: String): Boolean {
        val ws = webSocket ?: return false
        if (!setupComplete.get()) return false
        val msg = GeminiLiveProtocol.buildRealtimeAudioMessage(base64Pcm16k)
        val ok = ws.send(msg)
        val count = audioChunksSent.incrementAndGet()
        if (!ok) {
            logger.w(LogCategory.API, "AudioSend", "Failed to enqueue audio chunk #$count to WebSocket")
        } else if (count == 1L || count % 100L == 0L) {
            logger.d(LogCategory.AUDIO, "AudioSend", "Streamed PCM16 16kHz chunk #$count (b64Len=${base64Pcm16k.length})")
        }
        return ok
    }

    fun sendAudioStreamEnd(): Boolean {
        val ws = webSocket ?: return false
        if (!setupComplete.get()) return false
        val msg = GeminiLiveProtocol.buildAudioStreamEndMessage()
        val ok = ws.send(msg)
        logger.i(LogCategory.API, "HybridVAD", "Sent audioStreamEnd=true (ok=$ok)", payload = msg)
        return ok
    }

    fun sendToolResponses(responses: List<ToolResponseSpec>): Boolean {
        val ws = webSocket ?: return false
        if (!setupComplete.get() || responses.isEmpty()) return false
        val msg = GeminiLiveProtocol.buildToolResponseMessage(responses)
        val ok = ws.send(msg)
        logger.i(
            LogCategory.TOOL,
            "ToolResponseSend",
            "Sent ${responses.size} toolResponse(s) (ok=$ok)",
            payload = msg
        )
        return ok
    }

    fun disconnect(code: Int = 1000, reason: String = "Client stop") {
        setupComplete.set(false)
        setupSent.set(false)
        runCatching { webSocket?.close(code, reason) }
        webSocket = null
        workflowBus.updateConnector(ConnectorKind.GEMINI_LIVE, WorkflowNodeState.IDLE, "Disconnected")
    }
}
