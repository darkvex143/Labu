#include "LabuAudioEngine.h"

#include <algorithm>
#include <cstring>

namespace labu::audio {

LabuAudioEngine::LabuAudioEngine(int inputSampleRate, int outputSampleRate, int frameSamples)
    : inputSampleRate_(inputSampleRate),
      dsp_(DspConfig{.sampleRate = inputSampleRate}, static_cast<size_t>(std::max(frameSamples, 1024)) * 2),
      playbackRing_(static_cast<size_t>(outputSampleRate) * 2 * 6),
      playbackScratch_(4096, 0) {}

DspFrameStats LabuAudioEngine::processCapture(
    const int16_t* rawInput,
    size_t sampleCount,
    int16_t* processedOutput
) noexcept {
    return dsp_.processPcm16(rawInput, processedOutput, sampleCount);
}

size_t LabuAudioEngine::enqueuePlaybackBytes(const uint8_t* pcmBytes, size_t byteCount) noexcept {
    if (!pcmBytes || byteCount == 0) return 0;

    // Ensure even byte alignment for PCM16
    const size_t alignedBytes = byteCount & ~static_cast<size_t>(1);
    if (alignedBytes == 0) return 0;

    const size_t written = playbackRing_.write(pcmBytes, alignedBytes);
    if (written < alignedBytes) {
        droppedPlaybackBytes_.fetch_add(alignedBytes - written, std::memory_order_relaxed);
    }
    return written;
}

size_t LabuAudioEngine::readPlaybackBytes(uint8_t* outBytes, size_t requestedBytes) noexcept {
    if (!outBytes || requestedBytes == 0) return 0;

    const size_t alignedRequested = requestedBytes & ~static_cast<size_t>(1);
    if (alignedRequested == 0) return 0;

    if (interruptRequested_.exchange(false, std::memory_order_acq_rel)) {
        playbackRing_.clearConsumerSide();
        std::memset(outBytes, 0, alignedRequested);
        wasPlaying_ = false;
        return 0;
    }

    const size_t readBytes = playbackRing_.read(outBytes, alignedRequested);
    if (readBytes == 0) {
        wasPlaying_ = false;
        return 0;
    }

    // Apply tiny 32-sample linear fade-in when resuming from silence to avoid speaker pop
    if (!wasPlaying_ && readBytes >= 64) {
        auto* samples = reinterpret_cast<int16_t*>(outBytes);
        const size_t fadeSamples = std::min<size_t>(32, readBytes / 2);
        for (size_t i = 0; i < fadeSamples; ++i) {
            const float gain = static_cast<float>(i) / static_cast<float>(fadeSamples);
            samples[i] = static_cast<int16_t>(static_cast<float>(samples[i]) * gain);
        }
        wasPlaying_ = true;
    }

    return readBytes;
}

void LabuAudioEngine::interruptPlayback() noexcept {
    interruptRequested_.store(true, std::memory_order_release);
}

void LabuAudioEngine::setAiSpeaking(bool speaking) noexcept {
    dsp_.setAiSpeaking(speaking);
}

void LabuAudioEngine::updateDspConfig(
    float noiseGateDb,
    float vadThresholdDb,
    bool agcEnabled
) noexcept {
    DspConfig cfg{};
    cfg.sampleRate = inputSampleRate_;
    cfg.noiseGateThresholdDb = noiseGateDb;
    cfg.vadThresholdDb = vadThresholdDb;
    cfg.agcEnabled = agcEnabled;
    dsp_.updateConfig(cfg);
}

void LabuAudioEngine::reset() noexcept {
    dsp_.reset();
    playbackRing_.reset();
    interruptRequested_.store(false, std::memory_order_release);
    droppedPlaybackBytes_.store(0, std::memory_order_release);
    wasPlaying_ = false;
}

size_t LabuAudioEngine::playbackBufferedBytes() const noexcept {
    return playbackRing_.availableToRead();
}

} // namespace labu::audio
