package com.exteins.dk4

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipInputStream
import kotlin.math.abs
import kotlin.math.hypot

class MainActivity : Activity() {

    companion object {
        private const val REQ_PICK_FOLDER = 1001
        private const val REQ_EXPORT_BACKUP = 1002
        private const val REQ_IMPORT_BACKUP = 1003
        private const val REQ_IMPORT_HD_PACK = 1004
        private const val PREFS_NAME = "dk4_prefs"
        private const val LONG_PRESS_MS = 420L

        // Win32 Virtual-Key codes verified against DH4PK.exe (0x0051C0C0)
        private const val VK_TAB = 0x09
        private const val VK_RETURN = 0x0D
        private const val VK_ESCAPE = 0x1B
        private const val VK_SPACE = 0x20
        private const val VK_LEFT = 0x25
        private const val VK_UP = 0x26
        private const val VK_RIGHT = 0x27
        private const val VK_DOWN = 0x28
        private const val VK_F1 = 0x70 // 항로도
        private const val VK_F2 = 0x71 // 갑판
        private const val VK_F3 = 0x72 // 정보
        private const val VK_F4 = 0x73 // 선원편성
        private const val VK_F5 = 0x74 // 기능
    }

    private lateinit var rootLayout: FrameLayout
    private lateinit var gameGlView: GameGlView
    private lateinit var statusLabel: TextView
    private lateinit var sideCockpitHud: TextView
    private lateinit var sailingHudBanner: TextView
    private lateinit var tradeAdvisorBanner: TextView
    private lateinit var contextualModalBar: LinearLayout
    private lateinit var quickSaveBar: LinearLayout
    private lateinit var leftPadContainer: LinearLayout
    private lateinit var rightPadContainer: LinearLayout
    private lateinit var leftFuncSection: LinearLayout
    private lateinit var leftVirtualSection: LinearLayout
    private lateinit var rightFuncSection: LinearLayout
    private lateinit var rightVirtualSection: LinearLayout
    private lateinit var drawerDropdown: LinearLayout
    private lateinit var drawerToggleBtn: TextView
    private lateinit var virtualStick: VirtualStickView
    private lateinit var virtualDpad: VirtualDpadView

    // Dynamic state-reflective buttons
    private lateinit var padLayoutSwitchBtn: TextView
    private lateinit var stickModeBtn: TextView
    private lateinit var vStickModeBtn: TextView
    private lateinit var padShapeBtn: TextView
    private lateinit var vPadShapeBtn: TextView
    private lateinit var autoSailTrimBtn: TextView
    private lateinit var guideQuickBtn: TextView
    private lateinit var confirmActionBtn: TextView
    private lateinit var cancelActionBtn: TextView
    private lateinit var drawerPadToggleBtn: TextView
    private lateinit var drawerPadLayoutBtn: TextView
    private lateinit var drawerTouchModeBtn: TextView
    private lateinit var drawerSpeedBtn: TextView
    private lateinit var drawerStrategyBtn: TextView
    private lateinit var drawerChronicleBtn: TextView

    private lateinit var gamepadMapper: GamepadMapper
    private lateinit var remasterConfig: RemasterConfig
    private lateinit var discoveryEngine: DiscoveryEngine
    private lateinit var chronicleEngine: ChronicleEngine
    private val ambientAudio = AmbientAudioEngine()

    private val uiHandler = Handler(Looper.getMainLooper())
    private val running = AtomicBoolean(false)
    private val paused = AtomicBoolean(false)
    private val forceRedraw = AtomicBoolean(true)
    private val stateBusy = AtomicBoolean(false)
    private var gameThread: Thread? = null
    private var lastTradeAdviceText: String? = null
    private var lastModalMode: String = "none"
    private var lastBattleKind: String = "none"
    private var lastScene: String = ""
    private var lastAutoSavedPortId: Int = -1
    private var lastRumorPortId: Int = -1
    private var lastOceanSearchSeq: Int = -1
    private var lastPlayerLat: Double = 38.7
    private var lastPlayerLon: Double = -9.1
    private var lastObsStat: Int = 100
    private var lastPortId: Int = -1
    private var lastPortSeaArea: Int = -1
    private var lastPortName: String = ""
    private var discoveryModalOpen: Boolean = false
    private var lastSafetyAlertKey: String = ""
    private var lastAppliedFontPreset: Int = -1
    private var autoPortRingIdx: Int = 0

    // Virtual cursor state (in guest 640x480 coordinates)
    @Volatile private var cursorX = 320f
    @Volatile private var cursorY = 240f
    @Volatile private var showVirtualCursor = false
    @Volatile private var virtualLeftDown = false

    // Unified stick/gamepad axes
    @Volatile private var vStickX = 0f
    @Volatile private var vStickY = 0f
    @Volatile private var hwStickX = 0f
    @Volatile private var hwStickY = 0f
    @Volatile private var hwRightStickX = 0f
    @Volatile private var hwRightStickY = 0f
    @Volatile private var hwHatX = 0f
    @Volatile private var hwHatY = 0f
    @Volatile private var hwDpadUp = false
    @Volatile private var hwDpadDown = false
    @Volatile private var hwDpadLeft = false
    @Volatile private var hwDpadRight = false
    @Volatile private var hwPrecisionMod = false
    @Volatile private var hwL2AnalogDown = false
    @Volatile private var hwR2AnalogDown = false

    private val keyDirDriver = KeyboardDirectionDriver { vk, down ->
        NativeBridge.nativeKey(vk, down)
    }

    // Persisted UI settings (Remaster & QoL toggles live in remasterConfig)
    @Volatile private var stickKeyboardMode = true   // true = 항해/키보드, false = 마우스 커서
    private var useDpadMode = false                  // true = 십자키, false = 360° 스틱
    private var useVirtualGamepadMode = false        // true = 가상패드(A/B/X/Y/L/R), false = 기능패드(DH4 기능)
    private var trackpadMode = false
    private var padVisible = true
    private var drawerExpanded = false
    @Volatile private var speedMult = 1
    @Volatile private var coordNavActive = false
    private var bgmVolumePct = 80
    private var sfxVolumePct = 100
    private var bgmMuted = false

    // Touch gesture tracking (UI thread only)
    private var touchDownX = 0f
    private var touchDownY = 0f
    private var touchLastX = 0f
    private var touchLastY = 0f
    private var touchMoved = false
    private var touchLongPressed = false
    private var touchDownTimeMs = 0L
    private var directLeftHeld = false
    private var longPressRunnable: Runnable? = null

    private var gameDir: File? = null
    private var mediaPlayer: MediaPlayer? = null
    private var currentBgmTrack = -1
    private var bgmFadeToken = 0

    private val remasterPollRunnable = object : Runnable {
        override fun run() {
            if (running.get() && !paused.get()) {
                val ingameAction = NativeBridge.nativeConsumeIngameMenuAction()
                when (ingameAction) {
                    1 -> openDiscoveryJournal()
                    2 -> openStrategyHub()
                    3 -> openChronicleAndMods()
                    4 -> openRemasterSettings()
                }

                val statusMsg = NativeBridge.nativeConsumeAutoSailStatus()
                if (statusMsg.isNotEmpty()) {
                    val display = when {
                        statusMsg.startsWith("ok:") -> "${statusMsg.removePrefix("ok:")}(으)로 자동항해를 시작합니다!"
                        statusMsg.startsWith("err:") -> statusMsg.removePrefix("err:")
                        else -> statusMsg
                    }
                    Toast.makeText(this@MainActivity, display, Toast.LENGTH_LONG).show()
                }

                val coordNavMsg = NativeBridge.nativeConsumeCoordNavStatus()
                if (coordNavMsg.isNotEmpty()) {
                    coordNavActive = false
                    val display = when {
                        coordNavMsg.startsWith("arrived:") ->
                            "✨ [${coordNavMsg.removePrefix("arrived:")}] 보물 좌표 도착! 해상 [탐색]을 눌러 보물을 획득하세요!"
                        coordNavMsg.startsWith("canceled:") ->
                            "🧭 ${coordNavMsg.removePrefix("canceled:")}"
                        else -> coordNavMsg
                    }
                    Toast.makeText(this@MainActivity, display, Toast.LENGTH_LONG).show()
                }

                val gameStatusRaw = NativeBridge.nativeGetGameStatusJson()
                val statusObj = try {
                    if (gameStatusRaw.isNotEmpty()) JSONObject(gameStatusRaw) else JSONObject()
                } catch (_: Exception) {
                    JSONObject()
                }
                val scene = statusObj.optString("scene", "")
                val modalMode = statusObj.optString("modal", "none")
                val battleKind = statusObj.optString("battleKind", "none")
                val portId = statusObj.optInt("portId", -1)
                val portName = statusObj.optString("portName", "")
                val portSeaArea = statusObj.optInt("portSeaArea", -1)
                val obsStat = statusObj.optInt("obsStat", 100)
                val oceanSearchSeq = statusObj.optInt("oceanSearchSeq", 0)
                val lat10 = statusObj.optInt("lat10", 0)
                val lon10 = statusObj.optInt("lon10", 0)

                val coordNavObj = statusObj.optJSONObject("coordNav")
                coordNavActive = (scene == "ocean" && coordNavObj?.optBoolean("active", false) == true)

                lastPortId = portId
                lastPortSeaArea = portSeaArea
                lastPortName = portName
                lastObsStat = obsStat
                if (lat10 != 0 || lon10 != 0) {
                    lastPlayerLat = lat10 / 10.0
                    lastPlayerLon = lon10 / 10.0
                }
                if (lastOceanSearchSeq < 0) {
                    lastOceanSearchSeq = oceanSearchSeq
                }

                // Update GPU scene atmosphere & procedural ambient soundscape
                ambientAudio.setScene(scene)
                val nextMood = when (scene) {
                    "ocean" -> GameGlView.MOOD_OCEAN
                    "port" -> GameGlView.MOOD_PORT
                    "battle" -> GameGlView.MOOD_BATTLE
                    else -> GameGlView.MOOD_NONE
                }
                if (gameGlView.sceneMood != nextMood) {
                    gameGlView.sceneMood = nextMood
                    gameGlView.requestRender()
                }

                // 1) Automatic 3-Slot Port-Entry Save-State Ring Buffer
                if (scene == "ocean") {
                    lastAutoSavedPortId = -1
                    lastRumorPortId = -1
                } else if (remasterConfig.autoPortSaveEnabled &&
                    lastScene.isNotEmpty() && lastScene != "port" && lastScene != "boot" &&
                    scene == "port" && portId >= 0 && portId != lastAutoSavedPortId
                ) {
                    lastAutoSavedPortId = portId
                    savePortAutoRing(portName.ifEmpty { "항구" })
                }

                // 1b) Phase 2: Extended Discovery Port Rumors & Unreported Guild Reminder
                if (remasterConfig.extendedDiscoveryEnabled && scene == "port" && portId >= 0 && portId != lastRumorPortId) {
                    lastRumorPortId = portId
                    val unlocked = discoveryEngine.collectPortRumors(portId, portSeaArea, manualRequest = false)
                    if (unlocked.isNotEmpty()) {
                        Toast.makeText(
                            this@MainActivity,
                            "📜 ${portName.ifEmpty { "항구" }} 주점·도서관에서 탐험 소문 ${unlocked.size}건 입수! (⚙ → 대발견물)",
                            Toast.LENGTH_LONG
                        ).show()
                    } else if (lastScene == "ocean" && discoveryEngine.unreportedCount() > 0) {
                        val cnt = discoveryEngine.unreportedCount()
                        val gold = String.format(Locale.US, "%,d", discoveryEngine.unreportedGoldTotal())
                        Toast.makeText(
                            this@MainActivity,
                            "🏛 미보고 대발견물 ${cnt}건 (+${gold}G) — ⚙ → 대발견물 도감에서 보고 가능!",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }

                // 1c) Phase 2: Ocean Search Click Hook -> Extended 210+ Discovery Check
                if (oceanSearchSeq != lastOceanSearchSeq) {
                    lastOceanSearchSeq = oceanSearchSeq
                    if (remasterConfig.extendedDiscoveryEnabled && scene == "ocean" && !discoveryModalOpen) {
                        handleExtendedDiscoverySearch(lastPlayerLat, lastPlayerLon, lastObsStat)
                    }
                }

                // 1d) Phase 4: Voyage Chronicle & 40 Achievements Live Check
                if (this@MainActivity::chronicleEngine.isInitialized && scene.isNotEmpty() && scene != "boot") {
                    val newlyUnlocked = chronicleEngine.onStatusUpdate(statusObj, discoveryEngine, remasterConfig)
                    if (newlyUnlocked.isNotEmpty() && remasterConfig.achievementsEnabled) {
                        val first = newlyUnlocked.first()
                        val extra = if (newlyUnlocked.size > 1) " 외 ${newlyUnlocked.size - 1}건" else ""
                        Toast.makeText(
                            this@MainActivity,
                            "🏆 도전과제 달성! ${first.icon} ${first.title}$extra — ${first.desc}",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }

                lastScene = scene

                // 2) Battle Auto-Slowdown & Contextual Action Bar
                if (modalMode == "battle" && lastModalMode != "battle" && remasterConfig.safetySlowdownEnabled && speedMult > 1) {
                    setSpeedMult(1, "해전 돌입 — 자동 1x 감속")
                }
                if (modalMode != lastModalMode || (modalMode == "battle" && battleKind != lastBattleKind)) {
                    lastBattleKind = battleKind
                    updateContextualModalBar(modalMode, battleKind)
                }

                // 3) Live Side-Cockpit HUD & Sailing Proximity Radar / Safety Guard HUD
                updateSideCockpitHud(statusObj)
                updateSailingHud(statusObj)

                // 4) Market Trade Advisor Banner
                if (remasterConfig.tradeAdvisorEnabled) {
                    val formatted = RemasterDialogs.formatTradeAdvice(NativeBridge.nativeGetMarketAdviceJson())
                    if (formatted != lastTradeAdviceText) {
                        lastTradeAdviceText = formatted
                        if (formatted != null) {
                            tradeAdvisorBanner.text = formatted
                            tradeAdvisorBanner.visibility = View.VISIBLE
                        } else {
                            tradeAdvisorBanner.visibility = View.GONE
                        }
                    }
                } else if (tradeAdvisorBanner.visibility != View.GONE) {
                    lastTradeAdviceText = null
                    tradeAdvisorBanner.visibility = View.GONE
                }
            }
            uiHandler.postDelayed(this, 300L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemUi()

        val rolledBack = HotPatchManager.onAppBootStart(this)
        gamepadMapper = GamepadMapper(this)
        remasterConfig = RemasterConfig(this)
        discoveryEngine = DiscoveryEngine(this)
        chronicleEngine = ChronicleEngine(this)

        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        stickKeyboardMode = prefs.getBoolean("stick_keyboard_mode", true)
        useDpadMode = prefs.getBoolean("use_dpad_mode", false)
        useVirtualGamepadMode = prefs.getBoolean("use_virtual_gamepad_mode", false)
        autoPortRingIdx = prefs.getInt("auto_port_ring_idx", 0).coerceIn(0, 2)
        trackpadMode = prefs.getBoolean("trackpad_mode", false)
        padVisible = prefs.getBoolean("pad_visible", true)
        bgmMuted = prefs.getBoolean("bgm_muted", false)
        bgmVolumePct = prefs.getInt("bgm_volume_pct", 80).coerceIn(0, 100)
        sfxVolumePct = prefs.getInt("sfx_volume_pct", 100).coerceIn(0, 100)
        showVirtualCursor = trackpadMode || !stickKeyboardMode

        applyRequestedOrientation()

        val d = resources.displayMetrics.density
        fun dp(v: Int): Int = (v * d).toInt()

        rootLayout = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }

        gameGlView = GameGlView(this).apply {
            setOnTouchListener { _, ev -> handleTouch(ev) }
        }
        rootLayout.addView(
            gameGlView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        buildSideCockpitHud(::dp)
        buildSailingHudBanner(::dp)
        buildTradeAdvisorBanner(::dp)
        buildContextualModalBar(::dp)
        buildTopLeftQuickSaveBar(::dp)
        buildLeftPad(::dp)
        buildRightPad(::dp)
        buildCompactTopRightDrawer(::dp)

        statusLabel = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 15f
            gravity = Gravity.CENTER
            setBackgroundColor(0xCC0D1824.toInt())
            setPadding(dp(20), dp(14), dp(20), dp(14))
            text = "DH4PK 게임 폴더를 선택해 주세요 (우측 상단 ⚙ → 폴더)"
        }
        rootLayout.addView(
            statusLabel,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        )

        applyStickModeUi()
        applyPadShapeUi()
        applyPadLayoutModeUi()
        applyPadVisibility()
        applyRemasterConfig()
        applyLayoutForOrientation(isPortraitNow())
        applyAudioVolumes()
        setContentView(rootLayout)

        uiHandler.postDelayed(remasterPollRunnable, 300L)
        if (rolledBack) {
            Toast.makeText(this, "이전 핫패치 오류로 안전하게 자동 복구되었습니다", Toast.LENGTH_LONG).show()
        }
        UpdateManager.cleanupCachedUpdates(this)
        UpdateManager.checkForUpdate(this, silent = true, onHotPatchApplied = ::onHotPatchApplied)

        val localDir = File(filesDir, "dh4pk")
        if (findExeInDir(localDir) != null) {
            if (remasterConfig.askModeOnLaunch) {
                statusLabel.visibility = View.GONE
                RemasterSettingsDialog.showLaunchModeDialog(
                    activity = this,
                    config = remasterConfig,
                    onConfigApplied = ::applyRemasterConfig
                ) {
                    hideSystemUi()
                    startGame(localDir)
                }
            } else {
                startGame(localDir)
            }
        } else {
            HotPatchManager.onAppBootSucceeded(this)
            setDrawerExpanded(true)
        }
    }

    private fun pushPhase4NativeConfig() {
        val modDir = if (remasterConfig.hdAssetPackEnabled) {
            File(filesDir, "hd_pack").absolutePath
        } else {
            ""
        }
        NativeBridge.nativeSetPhase4Config(
            remasterConfig.isCanalActive(),
            remasterConfig.difficultyMode,
            modDir
        )
        NativeBridge.nativeSetIngameMenuFlags(remasterConfig.computeIngameMenuMask())
    }

    private fun applyRemasterConfig() {
        // 1) GPU Shader & Post-Processing
        if (this::gameGlView.isInitialized) {
            gameGlView.shaderMode = remasterConfig.shaderMode
            gameGlView.vividColorEnabled = remasterConfig.vividColorEnabled
            gameGlView.sceneAtmosphereEnabled = remasterConfig.sceneAtmosphereEnabled
            gameGlView.requestRender()
        }

        // 2) Ambient Soundscape
        ambientAudio.setConfig(remasterConfig.ambientAudioEnabled, remasterConfig.ambientVolumePct)

        // 3) Live Font Preset
        if (running.get() && remasterConfig.fontPreset != lastAppliedFontPreset) {
            lastAppliedFontPreset = remasterConfig.fontPreset
            try {
                HotPatchManager.applyFontsAndTuning(this, remasterConfig.fontPreset)
                forceRedraw.set(true)
            } catch (_: Exception) {}
        }

        // 4) Auto-Sail Trim, Phase 4 Native Config, Guide Button, Trade Banner, Contextual Bar, Cockpit HUD
        pushPhase4NativeConfig()
        if (running.get()) {
            NativeBridge.nativeSetAutoSailTrim(remasterConfig.autoSailTrimEnabled)
            if (!remasterConfig.treasureAutoSailEnabled && coordNavActive) {
                NativeBridge.nativeCancelCoordAutoSail()
                coordNavActive = false
            }
        }
        applyAutoSailTrimUi()
        applyRemasterTogglesUi()
        if (!remasterConfig.tradeAdvisorEnabled && this::tradeAdvisorBanner.isInitialized) {
            lastTradeAdviceText = null
            tradeAdvisorBanner.visibility = View.GONE
        }
        if (!remasterConfig.sideCockpitEnabled && this::sideCockpitHud.isInitialized) {
            sideCockpitHud.visibility = View.GONE
        }
        if (this::contextualModalBar.isInitialized) {
            updateContextualModalBar(lastModalMode, lastBattleKind)
        }

        // 5) Pad Opacity & Orientation
        applyPadAlpha()
        applyRequestedOrientation()
    }

    private fun isPortraitNow(): Boolean =
        resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT

    private fun applyRequestedOrientation() {
        requestedOrientation = if (remasterConfig.portraitMode) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        hideSystemUi()
        applyLayoutForOrientation(newConfig.orientation == Configuration.ORIENTATION_PORTRAIT)
        forceRedraw.set(true)
    }

    private fun applyLayoutForOrientation(isPortrait: Boolean) {
        val d = resources.displayMetrics.density
        fun dp(v: Int): Int = (v * d).toInt()
        val portraitGameBottomPx = dp(42) + (resources.displayMetrics.widthPixels * 3 / 4)

        if (this::sideCockpitHud.isInitialized && isPortrait) {
            sideCockpitHud.visibility = View.GONE
        }
        if (this::sailingHudBanner.isInitialized) {
            val lp = sailingHudBanner.layoutParams as? FrameLayout.LayoutParams
            if (lp != null) {
                lp.topMargin = if (isPortrait) portraitGameBottomPx + dp(4) else dp(6)
                sailingHudBanner.layoutParams = lp
            }
        }
        if (this::contextualModalBar.isInitialized) {
            val lp = contextualModalBar.layoutParams as? FrameLayout.LayoutParams
            if (lp != null) {
                lp.topMargin = if (isPortrait) portraitGameBottomPx + dp(4) else dp(40)
                contextualModalBar.layoutParams = lp
            }
        }
        if (this::tradeAdvisorBanner.isInitialized) {
            val lp = tradeAdvisorBanner.layoutParams as? FrameLayout.LayoutParams
            if (lp != null) {
                if (isPortrait) {
                    lp.gravity = Gravity.TOP or Gravity.START
                    lp.topMargin = portraitGameBottomPx + dp(4)
                    lp.leftMargin = dp(6)
                    lp.bottomMargin = 0
                } else {
                    lp.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                    lp.topMargin = 0
                    lp.leftMargin = 0
                    lp.bottomMargin = dp(4)
                }
                tradeAdvisorBanner.layoutParams = lp
            }
        }
    }

    private fun applyPadAlpha() {
        val a = (remasterConfig.padAlphaPct / 100f).coerceIn(0.35f, 1.0f)
        if (this::leftPadContainer.isInitialized) leftPadContainer.alpha = a
        if (this::rightPadContainer.isInitialized) rightPadContainer.alpha = a
        if (this::quickSaveBar.isInitialized) quickSaveBar.alpha = a
        if (this::contextualModalBar.isInitialized) contextualModalBar.alpha = a
        if (this::sideCockpitHud.isInitialized) sideCockpitHud.alpha = a
    }

    /** Widescreen Top-Left Pillarbox Live Cockpit HUD (non-touch-blocking, Landscape only). */
    private fun buildSideCockpitHud(dp: (Int) -> Int) {
        sideCockpitHud = TextView(this).apply {
            setTextColor(0xFFEAF6FF.toInt())
            textSize = 9.5f
            maxWidth = dp(132)
            setLineSpacing(dp(1).toFloat(), 1.0f)
            background = MobilePadUi.makeBg(this@MainActivity, 0xCC0A1624.toInt(), 0x99C8A85A.toInt(), radiusDp = 7f)
            setPadding(dp(7), dp(4), dp(7), dp(4))
            isClickable = false
            isFocusable = false
            visibility = View.GONE
        }
        rootLayout.addView(
            sideCockpitHud,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.START
            ).apply {
                topMargin = dp(38)
                leftMargin = dp(6)
            }
        )
    }

    private fun windArrow8(angle256: Int): String {
        if (angle256 < 0) return "-"
        val idx = (((angle256 and 0xFF) + 16) / 32) and 7
        return arrayOf("북↑", "북동↗", "동→", "남동↘", "남↓", "남서↙", "서←", "북서↖")[idx]
    }

    private fun formatCompactGold(gold: Long): String = when {
        gold >= 100_000_000L -> String.format(Locale.US, "%.1f억G", gold / 100_000_000.0)
        gold >= 10_000L -> String.format(Locale.US, "%d만G", gold / 10_000L)
        else -> String.format(Locale.US, "%,dG", gold)
    }

    private fun updateSideCockpitHud(statusObj: JSONObject) {
        if (!remasterConfig.sideCockpitEnabled || isPortraitNow()) {
            if (sideCockpitHud.visibility != View.GONE) sideCockpitHud.visibility = View.GONE
            return
        }
        val scene = statusObj.optString("scene", "")
        if (scene != "port" && scene != "ocean" && scene != "battle") {
            if (sideCockpitHud.visibility != View.GONE) sideCockpitHud.visibility = View.GONE
            return
        }

        val gold = statusObj.optLong("gold", 0L)
        val boomCount = statusObj.optInt("boomCount", 0)
        val text = when (scene) {
            "port" -> {
                val pName = statusObj.optString("portName", "항구").ifEmpty { "항구" }
                val boomStr = if (boomCount > 0) "🔥 유행 ${boomCount}곳" else "시세 안정"
                "⚓ $pName\n💰 ${formatCompactGold(gold)} · $boomStr"
            }
            "ocean" -> {
                val lat10 = statusObj.optInt("lat10", 0)
                val lon10 = statusObj.optInt("lon10", 0)
                val food = statusObj.optInt("food", -1)
                val water = statusObj.optInt("water", -1)
                val fatigue = statusObj.optInt("fatigue", -1)
                val windDir = statusObj.optInt("windDir", -1)
                val coord = if (lat10 != 0 || lon10 != 0) DiscoveryAtlas.formatCoord(lat10 / 10.0, lon10 / 10.0) else "해상"
                val wStr = if (windDir >= 0) " · 💨${windArrow8(windDir)}" else ""
                val sup = if (food >= 0 && water >= 0) "🍖${food} 💧${water} 😓${fatigue.coerceAtLeast(0)}" else "💰 ${formatCompactGold(gold)}"
                "🧭 $coord$wStr\n$sup"
            }
            else -> {
                val bKind = when (statusObj.optString("battleKind", "")) {
                    "cannon" -> "💣 포격전"
                    "boarding" -> "⚔ 백병전"
                    "duel" -> "🗡 일기토"
                    else -> "⚔ 해전"
                }
                val crew = statusObj.optInt("crew", -1)
                val cStr = if (crew >= 0) "👥 선원 $crew · " else ""
                "$bKind\n$cStr💰 ${formatCompactGold(gold)}"
            }
        }
        if (sideCockpitHud.text.toString() != text) {
            sideCockpitHud.text = text
        }
        if (sideCockpitHud.visibility != View.VISIBLE) {
            sideCockpitHud.visibility = View.VISIBLE
        }
    }

    /** Non-touch-blocking Top-Center Sailing Proximity Radar & Safety Guard HUD pill (clickable while coord autopilot is active). */
    private fun buildSailingHudBanner(dp: (Int) -> Int) {
        sailingHudBanner = TextView(this).apply {
            setTextColor(0xFFEAF6FF.toInt())
            textSize = 10.5f
            gravity = Gravity.CENTER
            maxWidth = dp(350)
            background = MobilePadUi.makeBg(this@MainActivity, 0xD60B1828.toInt(), 0xCC58C8E8.toInt(), radiusDp = 12f)
            setPadding(dp(10), dp(4), dp(10), dp(4))
            setOnClickListener {
                if (coordNavActive) {
                    NativeBridge.nativeCancelCoordAutoSail()
                    coordNavActive = false
                    isClickable = false
                    Toast.makeText(this@MainActivity, "🧭 보물 좌표 자동이동을 중단했습니다", Toast.LENGTH_SHORT).show()
                }
            }
            isClickable = false
            isFocusable = false
            visibility = View.GONE
        }
        rootLayout.addView(
            sailingHudBanner,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL
            ).apply {
                topMargin = dp(6)
            }
        )
    }

    private fun updateSailingHud(statusObj: JSONObject) {
        val scene = statusObj.optString("scene", "")
        if (scene != "ocean" && scene != "battle") {
            sailingHudBanner.isClickable = false
            if (sailingHudBanner.visibility != View.GONE) {
                sailingHudBanner.visibility = View.GONE
            }
            lastSafetyAlertKey = ""
            return
        }

        val food = statusObj.optInt("food", -1)
        val water = statusObj.optInt("water", -1)
        val fatigue = statusObj.optInt("fatigue", -1)
        val lat10 = statusObj.optInt("lat10", 0)
        val lon10 = statusObj.optInt("lon10", 0)

        val warnings = mutableListOf<String>()
        if (remasterConfig.safetySlowdownEnabled) {
            if (food in 0..5) warnings.add("🍖식량 ${food}일")
            if (water in 0..5) warnings.add("💧물 ${water}일")
            if (fatigue >= 80) warnings.add("😓피로 $fatigue")
        }

        if (warnings.isNotEmpty()) {
            val alertKey = warnings.joinToString("|")
            if (speedMult > 1 && alertKey != lastSafetyAlertKey) {
                setSpeedMult(1, "안전 감속 1x (${warnings.joinToString(" · ")})")
            }
            lastSafetyAlertKey = alertKey
        } else {
            lastSafetyAlertKey = ""
        }

        val coordNavObj = if (scene == "ocean") statusObj.optJSONObject("coordNav") else null
        val navActive = coordNavObj?.optBoolean("active", false) == true
        val navLine = if (navActive && coordNavObj != null) {
            val navLabel = coordNavObj.optString("label", "보물 좌표")
            val navDist = coordNavObj.optInt("dist10", 0) / 10.0
            val navDir = coordNavObj.optString("dir", "")
            String.format(Locale.US, "🧭 자동이동: %s · %s %.1f°  [탭하여 중단]", navLabel, navDir, navDist)
        } else null

        var extInSearchRange = false
        val radarText = if (remasterConfig.radarEnabled && scene == "ocean" && (lat10 != 0 || lon10 != 0)) {
            val latDeg = lat10 / 10.0
            val lonDeg = lon10 / 10.0
            val extHit = if (remasterConfig.extendedDiscoveryEnabled) {
                discoveryEngine.findNearestUndiscovered(latDeg, lonDeg, lastObsStat, maxDeg = 7.5)
            } else null

            when {
                extHit != null && extHit.inSearchRange -> {
                    extInSearchRange = true
                    val label = if (extHit.hasRumor || remasterConfig.discoveryCoordHintEnabled) {
                        "${extHit.discovery.catIcon} ${extHit.discovery.name}"
                    } else {
                        "미발견 대발견물 반응!"
                    }
                    "✨ [탐색!] $label"
                }
                extHit != null && (extHit.hasRumor || remasterConfig.discoveryCoordHintEnabled) -> {
                    if (remasterConfig.discoveryCoordHintEnabled) {
                        val c = DiscoveryEngine.formatCoord(extHit.discovery.lat, extHit.discovery.lon)
                        String.format(
                            Locale.US,
                            "%s %s %.1f° %s (%s)",
                            extHit.discovery.catIcon,
                            extHit.compass,
                            extHit.distDeg,
                            extHit.discovery.name,
                            c
                        )
                    } else {
                        String.format(
                            Locale.US,
                            "📜 %s %.1f° 소문의 대발견물 (%s)",
                            extHit.compass,
                            extHit.distDeg,
                            extHit.discovery.catName
                        )
                    }
                }
                else -> {
                    val hit = DiscoveryAtlas.findNearest(latDeg, lonDeg, 7.0)
                    if (hit != null) {
                        val icon = when (hit.entry.kind) {
                            "보물/장비" -> "💎"
                            "보급항" -> "⚓"
                            else -> "🧭"
                        }
                        val coord = DiscoveryAtlas.formatCoordInt(hit.entry.lat, hit.entry.lon)
                        String.format(Locale.US, "%s %s %.1f° %s (%s)", icon, hit.compass, hit.distDeg, hit.entry.name, coord)
                    } else null
                }
            }
        } else null

        // Phase 3: Tactical Sea Battle Overlay HUD (아군 vs 적군 함선 내구도 · 선원 비교)
        if (scene == "battle" && remasterConfig.tacticalBattleHudEnabled) {
            sailingHudBanner.isClickable = false
            fun formatFleetLine(tag: String, arr: org.json.JSONArray?): String? {
                if (arr == null || arr.length() == 0) return null
                var totCrew = 0
                val parts = ArrayList<String>()
                for (i in 0 until arr.length()) {
                    val sh = arr.optJSONObject(i) ?: continue
                    val hp = sh.optInt("hp", 0)
                    val maxHp = sh.optInt("maxHp", 1).coerceAtLeast(1)
                    val crew = sh.optInt("crew", 0)
                    totCrew += crew
                    val pct = (hp * 100) / maxHp
                    val dot = when {
                        pct >= 60 -> "🟢"
                        pct >= 30 -> "🟡"
                        else -> "🔴"
                    }
                    val shortName = sh.optString("name", "함${i + 1}").take(4)
                    parts.add("$dot$shortName $hp/$maxHp")
                }
                return "$tag(${arr.length()}척·👥$totCrew): ${parts.joinToString(" ")}"
            }

            val sb = StringBuilder()
            if (warnings.isNotEmpty()) {
                sb.append("⚠️ ").append(warnings.joinToString(" · ")).append("\n")
            }
            val allyLine = formatFleetLine("⚔ 아군", statusObj.optJSONArray("battleAlly"))
            if (allyLine != null) sb.append(allyLine)
            val enemyObj = statusObj.optJSONObject("battleEnemy")
            if (enemyObj != null) {
                val eForce = enemyObj.optString("force", "").ifEmpty { enemyObj.optString("admiral", "적군") }.take(6)
                val enemyLine = formatFleetLine("🏴 $eForce", enemyObj.optJSONArray("ships"))
                if (enemyLine != null) {
                    if (sb.isNotEmpty()) sb.append("\n")
                    sb.append(enemyLine)
                }
            }
            val battleText = sb.toString()
            if (battleText.isNotEmpty()) {
                if (sailingHudBanner.text.toString() != battleText) {
                    sailingHudBanner.text = battleText
                }
                sailingHudBanner.background = MobilePadUi.makeBg(this, 0xE62E1418.toInt(), 0xFFFFB74D.toInt(), radiusDp = 12f)
                sailingHudBanner.visibility = View.VISIBLE
                return
            }
        }

        sailingHudBanner.isClickable = navActive

        if (warnings.isEmpty() && radarText == null && navLine == null) {
            if (sailingHudBanner.visibility != View.GONE) sailingHudBanner.visibility = View.GONE
            return
        }

        val sb = StringBuilder()
        if (navLine != null) {
            sb.append(navLine)
        }
        if (warnings.isNotEmpty()) {
            if (sb.isNotEmpty()) sb.append("\n")
            sb.append("⚠️ ").append(warnings.joinToString(" · "))
        }
        if (radarText != null) {
            if (sb.isNotEmpty()) sb.append("\n")
            sb.append(radarText)
        }
        val text = sb.toString()
        if (sailingHudBanner.text.toString() != text) {
            sailingHudBanner.text = text
        }
        sailingHudBanner.background = when {
            warnings.isNotEmpty() -> MobilePadUi.makeBg(this, 0xE644161A.toInt(), 0xFFFF8866.toInt(), radiusDp = 12f)
            navActive -> MobilePadUi.makeBg(this, 0xE6142A36.toInt(), 0xFFF4C858.toInt(), radiusDp = 12f)
            extInSearchRange -> MobilePadUi.makeBg(this, 0xE63D2B08.toInt(), 0xFFFFD860.toInt(), radiusDp = 12f)
            else -> MobilePadUi.makeBg(this, 0xD60B1C2E.toInt(), 0xCC68D8E8.toInt(), radiusDp = 12f)
        }
        sailingHudBanner.visibility = View.VISIBLE
    }

    /** Item 11: Non-touch-blocking Market Trade Price & Recommended Cities banner. */
    private fun buildTradeAdvisorBanner(dp: (Int) -> Int) {
        tradeAdvisorBanner = TextView(this).apply {
            setTextColor(0xFFFFF8E0.toInt())
            textSize = 10.5f
            maxWidth = dp(360)
            setLineSpacing(dp(1).toFloat(), 1.0f)
            background = MobilePadUi.makeBg(this@MainActivity, 0xDF0B1828.toInt(), 0xDDC8A85A.toInt(), radiusDp = 7f)
            setPadding(dp(9), dp(5), dp(9), dp(5))
            isClickable = false
            isFocusable = false
            visibility = View.GONE
        }
        rootLayout.addView(
            tradeAdvisorBanner,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply {
                bottomMargin = dp(4)
            }
        )
    }

    /**
     * Compact contextual action card docked inside the right black pillarbox (below ⚙ 메뉴),
     * so it NEVER covers the 4:3 game viewport or the Invest dialog title/cost bar.
     */
    private fun buildContextualModalBar(dp: (Int) -> Int) {
        contextualModalBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = MobilePadUi.makeBg(this@MainActivity, 0xE60B1828.toInt(), 0xEEC8A85A.toInt(), radiusDp = 8f)
            setPadding(dp(4), dp(4), dp(4), dp(4))
            visibility = View.GONE
        }
        rootLayout.addView(
            contextualModalBar,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.END
            ).apply {
                topMargin = dp(40)
                rightMargin = dp(6)
            }
        )
    }

    private fun sendKeyTap(vk: Int) {
        NativeBridge.nativeKey(vk, true)
        uiHandler.postDelayed({ NativeBridge.nativeKey(vk, false) }, 45L)
    }

    private fun updateContextualModalBar(modal: String, battleKind: String = "none") {
        lastModalMode = modal
        contextualModalBar.removeAllViews()
        if (!remasterConfig.contextualBarEnabled || modal == "none" || modal.isEmpty()) {
            contextualModalBar.visibility = View.GONE
            return
        }
        val d = resources.displayMetrics.density
        fun dp(v: Int): Int = (v * d).toInt()

        fun makeBtn(
            label: String,
            bgColor: Int,
            strokeColor: Int,
            pressedColor: Int,
            widthDp: Int,
            onClick: () -> Unit
        ): TextView = MobilePadUi.makePadButton(
            this,
            label = label,
            bgColor = bgColor,
            pressedColor = pressedColor,
            strokeColor = strokeColor,
            textSizeSp = 9.5f,
            minWidthDp = widthDp,
            minHeightDp = 26,
            padHDp = 2,
            padVDp = 2,
            onClick = onClick
        )

        fun addFullRow(btn: TextView, isLast: Boolean = false) {
            contextualModalBar.addView(
                btn,
                LinearLayout.LayoutParams(dp(104), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    if (!isLast) bottomMargin = dp(3)
                }
            )
        }

        fun addPairRow(a: TextView, b: TextView, isLast: Boolean = true) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            row.addView(a, LinearLayout.LayoutParams(dp(50), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                rightMargin = dp(4)
            })
            row.addView(b, LinearLayout.LayoutParams(dp(50), LinearLayout.LayoutParams.WRAP_CONTENT))
            contextualModalBar.addView(
                row,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    if (!isLast) bottomMargin = dp(3)
                }
            )
        }

        when (modal) {
            "invest" -> {
                addFullRow(
                    makeBtn(
                        "💰 최대(20칸)",
                        bgColor = 0xCC1E3B28.toInt(),
                        strokeColor = 0xEE7CE098.toInt(),
                        pressedColor = 0xEE36A858.toInt(),
                        widthDp = 104
                    ) { NativeBridge.nativeModalAction(2) },
                    isLast = false
                )
                addPairRow(
                    makeBtn(
                        "✔ 결정",
                        bgColor = 0xCC1B3A5C.toInt(),
                        strokeColor = 0xFFE8C860.toInt(),
                        pressedColor = 0xEED8A838.toInt(),
                        widthDp = 50
                    ) { NativeBridge.nativeModalAction(1) },
                    makeBtn(
                        "✕ 취소",
                        bgColor = 0xCC3C1A22.toInt(),
                        strokeColor = 0xCCE08078.toInt(),
                        pressedColor = 0xDDD04A4A.toInt(),
                        widthDp = 50
                    ) { sendKeyTap(VK_ESCAPE) },
                    isLast = true
                )
                contextualModalBar.visibility = if (drawerExpanded) View.GONE else View.VISIBLE
            }
            "market" -> {
                addFullRow(
                    makeBtn(
                        "✔ 거래 결정",
                        bgColor = 0xCC1B3A5C.toInt(),
                        strokeColor = 0xFFE8C860.toInt(),
                        pressedColor = 0xEED8A838.toInt(),
                        widthDp = 104
                    ) { NativeBridge.nativeModalAction(1) },
                    isLast = false
                )
                addPairRow(
                    makeBtn(
                        "💰 일괄매각",
                        bgColor = 0xCC3C2B12.toInt(),
                        strokeColor = 0xEEF0C060.toInt(),
                        pressedColor = 0xEED89828.toInt(),
                        widthDp = 50
                    ) { NativeBridge.nativeModalAction(6) },
                    makeBtn(
                        "📦 최대매입",
                        bgColor = 0xCC1E3B28.toInt(),
                        strokeColor = 0xEE7CE098.toInt(),
                        pressedColor = 0xEE36A858.toInt(),
                        widthDp = 50
                    ) { NativeBridge.nativeModalAction(7) },
                    isLast = false
                )
                addPairRow(
                    makeBtn(
                        "↺ 다시",
                        bgColor = 0xCC243044.toInt(),
                        strokeColor = 0xCC8CC0E4.toInt(),
                        pressedColor = 0xDD4088C0.toInt(),
                        widthDp = 50
                    ) { NativeBridge.nativeModalAction(3) },
                    makeBtn(
                        "✕ 취소",
                        bgColor = 0xCC3C1A22.toInt(),
                        strokeColor = 0xCCE08078.toInt(),
                        pressedColor = 0xDDD04A4A.toInt(),
                        widthDp = 50
                    ) { sendKeyTap(VK_ESCAPE) },
                    isLast = true
                )
                contextualModalBar.visibility = if (drawerExpanded) View.GONE else View.VISIBLE
            }
            "autosail" -> {
                addFullRow(
                    makeBtn(
                        "⚓ 입항한다",
                        bgColor = 0xCC1B3850.toInt(),
                        strokeColor = 0xFFE8C860.toInt(),
                        pressedColor = 0xEED8A838.toInt(),
                        widthDp = 104
                    ) { NativeBridge.nativeModalAction(4) },
                    isLast = false
                )
                addFullRow(
                    makeBtn(
                        "🌊 바다위로",
                        bgColor = 0xCC144048.toInt(),
                        strokeColor = 0xEE68E0E8.toInt(),
                        pressedColor = 0xEE2CA8B8.toInt(),
                        widthDp = 104
                    ) { NativeBridge.nativeModalAction(5) },
                    isLast = true
                )
                contextualModalBar.visibility = if (drawerExpanded) View.GONE else View.VISIBLE
            }
            "battle" -> {
                val bTitle = when (battleKind) {
                    "cannon" -> "💣 포격전"
                    "boarding" -> "⚔ 백병전"
                    "duel" -> "🗡 일기토"
                    else -> "⚔ 해전"
                }
                contextualModalBar.addView(TextView(this).apply {
                    text = bTitle
                    textSize = 10f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(0xFFFFD080.toInt())
                    gravity = Gravity.CENTER
                    setPadding(0, 0, 0, dp(2))
                })
                addFullRow(
                    makeBtn(
                        "⚔ 확인/공격",
                        bgColor = 0xCC441B1E.toInt(),
                        strokeColor = 0xFFFF9070.toInt(),
                        pressedColor = 0xEED85040.toInt(),
                        widthDp = 104
                    ) { sendKeyTap(VK_RETURN) },
                    isLast = false
                )
                addPairRow(
                    makeBtn(
                        "1x 감속",
                        bgColor = 0xCC1C3248.toInt(),
                        strokeColor = 0xCC80C8F0.toInt(),
                        pressedColor = 0xDD4088C0.toInt(),
                        widthDp = 50
                    ) { setSpeedMult(1, "해전 1x 속도") },
                    makeBtn(
                        "✕ 취소",
                        bgColor = 0xCC3C1A22.toInt(),
                        strokeColor = 0xCCE08078.toInt(),
                        pressedColor = 0xDDD04A4A.toInt(),
                        widthDp = 50
                    ) { sendKeyTap(VK_ESCAPE) },
                    isLast = true
                )
                contextualModalBar.visibility = if (drawerExpanded) View.GONE else View.VISIBLE
            }
            else -> contextualModalBar.visibility = View.GONE
        }
    }

    /** Dedicated Top-Left Quick-Save / Instant-Load / Slot Manager + VirtualPad/FunctionPad switch. */
    private fun buildTopLeftQuickSaveBar(dp: (Int) -> Int) {
        quickSaveBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            setPadding(dp(6), dp(6), dp(4), dp(4))
        }

        val quickSaveBtn = MobilePadUi.makePadButton(
            this,
            label = "저장",
            bgColor = 0xBB163044.toInt(),
            strokeColor = 0xCC70C0E8.toInt(),
            textSizeSp = 10f,
            minWidthDp = 34,
            minHeightDp = 28,
            padHDp = 4,
            padVDp = 3,
            onClick = { quickSaveSlot1() }
        )
        val quickLoadBtn = MobilePadUi.makePadButton(
            this,
            label = "로드",
            bgColor = 0xBB2C2440.toInt(),
            strokeColor = 0xCCA88CE8.toInt(),
            textSizeSp = 10f,
            minWidthDp = 34,
            minHeightDp = 28,
            padHDp = 4,
            padVDp = 3,
            onClick = { quickLoadLatest() }
        )
        val slotsBtn = MobilePadUi.makePadButton(
            this,
            label = "슬롯",
            bgColor = 0xBB162436.toInt(),
            strokeColor = 0xBBC8A85A.toInt(),
            textSizeSp = 10f,
            minWidthDp = 32,
            minHeightDp = 28,
            padHDp = 4,
            padVDp = 3,
            onClick = { showSaveStateDialog() }
        )
        padLayoutSwitchBtn = MobilePadUi.makePadButton(
            this,
            label = if (useVirtualGamepadMode) "가상패드" else "기능패드",
            bgColor = 0xBB1B3444.toInt(),
            strokeColor = 0xCC68D8C8.toInt(),
            textSizeSp = 9.5f,
            minWidthDp = 46,
            minHeightDp = 28,
            padHDp = 4,
            padVDp = 3,
            onClick = { setVirtualGamepadMode(!useVirtualGamepadMode) }
        )

        quickSaveBar.addView(
            quickSaveBtn,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                rightMargin = dp(3)
            }
        )
        quickSaveBar.addView(
            quickLoadBtn,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                rightMargin = dp(3)
            }
        )
        quickSaveBar.addView(
            slotsBtn,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                rightMargin = dp(3)
            }
        )
        quickSaveBar.addView(padLayoutSwitchBtn)

        rootLayout.addView(
            quickSaveBar,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.START
            )
        )
    }

    /** Helper to route an on-screen virtual gamepad button through GamepadMapper (supports custom binds & combos!). */
    private fun makeVirtualGamepadBtn(
        label: String,
        keyCode: Int,
        bgColor: Int = 0xBB1D2B3E.toInt(),
        pressedColor: Int = 0xDD40A8D8.toInt(),
        strokeColor: Int = 0xCC8CC0E4.toInt(),
        minWidthDp: Int = 46,
        minHeightDp: Int = 36,
        textSizeSp: Float = 11.5f
    ): TextView = MobilePadUi.makePadButton(
        this,
        label = label,
        bgColor = bgColor,
        pressedColor = pressedColor,
        strokeColor = strokeColor,
        textSizeSp = textSizeSp,
        minWidthDp = minWidthDp,
        minHeightDp = minHeightDp,
        padHDp = 4,
        padVDp = 3,
        onPressChange = { down ->
            gamepadMapper.onButtonEvent(keyCode, down, false, ::dispatchGamepadAction)
        }
    )

    /** Balanced Left Letterbox Pad: swappable FunctionPad / VirtualPad rows + enlarged 132dp 360° Stick / D-Pad. */
    private fun buildLeftPad(dp: (Int) -> Int) {
        val padWidthDp = 132
        val halfBtnDp = 64

        leftPadContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM
            setPadding(dp(5), dp(4), dp(4), dp(6))
        }

        fun addPairTo(parent: LinearLayout, a: TextView, b: TextView, gapDp: Int = 3) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            row.addView(a, LinearLayout.LayoutParams(dp(halfBtnDp), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                rightMargin = dp(4)
            })
            row.addView(b, LinearLayout.LayoutParams(dp(halfBtnDp), LinearLayout.LayoutParams.WRAP_CONTENT))
            parent.addView(
                row,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(gapDp)
                }
            )
        }

        // --- Function Pad Section (DH4 specialized shortcuts) ---
        leftFuncSection = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }

        fun makeMenuBtn(label: String, vk: Int): TextView = MobilePadUi.makePadButton(
            this,
            label = label,
            textSizeSp = 10f,
            minWidthDp = halfBtnDp,
            minHeightDp = 26,
            padHDp = 3,
            padVDp = 2,
            onClick = { NativeBridge.nativeSwitchMenu(vk) }
        )

        // Row 1 & 2: Main DH4 menus (Item 6 + Item 12 seamless switch)
        addPairTo(leftFuncSection, makeMenuBtn("항로도", VK_F1), makeMenuBtn("갑판", VK_F2), gapDp = 3)
        addPairTo(leftFuncSection, makeMenuBtn("정보", VK_F3), makeMenuBtn("선원", VK_F4), gapDp = 3)

        // Row 3: Port Quick-Actions (Item 9) & Auto-Sail City Picker (Item 10)
        val portQuickBtn = MobilePadUi.makePadButton(
            this,
            label = "항구편의",
            bgColor = 0xAA2A263C.toInt(),
            strokeColor = 0xCCBCA0F0.toInt(),
            textSizeSp = 9.5f,
            minWidthDp = halfBtnDp,
            minHeightDp = 26,
            padHDp = 2,
            padVDp = 2,
            onClick = { openPortQuickActions() }
        )
        val autoSailBtn = MobilePadUi.makePadButton(
            this,
            label = "자동항해",
            bgColor = 0xAA163448.toInt(),
            strokeColor = 0xCC68CCF0.toInt(),
            textSizeSp = 9.5f,
            minWidthDp = halfBtnDp,
            minHeightDp = 26,
            padHDp = 2,
            padVDp = 2,
            onClick = { openAutoSailPicker() }
        )
        addPairTo(leftFuncSection, portQuickBtn, autoSailBtn, gapDp = 3)

        // Row 4: Stick Mode (항해↔마우스) & Pad Shape (십자↔360°)
        stickModeBtn = MobilePadUi.makePadButton(
            this,
            label = "항해/키",
            textSizeSp = 10f,
            minWidthDp = halfBtnDp,
            minHeightDp = 26,
            padHDp = 3,
            padVDp = 2,
            onClick = { setStickKeyboardMode(!stickKeyboardMode) }
        )
        padShapeBtn = MobilePadUi.makePadButton(
            this,
            label = if (useDpadMode) "십자키" else "360°",
            bgColor = 0xAA1F2B40.toInt(),
            strokeColor = 0xBB90B8E0.toInt(),
            textSizeSp = 10f,
            minWidthDp = halfBtnDp,
            minHeightDp = 26,
            padHDp = 3,
            padVDp = 2,
            onClick = { setUseDpadMode(!useDpadMode) }
        )
        addPairTo(leftFuncSection, stickModeBtn, padShapeBtn, gapDp = 3)

        // Row 5: L1 Sail CCW | Auto-Sail Trim toggle (v0.7.0)
        val sailLeftBtn = MobilePadUi.makePadButton(
            this,
            label = "L1 돛 ◀",
            bgColor = 0xAA163834.toInt(),
            pressedColor = 0xDD38B89A.toInt(),
            strokeColor = 0xCC58D8BE.toInt(),
            textSizeSp = 10f,
            minWidthDp = halfBtnDp,
            minHeightDp = 28,
            padHDp = 3,
            padVDp = 2,
            onPressChange = { down -> NativeBridge.nativeSailRotate(-1, down) }
        )
        autoSailTrimBtn = MobilePadUi.makePadButton(
            this,
            label = "자동돛",
            bgColor = 0xAA162E34.toInt(),
            strokeColor = 0xBB58A8B0.toInt(),
            textSizeSp = 10f,
            minWidthDp = halfBtnDp,
            minHeightDp = 28,
            padHDp = 3,
            padVDp = 2,
            onClick = { setAutoSailTrim(!remasterConfig.autoSailTrimEnabled) }
        )
        addPairTo(leftFuncSection, sailLeftBtn, autoSailTrimBtn, gapDp = 5)
        leftPadContainer.addView(leftFuncSection)

        // --- Virtual Gamepad Section (L2 / L1 / SELECT + Stick & Shape toggles) ---
        leftVirtualSection = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            visibility = View.GONE
        }
        addPairTo(
            leftVirtualSection,
            makeVirtualGamepadBtn("L2", KeyEvent.KEYCODE_BUTTON_L2, minWidthDp = halfBtnDp, minHeightDp = 32, textSizeSp = 11f),
            makeVirtualGamepadBtn("L1", KeyEvent.KEYCODE_BUTTON_L1, bgColor = 0xBB163834.toInt(), strokeColor = 0xCC58D8BE.toInt(), minWidthDp = halfBtnDp, minHeightDp = 32, textSizeSp = 11f),
            gapDp = 4
        )
        vPadShapeBtn = MobilePadUi.makePadButton(
            this,
            label = if (useDpadMode) "십자키" else "360°",
            bgColor = 0xAA1F2B40.toInt(),
            strokeColor = 0xBB90B8E0.toInt(),
            textSizeSp = 10f,
            minWidthDp = halfBtnDp,
            minHeightDp = 28,
            padHDp = 3,
            padVDp = 2,
            onClick = { setUseDpadMode(!useDpadMode) }
        )
        addPairTo(
            leftVirtualSection,
            makeVirtualGamepadBtn("SELECT", KeyEvent.KEYCODE_BUTTON_SELECT, minWidthDp = halfBtnDp, minHeightDp = 28, textSizeSp = 9.5f),
            vPadShapeBtn,
            gapDp = 4
        )
        vStickModeBtn = MobilePadUi.makePadButton(
            this,
            label = "항해/키",
            textSizeSp = 10f,
            minWidthDp = padWidthDp,
            minHeightDp = 26,
            padHDp = 4,
            padVDp = 2,
            onClick = { setStickKeyboardMode(!stickKeyboardMode) }
        )
        leftVirtualSection.addView(
            vStickModeBtn,
            LinearLayout.LayoutParams(dp(padWidthDp), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(5)
            }
        )
        leftPadContainer.addView(leftVirtualSection)

        // Bottom: Enlarged 132dp Swappable 360° Virtual Stick / 8-way Virtual D-Pad
        val padHost = FrameLayout(this)
        val onAxis: (Float, Float) -> Unit = { ax, ay ->
            vStickX = ax
            vStickY = ay
            if (!stickKeyboardMode && (ax != 0f || ay != 0f)) {
                showVirtualCursor = true
            }
        }
        virtualStick = VirtualStickView(this, onAxis).apply { keyboardMode = stickKeyboardMode }
        virtualDpad = VirtualDpadView(this, onAxis).apply { keyboardMode = stickKeyboardMode }
        padHost.addView(virtualStick, FrameLayout.LayoutParams(dp(padWidthDp), dp(padWidthDp)))
        padHost.addView(virtualDpad, FrameLayout.LayoutParams(dp(padWidthDp), dp(padWidthDp)))

        leftPadContainer.addView(padHost, LinearLayout.LayoutParams(dp(padWidthDp), dp(padWidthDp)))

        rootLayout.addView(
            leftPadContainer,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.START
            )
        )
    }

    /** Balanced Right Letterbox Pad: swappable FunctionPad (DH4 actions) / VirtualPad (R1/R2/START + Y/X/B/A diamond). */
    private fun buildRightPad(dp: (Int) -> Int) {
        rightPadContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END or Gravity.BOTTOM
            setPadding(dp(4), dp(4), dp(6), dp(6))
        }

        // --- Function Pad Section ---
        rightFuncSection = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
        }

        fun addRightPair(leftBtn: TextView, rightBtn: TextView, gapDp: Int = 3) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
            }
            row.addView(leftBtn, LinearLayout.LayoutParams(dp(54), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                rightMargin = dp(4)
            })
            row.addView(rightBtn, LinearLayout.LayoutParams(dp(54), LinearLayout.LayoutParams.WRAP_CONTENT))
            rightFuncSection.addView(
                row,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(gapDp)
                }
            )
        }

        fun makeOceanIconBtn(label: String, gx: Int, gy: Int, bg: Int = 0xAA1D2D44.toInt(), stroke: Int = 0xBB7EB8DA.toInt()): TextView =
            MobilePadUi.makePadButton(
                this,
                label = label,
                bgColor = bg,
                strokeColor = stroke,
                textSizeSp = 10f,
                minWidthDp = 54,
                minHeightDp = 28,
                padHDp = 3,
                padVDp = 2,
                onClick = { clickGuestPoint(gx, gy) }
            )

        // Row 1: R1 Sail CW | 기능 F5
        val sailRightBtn = MobilePadUi.makePadButton(
            this,
            label = "R1 돛 ▶",
            bgColor = 0xAA163834.toInt(),
            pressedColor = 0xDD38B89A.toInt(),
            strokeColor = 0xCC58D8BE.toInt(),
            textSizeSp = 10f,
            minWidthDp = 54,
            minHeightDp = 28,
            padHDp = 3,
            padVDp = 2,
            onPressChange = { down -> NativeBridge.nativeSailRotate(+1, down) }
        )
        val systemMenuBtn = MobilePadUi.makePadButton(
            this,
            label = "기능",
            textSizeSp = 10f,
            minWidthDp = 54,
            minHeightDp = 28,
            padHDp = 3,
            padVDp = 2,
            onClick = { NativeBridge.nativeSwitchMenu(VK_F5) }
        )
        addRightPair(sailRightBtn, systemMenuBtn, gapDp = 4)

        // Row 2 & 3: Complete 4 Ocean Bottom-Right Actions (전투 / 탐색 / 정박 / 돛전개)
        addRightPair(
            makeOceanIconBtn("전투", 516, 444, bg = 0xAA3D1C24.toInt(), stroke = 0xCCD87878.toInt()),
            makeOceanIconBtn("탐색", 548, 444),
            gapDp = 3
        )
        addRightPair(
            makeOceanIconBtn("정박", 580, 444),
            makeOceanIconBtn("돛전개", 612, 444, bg = 0xAA18343A.toInt(), stroke = 0xBB68D0D8.toInt()),
            gapDp = 4
        )

        // Row 4: Scenario Companion/Event Guide (Item 13, ON/OFF controlled) | 자동출항 (Item 10)
        guideQuickBtn = MobilePadUi.makePadButton(
            this,
            label = "동료/공략",
            bgColor = 0xAA332914.toInt(),
            strokeColor = 0xCCE6C86E.toInt(),
            textSizeSp = 9.5f,
            minWidthDp = 54,
            minHeightDp = 28,
            padHDp = 2,
            padVDp = 2,
            onClick = { openScenarioGuide() }
        )
        val autoDepartBtn = MobilePadUi.makePadButton(
            this,
            label = "자동출항",
            bgColor = 0xAA183440.toInt(),
            strokeColor = 0xBB70D0E8.toInt(),
            textSizeSp = 9.5f,
            minWidthDp = 54,
            minHeightDp = 28,
            padHDp = 2,
            padVDp = 2,
            onClick = { NativeBridge.nativePortQuickAction(3) }
        )
        addRightPair(guideQuickBtn, autoDepartBtn, gapDp = 6)

        // Primary Cancel / Confirm buttons
        cancelActionBtn = MobilePadUi.makePadButton(
            this,
            label = "취소 (ESC)",
            bgColor = 0xAA3A1820.toInt(),
            pressedColor = 0xDDD04A4A.toInt(),
            strokeColor = 0xCCE08070.toInt(),
            textSizeSp = 11.5f,
            minWidthDp = 112,
            minHeightDp = 38,
            padHDp = 6,
            padVDp = 4,
            onPressChange = { down -> dispatchConfirmCancel(isConfirm = false, down = down) }
        )
        rightFuncSection.addView(
            cancelActionBtn,
            LinearLayout.LayoutParams(dp(112), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(5)
            }
        )

        confirmActionBtn = MobilePadUi.makePadButton(
            this,
            label = "확인 (Enter)",
            bgColor = 0xAA1B334D.toInt(),
            pressedColor = 0xDDD8A838.toInt(),
            strokeColor = 0xFFE6C86E.toInt(),
            textSizeSp = 12f,
            minWidthDp = 112,
            minHeightDp = 46,
            padHDp = 6,
            padVDp = 5,
            onPressChange = { down -> dispatchConfirmCancel(isConfirm = true, down = down) }
        )
        rightFuncSection.addView(
            confirmActionBtn,
            LinearLayout.LayoutParams(dp(112), LinearLayout.LayoutParams.WRAP_CONTENT)
        )
        rightPadContainer.addView(rightFuncSection)

        // --- Virtual Gamepad Section (R1 / R2 / START + Classic Y / X / B / A diamond) ---
        rightVirtualSection = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            visibility = View.GONE
        }

        val shoulderRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        shoulderRow.addView(
            makeVirtualGamepadBtn("R1", KeyEvent.KEYCODE_BUTTON_R1, bgColor = 0xBB163834.toInt(), strokeColor = 0xCC58D8BE.toInt(), minWidthDp = 58, minHeightDp = 32, textSizeSp = 11f),
            LinearLayout.LayoutParams(dp(58), LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = dp(4) }
        )
        shoulderRow.addView(
            makeVirtualGamepadBtn("R2", KeyEvent.KEYCODE_BUTTON_R2, minWidthDp = 58, minHeightDp = 32, textSizeSp = 11f),
            LinearLayout.LayoutParams(dp(58), LinearLayout.LayoutParams.WRAP_CONTENT)
        )
        rightVirtualSection.addView(
            shoulderRow,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(5)
            }
        )

        val startBtn = makeVirtualGamepadBtn("START", KeyEvent.KEYCODE_BUTTON_START, minWidthDp = 82, minHeightDp = 28, textSizeSp = 10f)
        rightVirtualSection.addView(
            startBtn,
            LinearLayout.LayoutParams(dp(82), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            }
        )

        // Classic console diamond: Y (top), X (left) & B (right), A (bottom)
        val btnY = makeVirtualGamepadBtn(
            "Y", KeyEvent.KEYCODE_BUTTON_Y,
            bgColor = 0xBB3A3114.toInt(), pressedColor = 0xDDE8C448.toInt(), strokeColor = 0xFFE8C860.toInt(),
            minWidthDp = 46, minHeightDp = 44, textSizeSp = 14f
        )
        val btnX = makeVirtualGamepadBtn(
            "X", KeyEvent.KEYCODE_BUTTON_X,
            bgColor = 0xBB162C4A.toInt(), pressedColor = 0xDD4898E8.toInt(), strokeColor = 0xFF70B8F0.toInt(),
            minWidthDp = 46, minHeightDp = 44, textSizeSp = 14f
        )
        val btnB = makeVirtualGamepadBtn(
            "B", KeyEvent.KEYCODE_BUTTON_B,
            bgColor = 0xBB441A22.toInt(), pressedColor = 0xDDE05058.toInt(), strokeColor = 0xFFE88088.toInt(),
            minWidthDp = 46, minHeightDp = 44, textSizeSp = 14f
        )
        val btnA = makeVirtualGamepadBtn(
            "A", KeyEvent.KEYCODE_BUTTON_A,
            bgColor = 0xBB183C28.toInt(), pressedColor = 0xDD40C878.toInt(), strokeColor = 0xFF6CE098.toInt(),
            minWidthDp = 46, minHeightDp = 44, textSizeSp = 14f
        )

        rightVirtualSection.addView(
            btnY,
            LinearLayout.LayoutParams(dp(46), dp(44)).apply { bottomMargin = dp(2) }
        )
        val midRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        midRow.addView(btnX, LinearLayout.LayoutParams(dp(46), dp(44)).apply { rightMargin = dp(30) })
        midRow.addView(btnB, LinearLayout.LayoutParams(dp(46), dp(44)))
        rightVirtualSection.addView(
            midRow,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(2)
            }
        )
        rightVirtualSection.addView(btnA, LinearLayout.LayoutParams(dp(46), dp(44)))

        rightPadContainer.addView(rightVirtualSection)

        rootLayout.addView(
            rightPadContainer,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.END
            )
        )
    }

    /**
     * Ultra-compact vertical side-dropdown strictly inside the right pillarbox (~112dp wide),
     * so opening the menu NEVER obstructs the 4:3 game screen (Item 2).
     */
    private fun buildCompactTopRightDrawer(dp: (Int) -> Int) {
        val wrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
            setPadding(dp(4), dp(6), dp(6), dp(4))
        }

        drawerToggleBtn = MobilePadUi.makePadButton(
            this,
            label = "⚙ 메뉴",
            bgColor = 0xCC162436.toInt(),
            textSizeSp = 10.5f,
            minWidthDp = 56,
            minHeightDp = 28,
            padHDp = 6,
            padVDp = 3,
            onClick = { toggleDrawer() }
        )
        wrapper.addView(drawerToggleBtn)

        drawerDropdown = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
            visibility = View.GONE
            background = MobilePadUi.makeBg(this@MainActivity, 0xE60B1520.toInt(), 0xAAC8A85A.toInt(), radiusDp = 8f)
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }

        fun makeItem(label: String, onClick: () -> Unit): TextView = MobilePadUi.makePadButton(
            this,
            label = label,
            bgColor = 0xCC16283C.toInt(),
            textSizeSp = 9.5f,
            minWidthDp = 50,
            minHeightDp = 26,
            padHDp = 3,
            padVDp = 2,
            onClick = onClick
        )

        fun addMenuRow(a: TextView, b: TextView, last: Boolean = false) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
            }
            row.addView(a, LinearLayout.LayoutParams(dp(51), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                rightMargin = dp(4)
            })
            row.addView(b, LinearLayout.LayoutParams(dp(51), LinearLayout.LayoutParams.WRAP_CONTENT))
            drawerDropdown.addView(
                row,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    if (!last) bottomMargin = dp(3)
                }
            )
        }

        val remasterCenterBtn = MobilePadUi.makePadButton(
            this,
            label = "🎛 리마스터 설정",
            bgColor = 0xDD1A3B48.toInt(),
            pressedColor = 0xEE2C7A8C.toInt(),
            strokeColor = 0xFFE8C860.toInt(),
            textSizeSp = 9.5f,
            minWidthDp = 106,
            minHeightDp = 28,
            padHDp = 3,
            padVDp = 2,
            onClick = { openRemasterSettings() }
        )

        drawerStrategyBtn = MobilePadUi.makePadButton(
            this,
            label = "⚔ 전략본부",
            bgColor = 0xDD1E2F4A.toInt(),
            pressedColor = 0xEE35588A.toInt(),
            strokeColor = 0xFF7AC8F0.toInt(),
            textSizeSp = 9.0f,
            minWidthDp = 50,
            minHeightDp = 26,
            padHDp = 2,
            padVDp = 2,
            onClick = { openStrategyHub() }
        )

        drawerChronicleBtn = MobilePadUi.makePadButton(
            this,
            label = "🏆 일지·모드",
            bgColor = 0xDD2E2046.toInt(),
            pressedColor = 0xEE4A3270.toInt(),
            strokeColor = 0xFFE6C870.toInt(),
            textSizeSp = 9.0f,
            minWidthDp = 50,
            minHeightDp = 26,
            padHDp = 2,
            padVDp = 2,
            onClick = { openChronicleAndMods() }
        )

        drawerPadToggleBtn = makeItem(if (padVisible) "패드ON" else "패드OFF") { setPadVisible(!padVisible) }
        drawerSpeedBtn = makeItem("배속${speedMult}x") { cycleSpeed() }
        val worldDashBtn = makeItem("세계현황") { openWorldDashboard() }
        val discoveryBtn = makeItem("대발견물") { openDiscoveryJournal() }
        drawerTouchModeBtn = makeItem(if (trackpadMode) "커서터치" else "직접터치") { setTouchMode(!trackpadMode) }
        drawerPadLayoutBtn = makeItem(if (useVirtualGamepadMode) "가상패드" else "기능패드") {
            setVirtualGamepadMode(!useVirtualGamepadMode)
        }
        val keyMapBtn = makeItem("키매핑") {
            setDrawerExpanded(false)
            releaseAllInputs()
            gamepadMapper.showMappingDialog(this) { hideSystemUi() }
        }
        val audioBtn = makeItem("음량") {
            setDrawerExpanded(false)
            showAudioDialog()
        }
        val notesBtn = makeItem("패치노트") {
            setDrawerExpanded(false)
            releaseAllInputs()
            ReleaseNotes.showDialog(this) { hideSystemUi() }
        }
        val updateBtn = makeItem("업데이트") {
            setDrawerExpanded(false)
            UpdateManager.checkForUpdate(this, silent = false, onHotPatchApplied = ::onHotPatchApplied)
        }
        val folderBtn = MobilePadUi.makePadButton(
            this,
            label = "📁 게임 폴더 변경",
            bgColor = 0xCC16283C.toInt(),
            textSizeSp = 9.5f,
            minWidthDp = 106,
            minHeightDp = 26,
            padHDp = 3,
            padVDp = 2,
            onClick = {
                setDrawerExpanded(false)
                openSafFolderPicker()
            }
        )

        drawerDropdown.addView(
            remasterCenterBtn,
            LinearLayout.LayoutParams(dp(106), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(3)
            }
        )
        addMenuRow(drawerStrategyBtn, drawerChronicleBtn)
        addMenuRow(drawerPadToggleBtn, drawerSpeedBtn)
        addMenuRow(worldDashBtn, discoveryBtn)
        addMenuRow(drawerTouchModeBtn, drawerPadLayoutBtn)
        addMenuRow(keyMapBtn, audioBtn)
        addMenuRow(notesBtn, updateBtn)
        drawerDropdown.addView(
            folderBtn,
            LinearLayout.LayoutParams(dp(106), LinearLayout.LayoutParams.WRAP_CONTENT)
        )

        wrapper.addView(
            drawerDropdown,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(4)
            }
        )

        rootLayout.addView(
            wrapper,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.END
            )
        )
    }

    private fun openRemasterSettings() {
        setDrawerExpanded(false)
        releaseAllInputs()
        RemasterSettingsDialog.showControlCenter(this, remasterConfig, ::applyRemasterConfig) {
            hideSystemUi()
        }
    }

    private fun openPortQuickActions() {
        setDrawerExpanded(false)
        releaseAllInputs()
        RemasterDialogs.showPortQuickActionsDialog(this) { hideSystemUi() }
    }

    private fun openAutoSailPicker() {
        setDrawerExpanded(false)
        releaseAllInputs()
        RemasterDialogs.showAutoSailDialog(this) { hideSystemUi() }
    }

    private fun openScenarioGuide() {
        setDrawerExpanded(false)
        releaseAllInputs()
        RemasterDialogs.showScenarioGuideDialog(this) { hideSystemUi() }
    }

    private fun openWorldDashboard() {
        setDrawerExpanded(false)
        releaseAllInputs()
        RemasterDialogs.showWorldDashboardDialog(this) { hideSystemUi() }
    }

    private fun openStrategyHub(initialTab: Int = 0) {
        setDrawerExpanded(false)
        releaseAllInputs()
        StrategyDialogs.showStrategyHubDialog(this, remasterConfig, initialTab) { hideSystemUi() }
    }

    private fun openChronicleAndMods() {
        setDrawerExpanded(false)
        releaseAllInputs()
        Phase4Dialogs.showChronicleAndModsDialog(
            activity = this,
            config = remasterConfig,
            chronicle = chronicleEngine,
            discoveryEngine = discoveryEngine,
            onConfigChanged = ::applyRemasterConfig,
            onImportHdPack = ::openHdPackZipPicker,
            onClearHdPack = {
                File(filesDir, "hd_pack").deleteRecursively()
                applyRemasterConfig()
                Toast.makeText(this, "외부 HD/OST 리소스 팩을 초기화했습니다", Toast.LENGTH_SHORT).show()
            },
            onRestartForCanal = ::restartGameForCanal,
            onDismiss = { hideSystemUi() }
        )
    }

    private fun openHdPackZipPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/zip"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/zip", "application/octet-stream", "*/*"))
        }
        startActivityForResult(intent, REQ_IMPORT_HD_PACK)
    }

    private fun restartGameForCanal() {
        val dir = gameDir ?: File(filesDir, "dh4pk")
        if (findExeInDir(dir) == null) {
            Toast.makeText(this, "게임 폴더를 찾지 못했습니다", Toast.LENGTH_SHORT).show()
            return
        }
        Dk4Theme.showDialog(
            activity = this,
            title = "🌊 운하 지형 적용 (게임 재시작)",
            subtitle = "World_Canal.dat 지형 변경 반영",
            useMaxHeight = false,
            footerButtons = listOf(
                Dk4Theme.DialogFooterBtn("나중에", Dk4Theme.BtnStyle.SECONDARY, dismissAfter = true),
                Dk4Theme.DialogFooterBtn("지금 재시작", Dk4Theme.BtnStyle.GOLD, dismissAfter = true) {
                    pushPhase4NativeConfig()
                    startGame(dir)
                    Toast.makeText(
                        this,
                        if (remasterConfig.isCanalActive()) "🌊 수에즈·파나마 운하 지형으로 시작했습니다!" else "⚓ 원작 해로 지형으로 시작했습니다",
                        Toast.LENGTH_LONG
                    ).show()
                }
            ),
            onDismiss = { hideSystemUi() }
        ) { body, _, _, _ ->
            body.addView(Dk4Theme.makeBodyText(
                this,
                "World_Canal.dat 지형을 반영하기 위해 게임 엔진을 재시작합니다.\n진행 중인 데이터는 먼저 게임 내 저장(세이브 슬롯) 후 재시작하시는 것을 권장합니다.",
                Dk4Theme.TEXT_PRIMARY, 12.5f
            ))
        }
    }

    private fun openDiscoveryJournal() {
        setDrawerExpanded(false)
        releaseAllInputs()
        if (!remasterConfig.extendedDiscoveryEnabled) {
            Toast.makeText(this, "참고: 현재 '확장 대발견물'이 OFF입니다 (🎛 리마스터 설정에서 ON 가능)", Toast.LENGTH_SHORT).show()
        }
        discoveryModalOpen = true
        DiscoveryDialogs.showEncyclopediaDialog(
            activity = this,
            engine = discoveryEngine,
            config = remasterConfig,
            inPort = (lastScene == "port" && lastPortId >= 0),
            portId = lastPortId,
            portSeaArea = lastPortSeaArea,
            portName = lastPortName,
            playerLat = lastPlayerLat,
            playerLon = lastPlayerLon,
            obsStat = lastObsStat
        ) {
            discoveryModalOpen = false
            hideSystemUi()
        }
    }

    private fun handleExtendedDiscoverySearch(latDeg: Double, lonDeg: Double, obsStat: Int) {
        when (val res = discoveryEngine.trySearchAt(latDeg, lonDeg, obsStat)) {
            is DiscoveryEngine.SearchOutcome.Discovered -> {
                discoveryModalOpen = true
                releaseAllInputs()
                DiscoveryDialogs.showDiscoveryCardDialog(
                    activity = this,
                    engine = discoveryEngine,
                    discovery = res.discovery,
                    isNewDiscovery = true,
                    onOpenJournal = {
                        discoveryModalOpen = false
                        openDiscoveryJournal()
                    },
                    onDismiss = {
                        discoveryModalOpen = false
                        hideSystemUi()
                    }
                )
            }
            is DiscoveryEngine.SearchOutcome.NeedsHigherObs -> {
                Toast.makeText(
                    this,
                    "👁 근처에 희귀 대발견물이 있으나 관찰력(지+운) ${res.discovery.minObs} 이상 필요 (현재 ${res.curObs}) — 더 가까이 접근해 탐색해 보세요!",
                    Toast.LENGTH_LONG
                ).show()
            }
            is DiscoveryEngine.SearchOutcome.WarmHint -> {
                Toast.makeText(
                    this,
                    "🧭 파수대 보고: ${res.compass}쪽 약 ${"%.1f".format(res.distDeg)}° 방향에 수상한 기척이 느껴집니다!",
                    Toast.LENGTH_LONG
                ).show()
            }
            DiscoveryEngine.SearchOutcome.NothingNearby -> {
                // Keep quiet so original DH4PK ocean search behavior plays undisturbed
            }
        }
    }

    private fun toggleDrawer() = setDrawerExpanded(!drawerExpanded)

    private fun setDrawerExpanded(expanded: Boolean) {
        drawerExpanded = expanded
        drawerDropdown.visibility = if (expanded) View.VISIBLE else View.GONE
        drawerToggleBtn.text = if (expanded) "✕ 닫기" else "⚙ 메뉴"
        if (this::contextualModalBar.isInitialized) {
            contextualModalBar.visibility =
                if (!expanded && remasterConfig.contextualBarEnabled && lastModalMode != "none" && lastModalMode.isNotEmpty()) View.VISIBLE else View.GONE
        }
    }

    private fun setVirtualGamepadMode(virtualMode: Boolean) {
        releaseAllInputs()
        useVirtualGamepadMode = virtualMode
        applyPadLayoutModeUi()
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean("use_virtual_gamepad_mode", virtualMode).apply()
        Toast.makeText(
            this,
            if (virtualMode) "가상패드 모드 (A/B/X/Y · L/R · 키매핑 연동)" else "기능패드 모드 (대항해시대4 전용 기능)",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun applyPadLayoutModeUi() {
        leftFuncSection.visibility = if (useVirtualGamepadMode) View.GONE else View.VISIBLE
        rightFuncSection.visibility = if (useVirtualGamepadMode) View.GONE else View.VISIBLE
        leftVirtualSection.visibility = if (useVirtualGamepadMode) View.VISIBLE else View.GONE
        rightVirtualSection.visibility = if (useVirtualGamepadMode) View.VISIBLE else View.GONE
        val label = if (useVirtualGamepadMode) "가상패드" else "기능패드"
        padLayoutSwitchBtn.text = label
        drawerPadLayoutBtn.text = label
        padLayoutSwitchBtn.background = MobilePadUi.makeBg(
            this,
            if (useVirtualGamepadMode) 0xCC243850.toInt() else 0xBB163638.toInt(),
            if (useVirtualGamepadMode) 0xEE7CC8F8.toInt() else 0xCC68D8C8.toInt()
        )
    }

    private fun applyRemasterTogglesUi() {
        if (this::guideQuickBtn.isInitialized) {
            guideQuickBtn.visibility = if (remasterConfig.scenarioGuideEnabled) View.VISIBLE else View.INVISIBLE
        }
        if (this::drawerStrategyBtn.isInitialized) {
            drawerStrategyBtn.visibility = if (remasterConfig.strategyHubEnabled) View.VISIBLE else View.GONE
        }
    }

    private fun setAutoSailTrim(enabled: Boolean) {
        remasterConfig.autoSailTrimEnabled = enabled
        remasterConfig.save()
        NativeBridge.nativeSetAutoSailTrim(enabled)
        applyAutoSailTrimUi()
        Toast.makeText(
            this,
            if (enabled) "수동항해 자동 돛 조정: ON (풍향 자동 추적)" else "수동항해 자동 돛 조정: OFF",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun applyAutoSailTrimUi() {
        if (!this::autoSailTrimBtn.isInitialized) return
        val enabled = remasterConfig.autoSailTrimEnabled
        autoSailTrimBtn.text = if (enabled) "자동돛 ON" else "자동돛"
        autoSailTrimBtn.background = MobilePadUi.makeBg(
            this,
            if (enabled) 0xDD14585A.toInt() else 0xAA162E34.toInt(),
            if (enabled) 0xFF68F0E0.toInt() else 0xBB58A8B0.toInt()
        )
    }

    private fun setStickKeyboardMode(enabled: Boolean) {
        releaseAllInputs()
        stickKeyboardMode = enabled
        virtualStick.keyboardMode = enabled
        virtualDpad.keyboardMode = enabled
        showVirtualCursor = trackpadMode || !enabled
        applyStickModeUi()
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean("stick_keyboard_mode", enabled).apply()
        forceRedraw.set(true)
    }

    private fun applyStickModeUi() {
        val label = if (stickKeyboardMode) "항해/키" else "마우스"
        val bg = MobilePadUi.makeBg(
            this,
            if (stickKeyboardMode) 0xCC15423E.toInt() else 0xCC243048.toInt(),
            if (stickKeyboardMode) 0xEE58E0C8.toInt() else 0xEEC8A85A.toInt()
        )
        stickModeBtn.text = label
        stickModeBtn.background = bg
        vStickModeBtn.text = if (stickKeyboardMode) "스틱: 항해/키" else "스틱: 마우스"
        vStickModeBtn.background = MobilePadUi.makeBg(
            this,
            if (stickKeyboardMode) 0xCC15423E.toInt() else 0xCC243048.toInt(),
            if (stickKeyboardMode) 0xEE58E0C8.toInt() else 0xEEC8A85A.toInt()
        )
        if (stickKeyboardMode) {
            confirmActionBtn.text = "확인 (Enter)"
            cancelActionBtn.text = "취소 (ESC)"
        } else {
            confirmActionBtn.text = "확인 (좌)"
            cancelActionBtn.text = "취소 (우)"
        }
    }

    private fun setUseDpadMode(dpad: Boolean) {
        virtualStick.reset()
        virtualDpad.reset()
        vStickX = 0f; vStickY = 0f
        useDpadMode = dpad
        applyPadShapeUi()
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean("use_dpad_mode", dpad).apply()
    }

    private fun applyPadShapeUi() {
        virtualStick.visibility = if (useDpadMode) View.GONE else View.VISIBLE
        virtualDpad.visibility = if (useDpadMode) View.VISIBLE else View.GONE
        val label = if (useDpadMode) "십자키" else "360°"
        padShapeBtn.text = label
        vPadShapeBtn.text = label
    }

    private fun setTouchMode(useTrackpad: Boolean) {
        releaseAllInputs()
        trackpadMode = useTrackpad
        showVirtualCursor = useTrackpad || !stickKeyboardMode
        drawerTouchModeBtn.text = if (useTrackpad) "커서터치" else "직접터치"
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean("trackpad_mode", useTrackpad).apply()
        forceRedraw.set(true)
    }

    private fun setPadVisible(visible: Boolean) {
        if (!visible) releaseAllInputs()
        padVisible = visible
        applyPadVisibility()
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean("pad_visible", visible).apply()
    }

    private fun applyPadVisibility() {
        val vis = if (padVisible) View.VISIBLE else View.GONE
        leftPadContainer.visibility = vis
        rightPadContainer.visibility = vis
        drawerPadToggleBtn.text = if (padVisible) "패드ON" else "패드OFF"
    }

    private fun setSpeedMult(mult: Int, toastMsg: String? = null) {
        speedMult = mult.coerceIn(1, 4)
        NativeBridge.nativeSetSpeedMult(speedMult)
        if (this::drawerSpeedBtn.isInitialized) {
            drawerSpeedBtn.text = "배속${speedMult}x"
        }
        if (toastMsg != null) {
            Toast.makeText(this, toastMsg, Toast.LENGTH_SHORT).show()
        }
    }

    private fun cycleSpeed() {
        val next = when (speedMult) { 1 -> 2; 2 -> 4; else -> 1 }
        setSpeedMult(next, "게임 속도: ${next}x")
    }

    private fun dispatchConfirmCancel(isConfirm: Boolean, down: Boolean) {
        if (stickKeyboardMode) {
            NativeBridge.nativeKey(if (isConfirm) VK_RETURN else VK_ESCAPE, down)
        } else {
            if (isConfirm) virtualLeftDown = down
            showVirtualCursor = true
            if (down) syncCursorToGuest()
            NativeBridge.nativeMouseButton(if (isConfirm) 0 else 1, down)
        }
    }

    private fun applyAudioVolumes() {
        val bgmGain = if (bgmMuted) 0f else (bgmVolumePct / 100f).coerceIn(0f, 1f)
        try {
            mediaPlayer?.setVolume(bgmGain, bgmGain)
            if (bgmMuted) {
                if (mediaPlayer?.isPlaying == true) mediaPlayer?.pause()
            } else if (!paused.get() && currentBgmTrack >= 0) {
                if (mediaPlayer?.isPlaying == false) mediaPlayer?.start()
            }
        } catch (_: Exception) {}
        NativeBridge.nativeSetSfxVolume((sfxVolumePct / 100f).coerceIn(0f, 1f))
    }

    private fun showAudioDialog() {
        releaseAllInputs()
        fun dp(v: Int) = Dk4Theme.dp(this, v)

        Dk4Theme.showDialog(
            activity = this,
            title = "🔊 음량 설정",
            subtitle = "배경음악(BGM) 및 효과음(SFX) 개별 조절",
            useMaxHeight = false,
            footerButtons = listOf(
                Dk4Theme.DialogFooterBtn(
                    if (bgmMuted && sfxVolumePct == 0) "음소거 해제" else "전체 음소거",
                    Dk4Theme.BtnStyle.SECONDARY,
                    dismissAfter = true
                ) {
                    if (bgmMuted && sfxVolumePct == 0) {
                        bgmMuted = false
                        if (bgmVolumePct == 0) bgmVolumePct = 80
                        sfxVolumePct = 100
                    } else {
                        bgmMuted = true
                        sfxVolumePct = 0
                    }
                    applyAudioVolumes()
                    saveAudioPrefs()
                },
                Dk4Theme.DialogFooterBtn("닫기", Dk4Theme.BtnStyle.GOLD, dismissAfter = true) { saveAudioPrefs() }
            ),
            onDismiss = { hideSystemUi() }
        ) { body, _, _, _ ->
            val bgmCard = Dk4Theme.makeCard(this, Dk4Theme.BG_CARD, Dk4Theme.BORDER_BRASS_DIM, 11, 9)
            val bgmLabel = Dk4Theme.makeTitleText(this, "배경음악 (BGM): ${if (bgmMuted) "음소거" else "$bgmVolumePct%"}", Dk4Theme.TEXT_GOLD, 12.5f)
            val bgmBar = SeekBar(this).apply {
                max = 100
                progress = bgmVolumePct
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, value: Int, fromUser: Boolean) {
                        if (!fromUser) return
                        bgmVolumePct = value
                        bgmMuted = (value == 0)
                        bgmLabel.text = "배경음악 (BGM): ${if (bgmMuted) "음소거" else "$bgmVolumePct%"}"
                        applyAudioVolumes()
                    }
                    override fun onStartTrackingTouch(sb: SeekBar?) {}
                    override fun onStopTrackingTouch(sb: SeekBar?) { saveAudioPrefs() }
                })
            }
            bgmCard.addView(bgmLabel)
            bgmCard.addView(bgmBar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4) })
            body.addView(bgmCard, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(7) })

            val sfxCard = Dk4Theme.makeCard(this, Dk4Theme.BG_CARD, Dk4Theme.BORDER_BRASS_DIM, 11, 9)
            val sfxLabel = Dk4Theme.makeTitleText(this, "효과음 (SFX): $sfxVolumePct%", Dk4Theme.TEXT_GOLD, 12.5f)
            val sfxBar = SeekBar(this).apply {
                max = 100
                progress = sfxVolumePct
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, value: Int, fromUser: Boolean) {
                        if (!fromUser) return
                        sfxVolumePct = value
                        sfxLabel.text = "효과음 (SFX): $sfxVolumePct%"
                        applyAudioVolumes()
                    }
                    override fun onStartTrackingTouch(sb: SeekBar?) {}
                    override fun onStopTrackingTouch(sb: SeekBar?) { saveAudioPrefs() }
                })
            }
            sfxCard.addView(sfxLabel)
            sfxCard.addView(sfxBar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4) })
            body.addView(sfxCard)
        }
    }

    private fun saveAudioPrefs() {
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean("bgm_muted", bgmMuted)
            .putInt("bgm_volume_pct", bgmVolumePct)
            .putInt("sfx_volume_pct", sfxVolumePct)
            .apply()
    }

    // --- Instant Save-State (Quick Save/Load + 3-Slot Manager + 3-Slot Port Auto-Save Ring + ZIP Backup) ---
    private fun saveStatesDir(): File = File(filesDir, "savestates").apply { mkdirs() }
    private fun slotFile(name: String): File = File(saveStatesDir(), "$name.dk4s")

    private fun savePortAutoRing(portName: String) {
        val slotNum = (autoPortRingIdx % 3) + 1
        autoPortRingIdx = slotNum % 3
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putInt("auto_port_ring_idx", autoPortRingIdx)
            .putString("auto_port_name_$slotNum", portName)
            .apply()
        performSaveState(slotFile("auto_port_$slotNum"), "입항 자동저장($portName)", silent = true)
    }

    private fun quickSaveSlot1() {
        if (!running.get()) {
            Toast.makeText(this, "게임을 먼저 실행해 주세요", Toast.LENGTH_SHORT).show()
            return
        }
        performSaveState(slotFile("slot1"), "빠른 저장(슬롯1)")
    }

    private fun quickLoadLatest() {
        if (!running.get()) {
            Toast.makeText(this, "게임을 먼저 실행해 주세요", Toast.LENGTH_SHORT).show()
            return
        }
        val s1 = slotFile("slot1")
        val auto = slotFile("auto")
        when {
            s1.isFile && s1.length() > 0L -> performLoadState(s1, "빠른 로드(슬롯1)")
            auto.isFile && auto.length() > 0L -> performLoadState(auto, "자동 저장")
            else -> Toast.makeText(this, "저장된 상태가 없습니다", Toast.LENGTH_SHORT).show()
        }
    }

    private fun formatSlotInfo(file: File): String {
        if (!file.isFile || file.length() <= 0L) return "비어 있음"
        val df = SimpleDateFormat("MM/dd HH:mm", Locale.getDefault())
        val mb = file.length() / (1024.0 * 1024.0)
        return String.format("%s (%.1f MB)", df.format(Date(file.lastModified())), mb)
    }

    private fun launchExportBackup() {
        val ts = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/zip"
            putExtra(Intent.EXTRA_TITLE, "dk4_backup_$ts.zip")
        }
        startActivityForResult(intent, REQ_EXPORT_BACKUP)
    }

    private fun launchImportBackup() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/zip"
        }
        startActivityForResult(intent, REQ_IMPORT_BACKUP)
    }

    private fun showSaveStateDialog() {
        if (!running.get()) {
            Toast.makeText(this, "게임을 먼저 실행해 주세요", Toast.LENGTH_SHORT).show()
            return
        }
        releaseAllInputs()
        fun dp(v: Int) = Dk4Theme.dp(this, v)
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        Dk4Theme.showDialog(
            activity = this,
            title = "💾 세이브 슬롯 · 백업 관리",
            subtitle = "인스턴트 상태 저장/불러오기 · 입항 자동 링 · ZIP 백업",
            useMaxHeight = true,
            footerButtons = listOf(
                Dk4Theme.DialogFooterBtn("닫기", Dk4Theme.BtnStyle.GOLD, dismissAfter = true)
            ),
            onDismiss = { hideSystemUi() }
        ) { body, _, _, dismiss ->

            fun addSlotRow(title: String, fileKey: String, allowSave: Boolean) {
                val f = slotFile(fileKey)
                val hasData = f.isFile && f.length() > 0L
                val card = Dk4Theme.makeCard(
                    this,
                    if (hasData) Dk4Theme.BG_CARD_NAVY else Dk4Theme.BG_CARD_ALT,
                    if (hasData) Dk4Theme.BORDER_NAVY else Dk4Theme.BORDER_BRASS_DIM,
                    11, 7
                )
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val infoCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                infoCol.addView(Dk4Theme.makeTitleText(this, title, if (hasData) Dk4Theme.TEXT_GOLD else Dk4Theme.TEXT_PRIMARY, 12.5f))
                infoCol.addView(Dk4Theme.makeBodyText(this, formatSlotInfo(f), Dk4Theme.TEXT_MUTED, 10.5f).apply {
                    setPadding(0, dp(2), 0, 0)
                })
                row.addView(infoCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) })

                if (allowSave) {
                    row.addView(
                        Dk4Theme.makeButton(this, "저장", Dk4Theme.BtnStyle.EMERALD, 11f, 10, 6) {
                            dismiss()
                            performSaveState(f, title)
                        },
                        LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = dp(5) }
                    )
                }
                val loadBtn = Dk4Theme.makeButton(this, "불러오기", Dk4Theme.BtnStyle.PRIMARY, 11f, 10, 6) {
                    if (hasData) {
                        dismiss()
                        performLoadState(f, title)
                    }
                }.apply { alpha = if (hasData) 1f else 0.4f }
                row.addView(loadBtn)
                card.addView(row)
                body.addView(card, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(5) })
            }

            body.addView(Dk4Theme.makeSectionHeader(this, "💾 수동 · 백그라운드 슬롯", 2))
            addSlotRow("자동 저장 (앱 전환)", "auto", allowSave = false)
            addSlotRow("슬롯 1 (빠른저장)", "slot1", allowSave = true)
            addSlotRow("슬롯 2", "slot2", allowSave = true)
            addSlotRow("슬롯 3", "slot3", allowSave = true)

            body.addView(Dk4Theme.makeSectionHeader(this, "⚓ 항구 입항 자동저장 (최근 3회 순환)", 6))
            for (i in 1..3) {
                val pname = prefs.getString("auto_port_name_$i", "") ?: ""
                val label = if (pname.isNotEmpty()) "입항 #$i — $pname" else "입항 자동 #$i"
                addSlotRow(label, "auto_port_$i", allowSave = false)
            }

            body.addView(Dk4Theme.makeSectionHeader(this, "📦 세이브 ZIP 백업 · 복원 (기기 이전/보관)", 6))
            val backupRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            backupRow.addView(
                Dk4Theme.makeButton(this, "📤 ZIP 내보내기", Dk4Theme.BtnStyle.GOLD, 11.5f, 10, 8) {
                    dismiss()
                    launchExportBackup()
                },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(6) }
            )
            backupRow.addView(
                Dk4Theme.makeButton(this, "📥 ZIP 복원", Dk4Theme.BtnStyle.PRIMARY, 11.5f, 10, 8) {
                    dismiss()
                    launchImportBackup()
                },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            )
            body.addView(backupRow)
        }
    }

    private fun performSaveState(target: File, label: String, silent: Boolean = false) {
        if (!running.get() || !stateBusy.compareAndSet(false, true)) return
        Thread {
            try {
                val ok = NativeBridge.nativeSaveState(target.absolutePath)
                if (!silent && !isFinishing && !isDestroyed) {
                    runOnUiThread {
                        if (ok) {
                            val mb = target.length() / (1024.0 * 1024.0)
                            Toast.makeText(
                                this,
                                String.format("%s 완료 (%.1f MB)", label, mb),
                                Toast.LENGTH_SHORT
                            ).show()
                        } else {
                            Toast.makeText(this, "$label 실패", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            } finally {
                stateBusy.set(false)
            }
        }.start()
    }

    private fun performLoadState(target: File, label: String) {
        if (!running.get() || !target.isFile || !stateBusy.compareAndSet(false, true)) return
        releaseAllInputs()
        Thread {
            try {
                val ok = NativeBridge.nativeLoadState(target.absolutePath)
                if (ok) NativeBridge.nativeSetAutoSailTrim(remasterConfig.autoSailTrimEnabled)
                forceRedraw.set(true)
                if (!isFinishing && !isDestroyed) {
                    runOnUiThread {
                        Toast.makeText(
                            this,
                            if (ok) "$label 불러오기 완료" else "$label 불러오기 실패",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            } finally {
                stateBusy.set(false)
            }
        }.start()
    }

    private fun clickGuestPoint(gx: Int, gy: Int) {
        val prevX = cursorX
        val prevY = cursorY
        val restoreCursor = showVirtualCursor
        NativeBridge.nativeMouseMove(gx, gy)
        NativeBridge.nativeMouseButton(0, true)
        NativeBridge.nativeMouseButton(0, false)
        if (restoreCursor) {
            uiHandler.postDelayed({
                NativeBridge.nativeMouseMove(prevX.toInt(), prevY.toInt())
            }, 90L)
        }
    }

    private fun cancelLongPress() {
        longPressRunnable?.let { uiHandler.removeCallbacks(it) }
        longPressRunnable = null
    }

    private fun releaseAllInputs() {
        cancelLongPress()
        virtualStick.reset()
        virtualDpad.reset()
        vStickX = 0f; vStickY = 0f
        hwStickX = 0f; hwStickY = 0f
        hwRightStickX = 0f; hwRightStickY = 0f
        hwHatX = 0f; hwHatY = 0f
        hwDpadUp = false; hwDpadDown = false; hwDpadLeft = false; hwDpadRight = false
        hwPrecisionMod = false
        hwL2AnalogDown = false
        hwR2AnalogDown = false
        directLeftHeld = false
        virtualLeftDown = false
        keyDirDriver.releaseAll()
        gamepadMapper.releaseAll { act, down -> dispatchGamepadAction(act, down) }
        NativeBridge.nativeSailRotate(0, false)
        NativeBridge.nativeMouseButton(0, false)
        NativeBridge.nativeMouseButton(1, false)
        for (vk in intArrayOf(
            VK_LEFT, VK_RIGHT, VK_UP, VK_DOWN, VK_RETURN, VK_ESCAPE, VK_SPACE,
            VK_TAB, VK_F1, VK_F2, VK_F3, VK_F4, VK_F5
        )) {
            NativeBridge.nativeKey(vk, false)
        }
    }

    private fun syncCursorToGuest() {
        val fw = NativeBridge.nativeGetFbWidth().coerceAtLeast(1)
        val fh = NativeBridge.nativeGetFbHeight().coerceAtLeast(1)
        val gx = cursorX.toInt().coerceIn(0, fw - 1)
        val gy = cursorY.toInt().coerceIn(0, fh - 1)
        NativeBridge.nativeMouseMove(gx, gy)
    }

    private fun processAnalogAndDirectionalInputs(dtSec: Float) {
        // 1) 8-way Keyboard / Ship steering
        val dpadX = (if (hwDpadRight) 1f else 0f) - (if (hwDpadLeft) 1f else 0f)
        val dpadY = (if (hwDpadDown) 1f else 0f) - (if (hwDpadUp) 1f else 0f)
        var dirX = 0f
        var dirY = 0f
        when {
            dpadX != 0f || dpadY != 0f -> { dirX = dpadX; dirY = dpadY }
            hypot(hwHatX, hwHatY) > 0.2f -> { dirX = hwHatX; dirY = hwHatY }
            stickKeyboardMode && hypot(vStickX, vStickY) > 0.01f -> { dirX = vStickX; dirY = vStickY }
            stickKeyboardMode && hypot(hwStickX, hwStickY) > 0.01f -> { dirX = hwStickX; dirY = hwStickY }
        }
        if (coordNavActive && (kotlin.math.abs(dirX) > 0.25f || kotlin.math.abs(dirY) > 0.25f)) {
            coordNavActive = false
            NativeBridge.nativeCancelCoordAutoSail()
            runOnUiThread {
                Toast.makeText(this, "🧭 수동 조타 감지 — 보물 좌표 자동이동 중단", Toast.LENGTH_SHORT).show()
            }
        }
        keyDirDriver.update(dirX, dirY)

        // 2) Virtual mouse cursor movement
        var curAx = 0f
        var curAy = 0f
        when {
            hypot(hwRightStickX, hwRightStickY) > 0.14f -> { curAx = hwRightStickX; curAy = hwRightStickY }
            !stickKeyboardMode && hypot(vStickX, vStickY) > 0.01f -> { curAx = vStickX; curAy = vStickY }
            !stickKeyboardMode && hypot(hwStickX, hwStickY) > 0.01f -> { curAx = hwStickX; curAy = hwStickY }
        }

        val mag = hypot(curAx, curAy)
        val deadzone = 0.16f
        if (mag <= deadzone) return

        val normMag = ((mag - deadzone) / (1f - deadzone)).coerceIn(0f, 1f)
        val curved = 0.15f * normMag + 0.85f * normMag * normMag * normMag
        val baseSpeed = if (hwPrecisionMod) 95f else 230f
        val step = baseSpeed * curved * dtSec.coerceIn(0.004f, 0.05f)
        val fw = NativeBridge.nativeGetFbWidth().coerceAtLeast(1).toFloat()
        val fh = NativeBridge.nativeGetFbHeight().coerceAtLeast(1).toFloat()

        cursorX = (cursorX + (curAx / mag) * step).coerceIn(0f, fw - 1f)
        cursorY = (cursorY + (curAy / mag) * step).coerceIn(0f, fh - 1f)
        showVirtualCursor = true
        NativeBridge.nativeMouseMove(cursorX.toInt(), cursorY.toInt())
        forceRedraw.set(true)
    }

    private fun hideSystemUi() {
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        )
    }

    private fun openSafFolderPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivityForResult(intent, REQ_PICK_FOLDER)
    }

    @Deprecated("Framework Activity callback")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        when (requestCode) {
            REQ_PICK_FOLDER -> {
                statusLabel.visibility = View.VISIBLE
                statusLabel.text = "게임 파일 복사 중..."
                Thread {
                    val targetDir = File(filesDir, "dh4pk")
                    targetDir.mkdirs()
                    val copied = copySafTree(uri, targetDir)
                    runOnUiThread {
                        if (copied > 0 && findExeInDir(targetDir) != null) {
                            setDrawerExpanded(false)
                            startGame(targetDir)
                        } else {
                            statusLabel.text = "DH4PK.exe를 찾지 못했습니다 (복사된 파일: $copied)"
                        }
                    }
                }.start()
            }
            REQ_EXPORT_BACKUP -> {
                Toast.makeText(this, "세이브 백업 ZIP 생성 중...", Toast.LENGTH_SHORT).show()
                Thread {
                    try {
                        val stats = SaveBackupManager.exportBackupZip(this, uri)
                        val mb = stats.totalBytes / (1024.0 * 1024.0)
                        runOnUiThread {
                            Toast.makeText(
                                this,
                                String.format(
                                    Locale.US,
                                    "백업 완료! 게임세이브 %d개 · 상태슬롯 %d개 (%.1f MB)",
                                    stats.gameSaves, stats.saveStates, mb
                                ),
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    } catch (e: Exception) {
                        runOnUiThread {
                            Toast.makeText(this, "백업 실패: ${e.message}", Toast.LENGTH_LONG).show()
                        }
                    }
                }.start()
            }
            REQ_IMPORT_BACKUP -> {
                Toast.makeText(this, "세이브 백업 ZIP 복원 중...", Toast.LENGTH_SHORT).show()
                Thread {
                    try {
                        val stats = SaveBackupManager.importBackupZip(this, uri)
                        discoveryEngine.loadProgress()
                        chronicleEngine.load()
                        runOnUiThread {
                            Toast.makeText(
                                this,
                                "복원 완료! 게임세이브 ${stats.gameSaves}개 · 상태슬롯 ${stats.saveStates}개 (슬롯 메뉴에서 바로 불러올 수 있습니다)",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    } catch (e: Exception) {
                        runOnUiThread {
                            Toast.makeText(this, "복원 실패: ${e.message}", Toast.LENGTH_LONG).show()
                        }
                    }
                }.start()
            }
            REQ_IMPORT_HD_PACK -> {
                Toast.makeText(this, "HD 리소스 · 커스텀 OST 팩 ZIP 적용 중...", Toast.LENGTH_SHORT).show()
                Thread {
                    try {
                        val imported = importHdPackZip(uri)
                        runOnUiThread {
                            if (imported > 0) {
                                remasterConfig.hdAssetPackEnabled = true
                                remasterConfig.save()
                                applyRemasterConfig()
                                Toast.makeText(
                                    this,
                                    "🎨 HD/OST 팩 적용 완료! (${imported}개 파일)\n그래픽·BGM 변경분은 다음 화면/트랙 전환부터 즉시 반영됩니다.",
                                    Toast.LENGTH_LONG
                                ).show()
                            } else {
                                Toast.makeText(this, "ZIP 안에서 적용 가능한 리소스 파일을 찾지 못했습니다", Toast.LENGTH_LONG).show()
                            }
                        }
                    } catch (e: Exception) {
                        runOnUiThread {
                            Toast.makeText(this, "HD/OST 팩 적용 실패: ${e.message}", Toast.LENGTH_LONG).show()
                        }
                    }
                }.start()
            }
        }
    }

    private fun importHdPackZip(zipUri: Uri): Int {
        val packDir = File(filesDir, "hd_pack")
        packDir.mkdirs()
        val rootCanonical = packDir.canonicalPath + File.separator
        var count = 0
        contentResolver.openInputStream(zipUri)?.use { raw ->
            ZipInputStream(raw).use { zis ->
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val entry = zis.nextEntry ?: break
                    val norm = entry.name.replace('\\', '/').trimStart('/')
                    if (norm.isEmpty() || norm.contains("..") || norm.startsWith("__MACOSX/")) {
                        zis.closeEntry()
                        continue
                    }
                    val outFile = File(packDir, norm)
                    if (!outFile.canonicalPath.startsWith(rootCanonical)) {
                        zis.closeEntry()
                        continue
                    }
                    if (entry.isDirectory) {
                        outFile.mkdirs()
                    } else {
                        outFile.parentFile?.mkdirs()
                        FileOutputStream(outFile).use { fos ->
                            while (true) {
                                val r = zis.read(buf)
                                if (r <= 0) break
                                fos.write(buf, 0, r)
                            }
                        }
                        count++
                    }
                    zis.closeEntry()
                }
            }
        }
        return count
    }

    private fun findExeInDir(dir: File): File? {
        if (!dir.isDirectory) return null
        return dir.listFiles()?.firstOrNull { it.name.equals("DH4PK.exe", ignoreCase = true) }
    }

    private fun copySafTree(treeUri: Uri, destRoot: File): Int {
        val docId = DocumentsContract.getTreeDocumentId(treeUri)
        val rootCanonical = destRoot.canonicalPath + File.separator
        var count = 0

        fun walk(parentDocId: String, outDir: File) {
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
            val cols = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE
            )
            contentResolver.query(childrenUri, cols, null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0) ?: continue
                    val name = c.getString(1) ?: continue
                    val mime = c.getString(2) ?: ""
                    if (name.contains("..") || name.contains('/') || name.contains('\\')) continue
                    val dst = File(outDir, name)
                    if (!dst.canonicalPath.startsWith(rootCanonical)) continue
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        dst.mkdirs()
                        walk(id, dst)
                    } else {
                        val fileUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, id)
                        contentResolver.openInputStream(fileUri)?.use { inp ->
                            FileOutputStream(dst).use { out -> inp.copyTo(out) }
                            count++
                        }
                    }
                }
            }
        }
        walk(docId, destRoot)
        return count
    }

    private fun startGame(dir: File) {
        stopGameLoop()
        gameDir = dir
        statusLabel.visibility = View.GONE

        // Apply Phase 4 VFS overrides (Canal map + HD pack + Difficulty) BEFORE loading DH4PK.exe
        pushPhase4NativeConfig()

        val loaded = NativeBridge.nativeLoadGame(dir.absolutePath)
        if (!loaded) {
            statusLabel.visibility = View.VISIBLE
            statusLabel.text = "DH4PK.exe 로드 실패"
            return
        }
        try {
            lastAppliedFontPreset = remasterConfig.fontPreset
            HotPatchManager.applyFontsAndTuning(this, remasterConfig.fontPreset)
        } catch (_: Exception) {
            Toast.makeText(this, "Font load warning", Toast.LENGTH_SHORT).show()
        }
        HotPatchManager.onAppBootSucceeded(this)

        applyAudioVolumes()
        ambientAudio.setConfig(remasterConfig.ambientAudioEnabled, remasterConfig.ambientVolumePct)
        ambientAudio.setPaused(false)
        NativeBridge.nativeSetAutoSailTrim(remasterConfig.autoSailTrimEnabled)
        updateContextualModalBar("none")
        running.set(true)
        paused.set(false)
        gameThread = Thread({ runGameLoop() }, "DK4GameLoop").apply { start() }
    }

    private fun onHotPatchApplied() {
        discoveryEngine.loadDatabase()
        if (running.get()) {
            try {
                lastAppliedFontPreset = remasterConfig.fontPreset
                HotPatchManager.applyFontsAndTuning(this, remasterConfig.fontPreset)
                forceRedraw.set(true)
            } catch (_: Exception) {}
        }
    }

    private fun runGameLoop() {
        var lastPresentNs = System.nanoTime()
        var lastTickNs = lastPresentNs
        while (running.get()) {
            if (paused.get()) {
                Thread.sleep(30)
                lastPresentNs = System.nanoTime()
                lastTickNs = lastPresentNs
                continue
            }
            val nowTickNs = System.nanoTime()
            val dtSec = (nowTickNs - lastTickNs) / 1_000_000_000f
            lastTickNs = nowTickNs
            processAnalogAndDirectionalInputs(dtSec)

            val status = NativeBridge.nativeStepFrameTimed(14)
            pollBgmCommands()
            if (status == 0) {
                val fault = NativeBridge.nativeGetFault()
                runOnUiThread {
                    statusLabel.visibility = View.VISIBLE
                    statusLabel.text = if (fault.isNotEmpty()) "Fault: $fault" else "게임이 종료되었습니다"
                }
                break
            }
            if (status == 2 || forceRedraw.getAndSet(false)) {
                renderFrame()
                val mult = speedMult.coerceIn(1, 4)
                val targetNs = 16_666_667L / mult
                val nowNs = System.nanoTime()
                val remainMs = (targetNs - (nowNs - lastPresentNs)) / 1_000_000L
                if (remainMs > 1L) {
                    Thread.sleep(remainMs.coerceAtMost(16L))
                }
                lastPresentNs = System.nanoTime()
            }
        }
    }

    private fun pollBgmCommands() {
        while (true) {
            val raw = NativeBridge.nativePollBgmCommand()
            if (raw == 0) break
            val action = (raw ushr 16) and 0xFFFF
            val track = raw and 0xFFFF
            runOnUiThread { handleBgmCommand(action, track) }
        }
    }

    private fun handleBgmCommand(action: Int, track: Int) {
        when (action) {
            NativeBridge.BGM_PLAY -> playBgmTrack(track)
            NativeBridge.BGM_STOP -> stopBgm()
            NativeBridge.BGM_PAUSE -> mediaPlayer?.pause()
            NativeBridge.BGM_RESUME -> if (!bgmMuted) mediaPlayer?.start()
        }
    }

    private fun playBgmTrack(track: Int) {
        if (track == currentBgmTrack && mediaPlayer?.isPlaying == true) return
        val dir = gameDir ?: return
        val trackPrefix = String.format(Locale.US, "Track%02d", track)
        val candidates = listOf("$trackPrefix.mp3", "$trackPrefix.ogg", "$trackPrefix.wav")

        // Check external HD/OST override pack first when enabled
        var file: File? = null
        if (remasterConfig.hdAssetPackEnabled) {
            val modBgmDir = File(filesDir, "hd_pack/bgm")
            if (modBgmDir.isDirectory) {
                val files = modBgmDir.listFiles()
                file = candidates.firstNotNullOfOrNull { cand ->
                    files?.firstOrNull { it.name.equals(cand, ignoreCase = true) }
                }
            }
        }
        if (file == null) {
            val bgmDir = File(dir, "bgm")
            val targetName = "$trackPrefix.mp3"
            file = bgmDir.listFiles()?.firstOrNull { it.name.equals(targetName, ignoreCase = true) }
        }
        if (file == null) return

        val oldPlayer = mediaPlayer
        mediaPlayer = null
        currentBgmTrack = -1
        val token = ++bgmFadeToken
        val targetGain = if (bgmMuted) 0f else (bgmVolumePct / 100f).coerceIn(0f, 1f)
        val useCrossfade = remasterConfig.bgmCrossfadeEnabled && !bgmMuted && targetGain > 0.01f

        if (oldPlayer != null) {
            if (useCrossfade) {
                fadeOutAndRelease(oldPlayer, targetGain)
            } else {
                try { oldPlayer.stop(); oldPlayer.release() } catch (_: Exception) {}
            }
        }

        try {
            val nextPlayer = MediaPlayer().apply {
                setDataSource(file.absolutePath)
                isLooping = true
                val initGain = if (useCrossfade) 0.02f else targetGain
                setVolume(initGain, initGain)
                prepare()
                if (!bgmMuted) start()
            }
            mediaPlayer = nextPlayer
            currentBgmTrack = track
            if (useCrossfade) {
                fadeInPlayer(nextPlayer, token)
            }
        } catch (_: Exception) {
            stopBgm()
        }
    }

    private fun fadeOutAndRelease(mp: MediaPlayer, startGain: Float) {
        val steps = 8
        for (i in 1..steps) {
            uiHandler.postDelayed({
                try {
                    if (i < steps) {
                        val g = startGain * (1f - i.toFloat() / steps.toFloat())
                        mp.setVolume(g, g)
                    } else {
                        mp.stop()
                        mp.release()
                    }
                } catch (_: Exception) {
                    try { mp.release() } catch (_: Exception) {}
                }
            }, i * 50L)
        }
    }

    private fun fadeInPlayer(mp: MediaPlayer, token: Int) {
        val steps = 9
        for (i in 1..steps) {
            uiHandler.postDelayed({
                if (token != bgmFadeToken || mp !== mediaPlayer) return@postDelayed
                try {
                    val maxG = if (bgmMuted) 0f else (bgmVolumePct / 100f).coerceIn(0f, 1f)
                    val g = maxG * (i.toFloat() / steps.toFloat())
                    mp.setVolume(g, g)
                } catch (_: Exception) {}
            }, i * 50L)
        }
    }

    private fun stopBgm() {
        bgmFadeToken++
        try {
            mediaPlayer?.stop()
            mediaPlayer?.release()
        } catch (_: Exception) {}
        mediaPlayer = null
        currentBgmTrack = -1
    }

    private fun renderFrame() {
        gameGlView.showCursor = showVirtualCursor
        gameGlView.cursorX = cursorX
        gameGlView.cursorY = cursorY
        gameGlView.cursorPressed = virtualLeftDown
        gameGlView.updateFrameFromNative()
    }

    private fun handleTouch(ev: MotionEvent): Boolean {
        if (drawerExpanded && ev.actionMasked == MotionEvent.ACTION_DOWN) {
            setDrawerExpanded(false)
        }
        val dw = gameGlView.drawWidth
        val dh = gameGlView.drawHeight
        if (dw <= 1f || dh <= 1f) return false
        val fw = NativeBridge.nativeGetFbWidth().coerceAtLeast(1)
        val fh = NativeBridge.nativeGetFbHeight().coerceAtLeast(1)
        val moveSlop = 14f * resources.displayMetrics.density

        if (trackpadMode) {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    touchDownX = ev.x; touchDownY = ev.y
                    touchLastX = ev.x; touchLastY = ev.y
                    touchMoved = false
                    touchLongPressed = false
                    touchDownTimeMs = ev.eventTime
                    showVirtualCursor = true
                    cancelLongPress()
                    val r = Runnable {
                        if (!touchMoved) {
                            touchLongPressed = true
                            syncCursorToGuest()
                            NativeBridge.nativeMouseButton(1, true)
                            uiHandler.postDelayed({ NativeBridge.nativeMouseButton(1, false) }, 60)
                        }
                    }
                    longPressRunnable = r
                    uiHandler.postDelayed(r, LONG_PRESS_MS)
                }
                MotionEvent.ACTION_MOVE -> {
                    val dxScreen = ev.x - touchLastX
                    val dyScreen = ev.y - touchLastY
                    touchLastX = ev.x; touchLastY = ev.y
                    if (!touchMoved && hypot(ev.x - touchDownX, ev.y - touchDownY) > moveSlop) {
                        touchMoved = true
                        cancelLongPress()
                    }
                    val sens = 1.25f
                    cursorX = (cursorX + (dxScreen / dw) * fw * sens).coerceIn(0f, (fw - 1).toFloat())
                    cursorY = (cursorY + (dyScreen / dh) * fh * sens).coerceIn(0f, (fh - 1).toFloat())
                    NativeBridge.nativeMouseMove(cursorX.toInt(), cursorY.toInt())
                    forceRedraw.set(true)
                }
                MotionEvent.ACTION_UP -> {
                    cancelLongPress()
                    if (!touchMoved && !touchLongPressed && (ev.eventTime - touchDownTimeMs) < LONG_PRESS_MS) {
                        syncCursorToGuest()
                        NativeBridge.nativeMouseButton(0, true)
                        NativeBridge.nativeMouseButton(0, false)
                    }
                }
                MotionEvent.ACTION_CANCEL -> cancelLongPress()
                MotionEvent.ACTION_POINTER_DOWN -> {
                    cancelLongPress()
                    touchLongPressed = true
                    syncCursorToGuest()
                    NativeBridge.nativeMouseButton(1, true)
                }
                MotionEvent.ACTION_POINTER_UP -> NativeBridge.nativeMouseButton(1, false)
            }
            return true
        }

        val gx = (((ev.x - gameGlView.drawLeft) / dw) * fw).toInt().coerceIn(0, fw - 1)
        val gy = (((ev.y - gameGlView.drawTop) / dh) * fh).toInt().coerceIn(0, fh - 1)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                cursorX = gx.toFloat(); cursorY = gy.toFloat()
                showVirtualCursor = false
                directLeftHeld = true
                NativeBridge.nativeMouseMove(gx, gy)
                NativeBridge.nativeMouseButton(0, true)
            }
            MotionEvent.ACTION_MOVE -> {
                cursorX = gx.toFloat(); cursorY = gy.toFloat()
                NativeBridge.nativeMouseMove(gx, gy)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                cursorX = gx.toFloat(); cursorY = gy.toFloat()
                NativeBridge.nativeMouseMove(gx, gy)
                if (directLeftHeld) {
                    directLeftHeld = false
                    NativeBridge.nativeMouseButton(0, false)
                }
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (directLeftHeld) {
                    directLeftHeld = false
                    NativeBridge.nativeMouseButton(0, false)
                }
                NativeBridge.nativeMouseButton(1, true)
            }
            MotionEvent.ACTION_POINTER_UP -> NativeBridge.nativeMouseButton(1, false)
        }
        return true
    }

    // --- Bluetooth / USB Hardware Gamepad (with GamepadMapper combos) & Keyboard ---
    private fun dispatchGamepadAction(action: Dk4Action, down: Boolean) {
        when (action) {
            Dk4Action.CONFIRM -> dispatchConfirmCancel(isConfirm = true, down = down)
            Dk4Action.CANCEL -> dispatchConfirmCancel(isConfirm = false, down = down)
            Dk4Action.SAIL_LEFT -> NativeBridge.nativeSailRotate(-1, down)
            Dk4Action.SAIL_RIGHT -> NativeBridge.nativeSailRotate(+1, down)
            Dk4Action.PRECISION_MOD -> hwPrecisionMod = down
            Dk4Action.MENU_CHART -> if (down) NativeBridge.nativeSwitchMenu(VK_F1)
            Dk4Action.MENU_DECK -> if (down) NativeBridge.nativeSwitchMenu(VK_F2)
            Dk4Action.MENU_INFO -> if (down) NativeBridge.nativeSwitchMenu(VK_F3)
            Dk4Action.MENU_CREW -> if (down) NativeBridge.nativeSwitchMenu(VK_F4)
            Dk4Action.MENU_SYSTEM -> if (down) NativeBridge.nativeSwitchMenu(VK_F5)
            Dk4Action.OCEAN_BATTLE -> if (down) clickGuestPoint(516, 444)
            Dk4Action.OCEAN_SEARCH -> if (down) clickGuestPoint(548, 444)
            Dk4Action.OCEAN_ANCHOR -> if (down) clickGuestPoint(580, 444)
            Dk4Action.OCEAN_SAIL_TOGGLE -> if (down) clickGuestPoint(612, 444)
            Dk4Action.QUICK_SAVE -> if (down) quickSaveSlot1()
            Dk4Action.QUICK_LOAD -> if (down) quickLoadLatest()
            Dk4Action.PORT_QUICK_MENU -> if (down) openPortQuickActions()
            Dk4Action.AUTO_SAIL_MENU -> if (down) openAutoSailPicker()
            Dk4Action.SCENARIO_GUIDE -> if (down) openScenarioGuide()
            Dk4Action.WORLD_DASHBOARD -> if (down) openWorldDashboard()
            Dk4Action.DISCOVERY_JOURNAL -> if (down) openDiscoveryJournal()
            Dk4Action.STRATEGY_HUB -> if (down) openStrategyHub()
            Dk4Action.CHRONICLE_MODS -> if (down) openChronicleAndMods()
            Dk4Action.TOGGLE_AUTO_SAIL_TRIM -> if (down) setAutoSailTrim(!remasterConfig.autoSailTrimEnabled)
            Dk4Action.MODAL_CONFIRM -> if (down) NativeBridge.nativeModalAction(1)
            Dk4Action.CYCLE_SPEED -> if (down) cycleSpeed()
            Dk4Action.TOGGLE_STICK_MODE -> if (down) {
                setStickKeyboardMode(!stickKeyboardMode)
                Toast.makeText(
                    this,
                    if (stickKeyboardMode) "스틱 모드: 항해/키보드" else "스틱 모드: 마우스 커서",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        val isJoystick = (event.source and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK ||
            (event.source and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
        if (isJoystick && event.action == MotionEvent.ACTION_MOVE) {
            val sx = event.getAxisValue(MotionEvent.AXIS_X)
            val sy = event.getAxisValue(MotionEvent.AXIS_Y)
            val rx = event.getAxisValue(MotionEvent.AXIS_Z)
            val ry = event.getAxisValue(MotionEvent.AXIS_RZ)
            val hx = event.getAxisValue(MotionEvent.AXIS_HAT_X)
            val hy = event.getAxisValue(MotionEvent.AXIS_HAT_Y)
            val l2 = maxOf(event.getAxisValue(MotionEvent.AXIS_LTRIGGER), event.getAxisValue(MotionEvent.AXIS_BRAKE))
            val r2 = maxOf(event.getAxisValue(MotionEvent.AXIS_RTRIGGER), event.getAxisValue(MotionEvent.AXIS_GAS))

            hwStickX = if (abs(sx) > 0.10f) sx else 0f
            hwStickY = if (abs(sy) > 0.10f) sy else 0f
            hwRightStickX = if (abs(rx) > 0.12f) rx else 0f
            hwRightStickY = if (abs(ry) > 0.12f) ry else 0f
            hwHatX = if (abs(hx) > 0.10f) hx else 0f
            hwHatY = if (abs(hy) > 0.10f) hy else 0f

            // Forward analog L2/R2 trigger edges into GamepadMapper so L2/R2 work in combos too!
            val l2Now = l2 > 0.5f
            if (l2Now != hwL2AnalogDown) {
                hwL2AnalogDown = l2Now
                gamepadMapper.onButtonEvent(KeyEvent.KEYCODE_BUTTON_L2, l2Now, false, ::dispatchGamepadAction)
            }
            val r2Now = r2 > 0.5f
            if (r2Now != hwR2AnalogDown) {
                hwR2AnalogDown = r2Now
                gamepadMapper.onButtonEvent(KeyEvent.KEYCODE_BUTTON_R2, r2Now, false, ::dispatchGamepadAction)
            }
            return true
        }
        return super.onGenericMotionEvent(event)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        return handleHardwareKey(keyCode, true, event.repeatCount > 0) || super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        return handleHardwareKey(keyCode, false, false) || super.onKeyUp(keyCode, event)
    }

    private fun handleHardwareKey(keyCode: Int, down: Boolean, isRepeat: Boolean): Boolean {
        // 1) Customizable gamepad buttons & 2-button combo chords
        if (gamepadMapper.onButtonEvent(keyCode, down, isRepeat, ::dispatchGamepadAction)) {
            return true
        }
        // 2) Gamepad D-Pad & physical keyboard
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> { hwDpadUp = down; return true }
            KeyEvent.KEYCODE_DPAD_DOWN -> { hwDpadDown = down; return true }
            KeyEvent.KEYCODE_DPAD_LEFT -> { hwDpadLeft = down; return true }
            KeyEvent.KEYCODE_DPAD_RIGHT -> { hwDpadRight = down; return true }
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                if (!isRepeat) NativeBridge.nativeKey(VK_RETURN, down); return true
            }
            KeyEvent.KEYCODE_SPACE -> {
                if (!isRepeat) NativeBridge.nativeKey(VK_SPACE, down); return true
            }
            KeyEvent.KEYCODE_ESCAPE -> {
                if (!isRepeat) NativeBridge.nativeKey(VK_ESCAPE, down); return true
            }
            KeyEvent.KEYCODE_TAB -> {
                if (!isRepeat) NativeBridge.nativeKey(VK_TAB, down); return true
            }
            KeyEvent.KEYCODE_F1 -> { if (down && !isRepeat) NativeBridge.nativeSwitchMenu(VK_F1); return true }
            KeyEvent.KEYCODE_F2 -> { if (down && !isRepeat) NativeBridge.nativeSwitchMenu(VK_F2); return true }
            KeyEvent.KEYCODE_F3 -> { if (down && !isRepeat) NativeBridge.nativeSwitchMenu(VK_F3); return true }
            KeyEvent.KEYCODE_F4 -> { if (down && !isRepeat) NativeBridge.nativeSwitchMenu(VK_F4); return true }
            KeyEvent.KEYCODE_F5 -> { if (down && !isRepeat) NativeBridge.nativeSwitchMenu(VK_F5); return true }
            KeyEvent.KEYCODE_NUMPAD_8 -> {
                if (down && !isRepeat && coordNavActive) { coordNavActive = false; NativeBridge.nativeCancelCoordAutoSail() }
                if (!isRepeat) NativeBridge.nativeKey(0x68, down); return true
            }
            KeyEvent.KEYCODE_NUMPAD_2 -> {
                if (down && !isRepeat && coordNavActive) { coordNavActive = false; NativeBridge.nativeCancelCoordAutoSail() }
                if (!isRepeat) NativeBridge.nativeKey(0x62, down); return true
            }
            KeyEvent.KEYCODE_NUMPAD_4 -> {
                if (down && !isRepeat && coordNavActive) { coordNavActive = false; NativeBridge.nativeCancelCoordAutoSail() }
                if (!isRepeat) NativeBridge.nativeKey(0x64, down); return true
            }
            KeyEvent.KEYCODE_NUMPAD_6 -> {
                if (down && !isRepeat && coordNavActive) { coordNavActive = false; NativeBridge.nativeCancelCoordAutoSail() }
                if (!isRepeat) NativeBridge.nativeKey(0x66, down); return true
            }
        }
        return false
    }

    private fun stopGameLoop() {
        running.set(false)
        gameThread?.join(500)
        gameThread = null
        stopBgm()
        ambientAudio.setPaused(true)
    }

    override fun onPause() {
        super.onPause()
        releaseAllInputs()
        paused.set(true)
        if (this::gameGlView.isInitialized) gameGlView.onPause()
        ambientAudio.setPaused(true)
        NativeBridge.nativeSetAudioPaused(true)
        mediaPlayer?.pause()
        if (running.get()) {
            performSaveState(slotFile("auto"), "자동 저장", silent = true)
        }
    }

    override fun onResume() {
        super.onResume()
        hideSystemUi()
        if (this::gameGlView.isInitialized) gameGlView.onResume()
        paused.set(false)
        forceRedraw.set(true)
        ambientAudio.setPaused(false)
        NativeBridge.nativeSetAudioPaused(false)
        applyAudioVolumes()
    }

    override fun onDestroy() {
        uiHandler.removeCallbacks(remasterPollRunnable)
        releaseAllInputs()
        stopGameLoop()
        ambientAudio.stop()
        if (this::gameGlView.isInitialized) gameGlView.releaseBitmap()
        super.onDestroy()
    }
}
