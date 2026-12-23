#include "dk4/runner.h"
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <string>

static void printUsage(const char* prog) {
    std::printf(
        "Usage: %s --game-dir <path> [options]\n"
        "Options:\n"
        "  --exe <name>          Executable filename (default: DH4PK.exe)\n"
        "  --max-steps <N>       Max stepFrame iterations (default: 400)\n"
        "  --insns-per-step <N>  Max instructions per step (default: 2000000)\n"
        "  --dump-png <path>     Save framebuffer PNG when non-black frame renders or at end\n"
        "  --stop-at-winmain     Stop as soon as WinMain is entered (Milestone 1)\n"
        "  --stop-at-frame <N>   Stop after N non-black frames are presented (Milestone 2)\n"
        "  --trace-api           Log every HLE API call\n",
        prog);
}

int main(int argc, char** argv) {
    std::string game_dir;
    std::string exe_name = "DH4PK.exe";
    std::string dump_png;
    int max_steps = 400;
    uint32_t insns_per_step = 2000000;
    bool stop_at_winmain = false;
    uint64_t stop_at_frame = 0;
    bool trace_api = false;

    for (int i = 1; i < argc; ++i) {
        std::string a = argv[i];
        if (a == "--game-dir" && i + 1 < argc) game_dir = argv[++i];
        else if (a == "--exe" && i + 1 < argc) exe_name = argv[++i];
        else if (a == "--dump-png" && i + 1 < argc) dump_png = argv[++i];
        else if (a == "--max-steps" && i + 1 < argc) max_steps = std::atoi(argv[++i]);
        else if (a == "--insns-per-step" && i + 1 < argc) insns_per_step = static_cast<uint32_t>(std::strtoul(argv[++i], nullptr, 10));
        else if (a == "--stop-at-winmain") stop_at_winmain = true;
        else if (a == "--stop-at-frame" && i + 1 < argc) stop_at_frame = std::strtoull(argv[++i], nullptr, 10);
        else if (a == "--trace-api") trace_api = true;
        else if (a == "--help" || a == "-h") { printUsage(argv[0]); return 0; }
        else { std::fprintf(stderr, "Unknown arg: %s\n", a.c_str()); return 1; }
    }

    if (game_dir.empty()) {
        printUsage(argv[0]);
        return 1;
    }

    dk4::Dk4Runner runner;
    runner.setTraceApi(trace_api);

    if (!runner.loadGame(game_dir, exe_name)) {
        std::fprintf(stderr, "[ERROR] Failed to load game: %s\n", runner.lastError().c_str());
        return 1;
    }

    bool reported_winmain = false;
    uint64_t non_black_frames = 0;
    uint64_t last_frame_counter = 0;

    for (int s = 0; s < max_steps; ++s) {
        runner.stepFrame(insns_per_step);
        auto st = runner.stats();

        if (st.reached_winmain && !reported_winmain) {
            reported_winmain = true;
            std::printf("[MILESTONE 1] Entered WinMain (0x%08X) at insn=%llu!\n",
                        dk4::DH4PK_WINMAIN_VA, static_cast<unsigned long long>(st.total_insns));
            std::fflush(stdout);
            if (stop_at_winmain) break;
        }

        if (st.frames != last_frame_counter) {
            last_frame_counter = st.frames;
            if (runner.env().hasNonBlackFrame()) {
                non_black_frames++;
                std::printf("[FRAME] #%llu (non-black #%llu) %dx%d at insn=%llu\n",
                            static_cast<unsigned long long>(st.frames),
                            static_cast<unsigned long long>(non_black_frames),
                            runner.env().fbWidth(), runner.env().fbHeight(),
                            static_cast<unsigned long long>(st.total_insns));
                std::fflush(stdout);
                if (stop_at_frame > 0 && non_black_frames >= stop_at_frame) {
                    break;
                }
            }
        }

        if (st.faulted) {
            std::fprintf(stderr, "[FAULT] %s (EIP=0x%08X ESP=0x%08X EAX=0x%08X insns=%llu)\n",
                         runner.faultMessage().c_str(),
                         runner.cpu().eip, runner.cpu().regs[dk4::ESP], runner.cpu().regs[dk4::EAX],
                         static_cast<unsigned long long>(st.total_insns));
            break;
        }
        if (st.exited) {
            std::printf("[EXIT] Process exited cleanly with code %u at insn=%llu\n",
                        runner.env().exitCode(), static_cast<unsigned long long>(st.total_insns));
            break;
        }
    }

    auto st = runner.stats();
    std::printf("[SUMMARY] insns=%llu frames=%llu non_black=%llu winmain=%s fault=%s exit=%s\n",
                static_cast<unsigned long long>(st.total_insns),
                static_cast<unsigned long long>(st.frames),
                static_cast<unsigned long long>(non_black_frames),
                st.reached_winmain ? "YES" : "NO",
                st.faulted ? "YES" : "NO",
                st.exited ? "YES" : "NO");

    if (!runner.env().unimplCounts().empty()) {
        std::printf("[UNIMPL APIs]\n");
        for (const auto& kv : runner.env().unimplCounts()) {
            std::printf("  %-40s x%u\n", kv.first.c_str(), kv.second);
        }
    }

    if (!dump_png.empty()) {
        if (runner.dumpFramebufferPng(dump_png)) {
            std::printf("[PNG] Saved %dx%d framebuffer to %s (non_black=%s)\n",
                        runner.env().fbWidth(), runner.env().fbHeight(), dump_png.c_str(),
                        runner.env().hasNonBlackFrame() ? "YES" : "NO");
        } else {
            std::fprintf(stderr, "[PNG] Failed to write %s\n", dump_png.c_str());
        }
    }

    return st.faulted ? 2 : 0;
}
