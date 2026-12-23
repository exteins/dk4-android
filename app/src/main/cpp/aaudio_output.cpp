#include "aaudio_output.h"
#include <android/log.h>
#include <dlfcn.h>
#include <cstring>
#include <type_traits>

#define ALOGI(...) __android_log_print(ANDROID_LOG_INFO, "DK4Audio", __VA_ARGS__)
#define ALOGW(...) __android_log_print(ANDROID_LOG_WARN, "DK4Audio", __VA_ARGS__)

namespace dk4 {

namespace {

// Minimal AAudio ABI declarations (stable NDK C ABI since Android 8.0 / API 26)
struct AAudioStreamBuilder;
struct AAudioStream;

using aaudio_result_t = int32_t;
using aaudio_data_callback_result_t = int32_t;
using AAudioStream_dataCallback = aaudio_data_callback_result_t (*)(
    AAudioStream* stream, void* userData, void* audioData, int32_t numFrames);
using AAudioStream_errorCallback = void (*)(
    AAudioStream* stream, void* userData, aaudio_result_t error);

constexpr int32_t AAUDIO_OK = 0;
constexpr int32_t AAUDIO_DIRECTION_OUTPUT = 0;
constexpr int32_t AAUDIO_FORMAT_PCM_I16 = 1;
constexpr int32_t AAUDIO_SHARING_MODE_SHARED = 1;
constexpr int32_t AAUDIO_PERFORMANCE_MODE_LOW_LATENCY = 12;
constexpr int32_t AAUDIO_CALLBACK_RESULT_CONTINUE = 0;

struct AAudioFns {
    aaudio_result_t (*createBuilder)(AAudioStreamBuilder**) = nullptr;
    aaudio_result_t (*deleteBuilder)(AAudioStreamBuilder*) = nullptr;
    void (*setDirection)(AAudioStreamBuilder*, int32_t) = nullptr;
    void (*setSampleRate)(AAudioStreamBuilder*, int32_t) = nullptr;
    void (*setChannelCount)(AAudioStreamBuilder*, int32_t) = nullptr;
    void (*setFormat)(AAudioStreamBuilder*, int32_t) = nullptr;
    void (*setSharingMode)(AAudioStreamBuilder*, int32_t) = nullptr;
    void (*setPerformanceMode)(AAudioStreamBuilder*, int32_t) = nullptr;
    void (*setDataCallback)(AAudioStreamBuilder*, AAudioStream_dataCallback, void*) = nullptr;
    void (*setErrorCallback)(AAudioStreamBuilder*, AAudioStream_errorCallback, void*) = nullptr;
    aaudio_result_t (*openStream)(AAudioStreamBuilder*, AAudioStream**) = nullptr;
    aaudio_result_t (*requestStart)(AAudioStream*) = nullptr;
    aaudio_result_t (*requestStop)(AAudioStream*) = nullptr;
    aaudio_result_t (*close)(AAudioStream*) = nullptr;
};

AAudioFns g_aa;

bool loadAAudioFns(void* lib) {
    if (!lib) return false;
    auto sym = [&](auto& dst, const char* name) -> bool {
        using FnPtr = std::remove_reference_t<decltype(dst)>;
        dst = reinterpret_cast<FnPtr>(dlsym(lib, name));
        return dst != nullptr;
    };
    return sym(g_aa.createBuilder, "AAudio_createStreamBuilder") &&
           sym(g_aa.deleteBuilder, "AAudioStreamBuilder_delete") &&
           sym(g_aa.setDirection, "AAudioStreamBuilder_setDirection") &&
           sym(g_aa.setSampleRate, "AAudioStreamBuilder_setSampleRate") &&
           sym(g_aa.setChannelCount, "AAudioStreamBuilder_setChannelCount") &&
           sym(g_aa.setFormat, "AAudioStreamBuilder_setFormat") &&
           sym(g_aa.setSharingMode, "AAudioStreamBuilder_setSharingMode") &&
           sym(g_aa.setPerformanceMode, "AAudioStreamBuilder_setPerformanceMode") &&
           sym(g_aa.setDataCallback, "AAudioStreamBuilder_setDataCallback") &&
           sym(g_aa.setErrorCallback, "AAudioStreamBuilder_setErrorCallback") &&
           sym(g_aa.openStream, "AAudioStreamBuilder_openStream") &&
           sym(g_aa.requestStart, "AAudioStream_requestStart") &&
           sym(g_aa.requestStop, "AAudioStream_requestStop") &&
           sym(g_aa.close, "AAudioStream_close");
}

struct CallbackCtx {
    AudioMixer* mixer = nullptr;
    std::atomic<bool>* paused = nullptr;
};
CallbackCtx g_ctx;

aaudio_data_callback_result_t dataCallback(AAudioStream*, void* userData, void* audioData, int32_t numFrames) {
    auto* ctx = reinterpret_cast<CallbackCtx*>(userData);
    auto* out = reinterpret_cast<int16_t*>(audioData);
    if (!ctx || !ctx->mixer || (ctx->paused && ctx->paused->load(std::memory_order_relaxed))) {
        std::memset(out, 0, static_cast<size_t>(numFrames) * 4);
        return AAUDIO_CALLBACK_RESULT_CONTINUE;
    }
    ctx->mixer->mixStereoInt16(out, numFrames);
    return AAUDIO_CALLBACK_RESULT_CONTINUE;
}

void errorCallback(AAudioStream*, void*, aaudio_result_t error) {
    ALOGW("AAudio stream error/disconnect (%d)", error);
}

} // namespace

bool AAudioOutput::start(AudioMixer* mixer) {
    stop();
    mixer_ = mixer;
    if (!lib_) {
        lib_ = dlopen("libaaudio.so", RTLD_NOW);
        if (!loadAAudioFns(lib_)) {
            ALOGW("libaaudio.so unavailable; running without AAudio SFX");
            return false;
        }
    }
    return openStream();
}

bool AAudioOutput::openStream() {
    AAudioStreamBuilder* builder = nullptr;
    if (g_aa.createBuilder(&builder) != AAUDIO_OK || !builder) return false;
    g_ctx.mixer = mixer_;
    g_ctx.paused = &paused_;

    g_aa.setDirection(builder, AAUDIO_DIRECTION_OUTPUT);
    g_aa.setSampleRate(builder, AudioMixer::OUTPUT_RATE);
    g_aa.setChannelCount(builder, 2);
    g_aa.setFormat(builder, AAUDIO_FORMAT_PCM_I16);
    g_aa.setSharingMode(builder, AAUDIO_SHARING_MODE_SHARED);
    g_aa.setPerformanceMode(builder, AAUDIO_PERFORMANCE_MODE_LOW_LATENCY);
    g_aa.setDataCallback(builder, dataCallback, &g_ctx);
    g_aa.setErrorCallback(builder, errorCallback, this);

    AAudioStream* st = nullptr;
    aaudio_result_t res = g_aa.openStream(builder, &st);
    g_aa.deleteBuilder(builder);
    if (res != AAUDIO_OK || !st) {
        ALOGW("AAudio openStream failed: %d", res);
        return false;
    }
    stream_ = st;
    if (g_aa.requestStart(st) != AAUDIO_OK) {
        closeStream();
        return false;
    }
    running_.store(true);
    ALOGI("AAudio pull-mixer started (44100 Hz stereo PCM16)");
    return true;
}

void AAudioOutput::closeStream() {
    if (stream_ && g_aa.requestStop && g_aa.close) {
        auto* st = reinterpret_cast<AAudioStream*>(stream_);
        g_aa.requestStop(st);
        g_aa.close(st);
        stream_ = nullptr;
    }
    running_.store(false);
}

void AAudioOutput::stop() {
    closeStream();
}

void AAudioOutput::setPaused(bool paused) {
    paused_.store(paused, std::memory_order_relaxed);
}

} // namespace dk4
