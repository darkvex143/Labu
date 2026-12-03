#pragma once

#include "AudioDsp.h"
#include "RingBuffer.h"

#include <atomic>
#include <cstddef>
#include <cstdint>
#include <vector>

namespace labu::audio {

/**
 * Core native audio engine managing:
 * - 16kHz mono PCM16 capture DSP (noise gate, AGC, DC filter, VAD/barge-in)
 * - 24kHz mono PCM16 lock-free jitter ring buffer for Gemini Live playback
 * - Zero-click barge-in interrupt flush
 */
class LabuAudioEngine {
public:
    LabuAudioEngine(int inputSampleRate, int outputSampleRate, int frameSamples);

    DspFrameStats processCapture(
        const int16_t* rawInput,
        size_t sampleCount,
        int16_t* processedOutput
    ) noexcept;

    size_t enqueuePlaybackBytes(const uint8_t* pcmBytes, size_t byteCount) noexcept;
    size_t readPlaybackBytes(uint8_t* outBytes, size_t requestedBytes) noexcept;

    void interruptPlayback() noexcept;
    void setAiSpeaking(bool speaking) noexcept;
    void updateDspConfig(float noiseGateDb, float vadThresholdDb, bool agcEnabled) noexcept;
    void reset() noexcept;

    size_t playbackBufferedBytes() const noexcept;
    uint64_t droppedPlaybackBytes() const noexcept { return droppedPlaybackBytes_.load(std::memory_order_relaxed); }

private:
    int inputSampleRate_;
    AudioDsp dsp_;

    // 24kHz * 2 bytes * ~6 seconds buffer = 288KB (rounded to power-of-2 = 524288 bytes)
    SpscRingBuffer<uint8_t> playbackRing_;
    std::vector<int16_t> playbackScratch_;

    std::atomic<bool> interruptRequested_{false};
    std::atomic<uint64_t> droppedPlaybackBytes_{0};
    bool wasPlaying_ = false;
};

} // namespace labu::audio
