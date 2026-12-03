package com.darkvex.labu.ai.gf.nativebridge

import java.io.Closeable
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean

data class AudioFrameTelemetry(
    val inputRmsDb: Float = -90f,
    val noiseFloorDb: Float = -65f,
    val appliedGainDb: Float = 0f,
    val vadActive: Boolean = false,
    val bargeInConfirmed: Boolean = false,
    val zeroCrossingRate: Float = 0f
)

/**
 * JNI bridge to C++ `liblabu_audio.so`.
 * Uses DirectByteBuffers on the hot path to avoid GC pressure during full-duplex voice streaming.
 */
class LabuNativeAudio(
    inputSampleRate: Int = 16_000,
    outputSampleRate: Int = 24_000,
    frameSamples: Int = 320
) : Closeable {

    private var nativeHandle: Long = 0L
    private val closed = AtomicBoolean(false)
    private val statsScratch = FloatArray(6)

    init {
        if (libraryLoaded) {
            nativeHandle = nativeCreate(inputSampleRate, outputSampleRate, frameSamples)
        }
    }

    val isAvailable: Boolean
        get() = libraryLoaded && nativeHandle != 0L && !closed.get()

    fun processCapture(
        inDirectBuffer: ByteBuffer,
        numSamples: Int,
        outDirectBuffer: ByteBuffer
    ): AudioFrameTelemetry {
        if (!isAvailable || numSamples <= 0) return AudioFrameTelemetry()
        val processed = nativeProcessCapture(
            nativeHandle,
            inDirectBuffer,
            numSamples,
            outDirectBuffer,
            statsScratch
        )
        if (processed <= 0) return AudioFrameTelemetry()
        return AudioFrameTelemetry(
            inputRmsDb = statsScratch[0],
            noiseFloorDb = statsScratch[1],
            appliedGainDb = statsScratch[2],
            vadActive = statsScratch[3] >= 0.5f,
            bargeInConfirmed = statsScratch[4] >= 0.5f,
            zeroCrossingRate = statsScratch[5]
        )
    }

    fun enqueuePlayback(pcmBytes: ByteArray, lengthBytes: Int = pcmBytes.size): Int {
        if (!isAvailable || lengthBytes <= 0) return 0
        return nativeEnqueuePlayback(nativeHandle, pcmBytes, lengthBytes)
    }

    fun readPlayback(outDirectBuffer: ByteBuffer, requestedBytes: Int): Int {
        if (!isAvailable || requestedBytes <= 0) return 0
        return nativeReadPlayback(nativeHandle, outDirectBuffer, requestedBytes)
    }

    fun interruptPlayback() {
        if (isAvailable) {
            nativeInterruptPlayback(nativeHandle)
        }
    }

    fun setAiSpeaking(speaking: Boolean) {
        if (isAvailable) {
            nativeSetAiSpeaking(nativeHandle, speaking)
        }
    }

    fun updateDspConfig(noiseGateDb: Float, vadThresholdDb: Float, agcEnabled: Boolean) {
        if (isAvailable) {
            nativeUpdateConfig(nativeHandle, noiseGateDb, vadThresholdDb, agcEnabled)
        }
    }

    fun reset() {
        if (isAvailable) {
            nativeReset(nativeHandle)
        }
    }

    fun playbackBufferedBytes(): Int {
        return if (isAvailable) nativePlaybackBufferedBytes(nativeHandle) else 0
    }

    override fun close() {
        if (closed.compareAndSet(false, true) && nativeHandle != 0L) {
            nativeDestroy(nativeHandle)
            nativeHandle = 0L
        }
    }

    private external fun nativeCreate(
        inputSampleRate: Int,
        outputSampleRate: Int,
        frameSamples: Int
    ): Long

    private external fun nativeDestroy(handle: Long)

    private external fun nativeProcessCapture(
        handle: Long,
        inDirectBuffer: ByteBuffer,
        numSamples: Int,
        outDirectBuffer: ByteBuffer,
        statsOut: FloatArray
    ): Int

    private external fun nativeEnqueuePlayback(
        handle: Long,
        pcmBytes: ByteArray,
        lengthBytes: Int
    ): Int

    private external fun nativeReadPlayback(
        handle: Long,
        outDirectBuffer: ByteBuffer,
        requestedBytes: Int
    ): Int

    private external fun nativeInterruptPlayback(handle: Long)

    private external fun nativeSetAiSpeaking(handle: Long, speaking: Boolean)

    private external fun nativeUpdateConfig(
        handle: Long,
        noiseGateDb: Float,
        vadThresholdDb: Float,
        agcEnabled: Boolean
    )

    private external fun nativeReset(handle: Long)

    private external fun nativePlaybackBufferedBytes(handle: Long): Int

    companion object {
        private val libraryLoaded: Boolean = try {
            System.loadLibrary("labu_audio")
            true
        } catch (_: UnsatisfiedLinkError) {
            false
        }

        fun allocateDirectPcmBuffer(capacityBytes: Int): ByteBuffer =
            ByteBuffer.allocateDirect(capacityBytes).order(ByteOrder.LITTLE_ENDIAN)

        fun computeHash64(input: ByteArray): Long {
            if (libraryLoaded) {
                return nativeComputeHash64(input)
            }
            var hash = -3750763034362895579L // FNV-1a 64-bit offset basis (0xcbf29ce484222325)
            for (b in input) {
                hash = hash xor (b.toLong() and 0xffL)
                hash *= 1099511628211L
            }
            return hash
        }

        fun sanitizeText(input: String): String {
            if (libraryLoaded) {
                return nativeSanitizeText(input)
            }
            val sb = StringBuilder(input.length)
            for (ch in input) {
                if ((ch.code >= 0x20 || ch == '\n' || ch == '\t') && ch.code != 0x7F) {
                    sb.append(ch)
                }
            }
            return sb.toString()
        }

        @JvmStatic
        private external fun nativeComputeHash64(input: ByteArray): Long

        @JvmStatic
        private external fun nativeSanitizeText(input: String): String
    }
}
