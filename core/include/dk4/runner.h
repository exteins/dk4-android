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
    bool loadBoldFontFile(const std::string& path) { return env_.loadBoldFontFile(path); }
    bool loadBoldFontMemory(const uint8_t* data, size_t len) { return env_.loadBoldFontMemory(data, len); }
    void setFontTuning(const FontTuning& t) { env_.setFontTuning(t); }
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

    // v0.6.0 / v0.9.0 / v1.2.0 Remaster live RAM readers (JSON UTF-8)
    std::string getMarketAdviceJson() const;
    std::string getConnectedCitiesJson() const;
    std::string getScenarioGuideJson() const;
    std::string getWorldDashboardJson() const;
    std::string getTradeRoutesJson() const;
    std::string getFleetCommandJson() const;
    std::string getGameStatusJson() const;

    // v0.6.0 / v0.7.0 / v0.9.0 Port quick-actions, auto-sail, auto-sail-trim & modals
    // action: 0=선원모집, 1=상업투자, 2=군사투자, 3=자동출항, 4=여관휴식, 5=조선소수리
    void queuePortQuickAction(int action);
    void queueAutoSail(int target_city_id);
    bool isRemasterMacroActive() const { return !macro_steps_.empty() && macro_idx_ < macro_steps_.size(); }
    void clearAutoSailState();
    std::string consumeAutoSailStatus();

    // v0.7.0 / v0.9.0 Auto-sail trim (자동 돛 조정), Battle detection & contextual modal actions
    void setAutoSailTrim(bool enabled) { auto_sail_trim_ = enabled; }
    bool isAutoSailTrimEnabled() const { return auto_sail_trim_; }
    bool isInInvestDialog() const;
    const char* battleKind() const;
    bool isInBattle() const;
    // modalAction: 1=CONFIRM, 2=MAX_INVEST_20, 3=MARKET_RESET, 4=AUTOSAIL_ENTER_PORT,
    //              5=AUTOSAIL_TO_OCEAN, 6=MARKET_SELL_ALL, 7=MARKET_BUY_MAX
    bool triggerModalAction(int action);
    bool grantDiscoveryGold(int gold_delta);

    // v2.0.0 Phase 4: Canal VFS, External HD/Mod Pack, Difficulty/AI, QoL Fixes & Sandbox
    void setCanalEnabled(bool enabled) { env_.setCanalEnabled(enabled); }
    bool hasCanalMap() const { return env_.hasCanalMap(); }
    void setModOverrideDir(const std::string& dir) { env_.setModOverrideDir(dir); }
    void setDifficultyMode(int mode) { difficulty_mode_ = mode; }
    bool unlockConditionalCanal(int cost_gold);
    bool detachShipFigurehead(int fleet_ship_slot);
    bool recruitAllStarMate(int char_id);
    bool applySandboxAction(int action, int param);

    // v2.1.0 In-Game Menu Integration (bit0=Discovery, bit1=Strategy, bit2=Chronicle in F3; bit3=Settings in F5)
    void setIngameMenuFlags(int mask) { ingame_menu_flags_ = mask; }
    int consumeIngameMenuAction();

    // v2.2.0 1-Tap Cabin Auto-Assign & Treasure Coordinate Auto-Sail
    int applyCabinAssignments(const std::vector<std::pair<int, int>>& assignments);
    std::string startCoordAutoSail(int target_wx, int target_wy, const std::string& label);
    void cancelCoordAutoSail();
    std::string consumeCoordNavStatus();

    StepStats stats() const;
    const std::string& lastError() const { return last_error_; }
    const std::string& faultMessage() const { return cpu_.fault_msg; }

    GuestMemory& memory() { return mem_; }
    X86Cpu& cpu() { return cpu_; }
    Win32Env& env() { return env_; }

private:
    void installRemasterHooks();
    void tickRemasterMacro();
    void tickPhase4Modifiers();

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

    // Instant direct building-action EIP hook state (-1=off, 0=tavern, 1=market, 2=palace, 3=inn, 4=shipyard)
    int quick_bldg_ = -1;
    int quick_bldg_phase_ = 0; // 1=select target action, 2=auto-exit building on return
    bool quick_skip_greeting_ = false;

    // Auto-sail trim (자동 돛 조정)
    bool auto_sail_trim_ = false;

    // Phase 4 Difficulty / AI Balance modifier state (0=Classic, 1=Balance, 2=Hardcore)
    int difficulty_mode_ = 0;
    uint64_t last_difficulty_tick_frame_ = 0;

    // v2.1.0 Native In-Game F3/F5 Menu Injection state
    int ingame_menu_flags_ = 0;
    uint32_t ingame_menu_buf_va_ = 0;
    bool info_menu_hook_active_ = false;
    bool sys_menu_hook_active_ = false;
    int info_injected_actions_[16] = {};
    int pending_ingame_menu_action_ = 0;

    // v2.2.0 Treasure Coordinate Autopilot state
    bool coord_nav_active_ = false;
    bool coord_nav_waiting_ocean_ = false;
    int coord_nav_wx_ = 0;
    int coord_nav_wy_ = 0;
    std::string coord_nav_label_;
    std::string coord_nav_status_;
    int coord_nav_last_wx_ = 0;
    int coord_nav_last_wy_ = 0;
    int coord_nav_stuck_ticks_ = 0;
    int coord_nav_avoid_ticks_ = 0;
    int coord_nav_avoid_sign_ = 1;

    // Live Ocean Status & Sail Widget observer state
    int live_food_ = -1;
    int live_water_ = -1;
    int live_crew_ = -1;
    int live_fatigue_ = 0;
    int live_wind_angle_ = -1;
    int live_wind_str_ = 0;
    int live_ship_heading_ = 0;
    uint64_t live_ocean_status_frame_ = 0;
    uint32_t ocean_search_seq_ = 0;

    // Last hovered MarketTrade specialty slot (0..4) for 1-tap Buy Max
    mutable int last_market_slot_ = 0;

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
