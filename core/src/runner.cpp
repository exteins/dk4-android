#include "dk4/runner.h"
#include "dk4/png_writer.h"

namespace dk4 {

Dk4Runner::Dk4Runner()
    : mem_(), cpu_(mem_), env_(mem_, cpu_) {}

bool Dk4Runner::loadGame(const std::string& game_dir, const std::string& exe_name) {
    mem_.reset();
    cpu_.reset();
    env_.reset();
    reached_winmain_ = false;
    last_error_.clear();

    env_.setGameDir(game_dir);
    if (!env_.loadMainExe(exe_name, last_error_)) {
        return false;
    }

    // Hook DH4PK.exe WinMain entry address so Milestone 1 is detected cleanly without modifying execution
    cpu_.addEipHook(DH4PK_WINMAIN_VA, [this](X86Cpu&) -> bool {
        reached_winmain_ = true;
        return false; // continue executing WinMain normally
    });

    return true;
}

void Dk4Runner::stepFrame(uint32_t max_insns) {
    if (cpu_.faulted || env_.processExited()) return;
    env_.empty_peek_count = 0;
    cpu_.run(max_insns);
    // Advance virtual clock scaled by speed_mult (1x / 2x / 4x)
    int mult = env_.speed_mult > 0 ? env_.speed_mult : 1;
    env_.advanceTimeMs(static_cast<uint32_t>(16 * mult));
}

void Dk4Runner::sendMouseMove(int x, int y) {
    env_.setMousePos(x, y);
}

void Dk4Runner::sendMouseButton(int button, bool down) {
    env_.setMouseButton(button, down);
}

void Dk4Runner::sendKey(uint8_t vk, bool down) {
    env_.setKeyState(vk, down);
}

bool Dk4Runner::dumpFramebufferPng(const std::string& path) const {
    return writePngArgb(path, env_.fbWidth(), env_.fbHeight(), env_.fbArgb());
}

StepStats Dk4Runner::stats() const {
    StepStats s;
    s.total_insns = cpu_.insn_count;
    s.frames = env_.frameCounter();
    s.reached_winmain = reached_winmain_;
    s.faulted = cpu_.faulted;
    s.exited = env_.processExited();
    return s;
}

} // namespace dk4
