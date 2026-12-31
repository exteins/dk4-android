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
            else -> "사용자 맞춤 모드"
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

    // Controls & Display
    var padAlphaPct: Int = 100
    var portraitMode: Boolean = false

    init {
        load()
    }

    fun load() {
        val p = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        askModeOnLaunch = p.getBoolean("ask_mode_on_launch", true)
        activeModePreset = p.getInt("active_mode_preset", MODE_REMASTER).coerceIn(0, 3)

        // Migrate legacy crisp_pixel_mode if shader_mode wasn't set yet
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
            .putInt("pad_alpha_pct", padAlphaPct)
            .putBoolean("portrait_mode", portraitMode)
            .apply()
    }

    /** ✨ Full Remaster Mode: GPU shader + vivid tone + atmosphere + ambient audio + 210+ discovery + strategy hub + tactical battle HUD. */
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
        save()
    }
}
