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

    StepStats stats() const;
    const std::string& lastError() const { return last_error_; }
    const std::string& faultMessage() const { return cpu_.fault_msg; }

    GuestMemory& memory() { return mem_; }
    X86Cpu& cpu() { return cpu_; }
    Win32Env& env() { return env_; }

private:
    GuestMemory mem_;
    X86Cpu cpu_;
    Win32Env env_;
    bool reached_winmain_ = false;
    std::string last_error_;
};

} // namespace dk4
