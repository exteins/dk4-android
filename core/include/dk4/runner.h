#pragma once
#include "dk4/memory.h"
#include "dk4/win32_env.h"
#include "dk4/x86_cpu.h"
#include <cstdint>
#include <string>

namespace dk4 {

// Known DH4PK.exe (Korean Power-Up Kit, 1,732,608 B) landmarks
constexpr uint32_t DH4PK_WINMAIN_VA = 0x00402707u;

struct StepStats {
    uint64_t total_insns = 0;
    uint64_t frames = 0;
    bool reached_winmain = false;
    bool faulted = false;
    bool exited = false;
};

class Dk4Runner {
public:
    Dk4Runner();

    bool loadGame(const std::string& game_dir, const std::string& exe_name = "DH4PK.exe");
    bool loadFontFile(const std::string& path) { return env_.loadFontFile(path); }
    bool loadFontMemory(const uint8_t* data, size_t len) { return env_.loadFontMemory(data, len); }
    void setTraceApi(bool enable) { env_.setTraceApi(enable); }

    // Execute up to max_insns (yielding early on frame present or idle PeekMessage).
    void stepFrame(uint32_t max_insns = 2000000);

    void sendMouseMove(int x, int y);
    void sendMouseButton(int button, bool down);
    void sendKey(uint8_t vk, bool down);

    bool dumpFramebufferPng(const std::string& path) const;
    bool saveState(const std::string& path);
    bool loadState(const std::string& path);

    bool isSubMenuOpen() const;
    bool isOceanBaseScreen() const;
    bool isInPort() const;
    bool isInOcean() const;
    bool isInAutoSailMap() const;
    bool isInMarketTrade() const;
    int currentPortId() const;

    // v0.6.0 Remaster live RAM readers (JSON UTF-8)
    std::string getMarketAdviceJson() const;
    std::string getConnectedCitiesJson() const;
    std::string getScenarioGuideJson() const;
    std::string getGameStatusJson() const;

    // v0.6.0 Harbor auto-depart, port quick-actions & auto-sail macro controls
    // action: 0=선원모집, 1=상업투자, 2=군사투자, 3=자동출항
    void queuePortQuickAction(int action);
    void queueAutoSail(int target_city_id);
    void clearAutoSailState();
    std::string consumeAutoSailStatus();

    StepStats stats() const;
    const std::string& lastError() const { return last_error_; }
    const std::string& faultMessage() const { return cpu_.fault_msg; }

    GuestMemory& memory() { return mem_; }
    X86Cpu& cpu() { return cpu_; }
    Win32Env& env() { return env_; }

private:
    void installRemasterHooks();
    void tickRemasterMacro();

    struct MacroStep {
        enum Kind { WAIT, CLICK, KEY_TAP, UNTIL_LEAVE_PORT } kind = WAIT;
        int a = 0; // x or vk or frames
        int b = 0; // y or hold_frames
    };

    GuestMemory mem_;
    X86Cpu cpu_;
    Win32Env env_;
    bool reached_winmain_ = false;
    std::string last_error_;

    int departure_auto_choice_ = -1;
    int pending_autosail_from_ = -1;
    int pending_autosail_to_ = -1;
    std::string autosail_status_;

    // Automated Port / Auto-Sail macro runner
    std::vector<MacroStep> macro_steps_;
    size_t macro_idx_ = 0;
    uint64_t macro_phase_frame_ = 0;
    bool macro_unwinding_ = false;
    bool macro_input_active_ = false;
    int macro_unwind_tries_ = 0;
    int macro_leave_taps_ = 0;
};

} // namespace dk4
