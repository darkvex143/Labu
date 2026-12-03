package com.darkvex.labu.ai.gf.live

import android.content.Context
import com.darkvex.labu.ai.gf.core.debug.DebugLogger
import com.darkvex.labu.ai.gf.core.debug.LogCategory
import com.darkvex.labu.ai.gf.core.security.PermissionGuard
import com.darkvex.labu.ai.gf.data.config.LabuConfigStore
import com.darkvex.labu.ai.gf.live.protocol.GeminiLiveProtocol
import com.darkvex.labu.ai.gf.live.protocol.LiveServerEvent
import com.darkvex.labu.ai.gf.memory.MemorySystem
import com.darkvex.labu.ai.gf.nativebridge.AudioFrameTelemetry
import com.darkvex.labu.ai.gf.tools.FunctionCallDispatcher
import com.darkvex.labu.ai.gf.voice.FullDuplexAudioEngine
import com.darkvex.labu.ai.gf.workflow.ConnectorKind
import com.darkvex.labu.ai.gf.workflow.WorkflowEventBus
import com.darkvex.labu.ai.gf.workflow.WorkflowNodeState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * LiveSession Manager:
 * - Owns the 7 canonical session states (`disconnected`, `connecting`, `listening`, `processing`, `speaking`, `interrupted`, `error`)
 * - Manages start/stop, multi-key rotation + auto-reconnect, `GoAway` session resumption,
 *   Hybrid VAD `audioStreamEnd`, playback drain synchronization, and rolling memory capture
 */
class LiveSessionManager(
    context: Context,
    private val configStore: LabuConfigStore,
    private val memorySystem: MemorySystem,
    private val permissionGuard: PermissionGuard,
    private val liveClient: GeminiLiveClient,
    private val functionDispatcher: FunctionCallDispatcher,
    private val workflowBus: WorkflowEventBus,
    private val logger: DebugLogger,
    private val scope: CoroutineScope
) {
    private val _state = MutableStateFlow(LiveSessionState.DISCONNECTED)
    val state: StateFlow<LiveSessionState> = _state.asStateFlow()

    private val _telemetry = MutableStateFlow(AudioFrameTelemetry())
    val telemetry: StateFlow<AudioFrameTelemetry> = _telemetry.asStateFlow()

    private val _statusDetail = MutableStateFlow("Ready")
    val statusDetail: StateFlow<String> = _statusDetail.asStateFlow()

    private val _micMuted = MutableStateFlow(false)
    val micMuted: StateFlow<Boolean> = _micMuted.asStateFlow()

    private val manualStop = AtomicBoolean(false)
    private val reconnectAttempts = AtomicInteger(0)
    private var reconnectJob: Job? = null
    private var playbackDrainJob: Job? = null
    private var sessionId: String = UUID.randomUUID().toString()
    private var resumptionHandle: String? = null

    @Volatile
    private var currentKeyId: String? = null

    @Volatile
    private var useAlphaFallback = false

    private val inputTurnBuffer = StringBuilder()
    private val outputTurnBuffer = StringBuilder()

    private val audioEngine = FullDuplexAudioEngine(
        context = context,
        logger = logger,
        onCapturedAudioBase64 = { b64, byteLen ->
            if (liveClient.isReady && !manualStop.get()) {
                val sent = liveClient.sendAudioChunk(b64)
                if (sent) {
                    workflowBus.recordTransfer("audio_up", "OUT", byteLen.toLong(), WorkflowNodeState.ACTIVE)
                }
            }
        },
        onTelemetry = { frameStats ->
            _telemetry.value = frameStats
        },
        onSpeechTurnEnded = {
            if (liveClient.isReady && !manualStop.get() && _state.value != LiveSessionState.SPEAKING) {
                liveClient.sendAudioStreamEnd()
                if (_state.value == LiveSessionState.LISTENING) {
                    _state.value = LiveSessionState.PROCESSING
                    _statusDetail.value = "Awaiting Labu..."
                }
            }
        },
        onLocalBargeIn = {
            if (_state.value == LiveSessionState.SPEAKING) {
                playbackDrainJob?.cancel()
                _state.value = LiveSessionState.INTERRUPTED
                _statusDetail.value = "Barge-in detected"
                scope.launch {
                    delay(120)
                    if (_state.value == LiveSessionState.INTERRUPTED) {
                        _state.value = LiveSessionState.LISTENING
                        _statusDetail.value = "Listening"
                    }
                }
            }
        }
    )

    fun startSession() {
        if (_state.value == LiveSessionState.CONNECTING ||
            _state.value == LiveSessionState.LISTENING ||
            _state.value == LiveSessionState.SPEAKING
        ) {
            return
        }

        if (!permissionGuard.hasMicrophonePermission()) {
            logger.w(LogCategory.PERMISSION, "LiveSessionManager", "RECORD_AUDIO permission missing")
            _state.value = LiveSessionState.ERROR
            _statusDetail.value = "Microphone permission required"
            return
        }

        val (keySlot, apiKey) = configStore.resolveBestApiKey()
        if (apiKey.isBlank()) {
            logger.w(LogCategory.API, "LiveSessionManager", "No Gemini API key configured")
            _state.value = LiveSessionState.ERROR
            _statusDetail.value = "Gemini API key not configured"
            return
        }
        currentKeyId = keySlot?.id

        manualStop.set(false)
        reconnectJob?.cancel()
        _state.value = LiveSessionState.CONNECTING
        _statusDetail.value = if (keySlot != null) {
            "Connecting (${keySlot.label})..."
        } else {
            "Connecting to Gemini Live..."
        }

        scope.launch {
            val cfg = configStore.current
            audioEngine.updateDspConfig(cfg.noiseGateDb, cfg.vadThresholdDb, cfg.agcEnabled)
            if (!audioEngine.start()) {
                _state.value = LiveSessionState.ERROR
                _statusDetail.value = "Audio hardware initialization failed"
                workflowBus.updateConnector(ConnectorKind.NATIVE_AUDIO, WorkflowNodeState.ERROR, "AudioRecord failed")
                return@launch
            }
            workflowBus.updateConnector(ConnectorKind.NATIVE_AUDIO, WorkflowNodeState.ACTIVE, "16k/24k full duplex")

            memorySystem.warmCache()
            val memoryBlock = memorySystem.buildSessionContextBlock()
            val systemInstruction = GeminiLiveProtocol.buildLabuSystemInstruction(
                memoryContextBlock = memoryBlock,
                superAdminPromptOverride = cfg.superAdmin.activeSystemPromptOverride
            )

            liveClient.connect(
                apiKey = apiKey,
                voiceName = cfg.voiceName,
                systemInstruction = systemInstruction,
                tools = functionDispatcher.buildGeminiToolDeclarations(),
                resumptionHandle = resumptionHandle,
                useAlphaEndpoint = useAlphaFallback,
                callbacks = socketCallbacks
            )
        }
    }

    fun stopSession() {
        manualStop.set(true)
        reconnectJob?.cancel()
        playbackDrainJob?.cancel()
        resumptionHandle = null
        liveClient.sendAudioStreamEnd()
        liveClient.disconnect()
        audioEngine.stop()
        flushTurnTranscriptsAsync()
        workflowBus.updateConnector(ConnectorKind.NATIVE_AUDIO, WorkflowNodeState.IDLE, "Stopped")
        _state.value = LiveSessionState.DISCONNECTED
        _statusDetail.value = "Disconnected"
        logger.i(LogCategory.VOICE, "LiveSessionManager", "Session stopped cleanly")
    }

    fun toggleMute() {
        val next = !_micMuted.value
        _micMuted.value = next
        audioEngine.setMicMuted(next)
        if (next) {
            liveClient.sendAudioStreamEnd()
        }
    }

    fun interruptNow() {
        playbackDrainJob?.cancel()
        audioEngine.interruptPlaybackImmediately()
        _state.value = LiveSessionState.INTERRUPTED
        _statusDetail.value = "Interrupted"
        scope.launch {
            delay(100)
            if (!manualStop.get() && liveClient.isReady) {
                _state.value = LiveSessionState.LISTENING
                _statusDetail.value = "Listening"
            }
        }
    }

    private val socketCallbacks = object : GeminiLiveClient.Callbacks {
        override fun onSetupComplete() {
            reconnectAttempts.set(0)
            scope.launch { configStore.markApiKeySuccess(currentKeyId) }
            _state.value = LiveSessionState.LISTENING
            _statusDetail.value = "Listening (gemini-3.1-flash-live-preview)"
        }

        override fun onServerEvent(event: LiveServerEvent) {
            when (event) {
                is LiveServerEvent.AudioChunk -> {
                    playbackDrainJob?.cancel()
                    audioEngine.setAiSpeaking(true)
                    audioEngine.enqueuePlaybackPcm24k(event.base64Pcm24k)
                    if (_state.value != LiveSessionState.SPEAKING) {
                        _state.value = LiveSessionState.SPEAKING
                        _statusDetail.value = "Labu speaking"
                    }
                }
                is LiveServerEvent.TextPart -> {
                    logger.d(LogCategory.GEMINI, "TextPart", event.text)
                }
                is LiveServerEvent.InputTranscript -> {
                    synchronized(inputTurnBuffer) {
                        inputTurnBuffer.append(event.text).append(' ')
                    }
                    logger.i(LogCategory.VOICE, "STT", "User: ${event.text}")
                    if (_state.value == LiveSessionState.LISTENING) {
                        _state.value = LiveSessionState.PROCESSING
                        _statusDetail.value = "Processing..."
                    }
                }
                is LiveServerEvent.OutputTranscript -> {
                    synchronized(outputTurnBuffer) {
                        outputTurnBuffer.append(event.text).append(' ')
                    }
                    logger.i(LogCategory.GEMINI, "OutputTranscript", "Labu: ${event.text}")
                }
                is LiveServerEvent.Interrupted -> {
                    playbackDrainJob?.cancel()
                    audioEngine.interruptPlaybackImmediately()
                    _state.value = LiveSessionState.INTERRUPTED
                    _statusDetail.value = "Interrupted by user"
                    flushTurnTranscriptsAsync()
                }
                is LiveServerEvent.GenerationComplete -> {
                    logger.d(LogCategory.GEMINI, "GenerationComplete", "Model finished generating audio")
                }
                is LiveServerEvent.TurnComplete -> {
                    flushTurnTranscriptsAsync()
                    scheduleAiSpeakingReleaseAfterPlaybackDrains()
                }
                is LiveServerEvent.ToolCalls -> {
                    _state.value = LiveSessionState.PROCESSING
                    _statusDetail.value = "Running tools..."
                    functionDispatcher.dispatchAsync(event.calls) { responses ->
                        liveClient.sendToolResponses(responses)
                    }
                }
                is LiveServerEvent.ToolCallCancellations -> {
                    functionDispatcher.cancelCalls(event.ids)
                }
                is LiveServerEvent.SessionResumption -> {
                    if (event.resumable) {
                        resumptionHandle = event.handle
                    }
                }
                is LiveServerEvent.GoAway -> {
                    _statusDetail.value = "Refreshing session (${event.timeLeft})"
                    scheduleReconnect(immediate = true)
                }
                is LiveServerEvent.Usage -> {
                    logger.d(LogCategory.PERFORMANCE, "GeminiTokens", "Session token count=${event.totalTokens}")
                }
                is LiveServerEvent.ServerError -> {
                    _state.value = LiveSessionState.ERROR
                    _statusDetail.value = "API Error ${event.code}: ${event.message}"
                    if (event.message.contains("not found", ignoreCase = true) ||
                        event.message.contains("not supported", ignoreCase = true)
                    ) {
                        useAlphaFallback = !useAlphaFallback
                    }
                    if (!manualStop.get() && configStore.current.autoReconnect) {
                        scheduleReconnect(immediate = false, rotateKeyReason = event.message)
                    }
                }
                LiveServerEvent.SetupComplete,
                is LiveServerEvent.Unknown -> Unit
            }
        }

        override fun onSocketClosed(code: Int, reason: String) {
            audioEngine.setAiSpeaking(false)
            if (!manualStop.get() && configStore.current.autoReconnect) {
                val shouldRotate = code != 1000 && code != 1001
                scheduleReconnect(immediate = false, rotateKeyReason = if (shouldRotate) "WS $code: $reason" else null)
            } else {
                _state.value = LiveSessionState.DISCONNECTED
                _statusDetail.value = "Closed ($code)"
            }
        }

        override fun onSocketFailure(error: String) {
            audioEngine.setAiSpeaking(false)
            _state.value = LiveSessionState.ERROR
            _statusDetail.value = error
            if (!manualStop.get() && configStore.current.autoReconnect) {
                scheduleReconnect(immediate = false, rotateKeyReason = error)
            }
        }
    }

    private fun scheduleAiSpeakingReleaseAfterPlaybackDrains() {
        playbackDrainJob?.cancel()
        playbackDrainJob = scope.launch {
            var waited = 0
            while (audioEngine.playbackBufferedBytes() > 0 && waited < 40) {
                delay(50)
                waited++
            }
            audioEngine.setAiSpeaking(false)
            if (!manualStop.get()) {
                _state.value = LiveSessionState.LISTENING
                _statusDetail.value = "Listening"
            }
        }
    }

    private fun scheduleReconnect(immediate: Boolean, rotateKeyReason: String? = null) {
        if (manualStop.get()) return
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            if (!rotateKeyReason.isNullOrBlank()) {
                val nextSlot = configStore.markApiKeyFailureAndRotate(currentKeyId, rotateKeyReason)
                if (nextSlot != null) {
                    logger.i(LogCategory.API, "KeyRotation", "Rotated API key to ${nextSlot.label}")
                    _statusDetail.value = "Rotated to ${nextSlot.label}..."
                }
            }
            val attempt = if (immediate) 0 else reconnectAttempts.incrementAndGet()
            val delayMs = if (immediate) 250L else (1000L * (1 shl attempt.coerceAtMost(4)))
            _state.value = LiveSessionState.CONNECTING
            _statusDetail.value = "Reconnecting in ${delayMs}ms..."
            delay(delayMs)

            val (keySlot, apiKey) = configStore.resolveBestApiKey()
            if (apiKey.isBlank() || manualStop.get()) return@launch
            currentKeyId = keySlot?.id
            val cfg = configStore.current
            val memBlock = memorySystem.buildSessionContextBlock()
            liveClient.connect(
                apiKey = apiKey,
                voiceName = cfg.voiceName,
                systemInstruction = GeminiLiveProtocol.buildLabuSystemInstruction(memBlock),
                tools = functionDispatcher.buildGeminiToolDeclarations(),
                resumptionHandle = resumptionHandle,
                useAlphaEndpoint = useAlphaFallback,
                callbacks = socketCallbacks
            )
        }
    }

    private fun flushTurnTranscriptsAsync() {
        val userText = synchronized(inputTurnBuffer) {
            inputTurnBuffer.toString().trim().also { inputTurnBuffer.setLength(0) }
        }
        val assistantText = synchronized(outputTurnBuffer) {
            outputTurnBuffer.toString().trim().also { outputTurnBuffer.setLength(0) }
        }
        if (userText.isBlank() && assistantText.isBlank()) return
        scope.launch {
            memorySystem.recordConversationTurn(sessionId, userText, assistantText)
        }
    }
}
