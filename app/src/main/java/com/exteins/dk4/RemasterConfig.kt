package com.exteins.dk4

import android.content.Context

/**
 * Unified configuration & preset store for ALL DK4PK Remaster & QoL features.
 * Every single visual, audio, HUD, and convenience enhancement can be toggled ON/OFF independently
 * or switched in one tap via Launch Mode / Presets (Remaster vs Classic+QoL vs Pure Original).
 */
class RemasterConfig(private val context: Context) {

    companion object {
        private const val PREFS_NAME = "dk4_prefs"

        // Launch Mode Presets
        const val MODE_REMASTER = 0
        const val MODE_CLASSIC_QOL = 1
        const val MODE_PURE_ORIGINAL = 2
        const val MODE_CUSTOM = 3
        const val MODE_CONQUEROR_FULL = 4

        // Phase 4 Canal Modes
        const val CANAL_OFF = 0
        const val CANAL_IMMEDIATE = 1
        const val CANAL_CONDITIONAL = 2

        // Phase 4 Difficulty / AI Modes
        const val DIFF_CLASSIC = 0
        const val DIFF_BALANCE = 1
        const val DIFF_HARDCORE = 2

        // OpenGL ES GPU Upscaling Shader Modes
        const val SHADER_NEAREST = 0    // 원작 도트 (Sharp Nearest)
        const val SHADER_BILINEAR = 1   // 부드러운 보간 (Bilinear)
        const val SHADER_CAS_SHARP = 2  // 선명 업스케일 (CAS Contrast Adaptive Sharpen - 추천)
        const val SHADER_SMART_HD = 3   // 수채화 보존 HD (Edge-Directed Smart Smooth + Clarity)

        fun shaderLabel(mode: Int): String = when (mode) {
            SHADER_NEAREST -> "원작 도트 (Nearest)"
            SHADER_BILINEAR -> "부드러운 보간 (Bilinear)"
            SHADER_SMART_HD -> "수채화 보존 HD (Smart Edge)"
            else -> "선명 업스케일 (CAS Sharp)"
        }

        fun modeLabel(mode: Int): String = when (mode) {
            MODE_REMASTER -> "리마스터 모드"
            MODE_CLASSIC_QOL -> "원본 + 편의성 모드"
            MODE_PURE_ORIGINAL -> "순정 원작 모드"
            MODE_CONQUEROR_FULL -> "패자 확장판"
            else -> "사용자 맞춤 모드"
        }

        fun canalModeLabel(mode: Int): String = when (mode) {
            CANAL_IMMEDIATE -> "즉시 개통 (ON)"
            CANAL_CONDITIONAL -> "조건부 개통 (50만G)"
            else -> "OFF (원작 해로)"
        }

        fun difficultyLabel(mode: Int): String = when (mode) {
            DIFF_BALANCE -> "리마스터 밸런스"
            DIFF_HARDCORE -> "패자 하드코어"
            else -> "클래식 (원작)"
        }
    }

    // Launch preference
    var askModeOnLaunch: Boolean = true
    var activeModePreset: Int = MODE_REMASTER

    // Pillar 1: Visual & Audio Remaster
    var shaderMode: Int = SHADER_CAS_SHARP
    var vividColorEnabled: Boolean = true
    var sceneAtmosphereEnabled: Boolean = true
    var fontPreset: Int = HotPatchManager.FONT_PRESET_HYBRID
    var ambientAudioEnabled: Boolean = true
    var ambientVolumePct: Int = 45
    var bgmCrossfadeEnabled: Boolean = true

    // Pillar 2: Convenience & Live HUD
    var sideCockpitEnabled: Boolean = true
    var tradeAdvisorEnabled: Boolean = true
    var scenarioGuideEnabled: Boolean = true
    var radarEnabled: Boolean = true
    var safetySlowdownEnabled: Boolean = true
    var autoSailTrimEnabled: Boolean = false
    var contextualBarEnabled: Boolean = true
    var autoPortSaveEnabled: Boolean = true

    // Pillar 3: Phase 2 Extended Discovery & Rumor System (210+)
    var extendedDiscoveryEnabled: Boolean = true
    var discoveryCoordHintEnabled: Boolean = false

    // Pillar 4: Phase 3 Strategy Hub & Tactical Sea Battle HUD
    var strategyHubEnabled: Boolean = true
    var tacticalBattleHudEnabled: Boolean = true
    var cabinAutoAssignEnabled: Boolean = true
    var treasureAutoSailEnabled: Boolean = true

    // Pillar 5: Phase 4 Mods, Canal, Balance, QoL Fixes, HD Pack, Chronicle & Sandbox
    var canalMode: Int = CANAL_OFF
    var canalUnlockedByGold: Boolean = false
    var difficultyMode: Int = DIFF_CLASSIC
    var figureheadSwapEnabled: Boolean = true
    var allStarsModeEnabled: Boolean = false
    var hdAssetPackEnabled: Boolean = true
    var achievementsEnabled: Boolean = true
    var sandboxToolsEnabled: Boolean = false
    var ingameMenuIntegrationEnabled: Boolean = true

    // Controls & Display
    var padAlphaPct: Int = 100
    var portraitMode: Boolean = false

    fun isCanalActive(): Boolean =
        canalMode == CANAL_IMMEDIATE || (canalMode == CANAL_CONDITIONAL && canalUnlockedByGold)

    /** Bitmask passed to native C++ F3(정보) / F5(기능) menu injection hooks (0 when OFF). */
    fun computeIngameMenuMask(): Int {
        if (!ingameMenuIntegrationEnabled) return 0
        var mask = 0
        if (extendedDiscoveryEnabled) mask = mask or 1 // F3: 대발견물 도감
        if (strategyHubEnabled) mask = mask or 2       // F3: 전략 본부
        if (achievementsEnabled) mask = mask or 4      // F3: 항해 일지
        mask = mask or 8                               // F5: 리마스터 설정
        return mask
    }

    init {
        load()
    }

    fun load() {
        val p = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        askModeOnLaunch = p.getBoolean("ask_mode_on_launch", true)
        activeModePreset = p.getInt("active_mode_preset", MODE_REMASTER).coerceIn(0, 4)

        val defaultShader = if (p.contains("shader_mode")) {
            p.getInt("shader_mode", SHADER_CAS_SHARP)
        } else {
            SHADER_CAS_SHARP
        }
        shaderMode = defaultShader.coerceIn(0, 3)
        vividColorEnabled = p.getBoolean("vivid_color_enabled", true)
        sceneAtmosphereEnabled = p.getBoolean("scene_atmosphere_enabled", true)
        fontPreset = p.getInt("font_preset", HotPatchManager.FONT_PRESET_HYBRID).coerceIn(0, 2)
        ambientAudioEnabled = p.getBoolean("ambient_audio_enabled", true)
        ambientVolumePct = p.getInt("ambient_volume_pct", 45).coerceIn(0, 100)
        bgmCrossfadeEnabled = p.getBoolean("bgm_crossfade_enabled", true)

        sideCockpitEnabled = p.getBoolean("side_cockpit_enabled", true)
        tradeAdvisorEnabled = p.getBoolean("trade_advisor_enabled", true)
        scenarioGuideEnabled = p.getBoolean("scenario_guide_enabled", true)
        radarEnabled = p.getBoolean("radar_enabled", true)
        safetySlowdownEnabled = p.getBoolean("safety_slowdown_enabled", true)
        autoSailTrimEnabled = p.getBoolean("auto_sail_trim", false)
        contextualBarEnabled = p.getBoolean("contextual_bar_enabled", true)
        autoPortSaveEnabled = p.getBoolean("auto_port_save_enabled", true)

        extendedDiscoveryEnabled = p.getBoolean("extended_discovery_enabled", true)
        discoveryCoordHintEnabled = p.getBoolean("discovery_coord_hint_enabled", false)

        strategyHubEnabled = p.getBoolean("strategy_hub_enabled", true)
        tacticalBattleHudEnabled = p.getBoolean("tactical_battle_hud_enabled", true)
        cabinAutoAssignEnabled = p.getBoolean("cabin_auto_assign_enabled", true)
        treasureAutoSailEnabled = p.getBoolean("treasure_auto_sail_enabled", true)

        canalMode = p.getInt("canal_mode", CANAL_OFF).coerceIn(0, 2)
        canalUnlockedByGold = p.getBoolean("canal_unlocked_by_gold", false)
        difficultyMode = p.getInt("difficulty_mode", DIFF_CLASSIC).coerceIn(0, 2)
        figureheadSwapEnabled = p.getBoolean("figurehead_swap_enabled", true)
        allStarsModeEnabled = p.getBoolean("all_stars_mode_enabled", false)
        hdAssetPackEnabled = p.getBoolean("hd_asset_pack_enabled", true)
        achievementsEnabled = p.getBoolean("achievements_enabled", true)
        sandboxToolsEnabled = p.getBoolean("sandbox_tools_enabled", false)
        ingameMenuIntegrationEnabled = p.getBoolean("ingame_menu_integration_enabled", true)

        padAlphaPct = p.getInt("pad_alpha_pct", 100).coerceIn(35, 100)
        portraitMode = p.getBoolean("portrait_mode", false)
    }

    fun save() {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean("ask_mode_on_launch", askModeOnLaunch)
            .putInt("active_mode_preset", activeModePreset)
            .putInt("shader_mode", shaderMode)
            .putBoolean("vivid_color_enabled", vividColorEnabled)
            .putBoolean("scene_atmosphere_enabled", sceneAtmosphereEnabled)
            .putInt("font_preset", fontPreset)
            .putBoolean("ambient_audio_enabled", ambientAudioEnabled)
            .putInt("ambient_volume_pct", ambientVolumePct)
            .putBoolean("bgm_crossfade_enabled", bgmCrossfadeEnabled)
            .putBoolean("side_cockpit_enabled", sideCockpitEnabled)
            .putBoolean("trade_advisor_enabled", tradeAdvisorEnabled)
            .putBoolean("scenario_guide_enabled", scenarioGuideEnabled)
            .putBoolean("radar_enabled", radarEnabled)
            .putBoolean("safety_slowdown_enabled", safetySlowdownEnabled)
            .putBoolean("auto_sail_trim", autoSailTrimEnabled)
            .putBoolean("contextual_bar_enabled", contextualBarEnabled)
            .putBoolean("auto_port_save_enabled", autoPortSaveEnabled)
            .putBoolean("extended_discovery_enabled", extendedDiscoveryEnabled)
            .putBoolean("discovery_coord_hint_enabled", discoveryCoordHintEnabled)
            .putBoolean("strategy_hub_enabled", strategyHubEnabled)
            .putBoolean("tactical_battle_hud_enabled", tacticalBattleHudEnabled)
            .putBoolean("cabin_auto_assign_enabled", cabinAutoAssignEnabled)
            .putBoolean("treasure_auto_sail_enabled", treasureAutoSailEnabled)
            .putInt("canal_mode", canalMode)
            .putBoolean("canal_unlocked_by_gold", canalUnlockedByGold)
            .putInt("difficulty_mode", difficultyMode)
            .putBoolean("figurehead_swap_enabled", figureheadSwapEnabled)
            .putBoolean("all_stars_mode_enabled", allStarsModeEnabled)
            .putBoolean("hd_asset_pack_enabled", hdAssetPackEnabled)
            .putBoolean("achievements_enabled", achievementsEnabled)
            .putBoolean("sandbox_tools_enabled", sandboxToolsEnabled)
            .putBoolean("ingame_menu_integration_enabled", ingameMenuIntegrationEnabled)
            .putInt("pad_alpha_pct", padAlphaPct)
            .putBoolean("portrait_mode", portraitMode)
            .apply()
    }

    /** ✨ Full Remaster Mode (Balanced): Visual/Audio + 210+ Discovery + Strategy Hub + Battle HUD + In-Game Menu Integration + Achievements. */
    fun applyRemasterPreset() {
        activeModePreset = MODE_REMASTER
        shaderMode = SHADER_CAS_SHARP
        vividColorEnabled = true
        sceneAtmosphereEnabled = true
        fontPreset = HotPatchManager.FONT_PRESET_HYBRID
        ambientAudioEnabled = true
        bgmCrossfadeEnabled = true
        sideCockpitEnabled = true
        tradeAdvisorEnabled = true
        scenarioGuideEnabled = true
        radarEnabled = true
        safetySlowdownEnabled = true
        contextualBarEnabled = true
        autoPortSaveEnabled = true
        extendedDiscoveryEnabled = true
        strategyHubEnabled = true
        tacticalBattleHudEnabled = true
        cabinAutoAssignEnabled = true
        treasureAutoSailEnabled = true
        canalMode = CANAL_OFF
        difficultyMode = DIFF_CLASSIC
        figureheadSwapEnabled = true
        allStarsModeEnabled = false
        hdAssetPackEnabled = true
        achievementsEnabled = true
        sandboxToolsEnabled = false
        ingameMenuIntegrationEnabled = true
        save()
    }

    /** ⚔ Conqueror Full Edition: Everything ON + Canal + Remaster Balance AI + All-Stars! */
    fun applyConquerorFullPreset() {
        applyRemasterPreset()
        activeModePreset = MODE_CONQUEROR_FULL
        canalMode = CANAL_IMMEDIATE
        difficultyMode = DIFF_BALANCE
        allStarsModeEnabled = true
        save()
    }

    /** 🏛 Classic + Convenience Mode: Original 1999 pixel look & audio + modern mobile QoL helpers only. */
    fun applyClassicQolPreset() {
        activeModePreset = MODE_CLASSIC_QOL
        shaderMode = SHADER_NEAREST
        vividColorEnabled = false
        sceneAtmosphereEnabled = false
        ambientAudioEnabled = false
        bgmCrossfadeEnabled = false
        sideCockpitEnabled = false
        tradeAdvisorEnabled = true
        scenarioGuideEnabled = true
        radarEnabled = true
        safetySlowdownEnabled = true
        contextualBarEnabled = true
        autoPortSaveEnabled = true
        extendedDiscoveryEnabled = false
        discoveryCoordHintEnabled = false
        strategyHubEnabled = true
        tacticalBattleHudEnabled = false
        cabinAutoAssignEnabled = false
        treasureAutoSailEnabled = false
        canalMode = CANAL_OFF
        difficultyMode = DIFF_CLASSIC
        figureheadSwapEnabled = true
        allStarsModeEnabled = false
        hdAssetPackEnabled = false
        achievementsEnabled = true
        sandboxToolsEnabled = false
        ingameMenuIntegrationEnabled = false
        save()
    }

    /** 📼 Pure Original Mode (All OFF): Authentic 1999 DH4PK with every remaster & QoL overlay disabled. */
    fun applyPureOriginalPreset() {
        activeModePreset = MODE_PURE_ORIGINAL
        shaderMode = SHADER_NEAREST
        vividColorEnabled = false
        sceneAtmosphereEnabled = false
        ambientAudioEnabled = false
        bgmCrossfadeEnabled = false
        sideCockpitEnabled = false
        tradeAdvisorEnabled = false
        scenarioGuideEnabled = false
        radarEnabled = false
        safetySlowdownEnabled = false
        autoSailTrimEnabled = false
        contextualBarEnabled = false
        autoPortSaveEnabled = false
        extendedDiscoveryEnabled = false
        discoveryCoordHintEnabled = false
        strategyHubEnabled = false
        tacticalBattleHudEnabled = false
        cabinAutoAssignEnabled = false
        treasureAutoSailEnabled = false
        canalMode = CANAL_OFF
        difficultyMode = DIFF_CLASSIC
        figureheadSwapEnabled = false
        allStarsModeEnabled = false
        hdAssetPackEnabled = false
        achievementsEnabled = false
        sandboxToolsEnabled = false
        ingameMenuIntegrationEnabled = false
        save()
    }
}
