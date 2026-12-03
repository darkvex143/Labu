#include "LabuAudioEngine.h"

#include <jni.h>
#include <algorithm>
#include <cstdint>
#include <string>

using labu::audio::DspFrameStats;
using labu::audio::LabuAudioEngine;

namespace {

inline LabuAudioEngine* fromHandle(jlong handle) noexcept {
    return reinterpret_cast<LabuAudioEngine*>(static_cast<intptr_t>(handle));
}

} // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_darkvex_labu_ai_gf_nativebridge_LabuNativeAudio_nativeCreate(
    JNIEnv* /*env*/,
    jobject /*thiz*/,
    jint inputSampleRate,
    jint outputSampleRate,
    jint frameSamples
) {
    auto* engine = new LabuAudioEngine(
        static_cast<int>(inputSampleRate),
        static_cast<int>(outputSampleRate),
        static_cast<int>(frameSamples)
    );
    return static_cast<jlong>(reinterpret_cast<intptr_t>(engine));
}

JNIEXPORT void JNICALL
Java_com_darkvex_labu_ai_gf_nativebridge_LabuNativeAudio_nativeDestroy(
    JNIEnv* /*env*/,
    jobject /*thiz*/,
    jlong handle
) {
    auto* engine = fromHandle(handle);
    delete engine;
}

/**
 * Zero-copy capture DSP: reads raw PCM16 from `inDirectBuffer`, writes processed PCM16
 * to `outDirectBuffer`, and fills `statsOut` [inputRmsDb, noiseFloorDb, gainDb, vadActive, bargeIn, zcr].
 */
JNIEXPORT jint JNICALL
Java_com_darkvex_labu_ai_gf_nativebridge_LabuNativeAudio_nativeProcessCapture(
    JNIEnv* env,
    jobject /*thiz*/,
    jlong handle,
    jobject inDirectBuffer,
    jint numSamples,
    jobject outDirectBuffer,
    jfloatArray statsOut
) {
    auto* engine = fromHandle(handle);
    if (!engine || !inDirectBuffer || !outDirectBuffer || numSamples <= 0) {
        return 0;
    }

    const auto* inPtr = static_cast<const int16_t*>(env->GetDirectBufferAddress(inDirectBuffer));
    auto* outPtr = static_cast<int16_t*>(env->GetDirectBufferAddress(outDirectBuffer));
    if (!inPtr || !outPtr) {
        return 0;
    }

    const jlong inCap = env->GetDirectBufferCapacity(inDirectBuffer);
    const jlong outCap = env->GetDirectBufferCapacity(outDirectBuffer);
    const size_t maxInSamples = static_cast<size_t>(std::max<jlong>(0, inCap)) / sizeof(int16_t);
    const size_t maxOutSamples = static_cast<size_t>(std::max<jlong>(0, outCap)) / sizeof(int16_t);
    const size_t count = std::min({static_cast<size_t>(numSamples), maxInSamples, maxOutSamples});
    if (count == 0) return 0;

    const DspFrameStats stats = engine->processCapture(inPtr, count, outPtr);

    if (statsOut && env->GetArrayLength(statsOut) >= 6) {
        jfloat buf[6] = {
            stats.inputRmsDb,
            stats.noiseFloorDb,
            stats.appliedGainDb,
            stats.vadActive ? 1.0f : 0.0f,
            stats.bargeInConfirmed ? 1.0f : 0.0f,
            stats.zeroCrossingRate
        };
        env->SetFloatArrayRegion(statsOut, 0, 6, buf);
    }

    return static_cast<jint>(count);
}

JNIEXPORT jint JNICALL
Java_com_darkvex_labu_ai_gf_nativebridge_LabuNativeAudio_nativeEnqueuePlayback(
    JNIEnv* env,
    jobject /*thiz*/,
    jlong handle,
    jbyteArray pcmBytes,
    jint lengthBytes
) {
    auto* engine = fromHandle(handle);
    if (!engine || !pcmBytes || lengthBytes <= 0) return 0;

    const jsize arrLen = env->GetArrayLength(pcmBytes);
    const size_t count = static_cast<size_t>(std::min(lengthBytes, arrLen));
    jbyte* raw = static_cast<jbyte*>(env->GetPrimitiveArrayCritical(pcmBytes, nullptr));
    if (!raw) return 0;

    const size_t written = engine->enqueuePlaybackBytes(reinterpret_cast<const uint8_t*>(raw), count);
    env->ReleasePrimitiveArrayCritical(pcmBytes, raw, JNI_ABORT);
    return static_cast<jint>(written);
}

JNIEXPORT jint JNICALL
Java_com_darkvex_labu_ai_gf_nativebridge_LabuNativeAudio_nativeReadPlayback(
    JNIEnv* env,
    jobject /*thiz*/,
    jlong handle,
    jobject outDirectBuffer,
    jint requestedBytes
) {
    auto* engine = fromHandle(handle);
    if (!engine || !outDirectBuffer || requestedBytes <= 0) return 0;

    auto* outPtr = static_cast<uint8_t*>(env->GetDirectBufferAddress(outDirectBuffer));
    const jlong cap = env->GetDirectBufferCapacity(outDirectBuffer);
    if (!outPtr || cap <= 0) return 0;

    const size_t bounded = std::min(static_cast<size_t>(requestedBytes), static_cast<size_t>(cap));
    const size_t read = engine->readPlaybackBytes(outPtr, bounded);
    return static_cast<jint>(read);
}

JNIEXPORT void JNICALL
Java_com_darkvex_labu_ai_gf_nativebridge_LabuNativeAudio_nativeInterruptPlayback(
    JNIEnv* /*env*/,
    jobject /*thiz*/,
    jlong handle
) {
    if (auto* engine = fromHandle(handle)) {
        engine->interruptPlayback();
    }
}

JNIEXPORT void JNICALL
Java_com_darkvex_labu_ai_gf_nativebridge_LabuNativeAudio_nativeSetAiSpeaking(
    JNIEnv* /*env*/,
    jobject /*thiz*/,
    jlong handle,
    jboolean speaking
) {
    if (auto* engine = fromHandle(handle)) {
        engine->setAiSpeaking(speaking == JNI_TRUE);
    }
}

JNIEXPORT void JNICALL
Java_com_darkvex_labu_ai_gf_nativebridge_LabuNativeAudio_nativeUpdateConfig(
    JNIEnv* /*env*/,
    jobject /*thiz*/,
    jlong handle,
    jfloat noiseGateDb,
    jfloat vadThresholdDb,
    jboolean agcEnabled
) {
    if (auto* engine = fromHandle(handle)) {
        engine->updateDspConfig(noiseGateDb, vadThresholdDb, agcEnabled == JNI_TRUE);
    }
}

JNIEXPORT void JNICALL
Java_com_darkvex_labu_ai_gf_nativebridge_LabuNativeAudio_nativeReset(
    JNIEnv* /*env*/,
    jobject /*thiz*/,
    jlong handle
) {
    if (auto* engine = fromHandle(handle)) {
        engine->reset();
    }
}

JNIEXPORT jint JNICALL
Java_com_darkvex_labu_ai_gf_nativebridge_LabuNativeAudio_nativePlaybackBufferedBytes(
    JNIEnv* /*env*/,
    jobject /*thiz*/,
    jlong handle
) {
    auto* engine = fromHandle(handle);
    return engine ? static_cast<jint>(engine->playbackBufferedBytes()) : 0;
}

/**
 * Fast native FNV-1a 64-bit hash for task deduplication & content fingerprinting.
 */
JNIEXPORT jlong JNICALL
Java_com_darkvex_labu_ai_gf_nativebridge_LabuNativeAudio_nativeComputeHash64(
    JNIEnv* env,
    jobject /*thiz*/,
    jbyteArray input
) {
    if (!input) return 0L;
    const jsize len = env->GetArrayLength(input);
    jbyte* bytes = static_cast<jbyte*>(env->GetPrimitiveArrayCritical(input, nullptr));
    if (!bytes) return 0L;

    uint64_t hash = 14695981039346656037ULL;
    for (jsize i = 0; i < len; ++i) {
        hash ^= static_cast<uint8_t>(bytes[i]);
        hash *= 1099511628211ULL;
    }
    env->ReleasePrimitiveArrayCritical(input, bytes, JNI_ABORT);
    return static_cast<jlong>(hash);
}

/**
 * High-speed native control-character sanitizer (strips ASCII control chars except \n and \t).
 */
JNIEXPORT jstring JNICALL
Java_com_darkvex_labu_ai_gf_nativebridge_LabuNativeAudio_nativeSanitizeText(
    JNIEnv* env,
    jobject /*thiz*/,
    jstring input
) {
    if (!input) return env->NewStringUTF("");
    const char* utf = env->GetStringUTFChars(input, nullptr);
    if (!utf) return env->NewStringUTF("");

    std::string out;
    out.reserve(std::char_traits<char>::length(utf));
    for (const unsigned char* p = reinterpret_cast<const unsigned char*>(utf); *p != '\0'; ++p) {
        const unsigned char c = *p;
        if (c >= 0x20 || c == '\n' || c == '\t') {
            if (c != 0x7F) {
                out.push_back(static_cast<char>(c));
            }
        }
    }
    env->ReleaseStringUTFChars(input, utf);
    return env->NewStringUTF(out.c_str());
}

} // extern "C"
