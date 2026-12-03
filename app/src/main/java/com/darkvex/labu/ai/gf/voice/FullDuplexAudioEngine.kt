package com.darkvex.labu.ai.gf.voice

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.os.Process
import android.util.Base64
import com.darkvex.labu.ai.gf.core.debug.DebugLogger
import com.darkvex.labu.ai.gf.core.debug.LogCategory
import com.darkvex.labu.ai.gf.nativebridge.AudioFrameTelemetry
import com.darkvex.labu.ai.gf.nativebridge.LabuNativeAudio
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max

/**
 * Full-duplex real-time audio pipeline:
 * - Capture: 16kHz mono PCM16 via AudioRecord(VOICE_COMMUNICATION) + hardware AEC -> C++ DSP (DirectByteBuffer)
 * - Hybrid VAD: fires `onSpeechTurnEnded()` after ~520ms post-speech silence so Gemini responds immediately
 * - Playback: 24kHz mono PCM16 from C++ lock-free ring buffer -> AudioTrack(USAGE_MEDIA, CONTENT_TYPE_SPEECH)
 *   with AudioFocus management for reliable loudspeaker/headset output
 * - Barge-in: Echo-guarded C++ VAD + instant zero-click flush on confirmed user interruption
 */
class FullDuplexAudioEngine(
    private val context: Context,
    private val logger: DebugLogger,
    private val onCapturedAudioBase64: (String, Int) -> Unit,
    private val onTelemetry: (AudioFrameTelemetry) -> Unit,
    private val onSpeechTurnEnded: () -> Unit,
    private val onLocalBargeIn: () -> Unit
) {
    private val running = AtomicBoolean(false)
    private val micMuted = AtomicBoolean(false)
    private val aiSpeaking = AtomicBoolean(false)

    private var nativeAudio: LabuNativeAudio? = null
    private var audioRecord: AudioRecord? = null
    private var audioTrack: AudioTrack? = null
    private var hwAec: AcousticEchoCanceler? = null
    private var hwNs: NoiseSuppressor? = null
    private var audioFocusRequest: AudioFocusRequest? = null

    private var captureThread: Thread? = null
    private var playbackThread: Thread? = null

    private var captureInBuf: ByteBuffer? = null
    private var captureOutBuf: ByteBuffer? = null
    private var playbackOutBuf: ByteBuffer? = null

    @Volatile
    private var noiseGateDb = -46f

    @Volatile
    private var vadThresholdDb = -36f

    @Volatile
    private var agcEnabled = true

    fun updateDspConfig(noiseGateDb: Float, vadThresholdDb: Float, agcEnabled: Boolean) {
        this.noiseGateDb = noiseGateDb
        this.vadThresholdDb = vadThresholdDb
        this.agcEnabled = agcEnabled
        nativeAudio?.updateDspConfig(noiseGateDb, vadThresholdDb, agcEnabled)
    }

    fun setMicMuted(muted: Boolean) {
        micMuted.set(muted)
        logger.i(LogCategory.AUDIO, "AudioEngine", "Mic muted=$muted")
    }

    fun setAiSpeaking(speaking: Boolean) {
        aiSpeaking.set(speaking)
        nativeAudio?.setAiSpeaking(speaking)
    }

    fun playbackBufferedBytes(): Int = nativeAudio?.playbackBufferedBytes() ?: 0

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        if (running.getAndSet(true)) return true
        val startMs = System.currentTimeMillis()

        val native = LabuNativeAudio(INPUT_SAMPLE_RATE, OUTPUT_SAMPLE_RATE, CAPTURE_FRAME_SAMPLES)
        native.updateDspConfig(noiseGateDb, vadThresholdDb, agcEnabled)
        nativeAudio = native
        logger.i(
            LogCategory.JNI,
            "LabuNativeAudio",
            "Native engine created: available=${native.isAvailable}, in=${INPUT_SAMPLE_RATE}Hz, out=${OUTPUT_SAMPLE_RATE}Hz"
        )

        requestAudioFocus()

        val minRecBuf = AudioRecord.getMinBufferSize(
            INPUT_SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(CAPTURE_FRAME_BYTES * 4)

        val record = AudioRecord(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            INPUT_SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            max(minRecBuf, CAPTURE_FRAME_BYTES * 8)
        )
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            logger.e(LogCategory.AUDIO, "AudioRecord", "Failed to initialize AudioRecord (state=${record.state})")
            record.release()
            native.close()
            nativeAudio = null
            abandonAudioFocus()
            running.set(false)
            return false
        }

        attachHardwareEffects(record.audioSessionId)

        val minPlayBuf = AudioTrack.getMinBufferSize(
            OUTPUT_SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(PLAYBACK_CHUNK_BYTES * 4)

        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(OUTPUT_SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(max(minPlayBuf, PLAYBACK_CHUNK_BYTES * 8))
            .build()

        if (track.state != AudioTrack.STATE_INITIALIZED) {
            logger.e(LogCategory.AUDIO, "AudioTrack", "Failed to initialize AudioTrack (state=${track.state})")
            track.release()
            record.release()
            native.close()
            nativeAudio = null
            abandonAudioFocus()
            running.set(false)
            return false
        }

        captureInBuf = LabuNativeAudio.allocateDirectPcmBuffer(CAPTURE_FRAME_BYTES)
        captureOutBuf = LabuNativeAudio.allocateDirectPcmBuffer(CAPTURE_FRAME_BYTES)
        playbackOutBuf = LabuNativeAudio.allocateDirectPcmBuffer(PLAYBACK_CHUNK_BYTES)

        audioRecord = record
        audioTrack = track

        record.startRecording()
        track.play()

        captureThread = Thread(::runCaptureLoop, "Labu-AudioCapture").apply { start() }
        playbackThread = Thread(::runPlaybackLoop, "Labu-AudioPlayback").apply { start() }

        logger.i(
            LogCategory.AUDIO,
            "AudioEngine",
            "Full-duplex audio started (recBuf=$minRecBuf, playBuf=$minPlayBuf, aec=${hwAec?.enabled ?: false}, ns=${hwNs?.enabled ?: false})",
            durationMs = System.currentTimeMillis() - startMs
        )
        return true
    }

    fun enqueuePlaybackPcm24k(base64Audio: String): Int {
        if (!running.get()) return 0
        val pcmBytes = runCatching { Base64.decode(base64Audio, Base64.DEFAULT) }.getOrElse { err ->
            logger.e(LogCategory.AUDIO, "PlaybackDecode", "Base64 decode failed", throwable = err)
            return 0
        }
        val native = nativeAudio ?: return 0
        val written = native.enqueuePlayback(pcmBytes, pcmBytes.size)
        if (written < pcmBytes.size) {
            logger.w(LogCategory.CPP, "RingBuffer", "Playback buffer partial write $written/${pcmBytes.size} bytes")
        }
        return written
    }

    fun interruptPlaybackImmediately() {
        aiSpeaking.set(false)
        nativeAudio?.setAiSpeaking(false)
        nativeAudio?.interruptPlayback()
        runCatching {
            audioTrack?.let { track ->
                if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                    track.pause()
                    track.flush()
                    track.play()
                }
            }
        }
        logger.i(LogCategory.AUDIO, "AudioEngine", "Playback flushed immediately (barge-in/interrupt)")
    }

    fun stop() {
        if (!running.getAndSet(false)) return

        runCatching { audioRecord?.stop() }
        runCatching { audioTrack?.pause(); audioTrack?.flush(); audioTrack?.stop() }

        captureThread?.join(500)
        playbackThread?.join(500)
        captureThread = null
        playbackThread = null

        runCatching { hwAec?.release() }
        runCatching { hwNs?.release() }
        hwAec = null
        hwNs = null

        runCatching { audioRecord?.release() }
        runCatching { audioTrack?.release() }
        audioRecord = null
        audioTrack = null

        nativeAudio?.close()
        nativeAudio = null
        captureInBuf = null
        captureOutBuf = null
        playbackOutBuf = null
        abandonAudioFocus()
        logger.i(LogCategory.AUDIO, "AudioEngine", "Full-duplex audio stopped and released")
    }

    private fun runCaptureLoop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val record = audioRecord ?: return
        val native = nativeAudio ?: return
        val inBuf = captureInBuf ?: return
        val outBuf = captureOutBuf ?: return
        val byteScratch = ByteArray(CAPTURE_FRAME_BYTES)

        var speechActiveInTurn = false
        var silenceTailFrames = 0

        while (running.get()) {
            inBuf.clear()
            val bytesRead = record.read(inBuf, CAPTURE_FRAME_BYTES, AudioRecord.READ_BLOCKING)
            if (bytesRead <= 0) continue

            if (micMuted.get()) {
                speechActiveInTurn = false
                silenceTailFrames = 0
                onTelemetry(AudioFrameTelemetry())
                continue
            }

            val samples = bytesRead / 2
            val telemetry = native.processCapture(inBuf, samples, outBuf)
            onTelemetry(telemetry)

            if (telemetry.bargeInConfirmed && aiSpeaking.get()) {
                logger.i(
                    LogCategory.VOICE,
                    "VAD",
                    "Local barge-in confirmed (rms=${telemetry.inputRmsDb.toInt()} dBFS, noise=${telemetry.noiseFloorDb.toInt()} dBFS)"
                )
                interruptPlaybackImmediately()
                onLocalBargeIn()
            }

            if (telemetry.vadActive) {
                speechActiveInTurn = true
                silenceTailFrames = 0
            } else if (speechActiveInTurn) {
                silenceTailFrames++
                // ~520ms silence after active speech -> Hybrid VAD signals end of turn immediately
                if (silenceTailFrames >= 26) {
                    speechActiveInTurn = false
                    silenceTailFrames = 0
                    logger.d(LogCategory.VOICE, "HybridVAD", "End-of-speech silence reached; sending audioStreamEnd")
                    onSpeechTurnEnded()
                }
            }

            outBuf.position(0)
            outBuf.limit(samples * 2)
            outBuf.get(byteScratch, 0, samples * 2)
            val b64 = Base64.encodeToString(byteScratch, 0, samples * 2, Base64.NO_WRAP)
            onCapturedAudioBase64(b64, samples * 2)
        }
    }

    private fun runPlaybackLoop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val track = audioTrack ?: return
        val native = nativeAudio ?: return
        val outBuf = playbackOutBuf ?: return

        while (running.get()) {
            val readBytes = native.readPlayback(outBuf, PLAYBACK_CHUNK_BYTES)
            if (readBytes > 0) {
                outBuf.position(0)
                outBuf.limit(readBytes)
                val written = track.write(outBuf, readBytes, AudioTrack.WRITE_BLOCKING)
                if (written < 0) {
                    logger.e(LogCategory.AUDIO, "AudioTrack", "AudioTrack.write error code=$written")
                }
            } else {
                Thread.sleep(6)
            }
        }
    }

    private fun attachHardwareEffects(sessionId: Int) {
        if (AcousticEchoCanceler.isAvailable()) {
            hwAec = runCatching {
                AcousticEchoCanceler.create(sessionId)?.apply { enabled = true }
            }.getOrNull()
        }
        if (NoiseSuppressor.isAvailable()) {
            hwNs = runCatching {
                NoiseSuppressor.create(sessionId)?.apply { enabled = true }
            }.getOrNull()
        }
    }

    private fun requestAudioFocus() {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .build()
            audioFocusRequest = req
            am.requestAudioFocus(req)
        } else {
            @Suppress("DEPRECATION")
            am.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        }
    }

    private fun abandonAudioFocus() {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            audioFocusRequest?.let { am.abandonAudioFocusRequest(it) }
            audioFocusRequest = null
        } else {
            @Suppress("DEPRECATION")
            am.abandonAudioFocus(null)
        }
    }

    companion object {
        const val INPUT_SAMPLE_RATE = 16_000
        const val OUTPUT_SAMPLE_RATE = 24_000
        const val CAPTURE_FRAME_SAMPLES = 320 // 20ms at 16kHz
        const val CAPTURE_FRAME_BYTES = CAPTURE_FRAME_SAMPLES * 2
        const val PLAYBACK_CHUNK_BYTES = 1920 // 40ms at 24kHz PCM16
    }
}
