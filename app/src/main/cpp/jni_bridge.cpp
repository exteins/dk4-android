#include <jni.h>
#include <android/bitmap.h>
#include <android/log.h>
#include "dk4/runner.h"
#include "aaudio_output.h"
#include <algorithm>
#include <cstring>
#include <memory>
#include <mutex>

#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "DK4", __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, "DK4", __VA_ARGS__)

namespace {
std::mutex g_mutex;
std::unique_ptr<dk4::Dk4Runner> g_runner;
dk4::AAudioOutput g_audio;
}

extern "C" {

JNIEXPORT jboolean JNICALL
Java_com_exteins_dk4_NativeBridge_nativeLoadGame(JNIEnv* env, jobject, jstring jGameDir) {
    std::lock_guard<std::mutex> lk(g_mutex);
    g_audio.stop();
    const char* dir = env->GetStringUTFChars(jGameDir, nullptr);
    g_runner = std::make_unique<dk4::Dk4Runner>();
    bool ok = g_runner->loadGame(dir ? dir : "");
    if (!ok) {
        LOGE("loadGame failed: %s", g_runner->lastError().c_str());
    } else {
        LOGI("Loaded DH4PK.exe from %s", dir ? dir : "");
        g_audio.start(&g_runner->env().audio_mixer);
    }
    if (dir) env->ReleaseStringUTFChars(jGameDir, dir);
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_exteins_dk4_NativeBridge_nativeLoadFont(JNIEnv* env, jobject, jbyteArray jFontBytes) {
    std::lock_guard<std::mutex> lk(g_mutex);
    if (!g_runner || !jFontBytes) return JNI_FALSE;
    jsize len = env->GetArrayLength(jFontBytes);
    jbyte* ptr = env->GetByteArrayElements(jFontBytes, nullptr);
    bool ok = false;
    if (ptr && len > 0) {
        ok = g_runner->loadFontMemory(reinterpret_cast<const uint8_t*>(ptr), static_cast<size_t>(len));
    }
    if (ptr) env->ReleaseByteArrayElements(jFontBytes, ptr, JNI_ABORT);
    LOGI("nativeLoadFont(%d bytes) -> %s", static_cast<int>(len), ok ? "OK" : "FAIL");
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_exteins_dk4_NativeBridge_nativeStepFrame(JNIEnv*, jobject, jint maxInsns) {
    std::lock_guard<std::mutex> lk(g_mutex);
    if (!g_runner) return JNI_FALSE;
    g_runner->stepFrame(static_cast<uint32_t>(maxInsns > 0 ? maxInsns : 2000000));
    auto st = g_runner->stats();
    return (!st.faulted && !st.exited) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jint JNICALL
Java_com_exteins_dk4_NativeBridge_nativeGetFbWidth(JNIEnv*, jobject) {
    std::lock_guard<std::mutex> lk(g_mutex);
    return g_runner ? g_runner->env().fbWidth() : 640;
}

JNIEXPORT jint JNICALL
Java_com_exteins_dk4_NativeBridge_nativeGetFbHeight(JNIEnv*, jobject) {
    std::lock_guard<std::mutex> lk(g_mutex);
    return g_runner ? g_runner->env().fbHeight() : 480;
}

JNIEXPORT jboolean JNICALL
Java_com_exteins_dk4_NativeBridge_nativeBlitToBitmap(JNIEnv* env, jobject, jobject bitmap) {
    std::lock_guard<std::mutex> lk(g_mutex);
    if (!g_runner) return JNI_FALSE;

    AndroidBitmapInfo info;
    if (AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS) return JNI_FALSE;
    if (info.format != ANDROID_BITMAP_FORMAT_RGBA_8888) return JNI_FALSE;

    void* pixels = nullptr;
    if (AndroidBitmap_lockPixels(env, bitmap, &pixels) != ANDROID_BITMAP_RESULT_SUCCESS) return JNI_FALSE;

    const auto& fb = g_runner->env().fbArgb();
    int fw = g_runner->env().fbWidth();
    int fh = g_runner->env().fbHeight();
    int copy_w = std::min(static_cast<int>(info.width), fw);
    int copy_h = std::min(static_cast<int>(info.height), fh);

    for (int y = 0; y < copy_h; ++y) {
        auto* dst = reinterpret_cast<uint32_t*>(reinterpret_cast<uint8_t*>(pixels) + y * info.stride);
        const uint32_t* src = fb.data() + y * fw;
        for (int x = 0; x < copy_w; ++x) {
            uint32_t argb = src[x];
            uint32_t r = (argb >> 16) & 0xFF;
            uint32_t g = (argb >> 8) & 0xFF;
            uint32_t b = argb & 0xFF;
            dst[x] = 0xFF000000u | (b << 16) | (g << 8) | r;
        }
    }

    AndroidBitmap_unlockPixels(env, bitmap);
    return JNI_TRUE;
}

JNIEXPORT void JNICALL
Java_com_exteins_dk4_NativeBridge_nativeMouseMove(JNIEnv*, jobject, jint x, jint y) {
    std::lock_guard<std::mutex> lk(g_mutex);
    if (g_runner) g_runner->sendMouseMove(x, y);
}

JNIEXPORT void JNICALL
Java_com_exteins_dk4_NativeBridge_nativeMouseButton(JNIEnv*, jobject, jint button, jboolean down) {
    std::lock_guard<std::mutex> lk(g_mutex);
    if (g_runner) g_runner->sendMouseButton(button, down == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_exteins_dk4_NativeBridge_nativeKey(JNIEnv*, jobject, jint vk, jboolean down) {
    std::lock_guard<std::mutex> lk(g_mutex);
    if (g_runner) g_runner->sendKey(static_cast<uint8_t>(vk & 0xFF), down == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_exteins_dk4_NativeBridge_nativeSetSpeedMult(JNIEnv*, jobject, jint mult) {
    std::lock_guard<std::mutex> lk(g_mutex);
    if (g_runner) g_runner->env().speed_mult = std::clamp(static_cast<int>(mult), 1, 4);
}

JNIEXPORT void JNICALL
Java_com_exteins_dk4_NativeBridge_nativeSetAudioPaused(JNIEnv*, jobject, jboolean paused) {
    g_audio.setPaused(paused == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_exteins_dk4_NativeBridge_nativeSetSfxVolume(JNIEnv*, jobject, jfloat gain) {
    std::lock_guard<std::mutex> lk(g_mutex);
    if (g_runner) g_runner->env().audio_mixer.setMasterSfxGain(gain);
}

// Encodes BgmCommand as (action << 16) | (track & 0xFFFF), or 0 if queue empty.
JNIEXPORT jint JNICALL
Java_com_exteins_dk4_NativeBridge_nativePollBgmCommand(JNIEnv*, jobject) {
    std::lock_guard<std::mutex> lk(g_mutex);
    if (!g_runner) return 0;
    auto cmd = g_runner->env().audio_mixer.pollBgmCommand();
    if (cmd.action == dk4::BgmCommand::NONE) return 0;
    return (static_cast<jint>(cmd.action) << 16) | (static_cast<jint>(cmd.track) & 0xFFFF);
}

JNIEXPORT jstring JNICALL
Java_com_exteins_dk4_NativeBridge_nativeGetFault(JNIEnv* env, jobject) {
    std::lock_guard<std::mutex> lk(g_mutex);
    std::string msg = g_runner ? g_runner->faultMessage() : "";
    return env->NewStringUTF(msg.c_str());
}

} // extern "C"
