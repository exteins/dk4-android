#include "dk4/runner.h"
#include <algorithm>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <string>
#include <unordered_map>
#include <vector>

struct ScriptEvent {
    enum Type { CLICK_L, CLICK_R, KEY, DUMP_PNG, SAVE_STATE, LOAD_STATE, PORT_ACTION, AUTO_SAIL, DUMP_REMASTER };
    Type type;
    uint64_t frame = 0; // non-black frame trigger
    int x = 0;
    int y = 0;
    uint8_t vk = 0;
    std::string path;
    bool fired = false;
};

static void printUsage(const char* prog) {
    std::printf(
        "Usage: %s --game-dir <path> [options]\n"
        "Options:\n"
        "  --exe <name>          Executable filename (default: DH4PK.exe)\n"
        "  --font <path>         Path to Korean TTF font (e.g. Galmuri11.ttf)\n"
        "  --max-steps <N>       Max stepFrame iterations (default: 400)\n"
        "  --insns-per-step <N>  Max instructions per step (default: 2000000)\n"
        "  --dump-png <path>     Save final framebuffer PNG\n"
        "  --dump-at <F:path>    Save framebuffer PNG when non-black frame reaches F\n"
        "  --click <F:X:Y>       Left-click at (X,Y) when non-black frame reaches F (held for 3 steps)\n"
        "  --rclick <F:X:Y>      Right-click at (X,Y) when non-black frame reaches F\n"
        "  --key <F:VK[:STEPS]>  Press virtual key VK (decimal or 0x hex) at non-black frame F\n"
        "  --save-state <F:path> Save instant state at non-black frame F\n"
        "  --load-state <F:path> Load instant state at non-black frame F\n"
        "  --stop-at-winmain     Stop as soon as WinMain is entered (Milestone 1)\n"
        "  --stop-at-frame <N>   Stop after N non-black frames are presented\n"
        "  --trace-api           Log every HLE API call\n",
        prog);
}

int main(int argc, char** argv) {
    std::string game_dir;
    std::string exe_name = "DH4PK.exe";
    std::string font_path;
    std::string bold_font_path;
    std::string font_tuning_str;
    std::string dump_png;
    int max_steps = 400;
    uint32_t insns_per_step = 2000000;
    bool stop_at_winmain = false;
    uint64_t stop_at_frame = 0;
    bool trace_api = false;
    std::vector<ScriptEvent> events;

    for (int i = 1; i < argc; ++i) {
        std::string a = argv[i];
        if (a == "--game-dir" && i + 1 < argc) game_dir = argv[++i];
        else if (a == "--exe" && i + 1 < argc) exe_name = argv[++i];
        else if (a == "--font" && i + 1 < argc) font_path = argv[++i];
        else if (a == "--bold-font" && i + 1 < argc) bold_font_path = argv[++i];
        else if (a == "--font-tuning" && i + 1 < argc) font_tuning_str = argv[++i];
        else if (a == "--dump-png" && i + 1 < argc) dump_png = argv[++i];
        else if (a == "--max-steps" && i + 1 < argc) max_steps = std::atoi(argv[++i]);
        else if (a == "--insns-per-step" && i + 1 < argc) insns_per_step = static_cast<uint32_t>(std::strtoul(argv[++i], nullptr, 10));
        else if (a == "--stop-at-winmain") stop_at_winmain = true;
        else if (a == "--stop-at-frame" && i + 1 < argc) stop_at_frame = std::strtoull(argv[++i], nullptr, 10);
        else if (a == "--trace-api") trace_api = true;
        else if ((a == "--click" || a == "--rclick") && i + 1 < argc) {
            std::string spec = argv[++i];
            unsigned long long f = 0; int x = 0, y = 0;
            if (std::sscanf(spec.c_str(), "%llu:%d:%d", &f, &x, &y) == 3) {
                events.push_back({a == "--click" ? ScriptEvent::CLICK_L : ScriptEvent::CLICK_R, f, x, y, 0, "", false});
            }
        } else if (a == "--key" && i + 1 < argc) {
            std::string spec = argv[++i];
            auto sep = spec.find(':');
            if (sep != std::string::npos) {
                uint64_t f = std::strtoull(spec.substr(0, sep).c_str(), nullptr, 10);
                std::string rest = spec.substr(sep + 1);
                int hold = 4;
                auto sep2 = rest.find(':');
                if (sep2 != std::string::npos) {
                    hold = std::atoi(rest.substr(sep2 + 1).c_str());
                    rest = rest.substr(0, sep2);
                }
                uint32_t vk = static_cast<uint32_t>(std::strtoul(rest.c_str(), nullptr, 0));
                events.push_back({ScriptEvent::KEY, f, hold, 0, static_cast<uint8_t>(vk), "", false});
            }
        } else if (a == "--spam-click" && i + 1 < argc) {
            std::string spec = argv[++i];
            unsigned long long f0 = 0, f1 = 0, stp = 20; int x = 0, y = 0;
            if (std::sscanf(spec.c_str(), "%llu:%llu:%llu:%d:%d", &f0, &f1, &stp, &x, &y) == 5 && stp > 0) {
                for (unsigned long long f = f0; f <= f1; f += stp) {
                    events.push_back({ScriptEvent::CLICK_L, f, x, y, 0, "", false});
                }
            }
        } else if ((a == "--dump-at" || a == "--save-state" || a == "--load-state") && i + 1 < argc) {
            std::string spec = argv[++i];
            auto sep = spec.find(':');
            if (sep != std::string::npos) {
                uint64_t f = std::strtoull(spec.substr(0, sep).c_str(), nullptr, 10);
                ScriptEvent::Type tp = (a == "--dump-at") ? ScriptEvent::DUMP_PNG
                                     : (a == "--save-state" ? ScriptEvent::SAVE_STATE : ScriptEvent::LOAD_STATE);
                events.push_back({tp, f, 0, 0, 0, spec.substr(sep + 1), false});
            }
        } else if ((a == "--port-action" || a == "--auto-sail") && i + 1 < argc) {
            std::string spec = argv[++i];
            unsigned long long f = 0; int val = 0;
            if (std::sscanf(spec.c_str(), "%llu:%d", &f, &val) == 2) {
                events.push_back({a == "--port-action" ? ScriptEvent::PORT_ACTION : ScriptEvent::AUTO_SAIL,
                                  f, val, 0, 0, "", false});
            }
        } else if (a == "--dump-remaster" && i + 1 < argc) {
            uint64_t f = std::strtoull(argv[++i], nullptr, 10);
            events.push_back({ScriptEvent::DUMP_REMASTER, f, 0, 0, 0, "", false});
        } else if (a == "--help" || a == "-h") { printUsage(argv[0]); return 0; }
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

    if (!font_path.empty()) {
        if (runner.loadFontFile(font_path)) {
            std::printf("[FONT] Loaded Korean font: %s\n", font_path.c_str());
        } else {
            std::fprintf(stderr, "[FONT] Warning: failed to load %s\n", font_path.c_str());
        }
    }
    if (!bold_font_path.empty()) {
        if (runner.loadBoldFontFile(bold_font_path)) {
            std::printf("[FONT] Loaded Korean bold font: %s\n", bold_font_path.c_str());
        } else {
            std::fprintf(stderr, "[FONT] Warning: failed to load %s\n", bold_font_path.c_str());
        }
    }
    if (!font_tuning_str.empty()) {
        dk4::FontTuning ft;
        if (std::sscanf(font_tuning_str.c_str(), "%d:%f:%f:%f:%f:%d:%d",
                        &ft.bold_max_px, &ft.small_scale, &ft.large_scale,
                        &ft.gamma_small, &ft.gamma_large, &ft.solid_cut_small, &ft.ckey_threshold) == 7) {
            runner.setFontTuning(ft);
        }
    }

    bool reported_winmain = false;
    uint64_t non_black_frames = 0;
    uint64_t last_frame_counter = 0;

    // Active held input countdowns (so DirectInput polling reliably catches press & release!)
    int hold_l_steps = 0;
    int hold_r_steps = 0;
    int hold_key_steps = 0;
    uint8_t held_vk = 0;

    std::unordered_map<uint32_t, uint32_t> hot_eips;

    for (int s = 0; s < max_steps; ++s) {
        // Release held inputs after hold duration
        if (hold_l_steps > 0 && --hold_l_steps == 0) runner.sendMouseButton(0, false);
        if (hold_r_steps > 0 && --hold_r_steps == 0) runner.sendMouseButton(1, false);
        if (hold_key_steps > 0 && --hold_key_steps == 0) runner.sendKey(held_vk, false);

        // Fire scripted events scheduled at current non_black_frames
        for (auto& ev : events) {
            if (!ev.fired && non_black_frames >= ev.frame) {
                ev.fired = true;
                if (ev.type == ScriptEvent::CLICK_L) {
                    std::printf("[INPUT] Frame %llu: Left-Click (%d, %d)\n",
                                static_cast<unsigned long long>(non_black_frames), ev.x, ev.y);
                    runner.sendMouseMove(ev.x, ev.y);
                    runner.sendMouseButton(0, true);
                    hold_l_steps = 4;
                } else if (ev.type == ScriptEvent::CLICK_R) {
                    std::printf("[INPUT] Frame %llu: Right-Click (%d, %d)\n",
                                static_cast<unsigned long long>(non_black_frames), ev.x, ev.y);
                    runner.sendMouseMove(ev.x, ev.y);
                    runner.sendMouseButton(1, true);
                    hold_r_steps = 4;
                } else if (ev.type == ScriptEvent::KEY) {
                    std::printf("[INPUT] Frame %llu: Key 0x%02X (hold=%d)\n",
                                static_cast<unsigned long long>(non_black_frames), ev.vk, ev.x);
                    held_vk = ev.vk;
                    runner.sendKey(ev.vk, true);
                    hold_key_steps = ev.x > 0 ? ev.x : 4;
                } else if (ev.type == ScriptEvent::DUMP_PNG) {
                    if (runner.dumpFramebufferPng(ev.path)) {
                        std::printf("[PNG] Frame %llu: Saved %s\n",
                                    static_cast<unsigned long long>(non_black_frames), ev.path.c_str());
                    }
                } else if (ev.type == ScriptEvent::SAVE_STATE) {
                    bool ok = runner.saveState(ev.path);
                    std::printf("[STATE] Frame %llu: saveState(%s) -> %s\n",
                                static_cast<unsigned long long>(non_black_frames), ev.path.c_str(), ok ? "OK" : "FAIL");
                } else if (ev.type == ScriptEvent::LOAD_STATE) {
                    bool ok = runner.loadState(ev.path);
                    std::printf("[STATE] Frame %llu: loadState(%s) -> %s\n",
                                static_cast<unsigned long long>(non_black_frames), ev.path.c_str(), ok ? "OK" : "FAIL");
                    last_frame_counter = runner.env().frameCounter();
                } else if (ev.type == ScriptEvent::PORT_ACTION) {
                    std::printf("[REMASTER] Frame %llu: queuePortQuickAction(%d)\n",
                                static_cast<unsigned long long>(non_black_frames), ev.x);
                    runner.queuePortQuickAction(ev.x);
                } else if (ev.type == ScriptEvent::AUTO_SAIL) {
                    std::printf("[REMASTER] Frame %llu: queueAutoSail(%d)\n",
                                static_cast<unsigned long long>(non_black_frames), ev.x);
                    runner.queueAutoSail(ev.x);
                } else if (ev.type == ScriptEvent::DUMP_REMASTER) {
                    std::printf("[REMASTER] Frame %llu:\n  STATUS: %s\n  MARKET: %s\n  CITIES: %s\n  GUIDE: %s\n  AUTOSAIL_STATUS: %s\n",
                                static_cast<unsigned long long>(non_black_frames),
                                runner.getGameStatusJson().c_str(),
                                runner.getMarketAdviceJson().c_str(),
                                runner.getConnectedCitiesJson().c_str(),
                                runner.getScenarioGuideJson().c_str(),
                                runner.consumeAutoSailStatus().c_str());
                }
                std::fflush(stdout);
            }
        }

        uint64_t before_insns = runner.cpu().insn_count;
        runner.stepFrame(insns_per_step);
        if (runner.cpu().insn_count - before_insns >= insns_per_step / 2) {
            hot_eips[runner.cpu().eip & ~0xFu]++;
        }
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
                if (non_black_frames <= 10 || (non_black_frames % 25) == 0) {
                    std::printf("[FRAME] #%llu (non-black #%llu) %dx%d at insn=%llu\n",
                                static_cast<unsigned long long>(st.frames),
                                static_cast<unsigned long long>(non_black_frames),
                                runner.env().fbWidth(), runner.env().fbHeight(),
                                static_cast<unsigned long long>(st.total_insns));
                    std::fflush(stdout);
                }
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

    if (!hot_eips.empty()) {
        std::vector<std::pair<uint32_t, uint32_t>> sorted(hot_eips.begin(), hot_eips.end());
        std::sort(sorted.begin(), sorted.end(), [](const auto& a, const auto& b) { return a.second > b.second; });
        std::printf("[HOT EIPs (heavy steps)]\n");
        for (size_t i = 0; i < sorted.size() && i < 15; ++i) {
            std::printf("  0x%08X  x%u\n", sorted[i].first, sorted[i].second);
        }
    }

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
