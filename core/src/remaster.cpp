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
constexpr uint32_t kVtblInvestDialog = 0x0054EB8Cu;
constexpr uint32_t kVtblAutoSailRoot = 0x0054ABACu;
constexpr uint32_t kVtblCombat1      = 0x0053EE78u;
constexpr uint32_t kVtblCombat2      = 0x0053EEA8u;
constexpr uint32_t kVtblBoarding1    = 0x0053EF80u;
constexpr uint32_t kVtblBoarding2    = 0x0053EFB0u;
constexpr uint32_t kVtblDuel1        = 0x0053EEFCu;
constexpr uint32_t kVtblDuel2        = 0x0053EF2Cu;
constexpr uint32_t kVtblIntoBattle1  = 0x005481B0u;
constexpr uint32_t kVtblIntoBattle2  = 0x005481BCu;

constexpr uint32_t kDockedPortIdVa   = 0x0058E67Cu;
constexpr uint32_t kLastPortIdVa     = 0x0058E69Cu;
constexpr uint32_t kAutoSailScenePtr = 0x0058E6B8u;
constexpr uint32_t kActiveScenePtr   = 0x0058E6C0u;
constexpr uint32_t kActiveProtagVa   = 0x0058E6C8u; // 0..6 verified from 0x0045F9C0

constexpr uint32_t kFleetMgrBase     = 0x0059E658u; // player_fleet[idx] at +idx*120, pos at +0x38/+0x3C
constexpr uint32_t kFleetArrBase     = 0x0059E65Cu; // 69 fleets, stride 0x78 (ships at +0x10+s*8, wx=+0x34, wy=+0x38)
constexpr uint32_t kFleetStride      = 0x78u;
constexpr int      kFleetCount       = 69;
constexpr uint32_t kSailRelAngleVa   = 0x005A06C9u; // 0x0059E658 + 0x206C + 5

constexpr uint32_t kItemBase         = 0x005A2868u; // 208 items, stride 0x38 (name +0x08, cat +0x23, price +0x24, wx/wy +0x28/+0x2C)
constexpr uint32_t kItemStride       = 0x38u;
constexpr int      kItemCount        = 208;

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
constexpr uint32_t kForceStride      = 0x50u;
constexpr uint32_t kForceNamePtrBase = 0x00550E84u;
constexpr int      kForceCount       = 24;
constexpr uint32_t kCharLiveBase     = 0x005A55F4u;
constexpr uint32_t kCharLiveStride   = 0x2Cu;
constexpr uint32_t kCharNameBase     = 0x00550138u;
constexpr uint32_t kCharNameStride   = 0x0Cu;

constexpr uint32_t kShipClassBase    = 0x005AB3CCu; // 39 ship classes, stride 0x40 (namePtr +0x04, maxHp +0x0A)
constexpr uint32_t kShipClassStride  = 0x40u;
constexpr int      kShipClassCount   = 39;
constexpr uint32_t kShipBase         = 0x005ABD90u; // 207 ships, stride 0x64
constexpr uint32_t kShipStride       = 0x64u;
constexpr int      kShipCount        = 207;

// Verified DH4PK.exe function hook addresses
constexpr uint32_t kFnShowGreeting   = 0x00479E60u; // cdecl: ShowBuildingGreeting
constexpr uint32_t kFnTavernMenu     = 0x00480EC0u; // thiscall(0): returns 2=선원모집, 4=나간다
constexpr uint32_t kFnInnMenu        = 0x00489360u; // cdecl(0): returns 0=하루숙박, 1=계속숙박, 2=나간다
constexpr uint32_t kFnMarketMenu     = 0x00501000u; // cdecl: returns 1=상업투자, 3=나간다
constexpr uint32_t kFnPalaceMenu     = 0x0048A5A0u; // thiscall(0): returns 1=군사투자, 7=나간다
constexpr uint32_t kHookShipyardMenu = 0x0049511Au; // call 0x4063c5 inside CShipyard: 2=수리, 5=나간다
constexpr uint32_t kFnDepartChoice   = 0x00491BC0u; // cdecl: 0=바다위로, 1=자동이동, 2=취소
constexpr uint32_t kHookAutoSailLoop = 0x004D90D5u; // AutoSailLoop top
constexpr uint32_t kHookSailDraw     = 0x004A61F9u; // SailWidget::Draw (EBX=flagship, ESI=SailWidget)
constexpr uint32_t kHookOceanStatus  = 0x004A4D4Fu; // OceanStatusWidget::Draw (ESI+0x54=food,+0x58=water,+0x5C=crew,+0x2C=fatigue)

// Exact Protagonist ID (0..6) -> Force ID table verified from GetPlayerForceId (0x0045F9C0)
// 0=라파엘(0), 1=호드람(2), 2=릴(1), 3=마리아(3), 4=교타로(20), 5=웃딘(13), 6=티알(21)
static const int kProtagForceIds[7] = { 0, 2, 1, 3, 20, 13, 21 };

// Trade good categories (0..18) verified directly from DH4PK.exe trade good table
static const char* kGoodCategories[] = {
    "식료품", "조미료", "진미", "향신료", "기호품", "주류",
    "귀금속", "공예품", "섬유", "직물", "미술품", "향료",
    "세공품", "보석", "의약품", "염료", "무기", "광석", "잡화"
};

int regionToSeaArea(int reg) {
    if (reg >= 0 && reg <= 3) return 0;   // 북해
    if (reg >= 4 && reg <= 9) return 1;   // 지중해
    if (reg == 10 || reg == 11) return 2; // 아프리카
    if (reg == 12 || reg == 13) return 3; // 인도양
    if (reg == 14 || reg == 15) return 4; // 동남아
    if (reg >= 16 && reg <= 18) return 5; // 동아시아
    if (reg == 19 || reg == 20) return 6; // 신대륙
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

std::string readForceName(const GuestMemory& mem, int force_id) {
    if (force_id < 0 || force_id >= kForceCount) return {};
    uint32_t ptr = mem.read32(kForceNamePtrBase + static_cast<uint32_t>(force_id) * 4u);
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

struct VisiblePortGood {
    int good_id;
    int static_slot;
    int raw_buy_price;
};

// Returns ONLY the specialty goods currently unlocked and sold in `port_id`
// (matches DH4PK MarketTrade compact slot list: dev >= req_dev && live_w0 == 0).
std::vector<VisiblePortGood> getVisiblePortGoods(const GuestMemory& mem, int port_id) {
    std::vector<VisiblePortGood> out;
    if (port_id < 0 || port_id >= kCityCount) return out;
    uint32_t cs = kCityStaticBase + static_cast<uint32_t>(port_id) * kCityStaticStride;
    uint32_t cl = kCityLiveBase + static_cast<uint32_t>(port_id) * kCityLiveStride;
    int dev = static_cast<int>(mem.read16(cl + 0x16u));

    for (int s = 0; s < 5; ++s) {
        int gid = static_cast<int>(mem.read16(cs + 0x28u + static_cast<uint32_t>(s) * 6u));
        int req_dev = static_cast<int>(mem.read16(cs + 0x2Au + static_cast<uint32_t>(s) * 6u));
        if (gid < 0 || gid >= kGoodCount) continue;
        uint16_t locked_flag = mem.read16(cl + 0x24u + static_cast<uint32_t>(s) * 6u);
        uint16_t raw_buy = mem.read16(cl + 0x26u + static_cast<uint32_t>(s) * 6u);
        if (locked_flag != 0u) continue; // undiscovered specialty good (e.g. Manila pepper/clove)
        if (dev < req_dev) continue;     // requires higher commercial development (e.g. Manila gold)
        if (raw_buy == 0u) continue;
        out.push_back({gid, s, static_cast<int>(raw_buy)});
    }
    return out;
}

bool matchSig(const GuestMemory& mem, uint32_t va, const uint8_t* sig, size_t len) {
    const uint8_t* p = mem.ptr(va, static_cast<uint32_t>(len));
    return p != nullptr && std::memcmp(p, sig, len) == 0;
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
    uint32_t root = mem_.read32(kUiMgrVa + 0x14u);
    if (root != 0u && mem_.isValidRange(root, 4) && mem_.read32(root) == kVtblAutoSailRoot) return true;
    uint32_t active = mem_.read32(kActiveScenePtr);
    uint32_t autosail = mem_.read32(kAutoSailScenePtr);
    return active != 0u && autosail != 0u && (active == autosail || active == autosail + 0x74u);
}

bool Dk4Runner::isInMarketTrade() const {
    if (cpu_.faulted || env_.processExited() || !reached_winmain_) return false;
    uint32_t top = mem_.read32(kUiMgrVa + 0x10u);
    return top != 0u && mem_.isValidRange(top, 4) && mem_.read32(top) == kVtblMarketTrade;
}

bool Dk4Runner::isInInvestDialog() const {
    if (cpu_.faulted || env_.processExited() || !reached_winmain_) return false;
    uint32_t top = mem_.read32(kUiMgrVa + 0x10u);
    return top != 0u && mem_.isValidRange(top, 4) && mem_.read32(top) == kVtblInvestDialog;
}

const char* Dk4Runner::battleKind() const {
    if (cpu_.faulted || env_.processExited() || !reached_winmain_) return "none";
    auto classify = [this](uint32_t ptr) -> const char* {
        if (!ptr || !mem_.isValidRange(ptr, 4)) return nullptr;
        uint32_t v = mem_.read32(ptr);
        if (v == kVtblDuel1 || v == kVtblDuel2) return "duel";
        if (v == kVtblBoarding1 || v == kVtblBoarding2) return "boarding";
        if (v == kVtblCombat1 || v == kVtblCombat2) return "cannon";
        if (v == kVtblIntoBattle1 || v == kVtblIntoBattle2) return "confirm";
        return nullptr;
    };
    if (const char* k = classify(mem_.read32(kUiMgrVa + 0x10u))) return k;
    if (const char* k = classify(mem_.read32(kUiMgrVa + 0x14u))) return k;
    return "none";
}

bool Dk4Runner::isInBattle() const {
    return std::strcmp(battleKind(), "none") != 0;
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
    quick_bldg_ = -1;
    quick_bldg_phase_ = 0;
    quick_skip_greeting_ = false;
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
    // Re-entrancy guard: ignore repeated taps while a port/depart action is already executing!
    if (isRemasterMacroActive() || quick_bldg_phase_ == 1) {
        return;
    }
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
        // 선원 모집 (Instant EIP-hooked Tavern -> skips greeting & menu, auto-exits tavern when done!)
        quick_bldg_ = 0;
        quick_bldg_phase_ = 1;
        quick_skip_greeting_ = true;
        macro_steps_.push_back({MacroStep::CLICK, 62, 72});
    } else if (action == 1) {
        // 상업 투자 (Instant EIP-hooked Market -> skips greeting & menu, auto-exits market when done!)
        quick_bldg_ = 1;
        quick_bldg_phase_ = 1;
        quick_skip_greeting_ = true;
        macro_steps_.push_back({MacroStep::CLICK, 62, 165});
    } else if (action == 2) {
        // 군사 투자 (Instant EIP-hooked Palace -> skips menu, auto-exits palace when done!)
        quick_bldg_ = 2;
        quick_bldg_phase_ = 1;
        quick_skip_greeting_ = true;
        macro_steps_.push_back({MacroStep::CLICK, 250, 48});
    } else if (action == 3) {
        // 자동 출항 (Harbor -> supply confirm -> depart -> 바다 위로, strictly guarded)
        departure_auto_choice_ = 0;
        macro_steps_.push_back({MacroStep::CLICK, 436, 265});
        macro_steps_.push_back({MacroStep::WAIT, 10, 0});
        macro_steps_.push_back({MacroStep::UNTIL_LEAVE_PORT, 0, 0});
    } else if (action == 4) {
        // 여관 휴식 (Instant EIP-hooked Inn -> skips greeting, opens 계속 숙박 3/10/30일, auto-exits when done!)
        quick_bldg_ = 3;
        quick_bldg_phase_ = 1;
        quick_skip_greeting_ = true;
        macro_steps_.push_back({MacroStep::CLICK, 62, 360});
    } else if (action == 5) {
        // 선박 수리 (Instant EIP-hooked Shipyard -> skips menu straight to 수리, auto-exits when done!)
        quick_bldg_ = 4;
        quick_bldg_phase_ = 1;
        quick_skip_greeting_ = true;
        macro_steps_.push_back({MacroStep::CLICK, 440, 180});
    }
}

void Dk4Runner::queueAutoSail(int target_city_id) {
    if (isRemasterMacroActive()) return;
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
    macro_steps_.push_back({MacroStep::WAIT, 10, 0});
    macro_steps_.push_back({MacroStep::UNTIL_LEAVE_PORT, 0, 0});
}

bool Dk4Runner::triggerModalAction(int action) {
    if (cpu_.faulted || env_.processExited() || !reached_winmain_) return false;
    auto readTopOrigin = [this](int& ox, int& oy) -> bool {
        uint32_t top = mem_.read32(kUiMgrVa + 0x10u);
        if (!top || !mem_.isValidRange(top, 0x48u)) return false;
        ox = static_cast<int32_t>(mem_.read32(top + 0x3Cu));
        oy = static_cast<int32_t>(mem_.read32(top + 0x40u));
        return ox >= -100 && ox <= 640 && oy >= -100 && oy <= 480;
    };

    int gx = -1, gy = -1;
    int ox = 0, oy = 0;
    int repeat = 1;
    if (action == 1) {
        // CONFIRM ('결정') — dynamically tracks movable dialog origin (default Invest: 208,16 -> 306,232)
        if (isInInvestDialog() && readTopOrigin(ox, oy)) {
            gx = ox + 98;
            gy = oy + 216;
        } else if (isInMarketTrade() && readTopOrigin(ox, oy)) {
            gx = ox + 546;
            gy = oy + 272;
        }
    } else if (action == 2) {
        // MAX INVEST 20 BAGS (bottom-right 20th slot, default Invest: 208,16 -> 400,198)
        if (isInInvestDialog() && readTopOrigin(ox, oy)) {
            gx = ox + 192;
            gy = oy + 182;
        }
    } else if (action == 3) {
        // MARKET RESET ('다시한다')
        if (isInMarketTrade() && readTopOrigin(ox, oy)) {
            gx = ox + 546;
            gy = oy + 244;
        }
    } else if (action == 4) {
        // AUTOSAIL MAP -> '입항한다'
        if (isInAutoSailMap()) { gx = 592; gy = 14; }
    } else if (action == 5) {
        // AUTOSAIL MAP -> '바다위로'
        if (isInAutoSailMap()) { gx = 592; gy = 34; }
    } else if (action == 6) {
        // MARKET SELL ALL ('일괄매각' button at ox+240, oy+86)
        if (isInMarketTrade() && readTopOrigin(ox, oy)) {
            gx = ox + 240;
            gy = oy + 86;
        }
    } else if (action == 7) {
        // MARKET BUY MAX (click active specialty slot up to 5 times to fill remaining cargo holds)
        if (isInMarketTrade() && readTopOrigin(ox, oy)) {
            int port_id = currentPortId();
            auto vis = getVisiblePortGoods(mem_, port_id);
            if (vis.empty()) return false;
            int slot = std::clamp(last_market_slot_, 0, static_cast<int>(vis.size()) - 1);
            gx = ox + 41 + slot * 58;
            gy = oy + 250;
            repeat = 5;
        }
    }
    if (gx < 0 || gy < 0) return false;
    gx = std::clamp(gx, 0, 639);
    gy = std::clamp(gy, 0, 479);

    // Enqueue clean 3-frame clicks without interrupting unrelated state
    macro_steps_.clear();
    macro_idx_ = 0;
    macro_unwinding_ = false;
    macro_input_active_ = false;
    macro_phase_frame_ = env_.frameCounter();
    for (int r = 0; r < repeat; ++r) {
        if (r > 0) macro_steps_.push_back({MacroStep::WAIT, 2, 0});
        macro_steps_.push_back({MacroStep::CLICK, gx, gy});
    }
    return true;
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
            // Strict safety guard: stop immediately once we left Port OR if Harbor dialog was canceled
            if (!isInPort() || !isSubMenuOpen()) {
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
                if (macro_leave_taps_ >= 6) {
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
                macro_phase_frame_ = cur + 10;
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
    // 1) Skip initial building greeting speech bubble during direct Port Quick-Actions
    static const uint8_t kSigGreeting[] = {0x8B, 0x4C, 0x24, 0x08, 0x8D, 0x44, 0x24, 0x0C};
    if (matchSig(mem_, kFnShowGreeting, kSigGreeting, sizeof(kSigGreeting))) {
        cpu_.addEipHook(kFnShowGreeting, [this](X86Cpu& c) -> bool {
            if (!quick_skip_greeting_) return false;
            quick_skip_greeting_ = false;
            uint32_t ret_eip = mem_.read32(c.regs[ESP]);
            c.regs[ESP] += 4u;
            c.regs[EAX] = 0u;
            c.eip = ret_eip;
            return true;
        });
    }

    // 2) Instant Tavern menu hook (0x00480EC0): 2=선원을 모은다, 4=술집에서 나간다
    static const uint8_t kSigTavern[] = {0x81, 0xEC, 0xC0, 0x00, 0x00, 0x00, 0x53, 0x56};
    if (matchSig(mem_, kFnTavernMenu, kSigTavern, sizeof(kSigTavern))) {
        cpu_.addEipHook(kFnTavernMenu, [this](X86Cpu& c) -> bool {
            if (quick_bldg_ != 0) return false;
            uint32_t ret_val = 4u;
            if (quick_bldg_phase_ == 1) {
                ret_val = 2u; // 선원을 모은다
                quick_bldg_phase_ = 2;
                quick_skip_greeting_ = false;
            } else {
                ret_val = 4u; // 나간다
                quick_bldg_ = -1;
                quick_bldg_phase_ = 0;
            }
            uint32_t ret_eip = mem_.read32(c.regs[ESP]);
            c.regs[ESP] += 4u;
            c.regs[EAX] = ret_val;
            c.eip = ret_eip;
            return true;
        });
    }

    // 3) Instant Market menu hook (0x00501000): 1=상업 투자, 3=교역소에서 나간다
    static const uint8_t kSigMarket[] = {0x6A, 0x04, 0x68, 0xA8, 0x60, 0x58, 0x00, 0xE8};
    if (matchSig(mem_, kFnMarketMenu, kSigMarket, sizeof(kSigMarket))) {
        cpu_.addEipHook(kFnMarketMenu, [this](X86Cpu& c) -> bool {
            if (quick_bldg_ != 1) return false;
            uint32_t ret_val = 3u;
            if (quick_bldg_phase_ == 1) {
                ret_val = 1u; // 상업 투자
                quick_bldg_phase_ = 2;
                quick_skip_greeting_ = true; // skip the 1-line "투자해 준단 말인가?" so 20-bag grid pops up immediately!
            } else {
                ret_val = 3u; // 나간다
                quick_bldg_ = -1;
                quick_bldg_phase_ = 0;
                quick_skip_greeting_ = false;
            }
            uint32_t ret_eip = mem_.read32(c.regs[ESP]);
            c.regs[ESP] += 4u;
            c.regs[EAX] = ret_val;
            c.eip = ret_eip;
            return true;
        });
    }

    // 4) Instant Palace menu hook (0x0048A5A0): 1=군사 투자, 7=왕궁에서 나간다
    static const uint8_t kSigPalace[] = {0x81, 0xEC, 0x80, 0x00, 0x00, 0x00, 0x53, 0x56};
    if (matchSig(mem_, kFnPalaceMenu, kSigPalace, sizeof(kSigPalace))) {
        cpu_.addEipHook(kFnPalaceMenu, [this](X86Cpu& c) -> bool {
            if (quick_bldg_ != 2) return false;
            uint32_t ret_val = 7u;
            if (quick_bldg_phase_ == 1) {
                ret_val = 1u; // 군사 투자
                quick_bldg_phase_ = 2;
                quick_skip_greeting_ = true; // skip the 1-line King intro so 20-bag grid pops up immediately!
            } else {
                ret_val = 7u; // 나간다
                quick_bldg_ = -1;
                quick_bldg_phase_ = 0;
                quick_skip_greeting_ = false;
            }
            uint32_t ret_eip = mem_.read32(c.regs[ESP]);
            c.regs[ESP] += 4u;
            c.regs[EAX] = ret_val;
            c.eip = ret_eip;
            return true;
        });
    }

    // 5) Harbor departure choice menu (0x00491BC0): 0=바다 위로, 1=자동 이동, 2=취소
    static const uint8_t kSigDepartChoice[] = {0x83, 0xEC, 0x30, 0xB8, 0x01, 0x00, 0x00, 0x00};
    if (matchSig(mem_, kFnDepartChoice, kSigDepartChoice, sizeof(kSigDepartChoice))) {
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

    // 6) AutoSailLoop top (0x004D90D5): EDI = AutoSailScreen*, ESI = AutoSailScreen* + 0x74
    static const uint8_t kSigAutoLoop[] = {0x39, 0x5E, 0xAC, 0x0F, 0x84};
    if (matchSig(mem_, kHookAutoSailLoop, kSigAutoLoop, sizeof(kSigAutoLoop))) {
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

            // DH4PK native CanAutoSail(from_city, to_city) verified from 0x004D93F0:
            // 0=OK, 1=연결 항로 없음, 2=조타수(post 5) 미배치, 3=측량사(post 3) 미배치, 4=이미 항해 중
            uint32_t can_res = c.callGuestThiscall(0x004D93F0u, screen, {
                static_cast<uint32_t>(from_city),
                static_cast<uint32_t>(to_city)
            });
            if (can_res != 0u) {
                if (can_res == 1u) autosail_status_ = "err:연결된 항로가 없어 자동항해가 불가능합니다";
                else if (can_res == 2u) autosail_status_ = "err:조타실에 조타수가 배치되지 않아 자동항해가 불가능합니다";
                else if (can_res == 3u) autosail_status_ = "err:측량실에 측량사가 배치되지 않아 자동항해가 불가능합니다";
                else autosail_status_ = "err:자동항해를 시작할 수 없는 상태입니다";
                return false;
            }

            uint32_t fleet_mgr = c.callGuestCdecl(0x00403693u, {});
            if (!fleet_mgr) return false;
            uint32_t fleet_idx = c.callGuestThiscall(0x004013FCu, fleet_mgr, {});
            uint32_t player_fleet = fleet_mgr + fleet_idx * 120u + 4u;
            c.callGuestThiscall(0x004085EEu, player_fleet, {
                static_cast<uint32_t>(from_city),
                static_cast<uint32_t>(to_city)
            });

            uint32_t orig_esp = c.regs[ESP];
            uint32_t ev_buf = orig_esp - 0x40u;
            c.regs[ESP] = ev_buf - 0x10u;
            c.callGuestThiscall(0x00401DD9u, ev_buf, {1u});
            uint32_t post_res = c.callGuestThiscall(0x00405718u, screen_74, {ev_buf});
            c.callGuestThiscall(0x00403B75u, ev_buf, {});
            c.regs[ESP] = orig_esp;

            if (post_res != 0u) {
                mem_.write32(screen_74 - 0x54u, 0u);
            }
            autosail_status_ = "ok:" + readCityName(mem_, to_city);
            return false;
        });
    }

    // 7) Auto-Sail Trim & v2.2.0 Coordinate Autopilot hook inside SailWidget::Draw (0x004A61F9):
    //    EBX = player flagship (+0x18 = ship_heading u8: 0=N, 64=E, 128=S, 192=W)
    //    ESI = SailWidget (+0x2C = wind_angle u8, +0x30 = wind_strength s32)
    static const uint8_t kSigSailDraw[] = {0x8A, 0x53, 0x18, 0xD1, 0xF8};
    if (matchSig(mem_, kHookSailDraw, kSigSailDraw, sizeof(kSigSailDraw))) {
        cpu_.addEipHook(kHookSailDraw, [this](X86Cpu& c) -> bool {
            uint32_t flagship = c.regs[EBX];
            uint32_t widget = c.regs[ESI];
            if (!flagship || !widget || !mem_.isValidRange(flagship, 0x20u) || !mem_.isValidRange(widget, 0x38u)) {
                return false;
            }
            int32_t wind_str = static_cast<int32_t>(mem_.read32(widget + 0x30u));
            uint8_t ship_hdg = mem_.read8(flagship + 0x18u);
            uint8_t wind_ang = mem_.read8(widget + 0x2Cu);
            live_ship_heading_ = static_cast<int>(ship_hdg);
            live_wind_angle_ = static_cast<int>(wind_ang);
            live_wind_str_ = wind_str;

            // v2.2.0 Treasure Coordinate Autopilot (ocean steering)
            bool nav_trim = false;
            if (coord_nav_active_) {
                if (isInBattle()) {
                    coord_nav_active_ = false;
                    coord_nav_waiting_ocean_ = false;
                    coord_nav_status_ = "canceled:해전 돌입으로 좌표 자동이동이 중단되었습니다";
                } else if (!isSubMenuOpen()) {
                    int protag_id = static_cast<int>(mem_.read32(kActiveProtagVa));
                    if (protag_id >= 0 && protag_id < 7) {
                        uint32_t pf = kFleetArrBase + static_cast<uint32_t>(protag_id) * kFleetStride;
                        int32_t pwx = static_cast<int32_t>(mem_.read32(pf + 0x34u));
                        int32_t pwy = static_cast<int32_t>(mem_.read32(pf + 0x38u));
                        if (coord_nav_waiting_ocean_) {
                            coord_nav_waiting_ocean_ = false;
                            coord_nav_last_wx_ = pwx;
                            coord_nav_last_wy_ = pwy;
                            coord_nav_stuck_ticks_ = 0;
                            coord_nav_avoid_ticks_ = 0;
                        }
                        // Ensure sails are unfurled while autopilot is active
                        constexpr uint32_t kSailUnfurlVa = 0x005A06C8u;
                        if (mem_.read8(kSailUnfurlVa) == 0u) {
                            mem_.write8(kSailUnfurlVa, 0x01u);
                        }
                        double dx = static_cast<double>(coord_nav_wx_ - pwx);
                        if (dx > 20160.0) dx -= 40320.0;
                        else if (dx < -20160.0) dx += 40320.0;
                        double dy = static_cast<double>(coord_nav_wy_ - pwy);
                        double dist_deg = std::hypot(dx, dy) / 112.0;

                        if (dist_deg <= 1.25) {
                            // Arrived at target treasure coordinate -> furl sails cleanly & notify
                            coord_nav_active_ = false;
                            mem_.write8(kSailUnfurlVa, 0u);
                            coord_nav_status_ = "arrived:" + coord_nav_label_;
                        } else {
                            // Gentle coastal obstacle detection & sliding
                            double moved = std::hypot(static_cast<double>(pwx - coord_nav_last_wx_),
                                                      static_cast<double>(pwy - coord_nav_last_wy_));
                            if (moved >= 6.0) {
                                coord_nav_last_wx_ = pwx;
                                coord_nav_last_wy_ = pwy;
                                coord_nav_stuck_ticks_ = 0;
                            } else {
                                coord_nav_stuck_ticks_++;
                                if (coord_nav_stuck_ticks_ >= 24) {
                                    coord_nav_stuck_ticks_ = 0;
                                    coord_nav_avoid_ticks_ = 36;
                                    coord_nav_avoid_sign_ = -coord_nav_avoid_sign_;
                                }
                            }
                            int avoid_off = 0;
                            if (coord_nav_avoid_ticks_ > 0) {
                                coord_nav_avoid_ticks_--;
                                avoid_off = coord_nav_avoid_sign_ * 52;
                            }
                            // Compass heading byte (0=N, 64=E, 128=S, 192=W) verified from 0x476B80
                            double rad = std::atan2(dx, -dy);
                            int target_hdg = (static_cast<int>(std::lround(rad * 128.0 / 3.141592653589793)) + avoid_off) & 0xFF;
                            int diff = static_cast<int>(static_cast<int8_t>(static_cast<uint8_t>(target_hdg - ship_hdg)));
                            if (diff != 0) {
                                int step = std::clamp(diff, -4, 4);
                                ship_hdg = static_cast<uint8_t>((static_cast<int>(ship_hdg) + step) & 0xFF);
                                mem_.write8(flagship + 0x18u, ship_hdg);
                                live_ship_heading_ = static_cast<int>(ship_hdg);
                            }
                            nav_trim = true;
                        }
                    }
                }
            }

            if ((!auto_sail_trim_ && !nav_trim) || isSubMenuOpen() || wind_str <= 0) return false;
            int rel_wind = static_cast<int>(static_cast<int8_t>(wind_ang - ship_hdg));
            int target_rel = std::clamp(rel_wind / 2, -0x3F, 0x3F);

            int cur_rel = static_cast<int>(static_cast<int8_t>(mem_.read8(kSailRelAngleVa)));
            int delta = target_rel - cur_rel;
            if (delta != 0) {
                int step = std::clamp(delta, -3, 3);
                int next_rel = std::clamp(cur_rel + step, -0x3F, 0x3F);
                mem_.write8(kSailRelAngleVa, static_cast<uint8_t>(next_rel & 0xFF));
            }
            return false;
        });
    }

    // 8) Instant Inn Menu hook (0x00489360): 0=하루숙박, 1=계속숙박(3/10/30일), 2=여관에서 나간다
    static const uint8_t kSigInn[] = {0x83, 0xEC, 0x30, 0xB8, 0x01, 0x00, 0x00, 0x00};
    if (matchSig(mem_, kFnInnMenu, kSigInn, sizeof(kSigInn))) {
        cpu_.addEipHook(kFnInnMenu, [this](X86Cpu& c) -> bool {
            if (quick_bldg_ != 3) return false;
            uint32_t ret_val = 2u;
            if (quick_bldg_phase_ == 1) {
                ret_val = 1u; // 계속 숙박 (3일 / 10일 / 30일 선택창 바로 오픈)
                quick_bldg_phase_ = 2;
                quick_skip_greeting_ = false;
            } else {
                ret_val = 2u; // 여관에서 나간다
                quick_bldg_ = -1;
                quick_bldg_phase_ = 0;
            }
            uint32_t ret_eip = mem_.read32(c.regs[ESP]);
            c.regs[ESP] += 4u;
            c.regs[EAX] = ret_val;
            c.eip = ret_eip;
            return true;
        });
    }

    // 9) Instant Shipyard Menu call site hook (0x0049511A: call 0x4063c5): 2=수리, 5=조선소를 나간다
    static const uint8_t kSigShipyard[] = {0xE8, 0xA6, 0x12, 0xF7, 0xFF, 0x83, 0xC4, 0x08};
    if (matchSig(mem_, kHookShipyardMenu, kSigShipyard, sizeof(kSigShipyard))) {
        cpu_.addEipHook(kHookShipyardMenu, [this](X86Cpu& c) -> bool {
            if (quick_bldg_ != 4) return false;
            uint32_t ret_val = 5u;
            if (quick_bldg_phase_ == 1) {
                ret_val = 2u; // 수리
                quick_bldg_phase_ = 2;
                quick_skip_greeting_ = false;
            } else {
                ret_val = 5u; // 조선소를 나간다
                quick_bldg_ = -1;
                quick_bldg_phase_ = 0;
            }
            c.regs[EAX] = ret_val;
            c.eip = kHookShipyardMenu + 5u; // skip call 0x4063c5; caller runs add esp, 8
            return true;
        });
    }

    // 10) Ocean Status Widget observer hook (0x004A4D4F):
    //     ESI+0x54=food, ESI+0x58=water, ESI+0x5C=crew, ESI+0x2C=fatigue (all 7 protagonists & multi-ship fleets!)
    static const uint8_t kSigOceanStatus[] = {0x8B, 0x4E, 0x54, 0x8D, 0x54, 0x24, 0x14, 0x51};
    if (matchSig(mem_, kHookOceanStatus, kSigOceanStatus, sizeof(kSigOceanStatus))) {
        cpu_.addEipHook(kHookOceanStatus, [this](X86Cpu& c) -> bool {
            uint32_t widget = c.regs[ESI];
            if (widget && mem_.isValidRange(widget, 0x64u)) {
                live_food_ = static_cast<int32_t>(mem_.read32(widget + 0x54u));
                live_water_ = static_cast<int32_t>(mem_.read32(widget + 0x58u));
                live_crew_ = static_cast<int32_t>(mem_.read32(widget + 0x5Cu));
                live_fatigue_ = static_cast<int32_t>(mem_.read32(widget + 0x2Cu));
                live_ocean_status_frame_ = env_.frameCounter();
            }
            return false;
        });
    }

    // 11) v2.1.0 Native In-Game F3 (정보) & F5 (기능) Menu Integration Hooks (Remaster Mode ONLY)
    //     Allocates 512 bytes in static guest RAM; re-populates CP949 labels on every menu open so
    //     legacy save-states (.dk4s) always render clean Korean labels!
    uint8_t zero_buf[512] = {};
    ingame_menu_buf_va_ = mem_.allocStaticBytes(zero_buf, sizeof(zero_buf), 16);

    auto writeMenuLabels = [this](uint32_t& va_disc, uint32_t& va_strat, uint32_t& va_chron, uint32_t& va_set) {
        // CP949 bytes verified directly against Korean DH4PK font renderer
        static const uint8_t kLblDisc[]  = {0xB4, 0xEB, 0xB9, 0xDF, 0xB0, 0xDF, 0xB9, 0xB0, 0x20, 0xB5, 0xB5, 0xB0, 0xA8, 0x00}; // 대발견물 도감
        static const uint8_t kLblStrat[] = {0xC0, 0xFC, 0xB7, 0xAB, 0x20, 0xBA, 0xBB, 0xBA, 0xCE, 0x00};                         // 전략 본부
        static const uint8_t kLblChron[] = {0xC7, 0xD7, 0xC7, 0xD8, 0x20, 0xC0, 0xCF, 0xC1, 0xF6, 0x00};                         // 항해 일지
        static const uint8_t kLblSet[]   = {0xB8, 0xAE, 0xB8, 0xB6, 0xBD, 0xBA, 0xC5, 0xCD, 0x20, 0xBC, 0xB3, 0xC1, 0xA4, 0x00}; // 리마스터 설정
        va_disc  = ingame_menu_buf_va_ + 0x100u;
        va_strat = ingame_menu_buf_va_ + 0x120u;
        va_chron = ingame_menu_buf_va_ + 0x140u;
        va_set   = ingame_menu_buf_va_ + 0x160u;
        mem_.writeBytes(va_disc,  kLblDisc,  sizeof(kLblDisc));
        mem_.writeBytes(va_strat, kLblStrat, sizeof(kLblStrat));
        mem_.writeBytes(va_chron, kLblChron, sizeof(kLblChron));
        mem_.writeBytes(va_set,   kLblSet,   sizeof(kLblSet));
    };

    constexpr uint32_t kHookInfoMenuCall = 0x00463540u;
    constexpr uint32_t kHookInfoMenuRet  = 0x00463545u;
    static const uint8_t kSigInfoCall[]  = {0xE8, 0x80, 0x2E, 0xFA, 0xFF, 0x8B, 0xF8, 0x83};
    static const uint8_t kSigInfoRet[]   = {0x8B, 0xF8, 0x83, 0xC4, 0x08, 0x83, 0xFF, 0x06};
    if (ingame_menu_buf_va_ &&
        matchSig(mem_, kHookInfoMenuCall, kSigInfoCall, sizeof(kSigInfoCall)) &&
        matchSig(mem_, kHookInfoMenuRet, kSigInfoRet, sizeof(kSigInfoRet))) {
        cpu_.addEipHook(kHookInfoMenuCall, [this, writeMenuLabels](X86Cpu& c) -> bool {
            info_menu_hook_active_ = false;
            int mask = ingame_menu_flags_ & 0x07;
            if (mask == 0) return false;
            uint32_t orig_ptr = mem_.read32(c.regs[ESP]);
            uint32_t orig_cnt = mem_.read32(c.regs[ESP] + 4u);
            if (!orig_ptr || orig_cnt != 8u || !mem_.isValidRange(orig_ptr, 8u * 16u)) return false;

            uint32_t va_disc = 0, va_strat = 0, va_chron = 0, va_set = 0;
            writeMenuLabels(va_disc, va_strat, va_chron, va_set);
            std::memset(info_injected_actions_, 0, sizeof(info_injected_actions_));

            // Copy original 7 entries (0..6: 항해사 ~ 의뢰 정보)
            uint8_t entry_buf[16];
            for (uint32_t i = 0; i < 7u; ++i) {
                mem_.readBytes(orig_ptr + i * 16u, entry_buf, 16u);
                mem_.writeBytes(ingame_menu_buf_va_ + i * 16u, entry_buf, 16u);
            }
            uint32_t out_idx = 7u;
            auto appendItem = [&](uint32_t label_va, int action_id) {
                if (out_idx >= 15u) return;
                uint32_t dst = ingame_menu_buf_va_ + out_idx * 16u;
                mem_.write32(dst + 0u, label_va);
                mem_.write32(dst + 4u, 1u); // enabled
                mem_.write32(dst + 8u, 1u); // visible
                mem_.write32(dst + 12u, 0u); // isCancel = 0
                info_injected_actions_[out_idx] = action_id;
                out_idx++;
            };
            if (mask & 1) appendItem(va_disc, 1);  // 대발견물 도감
            if (mask & 2) appendItem(va_strat, 2); // 전략 본부
            if (mask & 4) appendItem(va_chron, 3); // 항해 일지

            // Copy original cancel item (entry 7: 뒤로) to the bottom
            mem_.readBytes(orig_ptr + 7u * 16u, entry_buf, 16u);
            mem_.writeBytes(ingame_menu_buf_va_ + out_idx * 16u, entry_buf, 16u);
            out_idx++;

            mem_.write32(c.regs[ESP], ingame_menu_buf_va_);
            mem_.write32(c.regs[ESP] + 4u, out_idx);
            info_menu_hook_active_ = true;
            return false;
        });

        cpu_.addEipHook(kHookInfoMenuRet, [this](X86Cpu& c) -> bool {
            if (!info_menu_hook_active_) return false;
            info_menu_hook_active_ = false;
            uint32_t sel = c.regs[EAX];
            if (sel < 16u && info_injected_actions_[sel] != 0) {
                pending_ingame_menu_action_ = info_injected_actions_[sel];
                c.regs[EAX] = 99u; // > 6 -> cleanly closes F3 정보 menu
            } else if (sel >= 7u) {
                c.regs[EAX] = 7u;  // 뒤로 / right-click cancel -> cleanly closes F3 정보 menu
            }
            return false;
        });
    }

    constexpr uint32_t kHookSysMenuCall = 0x00464346u;
    constexpr uint32_t kHookSysMenuRet  = 0x0046434Bu;
    static const uint8_t kSigSysCall[]  = {0xE8, 0x7A, 0x20, 0xFA, 0xFF, 0x83, 0xC4, 0x08};
    static const uint8_t kSigSysRet[]   = {0x83, 0xC4, 0x08, 0x83, 0xF8, 0x04, 0x77, 0x71};
    if (ingame_menu_buf_va_ &&
        matchSig(mem_, kHookSysMenuCall, kSigSysCall, sizeof(kSigSysCall)) &&
        matchSig(mem_, kHookSysMenuRet, kSigSysRet, sizeof(kSigSysRet))) {
        cpu_.addEipHook(kHookSysMenuCall, [this, writeMenuLabels](X86Cpu& c) -> bool {
            sys_menu_hook_active_ = false;
            if ((ingame_menu_flags_ & 0x08) == 0) return false;
            uint32_t orig_ptr = mem_.read32(c.regs[ESP]);
            uint32_t orig_cnt = mem_.read32(c.regs[ESP] + 4u);
            if (!orig_ptr || orig_cnt != 6u || !mem_.isValidRange(orig_ptr, 6u * 16u)) return false;

            uint32_t va_disc = 0, va_strat = 0, va_chron = 0, va_set = 0;
            writeMenuLabels(va_disc, va_strat, va_chron, va_set);

            uint8_t entry_buf[16];
            for (uint32_t i = 0; i < 5u; ++i) {
                mem_.readBytes(orig_ptr + i * 16u, entry_buf, 16u);
                mem_.writeBytes(ingame_menu_buf_va_ + i * 16u, entry_buf, 16u);
            }
            // Index 5: 리마스터 설정
            uint32_t dst = ingame_menu_buf_va_ + 5u * 16u;
            mem_.write32(dst + 0u, va_set);
            mem_.write32(dst + 4u, 1u);
            mem_.write32(dst + 8u, 1u);
            mem_.write32(dst + 12u, 0u);

            // Index 6: original 뒤로
            mem_.readBytes(orig_ptr + 5u * 16u, entry_buf, 16u);
            mem_.writeBytes(ingame_menu_buf_va_ + 6u * 16u, entry_buf, 16u);

            mem_.write32(c.regs[ESP], ingame_menu_buf_va_);
            mem_.write32(c.regs[ESP] + 4u, 7u);
            sys_menu_hook_active_ = true;
            return false;
        });

        cpu_.addEipHook(kHookSysMenuRet, [this](X86Cpu& c) -> bool {
            if (!sys_menu_hook_active_) return false;
            sys_menu_hook_active_ = false;
            uint32_t sel = c.regs[EAX];
            if (sel == 5u) {
                pending_ingame_menu_action_ = 4; // 리마스터 설정
                c.regs[EAX] = 99u; // > 4 -> cleanly closes F5 기능 menu
            } else if (sel >= 5u) {
                c.regs[EAX] = 5u;  // 뒤로 / cancel
            }
            return false;
        });
    }
}

int Dk4Runner::consumeIngameMenuAction() {
    int a = pending_ingame_menu_action_;
    pending_ingame_menu_action_ = 0;
    return a;
}

std::string Dk4Runner::getMarketAdviceJson() const {
    if (!isInMarketTrade()) {
        return {};
    }
    int port_id = currentPortId();
    if (port_id < 0 || port_id >= kCityCount) return {};

    auto visible_goods = getVisiblePortGoods(mem_, port_id);

    int gid = -1;
    int raw_buy_price = 0;

    // 1) If cursor is inside the 5 specialty-slot row (x=12..302, y=220..308), ONLY show unlocked/visible slots!
    if (env_.mouse_y >= 220 && env_.mouse_y <= 308 && env_.mouse_x >= 12 && env_.mouse_x <= 302) {
        int slot = (env_.mouse_x - 12) / 58;
        if (slot >= 0 && slot < static_cast<int>(visible_goods.size())) {
            last_market_slot_ = slot;
            gid = visible_goods[slot].good_id;
            raw_buy_price = visible_goods[slot].raw_buy_price;
        } else {
            // Cursor is on an EMPTY or LOCKED specialty slot -> hide banner completely!
            return {};
        }
    } else if (env_.market_hovered_good_id >= 0 && env_.market_hovered_good_id < kGoodCount &&
               env_.frameCounter() <= env_.market_hovered_frame + 24u) {
        // 2) Cursor is over ship cargo or selling slots: use freshly rendered black tooltip text!
        gid = env_.market_hovered_good_id;
        for (const auto& vg : visible_goods) {
            if (vg.good_id == gid) {
                raw_buy_price = vg.raw_buy_price;
                break;
            }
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
    int cur_buy_price = raw_buy_price > 0 ? (raw_buy_price * cur_trend) / 100 : 0;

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
        int b1 = static_cast<int>(mem_.read8(cl + 0x68u));
        int b2 = static_cast<int>(mem_.read8(cl + 0x6Au));
        bool is_boom = (b1 == gid || b2 == gid);
        if (is_boom) price = (price * 150) / 100;

        CityOffer o;
        o.id = c;
        o.reg = reg;
        o.price = price;
        o.trend = is_boom ? std::max(trend, 150) : trend;
        o.discovered = disc;
        o.name = readCityName(mem_, c);
        o.region_name = readRegionName(mem_, reg);
        if (o.name.empty()) continue;
        if (is_boom) o.name = "🔥" + o.name;

        all_offers.push_back(o);
        if (disc) disc_offers.push_back(o);
    }

    auto cmpPrice = [](const CityOffer& a, const CityOffer& b) {
        if (a.price != b.price) return a.price > b.price;
        return a.trend > b.trend;
    };
    std::sort(disc_offers.begin(), disc_offers.end(), cmpPrice);
    std::sort(all_offers.begin(), all_offers.end(), cmpPrice);

    std::vector<CityOffer> top_disc;
    for (const auto& o : disc_offers) {
        if (top_disc.size() >= 3) break;
        top_disc.push_back(o);
    }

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
        if ((flags & 0x02u) == 0u) continue;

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

    // Exact active protagonist ID (0..6) & force ID from GetPlayerForceId (0x0045F9C0)
    int protag_id = static_cast<int>(mem_.read32(kActiveProtagVa));
    if (protag_id < 0 || protag_id >= 7) protag_id = 0;
    int player_force_id = kProtagForceIds[protag_id];

    uint32_t gold = mem_.read32(kForceBase + static_cast<uint32_t>(player_force_id) * kForceStride + 0x08u);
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
       << ",\"playerForceId\":" << player_force_id
       << ",\"protagName\":\"" << jsonEscape(readCharName(mem_, protag_id)) << "\""
       << ",\"gold\":" << gold
       << ",\"curPortId\":" << cur_port
       << ",\"curPortName\":\"" << jsonEscape(readCityName(mem_, cur_port)) << "\""
       << ",\"discoveredCities\":" << disc_count
       << ",\"seaAreaMask\":" << sea_area_mask
       << ",\"mates\":[";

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

std::string Dk4Runner::getWorldDashboardJson() const {
    if (cpu_.faulted || env_.processExited() || !reached_winmain_) return "{}";

    int protag_id = static_cast<int>(mem_.read32(kActiveProtagVa));
    if (protag_id < 0 || protag_id >= 7) protag_id = 0;
    int player_force_id = kProtagForceIds[protag_id];

    int force_cities[kForceCount] = {};
    int force_shares[kForceCount] = {};

    std::ostringstream os;
    os << "{\"playerForceId\":" << player_force_id
       << ",\"playerForceName\":\"" << jsonEscape(readForceName(mem_, player_force_id)) << "\""
       << ",\"curPortId\":" << currentPortId()
       << ",\"cities\":[";

    bool first_city = true;
    for (int c = 0; c < kCityCount; ++c) {
        std::string cname = readCityName(mem_, c);
        if (cname.empty()) continue;
        uint32_t cs = kCityStaticBase + static_cast<uint32_t>(c) * kCityStaticStride;
        uint32_t cl = kCityLiveBase + static_cast<uint32_t>(c) * kCityLiveStride;
        int reg = static_cast<int>(mem_.read8(cs + 0x25u));
        int area = regionToSeaArea(reg);
        bool disc = (mem_.read32(cl + 0x08u) & 0x02u) != 0u;
        int dev = static_cast<int>(mem_.read16(cl + 0x16u));
        int mil = static_cast<int>(mem_.read16(cl + 0x18u));

        int player_share = 0;
        int top_force = -1;
        int top_share = 0;
        int total_share = 0;
        for (int s = 0; s < 3; ++s) {
            int fid = static_cast<int>(mem_.read8(cl + 0x10u + static_cast<uint32_t>(s) * 2u));
            int pct = static_cast<int>(mem_.read8(cl + 0x11u + static_cast<uint32_t>(s) * 2u));
            if (fid >= 0 && fid < kForceCount && pct > 0) {
                total_share += pct;
                force_cities[fid]++;
                force_shares[fid] += pct;
                if (fid == player_force_id) player_share += pct;
                if (pct > top_share) {
                    top_share = pct;
                    top_force = fid;
                }
            }
        }

        int b1 = static_cast<int>(mem_.read8(cl + 0x68u));
        int b2 = static_cast<int>(mem_.read8(cl + 0x6Au));
        std::string boom_name;
        if (b1 >= 0 && b1 < kGoodCount) boom_name = readGoodName(mem_, b1);
        else if (b2 >= 0 && b2 < kGoodCount) boom_name = readGoodName(mem_, b2);

        int max_trend = 100;
        int max_cat = -1;
        for (int cat = 0; cat < 19; ++cat) {
            int t = static_cast<int>(mem_.read16(cl + 0x42u + static_cast<uint32_t>(cat) * 2u));
            if (t > max_trend) {
                max_trend = t;
                max_cat = cat;
            }
        }

        if (!first_city) os << ",";
        first_city = false;
        os << "{\"id\":" << c
           << ",\"name\":\"" << jsonEscape(cname) << "\""
           << ",\"region\":\"" << jsonEscape(readRegionName(mem_, reg)) << "\""
           << ",\"area\":" << area
           << ",\"disc\":" << (disc ? "true" : "false")
           << ",\"dev\":" << dev
           << ",\"mil\":" << mil
           << ",\"pShare\":" << player_share
           << ",\"freeShare\":" << std::max(0, 100 - total_share)
           << ",\"topForce\":\"" << jsonEscape(top_force >= 0 ? readForceName(mem_, top_force) : "") << "\""
           << ",\"topShare\":" << top_share
           << ",\"boom\":\"" << jsonEscape(boom_name) << "\""
           << ",\"hotCat\":\"" << (max_cat >= 0 && max_trend >= 115 ? kGoodCategories[max_cat] : "") << "\""
           << ",\"hotTrend\":" << max_trend << "}";
    }

    os << "],\"forces\":[";
    bool first_force = true;
    for (int fid = 0; fid < kForceCount; ++fid) {
        std::string fname = readForceName(mem_, fid);
        if (fname.empty()) continue;
        uint32_t fb = kForceBase + static_cast<uint32_t>(fid) * kForceStride;
        uint32_t gold = mem_.read32(fb + 0x08u);
        if (force_cities[fid] == 0 && gold == 0 && fid != player_force_id) continue;
        if (!first_force) os << ",";
        first_force = false;
        os << "{\"id\":" << fid
           << ",\"name\":\"" << jsonEscape(fname) << "\""
           << ",\"gold\":" << gold
           << ",\"cities\":" << force_cities[fid]
           << ",\"shares\":" << force_shares[fid]
           << ",\"isPlayer\":" << (fid == player_force_id ? "true" : "false") << "}";
    }
    os << "]}";
    return os.str();
}

std::string Dk4Runner::getGameStatusJson() const {
    if (cpu_.faulted || env_.processExited() || !reached_winmain_) {
        return "{\"scene\":\"boot\",\"modal\":\"none\"}";
    }
    const char* bkind = battleKind();
    bool in_battle = (std::strcmp(bkind, "none") != 0);

    const char* scene = "other";
    if (in_battle) scene = "battle";
    else if (isInPort()) scene = "port";
    else if (isInAutoSailMap()) scene = "autosail";
    else if (isInOcean()) scene = "ocean";

    const char* modal = "none";
    int win_x = -1, win_y = -1;
    uint32_t top = mem_.read32(kUiMgrVa + 0x10u);
    if (in_battle) {
        modal = "battle";
    } else if (isInInvestDialog()) {
        modal = "invest";
        if (top && mem_.isValidRange(top, 0x48u)) {
            win_x = static_cast<int32_t>(mem_.read32(top + 0x3Cu));
            win_y = static_cast<int32_t>(mem_.read32(top + 0x40u));
        }
    } else if (isInMarketTrade()) {
        modal = "market";
        if (top && mem_.isValidRange(top, 0x48u)) {
            win_x = static_cast<int32_t>(mem_.read32(top + 0x3Cu));
            win_y = static_cast<int32_t>(mem_.read32(top + 0x40u));
        }
    } else if (isInAutoSailMap()) {
        modal = "autosail";
    }

    // Live player fleet world coordinates -> (lat, lon) in tenths of degree
    int protag_id = static_cast<int>(mem_.read32(kActiveProtagVa));
    if (protag_id < 0 || protag_id >= 7) protag_id = 0;
    uint32_t fleet_va = kFleetMgrBase + static_cast<uint32_t>(protag_id) * 120u;
    int32_t wx = static_cast<int32_t>(mem_.read32(fleet_va + 0x38u));
    int32_t wy = static_cast<int32_t>(mem_.read32(fleet_va + 0x3Cu));
    int lat_x10 = (wx > 0 || wy > 0) ? static_cast<int>(std::lround(((9984.0 - wy) / 112.0) * 10.0)) : 0;
    int lon_x10 = (wx > 0 || wy > 0) ? static_cast<int>(std::lround(((wx - 20080.0) / 112.0) * 10.0)) : 0;

    int out_food = -1, out_water = -1, out_crew = -1, out_fatigue = -1;
    if (isInOcean() || in_battle) {
        if (live_ocean_status_frame_ > 0 && live_food_ >= 0) {
            out_food = live_food_;
            out_water = live_water_;
            out_crew = live_crew_;
            out_fatigue = live_fatigue_;
        } else {
            // Fallback from flagship Ship[0] (0x005ABD90) before OceanStatusWidget first redraws
            constexpr uint32_t kShip0Va = 0x005ABD90u;
            if (mem_.isValidRange(kShip0Va, 0x46u)) {
                out_water = static_cast<int>(mem_.read16(kShip0Va + 0x3Au));
                out_food = static_cast<int>(mem_.read16(kShip0Va + 0x3Cu));
                out_crew = static_cast<int>(mem_.read16(kShip0Va + 0x40u));
                out_fatigue = static_cast<int>(mem_.read16(kShip0Va + 0x42u));
            }
        }
    }
    int cur_port = currentPortId();
    int player_force_id = kProtagForceIds[protag_id];
    uint32_t player_gold = mem_.read32(kForceBase + static_cast<uint32_t>(player_force_id) * kForceStride + 0x08u);

    int port_sea_area = -1;
    if (cur_port >= 0 && cur_port < kCityCount) {
        uint32_t cs = kCityStaticBase + static_cast<uint32_t>(cur_port) * kCityStaticStride;
        port_sea_area = regionToSeaArea(static_cast<int>(mem_.read8(cs + 0x25u)));
    }

    // Highest officer observation proxy (Intel + Luck) across player force (protag + mates)
    int best_obs = 100;
    for (int id = 0; id <= 38; ++id) {
        uint32_t cbase = kCharLiveBase + static_cast<uint32_t>(id) * kCharLiveStride;
        if (!mem_.isValidRange(cbase, 0x12u)) continue;
        int f = static_cast<int>(mem_.read8(cbase + 0x08u));
        if (f == player_force_id || id == protag_id) {
            int intel = static_cast<int>(mem_.read8(cbase + 0x0Eu));
            int luck = static_cast<int>(mem_.read8(cbase + 0x10u));
            int obs = intel + luck;
            if (obs > best_obs) best_obs = obs;
        }
    }

    int boom_count = 0;
    int discovered_cities = 0;
    int player_share_cities = 0;
    uint32_t sea_area_mask = 0;
    for (int c = 0; c < kCityCount; ++c) {
        uint32_t cl = kCityLiveBase + static_cast<uint32_t>(c) * kCityLiveStride;
        if (mem_.read32(cl + 0x08u) & 0x02u) {
            ++discovered_cities;
            uint32_t cs = kCityStaticBase + static_cast<uint32_t>(c) * kCityStaticStride;
            sea_area_mask |= (1u << regionToSeaArea(static_cast<int>(mem_.read8(cs + 0x25u))));
        }
        for (int s = 0; s < 3; ++s) {
            int fid = static_cast<int>(mem_.read8(cl + 0x10u + static_cast<uint32_t>(s) * 2u));
            int pct = static_cast<int>(mem_.read8(cl + 0x11u + static_cast<uint32_t>(s) * 2u));
            if (fid == player_force_id && pct > 0) {
                ++player_share_cities;
                break;
            }
        }
        int b1 = static_cast<int>(mem_.read8(cl + 0x68u));
        int b2 = static_cast<int>(mem_.read8(cl + 0x6Au));
        if ((b1 >= 0 && b1 < kGoodCount) || (b2 >= 0 && b2 < kGoodCount)) {
            ++boom_count;
        }
    }

    int main_ship_count = 0;
    int regional_fleet_count = 0;
    for (int f = 0; f < kFleetCount; ++f) {
        uint32_t fb = kFleetArrBase + static_cast<uint32_t>(f) * kFleetStride;
        int s_cnt = 0;
        for (int s = 0; s < 5; ++s) {
            int sid = static_cast<int>(mem_.read8(fb + 0x10u + static_cast<uint32_t>(s) * 8u));
            if (sid >= 0 && sid < kShipCount) ++s_cnt;
        }
        if (f == protag_id) {
            main_ship_count = s_cnt;
        } else if (s_cnt > 0) {
            int adm = static_cast<int>(mem_.read8(fb + 0x08u));
            if (adm >= 0 && adm < 243 &&
                static_cast<int>(mem_.read8(kCharLiveBase + static_cast<uint32_t>(adm) * kCharLiveStride + 0x08u)) == player_force_id) {
                ++regional_fleet_count;
            }
        }
    }

    int recruited_mates = 0;
    for (int id = 7; id <= 38; ++id) {
        uint32_t cb = kCharLiveBase + static_cast<uint32_t>(id) * kCharLiveStride;
        if (static_cast<int>(mem_.read8(cb + 0x08u)) == player_force_id &&
            static_cast<int>(mem_.read8(cb + 0x09u)) != 6) {
            ++recruited_mates;
        }
    }

    int owned_items = 0;
    int proof_count = 0;
    for (int i = 0; i < kItemCount; ++i) {
        uint32_t ib = kItemBase + static_cast<uint32_t>(i) * kItemStride;
        if ((mem_.read8(ib + 0x34u) & 0x04u) != 0u) {
            ++owned_items;
            if (static_cast<int>(mem_.read8(ib + 0x23u)) == 8) ++proof_count;
        }
    }

    std::ostringstream os;
    os << "{\"scene\":\"" << scene << "\""
       << ",\"modal\":\"" << modal << "\""
       << ",\"inBattle\":" << (in_battle ? "true" : "false")
       << ",\"battleKind\":\"" << bkind << "\""
       << ",\"protagId\":" << protag_id
       << ",\"winX\":" << win_x
       << ",\"winY\":" << win_y
       << ",\"portId\":" << cur_port
       << ",\"portSeaArea\":" << port_sea_area
       << ",\"portName\":\"" << jsonEscape(readCityName(mem_, cur_port)) << "\""
       << ",\"gold\":" << player_gold
       << ",\"boomCount\":" << boom_count
       << ",\"discCities\":" << discovered_cities
       << ",\"shareCities\":" << player_share_cities
       << ",\"seaMask\":" << sea_area_mask
       << ",\"shipCount\":" << main_ship_count
       << ",\"regFleets\":" << regional_fleet_count
       << ",\"mates\":" << recruited_mates
       << ",\"ownedItems\":" << owned_items
       << ",\"proofs\":" << proof_count
       << ",\"hasCanal\":" << (env_.hasCanalMap() ? "true" : "false")
       << ",\"obsStat\":" << best_obs
       << ",\"oceanSearchSeq\":" << ocean_search_seq_
       << ",\"lat10\":" << lat_x10
       << ",\"lon10\":" << lon_x10
       << ",\"food\":" << out_food
       << ",\"water\":" << out_water
       << ",\"crew\":" << out_crew
       << ",\"fatigue\":" << out_fatigue
       << ",\"windDir\":" << live_wind_angle_
       << ",\"windStr\":" << live_wind_str_
       << ",\"shipHdg\":" << live_ship_heading_
       << ",\"inMarket\":" << (isInMarketTrade() ? "true" : "false")
       << ",\"subMenu\":" << (isSubMenuOpen() ? "true" : "false")
       << ",\"autoSailTrim\":" << (auto_sail_trim_ ? "true" : "false");

    // Live Tactical Sea Battle HUD ship telemetry (only emitted when in_battle == true)
    if (in_battle) {
        auto writeShipSummary = [&](int sid) {
            uint32_t sb = kShipBase + static_cast<uint32_t>(sid) * kShipStride;
            int cls = static_cast<int>(mem_.read8(sb + 0x17u));
            int max_hp = 50;
            std::string cls_name;
            if (cls >= 0 && cls < kShipClassCount) {
                uint32_t cb = kShipClassBase + static_cast<uint32_t>(cls) * kShipClassStride;
                max_hp = std::max(1, static_cast<int>(mem_.read16(cb + 0x0Au)));
                cls_name = readCp949Utf8(mem_, mem_.read32(cb + 0x04u), 20);
            }
            int hp = static_cast<int>(mem_.read16(sb + 0x3Eu));
            if (hp > max_hp) max_hp = hp;
            int crew = static_cast<int>(mem_.read16(sb + 0x40u));
            std::string sname = readCp949Utf8(mem_, sb + 0x04u, 19);
            if (sname.empty()) sname = cls_name.empty() ? "함선" : cls_name;
            os << "{\"name\":\"" << jsonEscape(sname) << "\""
               << ",\"hp\":" << hp
               << ",\"maxHp\":" << max_hp
               << ",\"crew\":" << crew << "}";
        };

        os << ",\"battleAlly\":[";
        uint32_t pf = kFleetArrBase + static_cast<uint32_t>(protag_id) * kFleetStride;
        bool first_a = true;
        for (int s = 0; s < 5; ++s) {
            int sid = static_cast<int>(mem_.read8(pf + 0x10u + static_cast<uint32_t>(s) * 8u));
            if (sid < 0 || sid >= kShipCount) continue;
            if (!first_a) os << ",";
            first_a = false;
            writeShipSummary(sid);
        }
        os << "]";

        // Find engaged enemy fleet (closest active non-player fleet to player fleet world coordinates)
        int enemy_fleet = -1;
        double best_d2 = 1e18;
        int enemy_admiral = -1;
        int enemy_force = -1;
        for (int f = 0; f < kFleetCount; ++f) {
            if (f == protag_id) continue;
            uint32_t fb = kFleetArrBase + static_cast<uint32_t>(f) * kFleetStride;
            int s0 = static_cast<int>(mem_.read8(fb + 0x10u));
            if (s0 < 0 || s0 >= kShipCount) continue;
            int adm = static_cast<int>(mem_.read8(fb + 0x08u));
            int fid = -1;
            if (adm >= 0 && adm < 243) {
                fid = static_cast<int>(mem_.read8(kCharLiveBase + static_cast<uint32_t>(adm) * kCharLiveStride + 0x08u));
            }
            if (fid == player_force_id) continue;
            int32_t fx = static_cast<int32_t>(mem_.read32(fb + 0x34u));
            int32_t fy = static_cast<int32_t>(mem_.read32(fb + 0x38u));
            double dx = static_cast<double>(fx - wx);
            double dy = static_cast<double>(fy - wy);
            double d2 = dx * dx + dy * dy;
            if (d2 < best_d2) {
                best_d2 = d2;
                enemy_fleet = f;
                enemy_admiral = adm;
                enemy_force = fid;
            }
        }
        if (enemy_fleet >= 0 && best_d2 < 800.0 * 800.0) {
            uint32_t ef = kFleetArrBase + static_cast<uint32_t>(enemy_fleet) * kFleetStride;
            os << ",\"battleEnemy\":{\"admiral\":\"" << jsonEscape(readCharName(mem_, enemy_admiral)) << "\""
               << ",\"force\":\"" << jsonEscape(readForceName(mem_, enemy_force)) << "\""
               << ",\"ships\":[";
            bool first_e = true;
            for (int s = 0; s < 5; ++s) {
                int sid = static_cast<int>(mem_.read8(ef + 0x10u + static_cast<uint32_t>(s) * 8u));
                if (sid < 0 || sid >= kShipCount) continue;
                if (!first_e) os << ",";
                first_e = false;
                writeShipSummary(sid);
            }
            os << "]}";
        }
    }

    if (coord_nav_active_ && isInOcean()) {
        double dx = static_cast<double>(coord_nav_wx_ - wx);
        if (dx > 20160.0) dx -= 40320.0;
        else if (dx < -20160.0) dx += 40320.0;
        double dy = static_cast<double>(coord_nav_wy_ - wy);
        int dist10 = static_cast<int>(std::lround((std::hypot(dx, dy) / 112.0) * 10.0));
        static const char* kDirs[8] = {"북", "북동", "동", "남동", "남", "남서", "서", "북서"};
        double deg = std::atan2(dx, -dy) * 180.0 / 3.141592653589793;
        if (deg < 0.0) deg += 360.0;
        int d_idx = static_cast<int>(std::floor((deg + 22.5) / 45.0)) & 7;
        os << ",\"coordNav\":{\"active\":true"
           << ",\"label\":\"" << jsonEscape(coord_nav_label_) << "\""
           << ",\"dist10\":" << dist10
           << ",\"dir\":\"" << kDirs[d_idx] << "\"}";
    }

    os << "}";
    return os.str();
}

bool Dk4Runner::grantDiscoveryGold(int gold_delta) {
    if (cpu_.faulted || env_.processExited() || !reached_winmain_ || gold_delta <= 0) return false;
    int protag_id = static_cast<int>(mem_.read32(kActiveProtagVa));
    if (protag_id < 0 || protag_id >= 7) return false;
    int player_force_id = kProtagForceIds[protag_id];
    uint32_t gold_va = kForceBase + static_cast<uint32_t>(player_force_id) * kForceStride + 0x08u;
    if (!mem_.isValidRange(gold_va, 4u)) return false;
    uint64_t cur = static_cast<uint64_t>(mem_.read32(gold_va));
    uint64_t next = std::min<uint64_t>(cur + static_cast<uint64_t>(gold_delta), 999999999ull);
    mem_.write32(gold_va, static_cast<uint32_t>(next));
    return true;
}

std::string Dk4Runner::getTradeRoutesJson() const {
    if (cpu_.faulted || env_.processExited() || !reached_winmain_) return "{}";

    int cur_port = currentPortId();
    bool in_port = isInPort();

    struct PortGoodCache {
        int good_id;
        int cat;
        int buy_price;
        std::string name;
    };
    struct PortCache {
        int id = -1;
        int reg = 0;
        int area = 0;
        int32_t wx = 0;
        int32_t wy = 0;
        int b1 = -1, b2 = -1;
        int trends[19] = {};
        std::string name;
        std::string region;
        std::vector<PortGoodCache> goods;
    };

    std::vector<PortCache> disc_ports;
    disc_ports.reserve(kCityCount);
    int cur_idx = -1;

    for (int c = 0; c < kCityCount; ++c) {
        uint32_t cl = kCityLiveBase + static_cast<uint32_t>(c) * kCityLiveStride;
        bool disc = (mem_.read32(cl + 0x08u) & 0x02u) != 0u;
        if (!disc && c != cur_port) continue;
        std::string cname = readCityName(mem_, c);
        if (cname.empty()) continue;

        uint32_t cs = kCityStaticBase + static_cast<uint32_t>(c) * kCityStaticStride;
        PortCache pc;
        pc.id = c;
        pc.reg = static_cast<int>(mem_.read8(cs + 0x25u));
        if (pc.reg < 0 || pc.reg >= kRegionCount) pc.reg = 0;
        pc.area = regionToSeaArea(pc.reg);
        pc.wx = static_cast<int32_t>(mem_.read32(cs + 0x14u));
        pc.wy = static_cast<int32_t>(mem_.read32(cs + 0x18u));
        pc.b1 = static_cast<int>(mem_.read8(cl + 0x68u));
        pc.b2 = static_cast<int>(mem_.read8(cl + 0x6Au));
        pc.name = std::move(cname);
        pc.region = readRegionName(mem_, pc.reg);
        for (int cat = 0; cat < 19; ++cat) {
            int t = static_cast<int>(mem_.read16(cl + 0x42u + static_cast<uint32_t>(cat) * 2u));
            pc.trends[cat] = (t > 0) ? t : 100;
        }

        auto vis = getVisiblePortGoods(mem_, c);
        for (const auto& vg : vis) {
            int cat = static_cast<int>(mem_.read8(kGoodBase + static_cast<uint32_t>(vg.good_id) * kGoodStride + 0x0Cu));
            if (cat < 0 || cat >= 19) cat = 0;
            int bp = (vg.raw_buy_price * pc.trends[cat]) / 100;
            if (bp <= 0) continue;
            pc.goods.push_back({vg.good_id, cat, bp, readGoodName(mem_, vg.good_id)});
        }

        if (c == cur_port) cur_idx = static_cast<int>(disc_ports.size());
        disc_ports.push_back(std::move(pc));
    }

    auto sellPriceAt = [&](const PortCache& dst, int gid, int cat, bool& is_boom) -> int {
        int base_sell = static_cast<int>(mem_.read16(
            kRegionBase + static_cast<uint32_t>(dst.reg) * kRegionStride + 0x0Cu + static_cast<uint32_t>(gid) * 2u));
        if (base_sell <= 0) return 0;
        int p = (base_sell * dst.trends[cat]) / 100;
        is_boom = (dst.b1 == gid || dst.b2 == gid);
        if (is_boom) p = (p * 150) / 100;
        return p;
    };

    auto calcDist = [](const PortCache& a, const PortCache& b) -> int {
        double dx = static_cast<double>(a.wx - b.wx);
        double dy = static_cast<double>(a.wy - b.wy);
        return std::max(50, static_cast<int>(std::sqrt(dx * dx + dy * dy)));
    };

    struct OneWayLeg {
        int from_id = -1, to_id = -1;
        std::string from_name, to_name, to_region, good_name;
        int buy_price = 0, sell_price = 0, profit = 0, dist = 1;
        bool boom = false;
        double score = 0.0;
    };

    // 1) Best one-way exports from current port
    std::vector<OneWayLeg> cur_legs;
    if (cur_idx >= 0) {
        const auto& src = disc_ports[cur_idx];
        for (size_t j = 0; j < disc_ports.size(); ++j) {
            if (static_cast<int>(j) == cur_idx) continue;
            const auto& dst = disc_ports[j];
            int dist = calcDist(src, dst);
            OneWayLeg best_for_dst;
            for (const auto& g : src.goods) {
                bool boom = false;
                int sp = sellPriceAt(dst, g.good_id, g.cat, boom);
                int prof = sp - g.buy_price;
                if (prof > best_for_dst.profit) {
                    best_for_dst.from_id = src.id;
                    best_for_dst.to_id = dst.id;
                    best_for_dst.from_name = src.name;
                    best_for_dst.to_name = dst.name;
                    best_for_dst.to_region = dst.region;
                    best_for_dst.good_name = g.name;
                    best_for_dst.buy_price = g.buy_price;
                    best_for_dst.sell_price = sp;
                    best_for_dst.profit = prof;
                    best_for_dst.dist = dist;
                    best_for_dst.boom = boom;
                    best_for_dst.score = static_cast<double>(prof) * 1000.0 / (static_cast<double>(dist) + 350.0);
                }
            }
            if (best_for_dst.profit > 0) cur_legs.push_back(std::move(best_for_dst));
        }
        std::sort(cur_legs.begin(), cur_legs.end(), [](const OneWayLeg& a, const OneWayLeg& b) {
            return a.score > b.score;
        });
        if (cur_legs.size() > 6) cur_legs.resize(6);
    }

    // 2) Best world discovered round-trip pairs (A <-> B)
    struct RoundTrip {
        OneWayLeg ab;
        OneWayLeg ba;
        int total_profit = 0;
        int dist = 1;
        double score = 0.0;
    };
    std::vector<RoundTrip> trips;
    const size_t n = disc_ports.size();
    for (size_t i = 0; i < n; ++i) {
        if (disc_ports[i].goods.empty()) continue;
        for (size_t j = i + 1; j < n; ++j) {
            if (disc_ports[j].goods.empty()) continue;
            const auto& a = disc_ports[i];
            const auto& b = disc_ports[j];
            int dist = calcDist(a, b);

            OneWayLeg best_ab;
            for (const auto& g : a.goods) {
                bool boom = false;
                int sp = sellPriceAt(b, g.good_id, g.cat, boom);
                int prof = sp - g.buy_price;
                if (prof > best_ab.profit) {
                    best_ab = {a.id, b.id, a.name, b.name, b.region, g.name, g.buy_price, sp, prof, dist, boom, 0.0};
                }
            }
            OneWayLeg best_ba;
            for (const auto& g : b.goods) {
                bool boom = false;
                int sp = sellPriceAt(a, g.good_id, g.cat, boom);
                int prof = sp - g.buy_price;
                if (prof > best_ba.profit) {
                    best_ba = {b.id, a.id, b.name, a.name, a.region, g.name, g.buy_price, sp, prof, dist, boom, 0.0};
                }
            }
            int tot = best_ab.profit + best_ba.profit;
            if (tot <= 0 || best_ab.profit <= 0 || best_ba.profit <= 0) continue;

            RoundTrip rt;
            rt.ab = std::move(best_ab);
            rt.ba = std::move(best_ba);
            rt.total_profit = tot;
            rt.dist = dist;
            rt.score = static_cast<double>(tot) * 1000.0 / (static_cast<double>(dist) + 450.0);
            trips.push_back(std::move(rt));
        }
    }
    std::sort(trips.begin(), trips.end(), [](const RoundTrip& x, const RoundTrip& y) {
        return x.score > y.score;
    });
    if (trips.size() > 8) trips.resize(8);

    std::ostringstream os;
    os << "{\"inPort\":" << (in_port ? "true" : "false")
       << ",\"curPortId\":" << cur_port
       << ",\"curPortName\":\"" << jsonEscape(readCityName(mem_, cur_port)) << "\""
       << ",\"discoveredCount\":" << disc_ports.size()
       << ",\"fromCurrent\":[";
    for (size_t i = 0; i < cur_legs.size(); ++i) {
        if (i) os << ",";
        const auto& l = cur_legs[i];
        os << "{\"toId\":" << l.to_id
           << ",\"toName\":\"" << jsonEscape(l.to_name) << "\""
           << ",\"toRegion\":\"" << jsonEscape(l.to_region) << "\""
           << ",\"good\":\"" << jsonEscape(l.good_name) << "\""
           << ",\"buy\":" << l.buy_price
           << ",\"sell\":" << l.sell_price
           << ",\"profit\":" << l.profit
           << ",\"dist\":" << l.dist
           << ",\"boom\":" << (l.boom ? "true" : "false") << "}";
    }
    os << "],\"roundTrips\":[";
    for (size_t i = 0; i < trips.size(); ++i) {
        if (i) os << ",";
        const auto& t = trips[i];
        os << "{\"aId\":" << t.ab.from_id
           << ",\"aName\":\"" << jsonEscape(t.ab.from_name) << "\""
           << ",\"bId\":" << t.ab.to_id
           << ",\"bName\":\"" << jsonEscape(t.ab.to_name) << "\""
           << ",\"abGood\":\"" << jsonEscape(t.ab.good_name) << "\""
           << ",\"abProfit\":" << t.ab.profit
           << ",\"abBoom\":" << (t.ab.boom ? "true" : "false")
           << ",\"baGood\":\"" << jsonEscape(t.ba.good_name) << "\""
           << ",\"baProfit\":" << t.ba.profit
           << ",\"baBoom\":" << (t.ba.boom ? "true" : "false")
           << ",\"totalProfit\":" << t.total_profit
           << ",\"dist\":" << t.dist << "}";
    }
    os << "]}";
    return os.str();
}

std::string Dk4Runner::getFleetCommandJson() const {
    if (cpu_.faulted || env_.processExited() || !reached_winmain_) return "{}";

    int protag_id = static_cast<int>(mem_.read32(kActiveProtagVa));
    if (protag_id < 0 || protag_id >= 7) protag_id = 0;
    int player_force_id = kProtagForceIds[protag_id];
    uint32_t player_gold = mem_.read32(kForceBase + static_cast<uint32_t>(player_force_id) * kForceStride + 0x08u);

    std::ostringstream os;
    os << "{\"protagId\":" << protag_id
       << ",\"playerForceId\":" << player_force_id
       << ",\"playerForceName\":\"" << jsonEscape(readForceName(mem_, player_force_id)) << "\""
       << ",\"gold\":" << player_gold;

    // 1) Main Fleet + All Regional Fleets owned by player_force_id
    os << ",\"fleets\":[";
    bool first_fleet = true;
    for (int f = 0; f < kFleetCount; ++f) {
        uint32_t fb = kFleetArrBase + static_cast<uint32_t>(f) * kFleetStride;
        int adm = static_cast<int>(mem_.read8(fb + 0x08u));
        bool is_main = (f == protag_id);
        int fid = -1;
        if (adm >= 0 && adm < 243) {
            fid = static_cast<int>(mem_.read8(kCharLiveBase + static_cast<uint32_t>(adm) * kCharLiveStride + 0x08u));
        }
        if (!is_main && fid != player_force_id) continue;

        int ship_ids[5] = {};
        int ship_cnt = 0;
        for (int s = 0; s < 5; ++s) {
            int sid = static_cast<int>(mem_.read8(fb + 0x10u + static_cast<uint32_t>(s) * 8u));
            if (sid >= 0 && sid < kShipCount) {
                ship_ids[ship_cnt++] = sid;
            }
        }
        if (ship_cnt == 0 && !is_main) continue;

        int32_t wx = static_cast<int32_t>(mem_.read32(fb + 0x34u));
        int32_t wy = static_cast<int32_t>(mem_.read32(fb + 0x38u));
        int lat10 = (wx > 0 || wy > 0) ? static_cast<int>(std::lround(((9984.0 - wy) / 112.0) * 10.0)) : 0;
        int lon10 = (wx > 0 || wy > 0) ? static_cast<int>(std::lround(((wx - 20080.0) / 112.0) * 10.0)) : 0;
        int cur_p = static_cast<int>(mem_.read8(fb + 0x3Cu));
        int tgt_p = static_cast<int>(mem_.read8(fb + 0x3Fu));

        if (!first_fleet) os << ",";
        first_fleet = false;
        os << "{\"fleetId\":" << f
           << ",\"isMain\":" << (is_main ? "true" : "false")
           << ",\"admiral\":\"" << jsonEscape(readCharName(mem_, adm)) << "\""
           << ",\"lat10\":" << lat10
           << ",\"lon10\":" << lon10
           << ",\"curPort\":\"" << jsonEscape(cur_p < kCityCount ? readCityName(mem_, cur_p) : "") << "\""
           << ",\"targetPort\":\"" << jsonEscape(tgt_p < kCityCount ? readCityName(mem_, tgt_p) : "") << "\""
           << ",\"ships\":[";
        for (int i = 0; i < ship_cnt; ++i) {
            if (i) os << ",";
            uint32_t sb = kShipBase + static_cast<uint32_t>(ship_ids[i]) * kShipStride;
            int cls = static_cast<int>(mem_.read8(sb + 0x17u));
            int max_hp = 50;
            std::string cls_name;
            if (cls >= 0 && cls < kShipClassCount) {
                uint32_t cb = kShipClassBase + static_cast<uint32_t>(cls) * kShipClassStride;
                max_hp = std::max(1, static_cast<int>(mem_.read16(cb + 0x0Au)));
                cls_name = readCp949Utf8(mem_, mem_.read32(cb + 0x04u), 20);
            }
            int hp = static_cast<int>(mem_.read16(sb + 0x3Eu));
            if (hp > max_hp) max_hp = hp;
            int crew = static_cast<int>(mem_.read16(sb + 0x40u));
            int water = static_cast<int>(mem_.read16(sb + 0x3Au));
            int food = static_cast<int>(mem_.read16(sb + 0x3Cu));
            int fat = static_cast<int>(mem_.read16(sb + 0x42u));
            int fig_idx = static_cast<int>(mem_.read8(sb + 0x47u));
            std::string fig_name;
            if (fig_idx >= 0 && fig_idx < 12) {
                int fig_item_id = 115 + fig_idx;
                fig_name = readCp949Utf8(mem_, kItemBase + static_cast<uint32_t>(fig_item_id) * kItemStride + 0x08u, 26);
            }
            std::string sname = readCp949Utf8(mem_, sb + 0x04u, 19);
            if (sname.empty()) sname = cls_name.empty() ? "함선" : cls_name;

            os << "{\"slot\":" << i
               << ",\"name\":\"" << jsonEscape(sname) << "\""
               << ",\"cls\":\"" << jsonEscape(cls_name) << "\""
               << ",\"hp\":" << hp
               << ",\"maxHp\":" << max_hp
               << ",\"crew\":" << crew
               << ",\"food\":" << food
               << ",\"water\":" << water
               << ",\"fat\":" << fat
               << ",\"figId\":" << (fig_idx >= 0 && fig_idx < 12 ? fig_idx : -1)
               << ",\"figName\":\"" << jsonEscape(fig_name) << "\""
               << ",\"cargo\":[";
            bool first_c = true;
            for (int h = 0; h < 5; ++h) {
                int gid = static_cast<int>(mem_.read8(sb + 0x4Au + static_cast<uint32_t>(h) * 4u));
                int qty = static_cast<int>(mem_.read8(sb + 0x4Bu + static_cast<uint32_t>(h) * 4u));
                if (gid >= 0 && gid < kGoodCount && qty > 0) {
                    if (!first_c) os << ",";
                    first_c = false;
                    os << "{\"good\":\"" << jsonEscape(readGoodName(mem_, gid)) << "\",\"qty\":" << qty << "}";
                }
            }
            os << "]}";
        }
        os << "]}";
    }
    os << "]";

    std::string equipped_by[kItemCount];

    // 2) Recruited Officers (protag + mates in player_force_id) with A/B EXP, stats & equipped items
    os << ",\"officers\":[";
    bool first_off = true;
    for (int id = 0; id <= 38; ++id) {
        uint32_t cb = kCharLiveBase + static_cast<uint32_t>(id) * kCharLiveStride;
        int fid = static_cast<int>(mem_.read8(cb + 0x08u));
        int st = static_cast<int>(mem_.read8(cb + 0x09u));
        if ((fid != player_force_id && id != protag_id) || st == 6) continue;
        std::string cname = readCharName(mem_, id);
        if (cname.empty()) continue;

        if (!first_off) os << ",";
        first_off = false;
        os << "{\"id\":" << id
           << ",\"name\":\"" << jsonEscape(cname) << "\""
           << ",\"isProtag\":" << (id == protag_id ? "true" : "false")
           << ",\"lv\":" << static_cast<int>(mem_.read8(cb + 0x0Au))
           << ",\"hp\":" << static_cast<int>(mem_.read16(cb + 0x1Cu))
           << ",\"aExp\":" << mem_.read32(cb + 0x14u)
           << ",\"bExp\":" << mem_.read32(cb + 0x18u)
           << ",\"stats\":["
           << static_cast<int>(mem_.read8(cb + 0x0Bu)) << ","
           << static_cast<int>(mem_.read8(cb + 0x0Cu)) << ","
           << static_cast<int>(mem_.read8(cb + 0x0Du)) << ","
           << static_cast<int>(mem_.read8(cb + 0x0Eu)) << ","
           << static_cast<int>(mem_.read8(cb + 0x0Fu)) << ","
           << static_cast<int>(mem_.read8(cb + 0x10u)) << "]"
           << ",\"equips\":[";
        bool first_eq = true;
        for (int s = 0; s < 5; ++s) {
            int iid = static_cast<int>(mem_.read8(cb + 0x1Fu + static_cast<uint32_t>(s)));
            if (iid >= 0 && iid < kItemCount) {
                equipped_by[iid] = cname;
                std::string iname = readCp949Utf8(mem_, kItemBase + static_cast<uint32_t>(iid) * kItemStride + 0x08u, 26);
                if (!first_eq) os << ",";
                first_eq = false;
                os << "{\"id\":" << iid << ",\"name\":\"" << jsonEscape(iname) << "\"}";
            }
        }
        os << "]}";
    }
    os << "]";

    // 3) Equipment & Special Items Encyclopedia (cats 1..5 + any owned items)
    os << ",\"items\":[";
    bool first_item = true;
    for (int i = 0; i < kItemCount; ++i) {
        uint32_t ib = kItemBase + static_cast<uint32_t>(i) * kItemStride;
        int cat = static_cast<int>(mem_.read8(ib + 0x23u));
        uint8_t flags = mem_.read8(ib + 0x34u);
        bool owned = ((flags & 0x04u) != 0u) || !equipped_by[i].empty();
        if (!owned && (cat < 1 || cat > 5)) continue;
        std::string iname = readCp949Utf8(mem_, ib + 0x08u, 26);
        if (iname.empty()) continue;

        uint32_t price = mem_.read32(ib + 0x24u);
        int32_t iwx = static_cast<int32_t>(mem_.read32(ib + 0x28u));
        int32_t iwy = static_cast<int32_t>(mem_.read32(ib + 0x2Cu));
        bool has_coord = (iwx > 0 && iwy > 0);
        int lat10 = has_coord ? static_cast<int>(std::lround(((9984.0 - iwy) / 112.0) * 10.0)) : 0;
        int lon10 = has_coord ? static_cast<int>(std::lround(((iwx - 20080.0) / 112.0) * 10.0)) : 0;
        int sea = static_cast<int>(mem_.read8(ib + 0x30u));
        int stat_type = static_cast<int>(mem_.read8(ib + 0x31u));
        int bonus = static_cast<int>(mem_.read8(ib + 0x32u));
        int shop_city = static_cast<int>(mem_.read8(ib + 0x33u));

        if (!first_item) os << ",";
        first_item = false;
        os << "{\"id\":" << i
           << ",\"name\":\"" << jsonEscape(iname) << "\""
           << ",\"cat\":" << cat
           << ",\"price\":" << price
           << ",\"sea\":" << sea
           << ",\"stat\":" << stat_type
           << ",\"bonus\":" << bonus
           << ",\"owned\":" << (owned ? "true" : "false")
           << ",\"eqBy\":\"" << jsonEscape(equipped_by[i]) << "\""
           << ",\"shop\":\"" << jsonEscape(shop_city < kCityCount ? readCityName(mem_, shop_city) : "") << "\""
           << ",\"hasCoord\":" << (has_coord ? "true" : "false")
           << ",\"wx\":" << iwx
           << ",\"wy\":" << iwy
           << ",\"lat10\":" << lat10
           << ",\"lon10\":" << lon10 << "}";
    }
    os << "]";

    // 4) Flagship installed cabins (verified CShip+0x1E -> kShipBase-4+0x1E = kShipBase+0x1A, occupant at 0x005A06CA)
    os << ",\"cabins\":[";
    {
        uint32_t pf = kFleetArrBase + static_cast<uint32_t>(protag_id) * kFleetStride;
        int flag_sid = static_cast<int>(mem_.read8(pf + 0x10u));
        if (flag_sid >= 0 && flag_sid < kShipCount) {
            uint32_t flag_cab_base = (kShipBase - 4u) + static_cast<uint32_t>(flag_sid) * kShipStride + 0x1Eu;
            constexpr uint32_t kCabinOccBase = 0x005A06CAu;
            bool first_cab = true;
            for (int slot = 0; slot < 31; ++slot) {
                int kind = static_cast<int>(mem_.read8(flag_cab_base + static_cast<uint32_t>(slot)));
                bool assignable = (kind >= 0 && kind <= 8) || (kind >= 13 && kind <= 15) || (kind >= 17 && kind <= 20);
                if (!assignable) continue;
                int occ = static_cast<int>(mem_.read8(kCabinOccBase + static_cast<uint32_t>(slot)));
                if (occ == 0xF4 || occ >= 243) occ = -1;
                if (!first_cab) os << ",";
                first_cab = false;
                os << "{\"slot\":" << slot << ",\"kind\":" << kind << ",\"occ\":" << occ << "}";
            }
        }
    }
    os << "]";

    // 5) Regional Fleet Admirals (excluded from flagship cabin auto-assign so we never strip a regional fleet)
    os << ",\"regionalAdmirals\":[";
    {
        bool first_ra = true;
        for (int f = 0; f < kFleetCount; ++f) {
            if (f == protag_id) continue;
            uint32_t fb = kFleetArrBase + static_cast<uint32_t>(f) * kFleetStride;
            int s0 = static_cast<int>(mem_.read8(fb + 0x10u));
            if (s0 < 0 || s0 >= kShipCount) continue;
            int adm = static_cast<int>(mem_.read8(fb + 0x08u));
            if (adm < 0 || adm >= 243) continue;
            int fid = static_cast<int>(mem_.read8(kCharLiveBase + static_cast<uint32_t>(adm) * kCharLiveStride + 0x08u));
            if (fid != player_force_id) continue;
            if (!first_ra) os << ",";
            first_ra = false;
            os << adm;
        }
    }
    os << "]}";
    return os.str();
}

bool Dk4Runner::unlockConditionalCanal(int cost_gold) {
    if (cpu_.faulted || env_.processExited() || !reached_winmain_) return false;
    if (!env_.hasCanalMap()) return false;
    int protag_id = static_cast<int>(mem_.read32(kActiveProtagVa));
    if (protag_id < 0 || protag_id >= 7) return false;
    int player_force_id = kProtagForceIds[protag_id];
    uint32_t gold_va = kForceBase + static_cast<uint32_t>(player_force_id) * kForceStride + 0x08u;
    if (!mem_.isValidRange(gold_va, 4u)) return false;
    uint32_t cur = mem_.read32(gold_va);
    if (cost_gold > 0 && cur < static_cast<uint32_t>(cost_gold)) return false;
    if (cost_gold > 0) {
        mem_.write32(gold_va, cur - static_cast<uint32_t>(cost_gold));
    }
    env_.setCanalEnabled(true);
    return true;
}

bool Dk4Runner::detachShipFigurehead(int fleet_ship_slot) {
    if (cpu_.faulted || env_.processExited() || !reached_winmain_) return false;
    if (fleet_ship_slot < 0 || fleet_ship_slot >= 5) return false;
    int protag_id = static_cast<int>(mem_.read32(kActiveProtagVa));
    if (protag_id < 0 || protag_id >= 7) return false;

    uint32_t pf = kFleetArrBase + static_cast<uint32_t>(protag_id) * kFleetStride;
    int sid = static_cast<int>(mem_.read8(pf + 0x10u + static_cast<uint32_t>(fleet_ship_slot) * 8u));
    if (sid < 0 || sid >= kShipCount) return false;

    uint32_t sb = kShipBase + static_cast<uint32_t>(sid) * kShipStride;
    int fig_idx = static_cast<int>(mem_.read8(sb + 0x47u));
    if (fig_idx < 0 || fig_idx >= 12) return false;

    // Clear ship figurehead (0x0D = none, verified from 0x004DF850) & return item to player inventory!
    mem_.write8(sb + 0x47u, 0x0Du);
    int item_id = 115 + fig_idx;
    uint32_t ib = kItemBase + static_cast<uint32_t>(item_id) * kItemStride;
    uint8_t flags = mem_.read8(ib + 0x34u);
    mem_.write8(ib + 0x34u, static_cast<uint8_t>(flags | 0x04u));
    return true;
}

bool Dk4Runner::recruitAllStarMate(int char_id) {
    if (cpu_.faulted || env_.processExited() || !reached_winmain_) return false;
    if (char_id < 7 || char_id > 38) return false;
    int protag_id = static_cast<int>(mem_.read32(kActiveProtagVa));
    if (protag_id < 0 || protag_id >= 7) return false;
    int player_force_id = kProtagForceIds[protag_id];

    uint32_t cb = kCharLiveBase + static_cast<uint32_t>(char_id) * kCharLiveStride;
    if (!mem_.isValidRange(cb, kCharLiveStride)) return false;
    mem_.write8(cb + 0x08u, static_cast<uint8_t>(player_force_id));
    mem_.write8(cb + 0x09u, 0u);  // active in fleet
    mem_.write8(cb + 0x1Eu, 2u);  // officer/mate role
    return true;
}

bool Dk4Runner::applySandboxAction(int action, int param) {
    if (cpu_.faulted || env_.processExited() || !reached_winmain_) return false;
    int protag_id = static_cast<int>(mem_.read32(kActiveProtagVa));
    if (protag_id < 0 || protag_id >= 7) return false;
    int player_force_id = kProtagForceIds[protag_id];

    if (action == 0) {
        // Add sandbox starting capital
        return grantDiscoveryGold(param);
    } else if (action == 1) {
        // Full fleet hull repair & fatigue clear
        uint32_t pf = kFleetArrBase + static_cast<uint32_t>(protag_id) * kFleetStride;
        bool any = false;
        for (int s = 0; s < 5; ++s) {
            int sid = static_cast<int>(mem_.read8(pf + 0x10u + static_cast<uint32_t>(s) * 8u));
            if (sid < 0 || sid >= kShipCount) continue;
            uint32_t sb = kShipBase + static_cast<uint32_t>(sid) * kShipStride;
            int cls = static_cast<int>(mem_.read8(sb + 0x17u));
            uint16_t max_hp = 50;
            if (cls >= 0 && cls < kShipClassCount) {
                max_hp = std::max<uint16_t>(1, mem_.read16(kShipClassBase + static_cast<uint32_t>(cls) * kShipClassStride + 0x0Au));
            }
            uint16_t cur_hp = mem_.read16(sb + 0x3Eu);
            if (cur_hp < max_hp) mem_.write16(sb + 0x3Eu, max_hp);
            mem_.write16(sb + 0x42u, 0u); // clear fatigue
            any = true;
        }
        return any;
    } else if (action == 2) {
        // Veteran officer training (+param to all 6 stats, clamped at 99)
        int delta = std::clamp(param, 1, 20);
        for (int id = 0; id <= 38; ++id) {
            uint32_t cb = kCharLiveBase + static_cast<uint32_t>(id) * kCharLiveStride;
            if (static_cast<int>(mem_.read8(cb + 0x08u)) != player_force_id && id != protag_id) continue;
            if (static_cast<int>(mem_.read8(cb + 0x09u)) == 6) continue;
            for (uint32_t k = 0; k < 6u; ++k) {
                int v = static_cast<int>(mem_.read8(cb + 0x0Bu + k));
                mem_.write8(cb + 0x0Bu + k, static_cast<uint8_t>(std::min(99, v + delta)));
            }
        }
        return true;
    }
    return false;
}

int Dk4Runner::applyCabinAssignments(const std::vector<std::pair<int, int>>& assignments) {
    if (cpu_.faulted || env_.processExited() || !reached_winmain_) return 0;
    int protag_id = static_cast<int>(mem_.read32(kActiveProtagVa));
    if (protag_id < 0 || protag_id >= 7) return 0;
    int player_force_id = kProtagForceIds[protag_id];

    uint32_t pf = kFleetArrBase + static_cast<uint32_t>(protag_id) * kFleetStride;
    int flag_sid = static_cast<int>(mem_.read8(pf + 0x10u));
    if (flag_sid < 0 || flag_sid >= kShipCount) return 0;

    uint32_t flag_cab_base = (kShipBase - 4u) + static_cast<uint32_t>(flag_sid) * kShipStride + 0x1Eu;
    constexpr uint32_t kCabinOccBase = 0x005A06CAu;

    // Collect regional fleet admirals so we never yank them from regional fleets
    bool is_reg_adm[244] = {};
    for (int f = 0; f < kFleetCount; ++f) {
        if (f == protag_id) continue;
        uint32_t fb = kFleetArrBase + static_cast<uint32_t>(f) * kFleetStride;
        int s0 = static_cast<int>(mem_.read8(fb + 0x10u));
        if (s0 < 0 || s0 >= kShipCount) continue;
        int adm = static_cast<int>(mem_.read8(fb + 0x08u));
        if (adm >= 0 && adm < 243) {
            int fid = static_cast<int>(mem_.read8(kCharLiveBase + static_cast<uint32_t>(adm) * kCharLiveStride + 0x08u));
            if (fid == player_force_id) is_reg_adm[adm] = true;
        }
    }

    // Clear all non-captain cabin slots to 0xF4 (empty) while keeping protagonist in 함장실 (kind == 5)
    int captain_slot = -1;
    for (int slot = 0; slot < 31; ++slot) {
        int kind = static_cast<int>(mem_.read8(flag_cab_base + static_cast<uint32_t>(slot)));
        if (kind == 5) {
            captain_slot = slot;
            mem_.write8(kCabinOccBase + static_cast<uint32_t>(slot), static_cast<uint8_t>(protag_id));
        } else {
            mem_.write8(kCabinOccBase + static_cast<uint32_t>(slot), 0xF4u);
        }
    }

    bool used_char[244] = {};
    used_char[protag_id] = true;
    int applied = 0;

    for (const auto& kv : assignments) {
        int slot = kv.first;
        int cid = kv.second;
        if (slot < 0 || slot >= 31 || slot == captain_slot) continue;
        if (cid < 0 || cid > 38 || used_char[cid] || is_reg_adm[cid]) continue;

        int kind = static_cast<int>(mem_.read8(flag_cab_base + static_cast<uint32_t>(slot)));
        bool assignable = (kind >= 0 && kind <= 8 && kind != 5) ||
                          (kind >= 13 && kind <= 15) ||
                          (kind >= 17 && kind <= 20);
        if (!assignable) continue;

        uint32_t cb = kCharLiveBase + static_cast<uint32_t>(cid) * kCharLiveStride;
        int fid = static_cast<int>(mem_.read8(cb + 0x08u));
        int st = static_cast<int>(mem_.read8(cb + 0x09u));
        if (fid != player_force_id || st == 6) continue;

        mem_.write8(kCabinOccBase + static_cast<uint32_t>(slot), static_cast<uint8_t>(cid));
        used_char[cid] = true;
        applied++;
    }
    return applied;
}

std::string Dk4Runner::startCoordAutoSail(int target_wx, int target_wy, const std::string& label) {
    if (cpu_.faulted || env_.processExited() || !reached_winmain_) return "err:게임이 로드되지 않았습니다";
    if (target_wx <= 0 || target_wy <= 0) return "err:유효한 보물 좌표가 없습니다";
    int protag_id = static_cast<int>(mem_.read32(kActiveProtagVa));
    if (protag_id < 0 || protag_id >= 7) return "err:시나리오 진입 후 사용해 주세요";

    if (isInOcean()) {
        uint32_t pf = kFleetArrBase + static_cast<uint32_t>(protag_id) * kFleetStride;
        coord_nav_wx_ = target_wx;
        coord_nav_wy_ = target_wy;
        coord_nav_label_ = label;
        coord_nav_last_wx_ = static_cast<int>(mem_.read32(pf + 0x34u));
        coord_nav_last_wy_ = static_cast<int>(mem_.read32(pf + 0x38u));
        coord_nav_stuck_ticks_ = 0;
        coord_nav_avoid_ticks_ = 0;
        coord_nav_waiting_ocean_ = false;
        coord_nav_active_ = true;
        return "ocean:" + label;
    }

    if (isInPort()) {
        int cur_port = currentPortId();
        int best_city = -1;
        double best_dist = 1e18;
        double cur_dist = 1e18;

        for (int i = 0; i < kCityCount; ++i) {
            uint32_t cl = kCityLiveBase + static_cast<uint32_t>(i) * kCityLiveStride;
            bool disc = (mem_.read8(cl + 0x06u) != 0u);
            if (!disc && i != cur_port) continue;
            uint32_t cs = kCityStaticBase + static_cast<uint32_t>(i) * kCityStaticStride;
            int32_t cx = static_cast<int32_t>(mem_.read32(cs + 0x14u));
            int32_t cy = static_cast<int32_t>(mem_.read32(cs + 0x18u));
            double dx = static_cast<double>(target_wx - cx);
            if (dx > 20160.0) dx -= 40320.0;
            else if (dx < -20160.0) dx += 40320.0;
            double dy = static_cast<double>(target_wy - cy);
            double d = std::hypot(dx, dy) / 112.0;
            if (i == cur_port) cur_dist = d;
            if (d < best_dist) {
                best_dist = d;
                best_city = i;
            }
        }

        if (best_city < 0 || best_city == cur_port || cur_dist <= 15.0) {
            // Current port is already the closest port -> auto-depart to sea & steer straight to target!
            coord_nav_wx_ = target_wx;
            coord_nav_wy_ = target_wy;
            coord_nav_label_ = label;
            coord_nav_stuck_ticks_ = 0;
            coord_nav_avoid_ticks_ = 0;
            coord_nav_waiting_ocean_ = true;
            coord_nav_active_ = true;
            queuePortQuickAction(3); // Auto supply & depart to ocean
            return "depart:" + label;
        } else {
            // Sail via DH4PK's native pathfinder to the nearest discovered port first!
            coord_nav_active_ = false;
            coord_nav_waiting_ocean_ = false;
            queueAutoSail(best_city);
            return "port:" + readCityName(mem_, best_city);
        }
    }

    return "err:항구 또는 해상 항해 중에만 보물 자동이동을 시작할 수 있습니다";
}

void Dk4Runner::cancelCoordAutoSail() {
    coord_nav_active_ = false;
    coord_nav_waiting_ocean_ = false;
}

std::string Dk4Runner::consumeCoordNavStatus() {
    std::string s;
    s.swap(coord_nav_status_);
    return s;
}

void Dk4Runner::tickPhase4Modifiers() {
    if (difficulty_mode_ <= 0 || !reached_winmain_ || cpu_.faulted || env_.processExited()) return;
    if (!isInOcean() && !isInPort()) return;
    uint64_t cur = env_.frameCounter();
    // Run gently once every ~1200 frames (~20 seconds of gameplay) so AI rivals stay competitive without lag
    if (cur < last_difficulty_tick_frame_ + 1200u) return;
    last_difficulty_tick_frame_ = cur;

    int protag_id = static_cast<int>(mem_.read32(kActiveProtagVa));
    if (protag_id < 0 || protag_id >= 7) return;
    int player_force_id = kProtagForceIds[protag_id];

    // 1) Reinforce rival AI force treasuries so mid/late-game rivals actively invest & build fleets
    uint32_t min_bonus = (difficulty_mode_ >= 2) ? 60000u : 25000u;
    uint32_t pct_bonus = (difficulty_mode_ >= 2) ? 6u : 3u;
    for (int fid = 0; fid < kForceCount; ++fid) {
        if (fid == player_force_id) continue;
        uint32_t gold_va = kForceBase + static_cast<uint32_t>(fid) * kForceStride + 0x08u;
        uint32_t g = mem_.read32(gold_va);
        if (g == 0u) continue; // defeated / inactive force
        uint32_t add = std::max(min_bonus, (g * pct_bonus) / 100u);
        mem_.write32(gold_va, std::min<uint32_t>(g + add, 50000000u));
    }

    // 2) Keep active non-player naval fleets healthy (outside active battle so mid-combat HP is never cheated!)
    if (!isInBattle()) {
        for (int f = 0; f < kFleetCount; ++f) {
            if (f == protag_id) continue;
            uint32_t fb = kFleetArrBase + static_cast<uint32_t>(f) * kFleetStride;
            int adm = static_cast<int>(mem_.read8(fb + 0x08u));
            if (adm < 0 || adm >= 243) continue;
            if (static_cast<int>(mem_.read8(kCharLiveBase + static_cast<uint32_t>(adm) * kCharLiveStride + 0x08u)) == player_force_id) {
                continue;
            }
            for (int s = 0; s < 5; ++s) {
                int sid = static_cast<int>(mem_.read8(fb + 0x10u + static_cast<uint32_t>(s) * 8u));
                if (sid < 0 || sid >= kShipCount) continue;
                uint32_t sb = kShipBase + static_cast<uint32_t>(sid) * kShipStride;
                int cls = static_cast<int>(mem_.read8(sb + 0x17u));
                if (cls < 0 || cls >= kShipClassCount) continue;
                uint16_t max_hp = std::max<uint16_t>(1, mem_.read16(kShipClassBase + static_cast<uint32_t>(cls) * kShipClassStride + 0x0Au));
                uint16_t cur_hp = mem_.read16(sb + 0x3Eu);
                if (cur_hp > 0 && cur_hp < max_hp) {
                    uint16_t heal = static_cast<uint16_t>(difficulty_mode_ >= 2 ? 12 : 5);
                    mem_.write16(sb + 0x3Eu, std::min<uint16_t>(max_hp, cur_hp + heal));
                }
            }
        }
    }
}

} // namespace dk4
