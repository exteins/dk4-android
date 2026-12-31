#include <jni.h>
#include <android/bitmap.h>
#include <android/log.h>
#include "dk4/runner.h"
#include "aaudio_output.h"
#include <algorithm>
#include <atomic>
#include <chrono>
#include <cstring>
#include <deque>
#include <memory>
#include <mutex>

#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "DK4", __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, "DK4", __VA_ARGS__)

namespace {

struct InputEvent {
    enum Type { MOUSE_MOVE, MOUSE_BTN, KEY, SWITCH_MENU, SAIL_ROTATE } type;
    int a = 0;
    int b = 0;
};

std::mutex g_mutex;
std::unique_ptr<dk4::Dk4Runner> g_runner;
dk4::AAudioOutput g_audio;

std::mutex g_input_mutex;
std::deque<InputEvent> g_input_queue;

std::atomic<int> g_fb_w{640};
std::atomic<int> g_fb_h{480};
std::atomic<int> g_speed_mult{1};
std::atomic<int> g_sfx_gain_x1000{1000};

// Tap-hold state (owned exclusively by g_mutex holder)
uint64_t g_btn_down_frame[2] = {0, 0};
uint32_t g_btn_down_steps[2] = {0, 0};
bool g_btn_pending_up[2] = {false, false};
bool g_user_mouse_l_down = false;
uint64_t g_key_down_frame[256] = {0};
uint32_t g_key_down_steps[256] = {0};
bool g_key_pending_up[256] = {false};

// Seamless menu-switch macro state (Item 12)
struct MenuSwitchState {
    enum Phase { IDLE, ESC_HOLD, ESC_WAIT, TARGET_HOLD } phase = IDLE;
    uint8_t target_vk = 0;
    uint64_t phase_frame = 0;
    int attempts = 0;
} g_menu_sw;

// Dual-channel ocean sail rotation state (Item 1: VK_LEFT/VK_RIGHT + green oval hold)
struct SailRotateState {
    int dir = 0; // -1 = CCW (left), +1 = CW (right), 0 = inactive
    bool pending_stop = false;
    uint64_t start_frame = 0;
    uint32_t hold_steps = 0;
    bool mouse_active = false;
    int saved_mx = 320;
    int saved_my = 240;
} g_sail;

void stopSailRotate(dk4::Dk4Runner* runner) {
    if (g_sail.dir != 0 && runner) {
        runner->sendKey(g_sail.dir < 0 ? 0x25 : 0x27, false);
        if (g_sail.mouse_active) {
            runner->sendMouseButton(0, false);
            runner->sendMouseMove(g_sail.saved_mx, g_sail.saved_my);
        }
    }
    g_sail = {};
}

void resetInputState() {
    {
        std::lock_guard<std::mutex> ilk(g_input_mutex);
        g_input_queue.clear();
    }
    for (int i = 0; i < 2; ++i) {
        g_btn_down_frame[i] = 0;
        g_btn_down_steps[i] = 0;
        g_btn_pending_up[i] = false;
    }
    g_user_mouse_l_down = false;
    std::memset(g_key_down_frame, 0, sizeof(g_key_down_frame));
    std::memset(g_key_down_steps, 0, sizeof(g_key_down_steps));
    std::memset(g_key_pending_up, 0, sizeof(g_key_pending_up));
    g_menu_sw = {};
    g_sail = {};
}

void tickMenuSwitch(dk4::Dk4Runner& runner, uint64_t cur_frame) {
    if (g_menu_sw.phase == MenuSwitchState::IDLE) return;
    switch (g_menu_sw.phase) {
        case MenuSwitchState::ESC_HOLD:
            if (cur_frame >= g_menu_sw.phase_frame + 2) {
                runner.sendKey(0x1B, false);
                g_menu_sw.phase = MenuSwitchState::ESC_WAIT;
                g_menu_sw.phase_frame = cur_frame;
            }
            break;
        case MenuSwitchState::ESC_WAIT:
            if (!runner.isSubMenuOpen()) {
                runner.sendKey(g_menu_sw.target_vk, true);
                g_menu_sw.phase = MenuSwitchState::TARGET_HOLD;
                g_menu_sw.phase_frame = cur_frame;
            } else if (cur_frame >= g_menu_sw.phase_frame + 5) {
                if (++g_menu_sw.attempts < 4) {
                    runner.sendKey(0x1B, true);
                    g_menu_sw.phase = MenuSwitchState::ESC_HOLD;
                    g_menu_sw.phase_frame = cur_frame;
                } else {
                    g_menu_sw.phase = MenuSwitchState::IDLE;
                }
            }
            break;
        case MenuSwitchState::TARGET_HOLD:
            if (cur_frame >= g_menu_sw.phase_frame + 2) {
                runner.sendKey(g_menu_sw.target_vk, false);
                g_menu_sw.phase = MenuSwitchState::IDLE;
            }
            break;
        default:
            break;
    }
}

void drainInputEvents(dk4::Dk4Runner& runner, uint64_t cur_frame) {
    // 0) Advance menu-switch macro & sail minimum tap-hold pulse
    tickMenuSwitch(runner, cur_frame);
    if (g_sail.dir != 0 && g_sail.pending_stop &&
        (cur_frame >= g_sail.start_frame + 10 || g_sail.hold_steps >= 14)) {
        stopSailRotate(&runner);
    }

    // 1) Release deferred button/key UP events once at least 2 frames (or 3 slices) elapsed
    for (int b = 0; b < 2; ++b) {
        if (g_btn_pending_up[b] && (cur_frame >= g_btn_down_frame[b] + 2 || g_btn_down_steps[b] >= 3)) {
            g_btn_pending_up[b] = false;
            runner.sendMouseButton(b, false);
        }
    }
    for (int k = 0; k < 256; ++k) {
        if (g_key_pending_up[k] && (cur_frame >= g_key_down_frame[k] + 2 || g_key_down_steps[k] >= 3)) {
            g_key_pending_up[k] = false;
            runner.sendKey(static_cast<uint8_t>(k), false);
        }
    }

    // 2) Swap queued UI events out quickly without holding g_input_mutex during guest updates
    std::deque<InputEvent> local;
    {
        std::lock_guard<std::mutex> ilk(g_input_mutex);
        local.swap(g_input_queue);
    }

    for (const auto& ev : local) {
        if (ev.type == InputEvent::MOUSE_MOVE) {
            if (!g_sail.mouse_active) {
                runner.sendMouseMove(ev.a, ev.b);
            } else {
                g_sail.saved_mx = ev.a;
                g_sail.saved_my = ev.b;
            }
        } else if (ev.type == InputEvent::MOUSE_BTN) {
            int b = ev.a;
            bool down = (ev.b != 0);
            if (b < 0 || b > 1) continue;
            if (b == 0) {
                g_user_mouse_l_down = down;
                if (down && g_sail.dir != 0) {
                    // Yield immediately when a click/combo arrives (e.g. R1+A search or L1+R1 sail toggle)
                    stopSailRotate(&runner);
                }
            }
            if (down && runner.isRemasterMacroActive()) {
                runner.clearAutoSailState();
            }
            if (down) {
                if (g_btn_pending_up[b]) {
                    g_btn_pending_up[b] = false;
                    runner.sendMouseButton(b, false);
                }
                runner.sendMouseButton(b, true);
                g_btn_down_frame[b] = cur_frame;
                g_btn_down_steps[b] = 0;
            } else {
                if (cur_frame >= g_btn_down_frame[b] + 2 || g_btn_down_steps[b] >= 3) {
                    g_btn_pending_up[b] = false;
                    runner.sendMouseButton(b, false);
                } else {
                    g_btn_pending_up[b] = true;
                }
            }
        } else if (ev.type == InputEvent::KEY) {
            int k = ev.a & 0xFF;
            bool down = (ev.b != 0);
            if (down && runner.isRemasterMacroActive()) {
                runner.clearAutoSailState();
            }
            // Item G: Pressing Cancel (ESC) in Auto-Sail Sea Chart cleanly returns to Port ('입항한다')
            if (down && k == 0x1B && runner.isInAutoSailMap()) {
                runner.triggerModalAction(4);
                continue;
            }
            if (down) {
                if (g_key_pending_up[k]) {
                    g_key_pending_up[k] = false;
                    runner.sendKey(static_cast<uint8_t>(k), false);
                }
                runner.sendKey(static_cast<uint8_t>(k), true);
                g_key_down_frame[k] = cur_frame;
                g_key_down_steps[k] = 0;
            } else {
                if (cur_frame >= g_key_down_frame[k] + 2 || g_key_down_steps[k] >= 3) {
                    g_key_pending_up[k] = false;
                    runner.sendKey(static_cast<uint8_t>(k), false);
                } else {
                    g_key_pending_up[k] = true;
                }
            }
        } else if (ev.type == InputEvent::SWITCH_MENU) {
            uint8_t vk = static_cast<uint8_t>(ev.a & 0xFF);
            // Clean up any previous in-flight menu switch
            if (g_menu_sw.phase == MenuSwitchState::ESC_HOLD) runner.sendKey(0x1B, false);
            else if (g_menu_sw.phase == MenuSwitchState::TARGET_HOLD) runner.sendKey(g_menu_sw.target_vk, false);

            g_menu_sw.target_vk = vk;
            g_menu_sw.attempts = 0;
            g_menu_sw.phase_frame = cur_frame;
            if (runner.isSubMenuOpen()) {
                runner.sendKey(0x1B, true);
                g_menu_sw.phase = MenuSwitchState::ESC_HOLD;
            } else {
                runner.sendKey(vk, true);
                g_menu_sw.phase = MenuSwitchState::TARGET_HOLD;
            }
        } else if (ev.type == InputEvent::SAIL_ROTATE) {
            int dir = ev.a < 0 ? -1 : (ev.a > 0 ? 1 : 0);
            bool down = (ev.b != 0);
            if (down && dir != 0) {
                if (g_sail.dir != 0 && g_sail.dir != dir) {
                    stopSailRotate(&runner);
                }
                g_sail.dir = dir;
                g_sail.pending_stop = false;
                g_sail.start_frame = cur_frame;
                g_sail.hold_steps = 0;
                runner.sendKey(dir < 0 ? 0x25 : 0x27, true);
                if (!g_user_mouse_l_down && runner.isOceanBaseScreen()) {
                    if (!g_sail.mouse_active) {
                        g_sail.saved_mx = runner.env().mouse_x;
                        g_sail.saved_my = runner.env().mouse_y;
                    }
                    g_sail.mouse_active = true;
                    runner.sendMouseMove(dir < 0 ? 544 : 596, 214);
                    runner.sendMouseButton(0, true);
                }
            } else if (!down && (dir == 0 || dir == g_sail.dir)) {
                if (g_sail.dir != 0) {
                    if (cur_frame >= g_sail.start_frame + 10 || g_sail.hold_steps >= 14) {
                        stopSailRotate(&runner);
                    } else {
                        g_sail.pending_stop = true;
                    }
                }
            }
        }
    }
}

void tickPendingHoldSteps() {
    for (int b = 0; b < 2; ++b) {
        if (g_btn_pending_up[b]) g_btn_down_steps[b]++;
    }
    for (int k = 0; k < 256; ++k) {
        if (g_key_pending_up[k]) g_key_down_steps[k]++;
    }
    if (g_sail.dir != 0 && g_sail.pending_stop) {
        g_sail.hold_steps++;
    }
}

bool g_phase4_canal_enabled = false;
int g_phase4_difficulty_mode = 0;
std::string g_phase4_mod_override_dir;
int g_ingame_menu_flags = 0;

} // namespace

extern "C" {

JNIEXPORT jboolean JNICALL
Java_com_exteins_dk4_NativeBridge_nativeLoadGame(JNIEnv* env, jobject, jstring jGameDir) {
    std::lock_guard<std::mutex> lk(g_mutex);
    g_audio.stop();
    resetInputState();
    const char* dir = env->GetStringUTFChars(jGameDir, nullptr);
    g_runner = std::make_unique<dk4::Dk4Runner>();
    g_runner->setCanalEnabled(g_phase4_canal_enabled);
    g_runner->setDifficultyMode(g_phase4_difficulty_mode);
    g_runner->setModOverrideDir(g_phase4_mod_override_dir);
    g_runner->setIngameMenuFlags(g_ingame_menu_flags);
    bool ok = g_runner->loadGame(dir ? dir : "");
    if (!ok) {
        LOGE("loadGame failed: %s", g_runner->lastError().c_str());
    } else {
        LOGI("Loaded DH4PK.exe from %s", dir ? dir : "");
        g_fb_w.store(g_runner->env().fbWidth(), std::memory_order_relaxed);
        g_fb_h.store(g_runner->env().fbHeight(), std::memory_order_relaxed);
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
Java_com_exteins_dk4_NativeBridge_nativeLoadBoldFont(JNIEnv* env, jobject, jbyteArray jFontBytes) {
    std::lock_guard<std::mutex> lk(g_mutex);
    if (!g_runner || !jFontBytes) return JNI_FALSE;
    jsize len = env->GetArrayLength(jFontBytes);
    jbyte* ptr = env->GetByteArrayElements(jFontBytes, nullptr);
    bool ok = false;
    if (ptr && len > 0) {
        ok = g_runner->loadBoldFontMemory(reinterpret_cast<const uint8_t*>(ptr), static_cast<size_t>(len));
    }
    if (ptr) env->ReleaseByteArrayElements(jFontBytes, ptr, JNI_ABORT);
    LOGI("nativeLoadBoldFont(%d bytes) -> %s", static_cast<int>(len), ok ? "OK" : "FAIL");
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_exteins_dk4_NativeBridge_nativeSetFontTuning(
        JNIEnv*, jobject,
        jint boldMaxPx, jfloat smallScale, jfloat largeScale,
        jfloat gammaSmall, jfloat gammaLarge, jint solidCutSmall, jint ckeyThreshold) {
    std::lock_guard<std::mutex> lk(g_mutex);
    if (!g_runner) return;
    dk4::FontTuning t;
    t.bold_max_px = std::clamp(static_cast<int>(boldMaxPx), 0, 32);
    t.small_scale = std::clamp(static_cast<float>(smallScale), 0.7f, 1.5f);
    t.large_scale = std::clamp(static_cast<float>(largeScale), 0.7f, 1.5f);
    t.gamma_small = std::clamp(static_cast<float>(gammaSmall), 0.2f, 1.5f);
    t.gamma_large = std::clamp(static_cast<float>(gammaLarge), 0.2f, 1.5f);
    t.solid_cut_small = std::clamp(static_cast<int>(solidCutSmall), 64, 255);
    t.ckey_threshold = std::clamp(static_cast<int>(ckeyThreshold), 24, 220);
    g_runner->setFontTuning(t);
    LOGI("nativeSetFontTuning(bold<=%d, s=%.2f, l=%.2f, gs=%.2f, gl=%.2f, cut=%d, ck=%d)",
         t.bold_max_px, t.small_scale, t.large_scale, t.gamma_small, t.gamma_large, t.solid_cut_small, t.ckey_threshold);
}

// Returns: 0 = faulted/exited, 1 = running (no new frame yet), 2 = new frame presented
JNIEXPORT jint JNICALL
Java_com_exteins_dk4_NativeBridge_nativeStepFrameTimed(JNIEnv*, jobject, jint budgetMs) {
    std::lock_guard<std::mutex> lk(g_mutex);
    if (!g_runner) return 0;

    g_runner->env().speed_mult = g_speed_mult.load(std::memory_order_relaxed);
    g_runner->env().audio_mixer.setMasterSfxGain(
        static_cast<float>(g_sfx_gain_x1000.load(std::memory_order_relaxed)) * 0.001f);

    const auto t0 = std::chrono::steady_clock::now();
    const int budget = std::clamp(static_cast<int>(budgetMs), 4, 50);
    const uint64_t start_frame = g_runner->env().frameCounter();

    while (true) {
        drainInputEvents(*g_runner, g_runner->env().frameCounter());
        g_runner->stepFrame(1500000);
        tickPendingHoldSteps();

        g_fb_w.store(g_runner->env().fbWidth(), std::memory_order_relaxed);
        g_fb_h.store(g_runner->env().fbHeight(), std::memory_order_relaxed);

        auto st = g_runner->stats();
        if (st.faulted || st.exited) return 0;

        if (g_runner->env().frameCounter() != start_frame) {
            return 2;
        }
        auto elapsed_ms = std::chrono::duration_cast<std::chrono::milliseconds>(
            std::chrono::steady_clock::now() - t0).count();
        if (elapsed_ms >= budget) {
            return 1;
        }
    }
}

JNIEXPORT jboolean JNICALL
Java_com_exteins_dk4_NativeBridge_nativeStepFrame(JNIEnv*, jobject, jint maxInsns) {
    std::lock_guard<std::mutex> lk(g_mutex);
    if (!g_runner) return JNI_FALSE;
    drainInputEvents(*g_runner, g_runner->env().frameCounter());
    g_runner->stepFrame(static_cast<uint32_t>(maxInsns > 0 ? maxInsns : 2000000));
    tickPendingHoldSteps();
    g_fb_w.store(g_runner->env().fbWidth(), std::memory_order_relaxed);
    g_fb_h.store(g_runner->env().fbHeight(), std::memory_order_relaxed);
    auto st = g_runner->stats();
    return (!st.faulted && !st.exited) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jint JNICALL
Java_com_exteins_dk4_NativeBridge_nativeGetFbWidth(JNIEnv*, jobject) {
    return g_fb_w.load(std::memory_order_relaxed);
}

JNIEXPORT jint JNICALL
Java_com_exteins_dk4_NativeBridge_nativeGetFbHeight(JNIEnv*, jobject) {
    return g_fb_h.load(std::memory_order_relaxed);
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
    const int fw = g_runner->env().fbWidth();
    const int fh = g_runner->env().fbHeight();
    const int copy_w = std::min(static_cast<int>(info.width), fw);
    const int copy_h = std::min(static_cast<int>(info.height), fh);

    for (int y = 0; y < copy_h; ++y) {
        auto* dst = reinterpret_cast<uint32_t*>(reinterpret_cast<uint8_t*>(pixels) + y * info.stride);
        const uint32_t* src = fb.data() + y * fw;
        for (int x = 0; x < copy_w; ++x) {
            uint32_t argb = src[x];
            dst[x] = 0xFF000000u | ((argb & 0x000000FFu) << 16) | (argb & 0x0000FF00u) | ((argb >> 16) & 0x000000FFu);
        }
    }

    AndroidBitmap_unlockPixels(env, bitmap);
    return JNI_TRUE;
}

JNIEXPORT void JNICALL
Java_com_exteins_dk4_NativeBridge_nativeMouseMove(JNIEnv*, jobject, jint x, jint y) {
    std::lock_guard<std::mutex> ilk(g_input_mutex);
    if (!g_input_queue.empty() && g_input_queue.back().type == InputEvent::MOUSE_MOVE) {
        g_input_queue.back().a = static_cast<int>(x);
        g_input_queue.back().b = static_cast<int>(y);
    } else {
        g_input_queue.push_back({InputEvent::MOUSE_MOVE, static_cast<int>(x), static_cast<int>(y)});
    }
}

JNIEXPORT void JNICALL
Java_com_exteins_dk4_NativeBridge_nativeMouseButton(JNIEnv*, jobject, jint button, jboolean down) {
    std::lock_guard<std::mutex> ilk(g_input_mutex);
    g_input_queue.push_back({InputEvent::MOUSE_BTN, static_cast<int>(button), down == JNI_TRUE ? 1 : 0});
}

JNIEXPORT void JNICALL
Java_com_exteins_dk4_NativeBridge_nativeKey(JNIEnv*, jobject, jint vk, jboolean down) {
    std::lock_guard<std::mutex> ilk(g_input_mutex);
    g_input_queue.push_back({InputEvent::KEY, static_cast<int>(vk & 0xFF), down == JNI_TRUE ? 1 : 0});
}

JNIEXPORT void JNICALL
Java_com_exteins_dk4_NativeBridge_nativeSwitchMenu(JNIEnv*, jobject, jint vk) {
    std::lock_guard<std::mutex> ilk(g_input_mutex);
    g_input_queue.push_back({InputEvent::SWITCH_MENU, static_cast<int>(vk & 0xFF), 1});
}

JNIEXPORT void JNICALL
Java_com_exteins_dk4_NativeBridge_nativeSailRotate(JNIEnv*, jobject, jint dir, jboolean down) {
    std::lock_guard<std::mutex> ilk(g_input_mutex);
    g_input_queue.push_back({InputEvent::SAIL_ROTATE, static_cast<int>(dir), down == JNI_TRUE ? 1 : 0});
}

JNIEXPORT void JNICALL
Java_com_exteins_dk4_NativeBridge_nativeSetSpeedMult(JNIEnv*, jobject, jint mult) {
    g_speed_mult.store(std::clamp(static_cast<int>(mult), 1, 4), std::memory_order_relaxed);
}

JNIEXPORT void JNICALL
Java_com_exteins_dk4_NativeBridge_nativeSetAudioPaused(JNIEnv*, jobject, jboolean paused) {
    g_audio.setPaused(paused == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_exteins_dk4_NativeBridge_nativeSetSfxVolume(JNIEnv*, jobject, jfloat gain) {
    int g = std::clamp(static_cast<int>(gain * 1000.0f), 0, 2000);
    g_sfx_gain_x1000.store(g, std::memory_order_relaxed);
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

JNIEXPORT jboolean JNICALL
Java_com_exteins_dk4_NativeBridge_nativeSaveState(JNIEnv* env, jobject, jstring jPath) {
    std::lock_guard<std::mutex> lk(g_mutex);
    if (!g_runner || !jPath) return JNI_FALSE;
    const char* p = env->GetStringUTFChars(jPath, nullptr);
    bool ok = p && g_runner->saveState(p);
    if (!ok) LOGE("saveState failed: %s", g_runner->lastError().c_str());
    if (p) env->ReleaseStringUTFChars(jPath, p);
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_exteins_dk4_NativeBridge_nativeLoadState(JNIEnv* env, jobject, jstring jPath) {
    std::lock_guard<std::mutex> lk(g_mutex);
    if (!g_runner || !jPath) return JNI_FALSE;
    resetInputState();
    const char* p = env->GetStringUTFChars(jPath, nullptr);
    bool ok = p && g_runner->loadState(p);
    if (ok) {
        g_runner->clearAutoSailState();
        g_fb_w.store(g_runner->env().fbWidth(), std::memory_order_relaxed);
        g_fb_h.store(g_runner->env().fbHeight(), std::memory_order_relaxed);
    } else {
        LOGE("loadState failed: %s", g_runner->lastError().c_str());
    }
    if (p) env->ReleaseStringUTFChars(jPath, p);
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jstring JNICALL
Java_com_exteins_dk4_NativeBridge_nativeGetFault(JNIEnv* env, jobject) {
    std::lock_guard<std::mutex> lk(g_mutex);
    std::string msg = g_runner ? g_runner->faultMessage() : "";
    return env->NewStringUTF(msg.c_str());
}

JNIEXPORT jstring JNICALL
Java_com_exteins_dk4_NativeBridge_nativeGetGameStatusJson(JNIEnv* env, jobject) {
    std::lock_guard<std::mutex> lk(g_mutex);
    std::string s = g_runner ? g_runner->getGameStatusJson() : "{}";
    return env->NewStringUTF(s.c_str());
}

JNIEXPORT jstring JNICALL
Java_com_exteins_dk4_NativeBridge_nativeGetMarketAdviceJson(JNIEnv* env, jobject) {
    std::lock_guard<std::mutex> lk(g_mutex);
    std::string s = g_runner ? g_runner->getMarketAdviceJson() : "";
    return env->NewStringUTF(s.c_str());
}

JNIEXPORT jstring JNICALL
Java_com_exteins_dk4_NativeBridge_nativeGetConnectedCitiesJson(JNIEnv* env, jobject) {
    std::lock_guard<std::mutex> lk(g_mutex);
    std::string s = g_runner ? g_runner->getConnectedCitiesJson() : "{}";
    return env->NewStringUTF(s.c_str());
}

JNIEXPORT jstring JNICALL
Java_com_exteins_dk4_NativeBridge_nativeGetScenarioGuideJson(JNIEnv* env, jobject) {
    std::lock_guard<std::mutex> lk(g_mutex);
    std::string s = g_runner ? g_runner->getScenarioGuideJson() : "{}";
    return env->NewStringUTF(s.c_str());
}

JNIEXPORT jstring JNICALL
Java_com_exteins_dk4_NativeBridge_nativeGetWorldDashboardJson(JNIEnv* env, jobject) {
    std::lock_guard<std::mutex> lk(g_mutex);
    std::string s = g_runner ? g_runner->getWorldDashboardJson() : "{}";
    return env->NewStringUTF(s.c_str());
}

JNIEXPORT void JNICALL
Java_com_exteins_dk4_NativeBridge_nativePortQuickAction(JNIEnv*, jobject, jint action) {
    std::lock_guard<std::mutex> lk(g_mutex);
    if (!g_runner) return;
    stopSailRotate(g_runner.get());
    g_runner->queuePortQuickAction(static_cast<int>(action));
}

JNIEXPORT void JNICALL
Java_com_exteins_dk4_NativeBridge_nativeStartAutoSail(JNIEnv*, jobject, jint targetCityId) {
    std::lock_guard<std::mutex> lk(g_mutex);
    if (!g_runner) return;
    stopSailRotate(g_runner.get());
    g_runner->queueAutoSail(static_cast<int>(targetCityId));
}

JNIEXPORT jstring JNICALL
Java_com_exteins_dk4_NativeBridge_nativeConsumeAutoSailStatus(JNIEnv* env, jobject) {
    std::lock_guard<std::mutex> lk(g_mutex);
    std::string s = g_runner ? g_runner->consumeAutoSailStatus() : "";
    return env->NewStringUTF(s.c_str());
}

JNIEXPORT void JNICALL
Java_com_exteins_dk4_NativeBridge_nativeSetAutoSailTrim(JNIEnv*, jobject, jboolean enabled) {
    std::lock_guard<std::mutex> lk(g_mutex);
    if (!g_runner) return;
    g_runner->setAutoSailTrim(enabled == JNI_TRUE);
}

JNIEXPORT jboolean JNICALL
Java_com_exteins_dk4_NativeBridge_nativeModalAction(JNIEnv*, jobject, jint action) {
    std::lock_guard<std::mutex> lk(g_mutex);
    if (!g_runner) return JNI_FALSE;
    stopSailRotate(g_runner.get());
    return g_runner->triggerModalAction(static_cast<int>(action)) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_exteins_dk4_NativeBridge_nativeGrantDiscoveryGold(JNIEnv*, jobject, jint goldDelta) {
    std::lock_guard<std::mutex> lk(g_mutex);
    if (!g_runner) return JNI_FALSE;
    return g_runner->grantDiscoveryGold(static_cast<int>(goldDelta)) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jstring JNICALL
Java_com_exteins_dk4_NativeBridge_nativeGetTradeRoutesJson(JNIEnv* env, jobject) {
    std::lock_guard<std::mutex> lk(g_mutex);
    std::string s = g_runner ? g_runner->getTradeRoutesJson() : "{}";
    return env->NewStringUTF(s.c_str());
}

JNIEXPORT jstring JNICALL
Java_com_exteins_dk4_NativeBridge_nativeGetFleetCommandJson(JNIEnv* env, jobject) {
    std::lock_guard<std::mutex> lk(g_mutex);
    std::string s = g_runner ? g_runner->getFleetCommandJson() : "{}";
    return env->NewStringUTF(s.c_str());
}

JNIEXPORT void JNICALL
Java_com_exteins_dk4_NativeBridge_nativeSetPhase4Config(
    JNIEnv* env, jobject, jboolean canalEnabled, jint difficultyMode, jstring jModOverrideDir) {
    std::lock_guard<std::mutex> lk(g_mutex);
    g_phase4_canal_enabled = (canalEnabled == JNI_TRUE);
    g_phase4_difficulty_mode = static_cast<int>(difficultyMode);
    if (jModOverrideDir) {
        const char* p = env->GetStringUTFChars(jModOverrideDir, nullptr);
        g_phase4_mod_override_dir = p ? p : "";
        if (p) env->ReleaseStringUTFChars(jModOverrideDir, p);
    } else {
        g_phase4_mod_override_dir.clear();
    }
    if (g_runner) {
        g_runner->setCanalEnabled(g_phase4_canal_enabled);
        g_runner->setDifficultyMode(g_phase4_difficulty_mode);
        g_runner->setModOverrideDir(g_phase4_mod_override_dir);
    }
}

JNIEXPORT jboolean JNICALL
Java_com_exteins_dk4_NativeBridge_nativeHasCanalMap(JNIEnv*, jobject) {
    std::lock_guard<std::mutex> lk(g_mutex);
    return (g_runner && g_runner->hasCanalMap()) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_exteins_dk4_NativeBridge_nativeUnlockConditionalCanal(JNIEnv*, jobject, jint costGold) {
    std::lock_guard<std::mutex> lk(g_mutex);
    if (!g_runner) return JNI_FALSE;
    bool ok = g_runner->unlockConditionalCanal(static_cast<int>(costGold));
    if (ok) g_phase4_canal_enabled = true;
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_exteins_dk4_NativeBridge_nativeDetachFigurehead(JNIEnv*, jobject, jint shipSlot) {
    std::lock_guard<std::mutex> lk(g_mutex);
    if (!g_runner) return JNI_FALSE;
    return g_runner->detachShipFigurehead(static_cast<int>(shipSlot)) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_exteins_dk4_NativeBridge_nativeRecruitAllStarMate(JNIEnv*, jobject, jint charId) {
    std::lock_guard<std::mutex> lk(g_mutex);
    if (!g_runner) return JNI_FALSE;
    return g_runner->recruitAllStarMate(static_cast<int>(charId)) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_exteins_dk4_NativeBridge_nativeApplySandboxAction(JNIEnv*, jobject, jint action, jint param) {
    std::lock_guard<std::mutex> lk(g_mutex);
    if (!g_runner) return JNI_FALSE;
    return g_runner->applySandboxAction(static_cast<int>(action), static_cast<int>(param)) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_exteins_dk4_NativeBridge_nativeSetIngameMenuFlags(JNIEnv*, jobject, jint mask) {
    std::lock_guard<std::mutex> lk(g_mutex);
    g_ingame_menu_flags = static_cast<int>(mask);
    if (g_runner) {
        g_runner->setIngameMenuFlags(g_ingame_menu_flags);
    }
}

JNIEXPORT jint JNICALL
Java_com_exteins_dk4_NativeBridge_nativeConsumeIngameMenuAction(JNIEnv*, jobject) {
    std::lock_guard<std::mutex> lk(g_mutex);
    if (!g_runner) return 0;
    return static_cast<jint>(g_runner->consumeIngameMenuAction());
}

JNIEXPORT jint JNICALL
Java_com_exteins_dk4_NativeBridge_nativeApplyCabinAssignments(
    JNIEnv* env, jobject, jintArray jSlots, jintArray jCharIds) {
    std::lock_guard<std::mutex> lk(g_mutex);
    if (!g_runner || !jSlots || !jCharIds) return 0;
    jsize n1 = env->GetArrayLength(jSlots);
    jsize n2 = env->GetArrayLength(jCharIds);
    jsize n = (n1 < n2) ? n1 : n2;
    if (n <= 0) return 0;
    jint* slots = env->GetIntArrayElements(jSlots, nullptr);
    jint* chars = env->GetIntArrayElements(jCharIds, nullptr);
    std::vector<std::pair<int, int>> pairs;
    pairs.reserve(static_cast<size_t>(n));
    for (jsize i = 0; i < n; ++i) {
        pairs.emplace_back(static_cast<int>(slots[i]), static_cast<int>(chars[i]));
    }
    env->ReleaseIntArrayElements(jSlots, slots, JNI_ABORT);
    env->ReleaseIntArrayElements(jCharIds, chars, JNI_ABORT);
    return static_cast<jint>(g_runner->applyCabinAssignments(pairs));
}

JNIEXPORT jstring JNICALL
Java_com_exteins_dk4_NativeBridge_nativeStartCoordAutoSail(
    JNIEnv* env, jobject, jint wx, jint wy, jstring jLabel) {
    std::lock_guard<std::mutex> lk(g_mutex);
    if (!g_runner) return env->NewStringUTF("err:게임이 로드되지 않았습니다");
    std::string label;
    if (jLabel) {
        const char* p = env->GetStringUTFChars(jLabel, nullptr);
        if (p) {
            label = p;
            env->ReleaseStringUTFChars(jLabel, p);
        }
    }
    std::string res = g_runner->startCoordAutoSail(static_cast<int>(wx), static_cast<int>(wy), label);
    return env->NewStringUTF(res.c_str());
}

JNIEXPORT void JNICALL
Java_com_exteins_dk4_NativeBridge_nativeCancelCoordAutoSail(JNIEnv*, jobject) {
    std::lock_guard<std::mutex> lk(g_mutex);
    if (g_runner) g_runner->cancelCoordAutoSail();
}

JNIEXPORT jstring JNICALL
Java_com_exteins_dk4_NativeBridge_nativeConsumeCoordNavStatus(JNIEnv* env, jobject) {
    std::lock_guard<std::mutex> lk(g_mutex);
    if (!g_runner) return env->NewStringUTF("");
    std::string s = g_runner->consumeCoordNavStatus();
    return env->NewStringUTF(s.c_str());
}

} // extern "C"
