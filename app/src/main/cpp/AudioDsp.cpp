#include "AudioDsp.h"

#include <algorithm>
#include <cmath>

namespace labu::audio {

namespace {
constexpr float kPcm16Scale = 32768.0f;
constexpr float kPcm16Max = 32767.0f;
constexpr float kMinRms = 1e-6f;

inline float rmsToDb(float rms) noexcept {
    return 20.0f * std::log10(std::max(rms, kMinRms));
}

inline float dbToLinear(float db) noexcept {
    return std::pow(10.0f, db / 20.0f);
}
} // namespace

AudioDsp::AudioDsp(const DspConfig& config, size_t maxFrameSamples)
    : config_(config),
      scratch_(std::max<size_t>(maxFrameSamples, 512), 0.0f) {}

void AudioDsp::updateConfig(const DspConfig& config) noexcept {
    config_ = config;
}

void AudioDsp::setAiSpeaking(bool speaking) noexcept {
    if (aiSpeaking_ != speaking) {
        aiSpeaking_ = speaking;
        consecutiveSpeechFrames_ = 0;
    }
}

void AudioDsp::reset() noexcept {
    prevIn_ = 0.0f;
    prevOut_ = 0.0f;
    noiseFloorRms_ = 0.0015f;
    smoothGateGain_ = 1.0f;
    smoothAgcGain_ = 1.0f;
    hangoverRemaining_ = 0;
    consecutiveSpeechFrames_ = 0;
    aiSpeaking_ = false;
}

DspFrameStats AudioDsp::processPcm16(
    const int16_t* input,
    int16_t* output,
    size_t sampleCount
) noexcept {
    DspFrameStats stats{};
    if (!input || !output || sampleCount == 0) {
        return stats;
    }

    const size_t count = std::min(sampleCount, scratch_.size());

    double sumSq = 0.0;
    size_t zeroCrossings = 0;
    float lastSample = 0.0f;

    constexpr float kDcAlpha = 0.995f;
    for (size_t i = 0; i < count; ++i) {
        const float x = static_cast<float>(input[i]) / kPcm16Scale;
        const float y = x - prevIn_ + kDcAlpha * prevOut_;
        prevIn_ = x;
        prevOut_ = y;

        scratch_[i] = y;
        sumSq += static_cast<double>(y) * static_cast<double>(y);

        if (i > 0 && ((y >= 0.0f && lastSample < 0.0f) || (y < 0.0f && lastSample >= 0.0f))) {
            ++zeroCrossings;
        }
        lastSample = y;
    }

    const float rms = static_cast<float>(std::sqrt(sumSq / static_cast<double>(count)));
    const float inputDb = rmsToDb(rms);
    const float zcr = count > 1 ? static_cast<float>(zeroCrossings) / static_cast<float>(count - 1) : 0.0f;

    // Adaptive noise floor tracking only when AI is not echoing into mic
    if (!aiSpeaking_) {
        if (rms < noiseFloorRms_) {
            noiseFloorRms_ = 0.90f * noiseFloorRms_ + 0.10f * rms;
        } else if (rms < noiseFloorRms_ * 2.2f) {
            noiseFloorRms_ = 0.992f * noiseFloorRms_ + 0.008f * rms;
        }
    }
    noiseFloorRms_ = std::clamp(noiseFloorRms_, 1e-4f, 0.06f);
    const float noiseFloorDb = rmsToDb(noiseFloorRms_);

    // Echo guard: require +9 dB stronger voice signal while AI is speaking to avoid self-interruption
    const float echoGuardDb = aiSpeaking_ ? 9.0f : 0.0f;
    const float effectiveThresholdDb = std::max(config_.vadThresholdDb, noiseFloorDb + 8.0f) + echoGuardDb;
    const bool speechEnergy = inputDb >= effectiveThresholdDb;
    const bool speechZcr = (zcr >= 0.012f && zcr <= 0.45f);
    const bool frameSpeech = speechEnergy && speechZcr;

    if (frameSpeech) {
        hangoverRemaining_ = config_.vadHangoverFrames;
        ++consecutiveSpeechFrames_;
    } else {
        if (hangoverRemaining_ > 0) {
            --hangoverRemaining_;
        }
        consecutiveSpeechFrames_ = 0;
    }

    const bool vadActive = frameSpeech || (hangoverRemaining_ > 0);
    const bool bargeInConfirmed = aiSpeaking_ && (consecutiveSpeechFrames_ >= config_.bargeInConfirmFrames);

    // Deeper smooth gate attenuation during silence so room hiss doesn't keep Gemini server VAD open
    const float gateThresholdDb = std::max(config_.noiseGateThresholdDb, noiseFloorDb + 4.5f);
    float targetGateGain = 1.0f;
    if (!vadActive && inputDb < gateThresholdDb) {
        const float deficitDb = std::clamp(gateThresholdDb - inputDb, 0.0f, 32.0f);
        targetGateGain = dbToLinear(-deficitDb * 1.1f);
    }

    float targetAgcGain = 1.0f;
    if (config_.agcEnabled && vadActive && rms > 1e-4f) {
        const float desiredDb = std::clamp(config_.targetRmsDb - inputDb, -6.0f, config_.maxAgcGainDb);
        targetAgcGain = dbToLinear(desiredDb);
    }

    constexpr float kAttackCoeff = 0.25f;
    constexpr float kReleaseCoeff = 0.05f;
    const float gateAlpha = (targetGateGain > smoothGateGain_) ? kAttackCoeff : kReleaseCoeff;
    const float agcAlpha = (targetAgcGain < smoothAgcGain_) ? 0.15f : 0.03f;

    for (size_t i = 0; i < count; ++i) {
        smoothGateGain_ += gateAlpha * (targetGateGain - smoothGateGain_);
        smoothAgcGain_ += agcAlpha * (targetAgcGain - smoothAgcGain_);

        float s = scratch_[i] * smoothGateGain_ * smoothAgcGain_;
        if (std::fabs(s) > 0.85f) {
            s = std::tanh(s);
        }
        const float scaled = std::clamp(s * kPcm16Max, -32768.0f, 32767.0f);
        output[i] = static_cast<int16_t>(scaled);
    }

    stats.inputRmsDb = inputDb;
    stats.noiseFloorDb = noiseFloorDb;
    stats.appliedGainDb = rmsToDb(smoothGateGain_ * smoothAgcGain_);
    stats.vadActive = vadActive;
    stats.bargeInConfirmed = bargeInConfirmed;
    stats.zeroCrossingRate = zcr;
    return stats;
}

size_t AudioDsp::resampleLinearPcm16(
    const int16_t* input,
    size_t inputSamples,
    int srcRate,
    int16_t* output,
    size_t maxOutSamples,
    int dstRate
) noexcept {
    if (!input || !output || inputSamples == 0 || maxOutSamples == 0 || srcRate <= 0 || dstRate <= 0) {
        return 0;
    }

    if (srcRate == dstRate) {
        const size_t n = std::min(inputSamples, maxOutSamples);
        for (size_t i = 0; i < n; ++i) {
            output[i] = input[i];
        }
        return n;
    }

    const double ratio = static_cast<double>(srcRate) / static_cast<double>(dstRate);
    const size_t estimatedOut = static_cast<size_t>(static_cast<double>(inputSamples) / ratio);
    const size_t outCount = std::min(estimatedOut, maxOutSamples);

    for (size_t i = 0; i < outCount; ++i) {
        const double srcPos = static_cast<double>(i) * ratio;
        const size_t idx0 = static_cast<size_t>(srcPos);
        const size_t idx1 = std::min(idx0 + 1, inputSamples - 1);
        const double frac = srcPos - static_cast<double>(idx0);
        const double v = (1.0 - frac) * static_cast<double>(input[idx0]) +
                         frac * static_cast<double>(input[idx1]);
        output[i] = static_cast<int16_t>(std::clamp(v, -32768.0, 32767.0));
    }
    return outCount;
}

} // namespace labu::audio
