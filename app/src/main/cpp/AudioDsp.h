#pragma once

#include <cstddef>
#include <cstdint>
#include <vector>

namespace labu::audio {

struct DspConfig {
    int sampleRate = 16000;
    float noiseGateThresholdDb = -46.0f;
    float vadThresholdDb = -36.0f;
    bool agcEnabled = true;
    float targetRmsDb = -18.0f;
    float maxAgcGainDb = 14.0f;
    int vadHangoverFrames = 14;       // ~280ms hangover at 20ms/frame
    int bargeInConfirmFrames = 8;     // ~160ms sustained loud speech to confirm barge-in (prevents speaker-bleed self-kill)
};

struct DspFrameStats {
    float inputRmsDb = -90.0f;
    float noiseFloorDb = -65.0f;
    float appliedGainDb = 0.0f;
    bool vadActive = false;
    bool bargeInConfirmed = false;
    float zeroCrossingRate = 0.0f;
};

/**
 * Real-time mono audio DSP processor operating on pre-allocated float scratch buffers.
 * Handles DC removal, adaptive noise floor tracking, noise gating, AGC + soft limiting,
 * echo-guarded VAD, and barge-in detection.
 */
class AudioDsp {
public:
    explicit AudioDsp(const DspConfig& config, size_t maxFrameSamples = 4096);

    void updateConfig(const DspConfig& config) noexcept;
    void setAiSpeaking(bool speaking) noexcept;
    void reset() noexcept;

    DspFrameStats processPcm16(const int16_t* input, int16_t* output, size_t sampleCount) noexcept;

    static size_t resampleLinearPcm16(
        const int16_t* input,
        size_t inputSamples,
        int srcRate,
        int16_t* output,
        size_t maxOutSamples,
        int dstRate
    ) noexcept;

private:
    DspConfig config_;
    std::vector<float> scratch_;

    float prevIn_ = 0.0f;
    float prevOut_ = 0.0f;

    float noiseFloorRms_ = 0.0015f;
    float smoothGateGain_ = 1.0f;
    float smoothAgcGain_ = 1.0f;

    int hangoverRemaining_ = 0;
    int consecutiveSpeechFrames_ = 0;
    bool aiSpeaking_ = false;
};

} // namespace labu::audio
