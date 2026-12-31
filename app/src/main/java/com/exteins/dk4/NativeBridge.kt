package com.exteins.dk4

import android.graphics.Bitmap

object NativeBridge {
    init {
        System.loadLibrary("dk4android")
    }

    const val BGM_PLAY = 1
    const val BGM_STOP = 2
    const val BGM_PAUSE = 3
    const val BGM_RESUME = 4

    external fun nativeLoadGame(gameDir: String): Boolean
    external fun nativeLoadFont(fontBytes: ByteArray): Boolean
    external fun nativeLoadBoldFont(fontBytes: ByteArray): Boolean
    external fun nativeSetFontTuning(
        boldMaxPx: Int,
        smallScale: Float,
        largeScale: Float,
        gammaSmall: Float,
        gammaLarge: Float,
        solidCutSmall: Int,
        ckeyThreshold: Int
    )
    external fun nativeStepFrame(maxInsns: Int): Boolean
    external fun nativeStepFrameTimed(budgetMs: Int): Int
    external fun nativeGetFbWidth(): Int
    external fun nativeGetFbHeight(): Int
    external fun nativeBlitToBitmap(bitmap: Bitmap): Boolean
    external fun nativeMouseMove(x: Int, y: Int)
    external fun nativeMouseButton(button: Int, down: Boolean)
    external fun nativeKey(vk: Int, down: Boolean)
    external fun nativeSwitchMenu(vk: Int)
    external fun nativeSailRotate(dir: Int, down: Boolean)
    external fun nativeSetSpeedMult(mult: Int)
    external fun nativeSetAudioPaused(paused: Boolean)
    external fun nativeSetSfxVolume(gain: Float)
    external fun nativePollBgmCommand(): Int
    external fun nativeSaveState(path: String): Boolean
    external fun nativeLoadState(path: String): Boolean
    external fun nativeGetFault(): String

    // v0.6.0 Remaster features
    external fun nativeGetGameStatusJson(): String
    external fun nativeGetMarketAdviceJson(): String
    external fun nativeGetConnectedCitiesJson(): String
    external fun nativeGetScenarioGuideJson(): String
    external fun nativeGetWorldDashboardJson(): String
    external fun nativePortQuickAction(action: Int)
    external fun nativeStartAutoSail(targetCityId: Int)
    external fun nativeConsumeAutoSailStatus(): String
    external fun nativeSetAutoSailTrim(enabled: Boolean)
    external fun nativeModalAction(action: Int): Boolean
    external fun nativeGrantDiscoveryGold(goldDelta: Int): Boolean
    external fun nativeGetTradeRoutesJson(): String
    external fun nativeGetFleetCommandJson(): String

    // v2.0.0 Phase 4: Canal, Difficulty, HD Pack, Figurehead Detach, All-Stars & Sandbox
    external fun nativeSetPhase4Config(canalEnabled: Boolean, difficultyMode: Int, modOverrideDir: String)
    external fun nativeHasCanalMap(): Boolean
    external fun nativeUnlockConditionalCanal(costGold: Int): Boolean
    external fun nativeDetachFigurehead(shipSlot: Int): Boolean
    external fun nativeRecruitAllStarMate(charId: Int): Boolean
    external fun nativeApplySandboxAction(action: Int, param: Int): Boolean

    // v2.1.0 Native In-Game F3/F5 Menu Integration
    external fun nativeSetIngameMenuFlags(mask: Int)
    external fun nativeConsumeIngameMenuAction(): Int

    // v2.2.0 1-Tap Cabin Auto-Assign & Treasure Coordinate Auto-Sail
    external fun nativeApplyCabinAssignments(slots: IntArray, charIds: IntArray): Int
    external fun nativeStartCoordAutoSail(wx: Int, wy: Int, label: String): String
    external fun nativeCancelCoordAutoSail()
    external fun nativeConsumeCoordNavStatus(): String
}
