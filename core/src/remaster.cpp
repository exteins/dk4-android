#include "dk4/runner.h"
#include "dk4/font_renderer.h"
#include <algorithm>
#include <cmath>
#include <cstring>
#include <sstream>
#include <vector>

namespace dk4 {

namespace {

// Verified static DH4PK.exe (Korean PK, 1,732,608 B) memory addresses
constexpr uint32_t kUiMgrVa          = 0x0059DF88u;
constexpr uint32_t kVtblOceanRoot    = 0x00548360u;
constexpr uint32_t kVtblPortRoot     = 0x0054DFDCu;
constexpr uint32_t kVtblMarketTrade  = 0x0054E258u;

constexpr uint32_t kGameCtrlVa       = 0x0058E670u;
constexpr uint32_t kDockedPortIdVa   = 0x0058E67Cu;
constexpr uint32_t kLastPortIdVa     = 0x0058E69Cu;
constexpr uint32_t kAutoSailScenePtr = 0x0058E6B8u;
constexpr uint32_t kActiveScenePtr   = 0x0058E6C0u;

constexpr uint32_t kCityStaticBase   = 0x005B7608u;
constexpr uint32_t kCityStaticStride = 0x84u;
constexpr uint32_t kCityLiveBase     = 0x005A8038u;
constexpr uint32_t kCityLiveStride   = 0x70u;
constexpr int      kCityCount        = 97;

constexpr uint32_t kGoodBase         = 0x005B225Cu;
constexpr uint32_t kGoodStride       = 0x10u;
constexpr int      kGoodCount        = 106;

constexpr uint32_t kRegionBase       = 0x005B0E74u;
constexpr uint32_t kRegionStride     = 0xE0u;
constexpr int      kRegionCount      = 21;

constexpr uint32_t kForceBase        = 0x005AAB80u;
constexpr uint32_t kCharLiveBase     = 0x005A55F4u;
constexpr uint32_t kCharLiveStride   = 0x2Cu;
constexpr uint32_t kCharNameBase     = 0x00550138u;
constexpr uint32_t kCharNameStride   = 0x0Cu;

constexpr uint32_t kFnDepartChoice   = 0x00491BC0u;
constexpr uint32_t kHookAutoSailLoop = 0x004D90D5u;

// Trade good categories (0..18) verified directly from DH4PK.exe trade good table
static const char* kGoodCategories[] = {
    "식료품", "조미료", "진미", "향신료", "기호품", "주류",
    "귀금속", "공예품", "섬유", "직물", "미술품", "향료",
    "세공품", "보석", "의약품", "염료", "무기", "광석", "잡화"
};

// Map cultural region (0..20) -> 7 sea areas (0=북해, 1=지중해, 2=아프리카, 3=인도양, 4=동남아, 5=동아시아, 6=신대륙)
int regionToSeaArea(int reg) {
    if (reg >= 0 && reg <= 3) return 0;   // 영국, 플랑드르, 독일, 북유럽 -> 북해
    if (reg >= 4 && reg <= 9) return 1;   // 포르투갈..이집트 -> 지중해
    if (reg == 10 || reg == 11) return 2; // 서아프리카, 동아프리카 -> 아프리카
    if (reg == 12 || reg == 13) return 3; // 아랍, 인도 -> 인도양
    if (reg == 14 || reg == 15) return 4; // 인도차이나, 인도네시아 -> 동남아
    if (reg >= 16 && reg <= 18) return 5; // 중국, 조선, 일본 -> 동아시아
    if (reg == 19 || reg == 20) return 6; // 카리브 해, 멕시코 -> 신대륙
    return 1;
}

void appendUtf8(std::string& out, uint32_t cp) {
    if (cp < 0x80u) {
        out.push_back(static_cast<char>(cp));
    } else if (cp < 0x800u) {
        out.push_back(static_cast<char>(0xC0u | (cp >> 6)));
        out.push_back(static_cast<char>(0x80u | (cp & 0x3Fu)));
    } else if (cp < 0x10000u) {
        out.push_back(static_cast<char>(0xE0u | (cp >> 12)));
        out.push_back(static_cast<char>(0x80u | ((cp >> 6) & 0x3Fu)));
        out.push_back(static_cast<char>(0x80u | (cp & 0x3Fu)));
    } else {
        out.push_back(static_cast<char>(0xF0u | (cp >> 18)));
        out.push_back(static_cast<char>(0x80u | ((cp >> 12) & 0x3Fu)));
        out.push_back(static_cast<char>(0x80u | ((cp >> 6) & 0x3Fu)));
        out.push_back(static_cast<char>(0x80u | (cp & 0x3Fu)));
    }
}

std::string readCp949Utf8(const GuestMemory& mem, uint32_t va, size_t max_len = 64) {
    if (!va || !mem.isValidRange(va, 1)) return {};
    const uint8_t* p = mem.ptr(va, 1);
    if (!p) return {};
    size_t len = 0;
    while (len < max_len && mem.isValidRange(va + static_cast<uint32_t>(len), 1) && p[len] != 0) {
        ++len;
    }
    if (len == 0) return {};
    auto cps = decodeCp949(p, len);
    std::string utf8;
    utf8.reserve(cps.size() * 3);
    for (uint32_t cp : cps) {
        if (cp >= 0x20u) appendUtf8(utf8, cp);
    }
    return utf8;
}

std::string jsonEscape(const std::string& s) {
    std::string out;
    out.reserve(s.size() + 8);
    for (unsigned char c : s) {
        switch (c) {
            case '"':  out += "\\\""; break;
            case '\\': out += "\\\\"; break;
            case '\n': out += "\\n"; break;
            case '\r': out += "\\r"; break;
            case '\t': out += "\\t"; break;
            default:
                if (c >= 0x20u) out.push_back(static_cast<char>(c));
                break;
        }
    }
    return out;
}

std::string readCityName(const GuestMemory& mem, int city_id) {
    if (city_id < 0 || city_id >= kCityCount) return {};
    return readCp949Utf8(mem, kCityStaticBase + static_cast<uint32_t>(city_id) * kCityStaticStride, 20);
}

std::string readRegionName(const GuestMemory& mem, int reg_id) {
    if (reg_id < 0 || reg_id >= kRegionCount) return {};
    uint32_t ptr = mem.read32(kRegionBase + static_cast<uint32_t>(reg_id) * kRegionStride + 4u);
    return readCp949Utf8(mem, ptr, 24);
}

std::string readGoodName(const GuestMemory& mem, int good_id) {
    if (good_id < 0 || good_id >= kGoodCount) return {};
    uint32_t ptr = mem.read32(kGoodBase + static_cast<uint32_t>(good_id) * kGoodStride + 4u);
    return readCp949Utf8(mem, ptr, 24);
}

std::string readCharName(const GuestMemory& mem, int char_id) {
    if (char_id < 0 || char_id >= 243) return {};
    uint32_t base = kCharNameBase + static_cast<uint32_t>(char_id) * kCharNameStride;
    std::string first = readCp949Utf8(mem, mem.read32(base), 24);
    std::string last = readCp949Utf8(mem, mem.read32(base + 4u), 24);
    if (!last.empty() && last != first) return first + " " + last;
    return first;
}

} // namespace

bool Dk4Runner::isInPort() const {
    if (cpu_.faulted || env_.processExited() || !reached_winmain_) return false;
    uint32_t root = mem_.read32(kUiMgrVa + 0x14u);
    return root != 0u && mem_.isValidRange(root, 4) && mem_.read32(root) == kVtblPortRoot;
}

bool Dk4Runner::isInOcean() const {
    if (cpu_.faulted || env_.processExited() || !reached_winmain_) return false;
    uint32_t root = mem_.read32(kUiMgrVa + 0x14u);
    return root != 0u && mem_.isValidRange(root, 4) && mem_.read32(root) == kVtblOceanRoot;
}

bool Dk4Runner::isInAutoSailMap() const {
    if (cpu_.faulted || env_.processExited() || !reached_winmain_) return false;
    uint32_t active = mem_.read32(kActiveScenePtr);
    uint32_t autosail = mem_.read32(kAutoSailScenePtr);
    if (active != 0u && active == autosail) return true;
    uint32_t top = mem_.read32(kUiMgrVa + 0x10u);
    return !isInPort() && !isInOcean() && top != 0u && mem_.isValidRange(top, 4) && mem_.read32(top) == 0x005497DCu;
}

bool Dk4Runner::isInMarketTrade() const {
    if (cpu_.faulted || env_.processExited() || !reached_winmain_) return false;
    uint32_t top = mem_.read32(kUiMgrVa + 0x10u);
    return top != 0u && mem_.isValidRange(top, 4) && mem_.read32(top) == kVtblMarketTrade;
}

int Dk4Runner::currentPortId() const {
    if (cpu_.faulted || env_.processExited() || !reached_winmain_) return -1;
    if (isInPort()) {
        uint32_t pid = mem_.read32(kDockedPortIdVa);
        if (pid < static_cast<uint32_t>(kCityCount)) return static_cast<int>(pid);
    }
    uint32_t last = mem_.read32(kLastPortIdVa);
    if (last < static_cast<uint32_t>(kCityCount)) return static_cast<int>(last);
    return -1;
}

void Dk4Runner::clearAutoSailState() {
    departure_auto_choice_ = -1;
    pending_autosail_from_ = -1;
    pending_autosail_to_ = -1;
    if (macro_input_active_) {
        sendMouseButton(0, false);
        sendKey(0x1B, false);
        sendKey(0x0D, false);
        sendKey(0x28, false);
        macro_input_active_ = false;
    }
    macro_steps_.clear();
    macro_idx_ = 0;
    macro_unwinding_ = false;
    macro_unwind_tries_ = 0;
    macro_leave_taps_ = 0;
}

void Dk4Runner::queuePortQuickAction(int action) {
    clearAutoSailState();
    if (!isInPort()) {
        autosail_status_ = "err:항구 안에서만 사용할 수 있습니다";
        return;
    }
    macro_steps_.clear();
    macro_idx_ = 0;
    macro_unwinding_ = true;
    macro_unwind_tries_ = 0;
    macro_phase_frame_ = env_.frameCounter();

    if (action == 0) {
        // 선원 모집: 주점 (62, 72) -> 인사 넘김(Enter) -> Down x2 -> Enter
        macro_steps_.push_back({MacroStep::CLICK, 62, 72});
        macro_steps_.push_back({MacroStep::WAIT, 12, 0});
        macro_steps_.push_back({MacroStep::KEY_TAP, 0x0D, 3});
        macro_steps_.push_back({MacroStep::WAIT, 8, 0});
        macro_steps_.push_back({MacroStep::KEY_TAP, 0x28, 3});
        macro_steps_.push_back({MacroStep::WAIT, 4, 0});
        macro_steps_.push_back({MacroStep::KEY_TAP, 0x28, 3});
        macro_steps_.push_back({MacroStep::WAIT, 4, 0});
        macro_steps_.push_back({MacroStep::KEY_TAP, 0x0D, 3});
    } else if (action == 1) {
        // 상업 투자: 교역소 (62, 165) -> 인사 넘김(Enter) -> Down x1 -> Enter
        macro_steps_.push_back({MacroStep::CLICK, 62, 165});
        macro_steps_.push_back({MacroStep::WAIT, 12, 0});
        macro_steps_.push_back({MacroStep::KEY_TAP, 0x0D, 3});
        macro_steps_.push_back({MacroStep::WAIT, 8, 0});
        macro_steps_.push_back({MacroStep::KEY_TAP, 0x28, 3});
        macro_steps_.push_back({MacroStep::WAIT, 4, 0});
        macro_steps_.push_back({MacroStep::KEY_TAP, 0x0D, 3});
    } else if (action == 2) {
        // 군사 투자: 왕궁/총독부 (250, 48) -> 메뉴 첫 항목(군사 투자) Enter
        macro_steps_.push_back({MacroStep::CLICK, 250, 48});
        macro_steps_.push_back({MacroStep::WAIT, 12, 0});
        macro_steps_.push_back({MacroStep::KEY_TAP, 0x0D, 3});
        macro_steps_.push_back({MacroStep::WAIT, 8, 0});
        macro_steps_.push_back({MacroStep::KEY_TAP, 0x0D, 3});
    } else if (action == 3) {
        // 자동 출항: 항구 (436, 265) -> 보급/출항 자동 확인 -> 바다 위로(choice 0)
        departure_auto_choice_ = 0;
        macro_steps_.push_back({MacroStep::CLICK, 436, 265});
        macro_steps_.push_back({MacroStep::WAIT, 12, 0});
        macro_steps_.push_back({MacroStep::UNTIL_LEAVE_PORT, 0, 0});
    }
}

void Dk4Runner::queueAutoSail(int target_city_id) {
    clearAutoSailState();
    if (target_city_id < 0 || target_city_id >= kCityCount) {
        autosail_status_ = "err:잘못된 목적지 도시입니다";
        return;
    }
    if (isInAutoSailMap()) {
        pending_autosail_from_ = currentPortId();
        pending_autosail_to_ = target_city_id;
        return;
    }
    if (!isInPort()) {
        autosail_status_ = "err:항구 안에서 자동항해를 실행하면 보급 후 바로 출항합니다";
        return;
    }
    int from_city = currentPortId();
    if (from_city == target_city_id) {
        autosail_status_ = "err:현재 정박 중인 도시입니다";
        return;
    }
    departure_auto_choice_ = 1; // 자동 이동
    pending_autosail_from_ = from_city;
    pending_autosail_to_ = target_city_id;

    macro_steps_.clear();
    macro_idx_ = 0;
    macro_unwinding_ = true;
    macro_unwind_tries_ = 0;
    macro_phase_frame_ = env_.frameCounter();

    macro_steps_.push_back({MacroStep::CLICK, 436, 265});
    macro_steps_.push_back({MacroStep::WAIT, 12, 0});
    macro_steps_.push_back({MacroStep::UNTIL_LEAVE_PORT, 0, 0});
}

void Dk4Runner::tickRemasterMacro() {
    if (macro_steps_.empty() || macro_idx_ >= macro_steps_.size()) return;
    uint64_t cur = env_.frameCounter();

    // Phase 0: unwind any currently open sub-menu to base Port screen
    if (macro_unwinding_) {
        if (!isSubMenuOpen()) {
            if (macro_input_active_) {
                sendKey(0x1B, false);
                macro_input_active_ = false;
            }
            macro_unwinding_ = false;
            macro_phase_frame_ = cur;
        } else {
            if (!macro_input_active_) {
                if (macro_unwind_tries_ >= 6) {
                    clearAutoSailState();
                    return;
                }
                sendKey(0x1B, true);
                macro_input_active_ = true;
                macro_phase_frame_ = cur;
                macro_unwind_tries_++;
            } else if (cur >= macro_phase_frame_ + 2) {
                sendKey(0x1B, false);
                macro_input_active_ = false;
                macro_phase_frame_ = cur + 4;
            }
            return;
        }
    }

    const MacroStep& st = macro_steps_[macro_idx_];
    switch (st.kind) {
        case MacroStep::WAIT:
            if (cur >= macro_phase_frame_ + static_cast<uint64_t>(st.a)) {
                macro_idx_++;
                macro_phase_frame_ = cur;
            }
            break;
        case MacroStep::CLICK:
            if (!macro_input_active_) {
                sendMouseMove(st.a, st.b);
                sendMouseButton(0, true);
                macro_input_active_ = true;
                macro_phase_frame_ = cur;
            } else if (cur >= macro_phase_frame_ + 3) {
                sendMouseButton(0, false);
                macro_input_active_ = false;
                macro_idx_++;
                macro_phase_frame_ = cur;
            }
            break;
        case MacroStep::KEY_TAP: {
            uint8_t vk = static_cast<uint8_t>(st.a & 0xFF);
            uint64_t hold = static_cast<uint64_t>(st.b > 0 ? st.b : 3);
            if (!macro_input_active_) {
                sendKey(vk, true);
                macro_input_active_ = true;
                macro_phase_frame_ = cur;
            } else if (cur >= macro_phase_frame_ + hold) {
                sendKey(vk, false);
                macro_input_active_ = false;
                macro_idx_++;
                macro_phase_frame_ = cur;
            }
            break;
        }
        case MacroStep::UNTIL_LEAVE_PORT:
            if (!isInPort()) {
                if (macro_input_active_) {
                    sendKey(0x0D, false);
                    macro_input_active_ = false;
                }
                macro_steps_.clear();
                macro_idx_ = 0;
                return;
            }
            if (!macro_input_active_) {
                if (cur < macro_phase_frame_) return;
                if (macro_leave_taps_ >= 8) {
                    clearAutoSailState();
                    return;
                }
                sendKey(0x0D, true);
                macro_input_active_ = true;
                macro_phase_frame_ = cur;
                macro_leave_taps_++;
            } else if (cur >= macro_phase_frame_ + 3) {
                sendKey(0x0D, false);
                macro_input_active_ = false;
                macro_phase_frame_ = cur + 10; // wait 10 frames before next Enter if still in port
            }
            break;
    }
}

std::string Dk4Runner::consumeAutoSailStatus() {
    std::string s;
    s.swap(autosail_status_);
    return s;
}

void Dk4Runner::installRemasterHooks() {
    // 1) Harbor departure choice menu (0x00491BC0):
    //    0 = 바다 위로, 1 = 자동 이동, 2 = 취소
    static const uint8_t kSigDepartChoice[] = {0x83, 0xEC, 0x30, 0xB8, 0x01, 0x00, 0x00, 0x00};
    const uint8_t* p1 = mem_.ptr(kFnDepartChoice, sizeof(kSigDepartChoice));
    if (p1 && std::memcmp(p1, kSigDepartChoice, sizeof(kSigDepartChoice)) == 0) {
        cpu_.addEipHook(kFnDepartChoice, [this](X86Cpu& c) -> bool {
            if (departure_auto_choice_ < 0) return false;
            int choice = departure_auto_choice_;
            departure_auto_choice_ = -1;
            uint32_t ret_eip = mem_.read32(c.regs[ESP]);
            c.regs[ESP] += 4u;
            c.regs[EAX] = static_cast<uint32_t>(choice);
            c.eip = ret_eip;
            return true;
        });
    }

    // 2) AutoSailLoop top (0x004D90D5):
    //    EDI = AutoSailScreen*, ESI = AutoSailScreen* + 0x74
    static const uint8_t kSigAutoLoop[] = {0x39, 0x5E, 0xAC, 0x0F, 0x84};
    const uint8_t* p2 = mem_.ptr(kHookAutoSailLoop, sizeof(kSigAutoLoop));
    if (p2 && std::memcmp(p2, kSigAutoLoop, sizeof(kSigAutoLoop)) == 0) {
        cpu_.addEipHook(kHookAutoSailLoop, [this](X86Cpu& c) -> bool {
            if (pending_autosail_to_ < 0 || pending_autosail_to_ >= kCityCount) return false;
            int from_city = pending_autosail_from_;
            int to_city = pending_autosail_to_;
            pending_autosail_from_ = -1;
            pending_autosail_to_ = -1;

            uint32_t screen = c.regs[EDI];
            uint32_t screen_74 = c.regs[ESI];
            if (!screen || !mem_.isValidRange(screen, 0x88u) || screen_74 != screen + 0x74u) {
                return false;
            }
            if (from_city < 0 || from_city >= kCityCount) {
                from_city = currentPortId();
            }
            if (from_city < 0 || from_city >= kCityCount || from_city == to_city) {
                autosail_status_ = "err:출발 도시와 목적지가 같습니다";
                return false;
            }

            // Verify DH4PK native CanAutoSail(from_city, to_city) -> 0=OK, 1=unconnected, 2=no navigator, 3=no lookout, 4=busy
            uint32_t can_res = c.callGuestThiscall(0x004D93F0u, screen, {
                static_cast<uint32_t>(from_city),
                static_cast<uint32_t>(to_city)
            });
            if (can_res != 0u) {
                if (can_res == 1u) autosail_status_ = "err:연결된 항로가 없어 자동항해가 불가능합니다";
                else if (can_res == 2u) autosail_status_ = "err:항해실에 항해사가 배치되지 않았습니다";
                else if (can_res == 3u) autosail_status_ = "err:망대에 감시원이 배치되지 않았습니다";
                else autosail_status_ = "err:자동항해를 시작할 수 없는 상태입니다";
                return false;
            }

            // Set native player fleet route: PlayerFleet::SetAutoSailRoute(from_city, to_city)
            uint32_t fleet_mgr = c.callGuestCdecl(0x00403693u, {});
            if (!fleet_mgr) return false;
            uint32_t fleet_idx = c.callGuestThiscall(0x004013FCu, fleet_mgr, {});
            uint32_t player_fleet = fleet_mgr + fleet_idx * 120u + 4u;
            c.callGuestThiscall(0x004085EEu, player_fleet, {
                static_cast<uint32_t>(from_city),
                static_cast<uint32_t>(to_city)
            });

            // Trigger GameEvent(1) -> enter 3D Ocean Auto-Sail (mirrors 0x004D989C..0x004D98CF)
            uint32_t orig_esp = c.regs[ESP];
            uint32_t ev_buf = orig_esp - 0x40u;
            c.regs[ESP] = ev_buf - 0x10u;
            c.callGuestThiscall(0x00401DD9u, ev_buf, {1u});
            uint32_t post_res = c.callGuestThiscall(0x00405718u, screen_74, {ev_buf});
            c.callGuestThiscall(0x00403B75u, ev_buf, {});
            c.regs[ESP] = orig_esp;

            if (post_res != 0u) {
                mem_.write32(screen_74 - 0x54u, 0u); // exit AutoSailLoop cleanly into sailing
            }
            autosail_status_ = "ok:" + readCityName(mem_, to_city);
            return false;
        });
    }
}

std::string Dk4Runner::getMarketAdviceJson() const {
    if (!isInMarketTrade()) return {};
    int port_id = currentPortId();
    if (port_id < 0 || port_id >= kCityCount) return {};

    // Primary signal: TextOutA tooltip detection (if seen within recent frames)
    int gid = -1;
    if (env_.market_hovered_good_id >= 0 && env_.market_hovered_good_id < kGoodCount &&
        env_.frameCounter() <= env_.market_hovered_frame + 180u) {
        gid = env_.market_hovered_good_id;
    }

    // Fallback signal: direct mouse rect over the 5 port specialty slots (x=12..302, y=220..308)
    if (gid < 0 && env_.mouse_y >= 220 && env_.mouse_y <= 308 && env_.mouse_x >= 12 && env_.mouse_x <= 302) {
        int slot = (env_.mouse_x - 12) / 58;
        if (slot >= 0 && slot < 5) {
            uint32_t sbase = kCityStaticBase + static_cast<uint32_t>(port_id) * kCityStaticStride;
            uint16_t slot_gid = mem_.read16(sbase + 0x28u + static_cast<uint32_t>(slot) * 6u);
            if (slot_gid < kGoodCount) gid = static_cast<int>(slot_gid);
        }
    }
    if (gid < 0 || gid >= kGoodCount) return {};

    std::string good_name = readGoodName(mem_, gid);
    if (good_name.empty()) return {};

    uint32_t gbase = kGoodBase + static_cast<uint32_t>(gid) * kGoodStride;
    int cat = static_cast<int>(mem_.read8(gbase + 0x0Cu));
    if (cat < 0 || cat >= 19) cat = 0;

    uint32_t cur_sbase = kCityStaticBase + static_cast<uint32_t>(port_id) * kCityStaticStride;
    uint32_t cur_lbase = kCityLiveBase + static_cast<uint32_t>(port_id) * kCityLiveStride;
    int cur_reg = static_cast<int>(mem_.read8(cur_sbase + 0x25u));
    if (cur_reg < 0 || cur_reg >= kRegionCount) cur_reg = 0;

    int cur_trend = static_cast<int>(mem_.read16(cur_lbase + 0x42u + static_cast<uint32_t>(cat) * 2u));
    if (cur_trend <= 0) cur_trend = 100;

    int cur_reg_sell = static_cast<int>(mem_.read16(
        kRegionBase + static_cast<uint32_t>(cur_reg) * kRegionStride + 0x0Cu + static_cast<uint32_t>(gid) * 2u));
    int cur_sell_price = (cur_reg_sell * cur_trend) / 100;

    // Check if this port sells gid as a specialty good (for approximate buy price)
    int cur_buy_price = 0;
    for (int slot = 0; slot < 5; ++slot) {
        uint16_t sgid = mem_.read16(cur_sbase + 0x28u + static_cast<uint32_t>(slot) * 6u);
        if (static_cast<int>(sgid) == gid) {
            uint16_t raw_buy = mem_.read16(cur_lbase + 0x26u + static_cast<uint32_t>(slot) * 6u);
            if (raw_buy > 0) {
                cur_buy_price = (static_cast<int>(raw_buy) * cur_trend) / 100;
            }
            break;
        }
    }

    struct CityOffer {
        int id;
        int reg;
        int price;
        int trend;
        bool discovered;
        std::string name;
        std::string region_name;
    };

    std::vector<CityOffer> all_offers;
    std::vector<CityOffer> disc_offers;
    all_offers.reserve(kCityCount);
    disc_offers.reserve(kCityCount);

    for (int c = 0; c < kCityCount; ++c) {
        if (c == port_id) continue;
        uint32_t cs = kCityStaticBase + static_cast<uint32_t>(c) * kCityStaticStride;
        uint32_t cl = kCityLiveBase + static_cast<uint32_t>(c) * kCityLiveStride;
        int reg = static_cast<int>(mem_.read8(cs + 0x25u));
        if (reg < 0 || reg >= kRegionCount) continue;
        int base_sell = static_cast<int>(mem_.read16(
            kRegionBase + static_cast<uint32_t>(reg) * kRegionStride + 0x0Cu + static_cast<uint32_t>(gid) * 2u));
        if (base_sell <= 0) continue;
        int trend = static_cast<int>(mem_.read16(cl + 0x42u + static_cast<uint32_t>(cat) * 2u));
        if (trend <= 0) trend = 100;
        int price = (base_sell * trend) / 100;
        bool disc = (mem_.read32(cl + 0x08u) & 0x02u) != 0u;

        CityOffer o;
        o.id = c;
        o.reg = reg;
        o.price = price;
        o.trend = trend;
        o.discovered = disc;
        o.name = readCityName(mem_, c);
        o.region_name = readRegionName(mem_, reg);
        if (o.name.empty()) continue;

        all_offers.push_back(o);
        if (disc) disc_offers.push_back(o);
    }

    auto cmpPrice = [](const CityOffer& a, const CityOffer& b) {
        if (a.price != b.price) return a.price > b.price;
        return a.trend > b.trend;
    };
    std::sort(disc_offers.begin(), disc_offers.end(), cmpPrice);
    std::sort(all_offers.begin(), all_offers.end(), cmpPrice);

    // Pick top 3 discovered (deduplicating identical region if > 3 available)
    std::vector<CityOffer> top_disc;
    for (const auto& o : disc_offers) {
        if (top_disc.size() >= 3) break;
        top_disc.push_back(o);
    }

    // Pick top 3 world cities from distinct cultural regions so player gets broad trade-route advice
    std::vector<CityOffer> top_world;
    uint32_t used_reg_mask = 0;
    for (const auto& o : all_offers) {
        if (top_world.size() >= 3) break;
        if (o.reg >= 0 && o.reg < 32 && (used_reg_mask & (1u << o.reg))) continue;
        used_reg_mask |= (1u << o.reg);
        top_world.push_back(o);
    }

    std::ostringstream os;
    os << "{\"goodId\":" << gid
       << ",\"name\":\"" << jsonEscape(good_name) << "\""
       << ",\"cat\":\"" << kGoodCategories[cat] << "\""
       << ",\"portName\":\"" << jsonEscape(readCityName(mem_, port_id)) << "\""
       << ",\"trend\":" << cur_trend
       << ",\"buyPrice\":" << cur_buy_price
       << ",\"sellPrice\":" << cur_sell_price
       << ",\"discoveredTop\":[";
    for (size_t i = 0; i < top_disc.size(); ++i) {
        if (i) os << ",";
        os << "{\"name\":\"" << jsonEscape(top_disc[i].name) << "\""
           << ",\"region\":\"" << jsonEscape(top_disc[i].region_name) << "\""
           << ",\"price\":" << top_disc[i].price
           << ",\"trend\":" << top_disc[i].trend << "}";
    }
    os << "],\"worldTop\":[";
    for (size_t i = 0; i < top_world.size(); ++i) {
        if (i) os << ",";
        os << "{\"name\":\"" << jsonEscape(top_world[i].name) << "\""
           << ",\"region\":\"" << jsonEscape(top_world[i].region_name) << "\""
           << ",\"price\":" << top_world[i].price
           << ",\"trend\":" << top_world[i].trend
           << ",\"discovered\":" << (top_world[i].discovered ? "true" : "false") << "}";
    }
    os << "]}";
    return os.str();
}

std::string Dk4Runner::getConnectedCitiesJson() const {
    if (cpu_.faulted || env_.processExited() || !reached_winmain_) return "{}";
    bool in_port = isInPort();
    bool in_ocean = isInOcean();
    bool in_autosail = isInAutoSailMap();
    int cur_port = currentPortId();

    int32_t cur_x = 0, cur_y = 0;
    if (cur_port >= 0 && cur_port < kCityCount) {
        uint32_t cs = kCityStaticBase + static_cast<uint32_t>(cur_port) * kCityStaticStride;
        cur_x = static_cast<int32_t>(mem_.read32(cs + 0x14u));
        cur_y = static_cast<int32_t>(mem_.read32(cs + 0x18u));
    }

    struct CityInfo {
        int id;
        int reg;
        int sea_area;
        int dev;
        int mil;
        int dist;
        std::string name;
        std::string region;
    };

    std::vector<CityInfo> list;
    for (int c = 0; c < kCityCount; ++c) {
        if (in_port && c == cur_port) continue;
        uint32_t cl = kCityLiveBase + static_cast<uint32_t>(c) * kCityLiveStride;
        uint32_t flags = mem_.read32(cl + 0x08u);
        if ((flags & 0x02u) == 0u) continue; // only discovered / auto-sailable cities

        uint32_t cs = kCityStaticBase + static_cast<uint32_t>(c) * kCityStaticStride;
        int reg = static_cast<int>(mem_.read8(cs + 0x25u));
        int32_t cx = static_cast<int32_t>(mem_.read32(cs + 0x14u));
        int32_t cy = static_cast<int32_t>(mem_.read32(cs + 0x18u));
        double dx = static_cast<double>(cx - cur_x);
        double dy = static_cast<double>(cy - cur_y);
        int dist = static_cast<int>(std::sqrt(dx * dx + dy * dy));

        CityInfo info;
        info.id = c;
        info.reg = reg;
        info.sea_area = regionToSeaArea(reg);
        info.dev = static_cast<int>(mem_.read16(cl + 0x16u));
        info.mil = static_cast<int>(mem_.read16(cl + 0x18u));
        info.dist = dist;
        info.name = readCityName(mem_, c);
        info.region = readRegionName(mem_, reg);
        if (!info.name.empty()) list.push_back(std::move(info));
    }

    std::sort(list.begin(), list.end(), [](const CityInfo& a, const CityInfo& b) {
        if (a.dist != b.dist) return a.dist < b.dist;
        return a.id < b.id;
    });

    std::ostringstream os;
    os << "{\"inPort\":" << (in_port ? "true" : "false")
       << ",\"inOcean\":" << (in_ocean ? "true" : "false")
       << ",\"inAutoSail\":" << (in_autosail ? "true" : "false")
       << ",\"curPortId\":" << cur_port
       << ",\"curPortName\":\"" << jsonEscape(readCityName(mem_, cur_port)) << "\""
       << ",\"cities\":[";
    for (size_t i = 0; i < list.size(); ++i) {
        if (i) os << ",";
        os << "{\"id\":" << list[i].id
           << ",\"name\":\"" << jsonEscape(list[i].name) << "\""
           << ",\"region\":\"" << jsonEscape(list[i].region) << "\""
           << ",\"seaArea\":" << list[i].sea_area
           << ",\"dev\":" << list[i].dev
           << ",\"mil\":" << list[i].mil
           << ",\"dist\":" << list[i].dist << "}";
    }
    os << "]}";
    return os.str();
}

std::string Dk4Runner::getScenarioGuideJson() const {
    if (cpu_.faulted || env_.processExited() || !reached_winmain_) return "{}";

    // Detect active protagonist (Char[0..6] whose force_id == 0)
    int protag_id = -1;
    for (int i = 0; i < 7; ++i) {
        uint8_t fid = mem_.read8(kCharLiveBase + static_cast<uint32_t>(i) * kCharLiveStride + 0x08u);
        if (fid == 0u) {
            protag_id = i;
            break;
        }
    }

    uint32_t gold = mem_.read32(kForceBase + 0x08u);
    int cur_port = currentPortId();
    int disc_count = 0;
    uint32_t sea_area_mask = 0;
    for (int c = 0; c < kCityCount; ++c) {
        uint32_t cl = kCityLiveBase + static_cast<uint32_t>(c) * kCityLiveStride;
        if (mem_.read32(cl + 0x08u) & 0x02u) {
            ++disc_count;
            uint32_t cs = kCityStaticBase + static_cast<uint32_t>(c) * kCityStaticStride;
            int area = regionToSeaArea(static_cast<int>(mem_.read8(cs + 0x25u)));
            sea_area_mask |= (1u << area);
        }
    }

    std::ostringstream os;
    os << "{\"protagId\":" << protag_id
       << ",\"protagName\":\"" << jsonEscape(protag_id >= 0 ? readCharName(mem_, protag_id) : "") << "\""
       << ",\"gold\":" << gold
       << ",\"curPortId\":" << cur_port
       << ",\"curPortName\":\"" << jsonEscape(readCityName(mem_, cur_port)) << "\""
       << ",\"discoveredCities\":" << disc_count
       << ",\"seaAreaMask\":" << sea_area_mask
       << ",\"mates\":[";

    // Characters 7..38 are all 32 recruitable companions in DH4PK
    for (int id = 7; id <= 38; ++id) {
        if (id > 7) os << ",";
        uint32_t cbase = kCharLiveBase + static_cast<uint32_t>(id) * kCharLiveStride;
        int force_id = static_cast<int>(mem_.read8(cbase + 0x08u));
        os << "{\"id\":" << id
           << ",\"name\":\"" << jsonEscape(readCharName(mem_, id)) << "\""
           << ",\"force\":" << force_id
           << ",\"stats\":["
           << static_cast<int>(mem_.read8(cbase + 0x0Bu)) << ","
           << static_cast<int>(mem_.read8(cbase + 0x0Cu)) << ","
           << static_cast<int>(mem_.read8(cbase + 0x0Du)) << ","
           << static_cast<int>(mem_.read8(cbase + 0x0Eu)) << ","
           << static_cast<int>(mem_.read8(cbase + 0x0Fu)) << ","
           << static_cast<int>(mem_.read8(cbase + 0x10u)) << "]}";
    }
    os << "]}";
    return os.str();
}

std::string Dk4Runner::getGameStatusJson() const {
    if (cpu_.faulted || env_.processExited() || !reached_winmain_) {
        return "{\"scene\":\"boot\"}";
    }
    const char* scene = "other";
    if (isInPort()) scene = "port";
    else if (isInAutoSailMap()) scene = "autosail";
    else if (isInOcean()) scene = "ocean";

    bool in_mkt = isInMarketTrade();
    int cur_port = currentPortId();
    std::ostringstream os;
    os << "{\"scene\":\"" << scene << "\""
       << ",\"portId\":" << cur_port
       << ",\"portName\":\"" << jsonEscape(readCityName(mem_, cur_port)) << "\""
       << ",\"inMarket\":" << (in_mkt ? "true" : "false")
       << ",\"subMenu\":" << (isSubMenuOpen() ? "true" : "false") << "}";
    return os.str();
}

} // namespace dk4
