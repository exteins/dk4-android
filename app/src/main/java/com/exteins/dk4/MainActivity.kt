package com.exteins.dk4

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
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
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.hypot

class MainActivity : Activity(), SurfaceHolder.Callback {

    companion object {
        private const val REQ_PICK_FOLDER = 1001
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
    private lateinit var surfaceView: SurfaceView
    private lateinit var statusLabel: TextView
    private lateinit var quickSaveBar: LinearLayout
    private lateinit var leftPadContainer: LinearLayout
    private lateinit var rightPadContainer: LinearLayout
    private lateinit var drawerDropdown: LinearLayout
    private lateinit var drawerToggleBtn: TextView
    private lateinit var virtualStick: VirtualStickView
    private lateinit var virtualDpad: VirtualDpadView

    // Dynamic state-reflective buttons
    private lateinit var stickModeBtn: TextView
    private lateinit var padShapeBtn: TextView
    private lateinit var confirmActionBtn: TextView
    private lateinit var cancelActionBtn: TextView
    private lateinit var drawerPadToggleBtn: TextView
    private lateinit var drawerTouchModeBtn: TextView
    private lateinit var drawerFilterBtn: TextView
    private lateinit var drawerSpeedBtn: TextView

    private lateinit var gamepadMapper: GamepadMapper

    private val uiHandler = Handler(Looper.getMainLooper())
    private val running = AtomicBoolean(false)
    private val paused = AtomicBoolean(false)
    private val forceRedraw = AtomicBoolean(true)
    private val stateBusy = AtomicBoolean(false)
    private var gameThread: Thread? = null

    private var gameBitmap: Bitmap? = null
    private val drawPaint = Paint()
    private val dstRect = RectF()
    private val srcRect = Rect()
    @Volatile private var drawLeft = 0f
    @Volatile private var drawTop = 0f
    @Volatile private var drawWidth = 0f
    @Volatile private var drawHeight = 0f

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

    // Persisted UI / Remaster settings
    @Volatile private var stickKeyboardMode = true // true = 항해/키보드, false = 마우스 커서
    private var useDpadMode = false                // true = 십자키, false = 360° 스틱
    private var trackpadMode = false
    private var padVisible = true
    private var crispPixelMode = true
    private var drawerExpanded = false
    @Volatile private var speedMult = 1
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemUi()

        gamepadMapper = GamepadMapper(this)

        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        stickKeyboardMode = prefs.getBoolean("stick_keyboard_mode", true)
        useDpadMode = prefs.getBoolean("use_dpad_mode", false)
        trackpadMode = prefs.getBoolean("trackpad_mode", false)
        padVisible = prefs.getBoolean("pad_visible", true)
        crispPixelMode = prefs.getBoolean("crisp_pixel_mode", true)
        bgmMuted = prefs.getBoolean("bgm_muted", false)
        bgmVolumePct = prefs.getInt("bgm_volume_pct", 80).coerceIn(0, 100)
        sfxVolumePct = prefs.getInt("sfx_volume_pct", 100).coerceIn(0, 100)
        showVirtualCursor = trackpadMode || !stickKeyboardMode
        drawPaint.isFilterBitmap = !crispPixelMode

        val d = resources.displayMetrics.density
        fun dp(v: Int): Int = (v * d).toInt()

        rootLayout = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }

        surfaceView = SurfaceView(this).apply {
            holder.addCallback(this@MainActivity)
            setOnTouchListener { _, ev -> handleTouch(ev) }
        }
        rootLayout.addView(
            surfaceView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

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
        applyPadVisibility()
        applyAudioVolumes()
        setContentView(rootLayout)

        UpdateManager.cleanupCachedUpdates(this)
        UpdateManager.checkForUpdate(this, silent = true)

        val localDir = File(filesDir, "dh4pk")
        if (findExeInDir(localDir) != null) {
            startGame(localDir)
        } else {
            setDrawerExpanded(true)
        }
    }

    /** Dedicated Top-Left Quick-Save / Instant-Load / Slot Manager strip (Item 3). */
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
            minWidthDp = 36,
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
            minWidthDp = 36,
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
            minWidthDp = 34,
            minHeightDp = 28,
            padHDp = 4,
            padVDp = 3,
            onClick = { showSaveStateDialog() }
        )

        quickSaveBar.addView(
            quickSaveBtn,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                rightMargin = dp(4)
            }
        )
        quickSaveBar.addView(
            quickLoadBtn,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                rightMargin = dp(4)
            }
        )
        quickSaveBar.addView(slotsBtn)

        rootLayout.addView(
            quickSaveBar,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.START
            )
        )
    }

    /** Balanced Left Letterbox Pad: Top-bar shortcuts, Mode/D-Pad toggles, L1 Sail, Stick/D-Pad. */
    private fun buildLeftPad(dp: (Int) -> Int) {
        leftPadContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM
            setPadding(dp(6), dp(4), dp(4), dp(8))
        }

        fun addLeftPair(a: TextView, b: TextView, gapDp: Int = 4) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            row.addView(a, LinearLayout.LayoutParams(dp(53), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                rightMargin = dp(4)
            })
            row.addView(b, LinearLayout.LayoutParams(dp(53), LinearLayout.LayoutParams.WRAP_CONTENT))
            leftPadContainer.addView(
                row,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(gapDp)
                }
            )
        }

        fun makeMenuBtn(label: String, vk: Int): TextView = MobilePadUi.makePadButton(
            this,
            label = label,
            textSizeSp = 10f,
            minWidthDp = 53,
            minHeightDp = 28,
            padHDp = 3,
            padVDp = 3,
            onClick = { NativeBridge.nativeSwitchMenu(vk) }
        )

        // Row 1 & 2: Main DH4 menus distributed to Left margin (Item 6 + Item 12 seamless switch)
        addLeftPair(makeMenuBtn("항로도", VK_F1), makeMenuBtn("갑판", VK_F2), gapDp = 4)
        addLeftPair(makeMenuBtn("정보", VK_F3), makeMenuBtn("선원", VK_F4), gapDp = 4)

        // Row 3: Stick Mode (항해↔마우스) & Pad Shape (십자↔360°) toggles (Item 7)
        stickModeBtn = MobilePadUi.makePadButton(
            this,
            label = "항해/키",
            textSizeSp = 10f,
            minWidthDp = 53,
            minHeightDp = 28,
            padHDp = 3,
            padVDp = 3,
            onClick = { setStickKeyboardMode(!stickKeyboardMode) }
        )
        padShapeBtn = MobilePadUi.makePadButton(
            this,
            label = if (useDpadMode) "십자키" else "360°",
            bgColor = 0xAA1F2B40.toInt(),
            strokeColor = 0xBB90B8E0.toInt(),
            textSizeSp = 10f,
            minWidthDp = 53,
            minHeightDp = 28,
            padHDp = 3,
            padVDp = 3,
            onClick = { setUseDpadMode(!useDpadMode) }
        )
        addLeftPair(stickModeBtn, padShapeBtn, gapDp = 4)

        // Row 4: Full-width L1 Sail CCW button (dual keyboard + green-oval hold, Item 1)
        val sailLeftBtn = MobilePadUi.makePadButton(
            this,
            label = "L1 돛 ◀",
            bgColor = 0xAA163834.toInt(),
            pressedColor = 0xDD38B89A.toInt(),
            strokeColor = 0xCC58D8BE.toInt(),
            textSizeSp = 10.5f,
            minWidthDp = 110,
            minHeightDp = 30,
            padHDp = 6,
            padVDp = 3,
            onPressChange = { down -> NativeBridge.nativeSailRotate(-1, down) }
        )
        leftPadContainer.addView(
            sailLeftBtn,
            LinearLayout.LayoutParams(dp(110), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6)
            }
        )

        // Bottom: Swappable 360° Virtual Stick / 8-way Virtual D-Pad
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
        padHost.addView(virtualStick, FrameLayout.LayoutParams(dp(110), dp(110)))
        padHost.addView(virtualDpad, FrameLayout.LayoutParams(dp(110), dp(110)))

        leftPadContainer.addView(padHost, LinearLayout.LayoutParams(dp(110), dp(110)))

        rootLayout.addView(
            leftPadContainer,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.START
            )
        )
    }

    /** Balanced Right Letterbox Pad: R1 Sail CW + 기능, all 4 Ocean actions, Cancel & Confirm. */
    private fun buildRightPad(dp: (Int) -> Int) {
        rightPadContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END or Gravity.BOTTOM
            setPadding(dp(4), dp(4), dp(6), dp(8))
        }

        fun addRightPair(leftBtn: TextView, rightBtn: TextView, gapDp: Int = 4) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
            }
            row.addView(leftBtn, LinearLayout.LayoutParams(dp(51), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                rightMargin = dp(4)
            })
            row.addView(rightBtn, LinearLayout.LayoutParams(dp(51), LinearLayout.LayoutParams.WRAP_CONTENT))
            rightPadContainer.addView(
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
                minWidthDp = 51,
                minHeightDp = 30,
                padHDp = 3,
                padVDp = 3,
                onClick = { clickGuestPoint(gx, gy) }
            )

        // Row 1: R1 Sail CW (Item 1) | 기능 F5 (Item 12 seamless switch; Tab removed per Item 5)
        val sailRightBtn = MobilePadUi.makePadButton(
            this,
            label = "R1 돛 ▶",
            bgColor = 0xAA163834.toInt(),
            pressedColor = 0xDD38B89A.toInt(),
            strokeColor = 0xCC58D8BE.toInt(),
            textSizeSp = 10f,
            minWidthDp = 51,
            minHeightDp = 30,
            padHDp = 3,
            padVDp = 3,
            onPressChange = { down -> NativeBridge.nativeSailRotate(+1, down) }
        )
        val systemMenuBtn = MobilePadUi.makePadButton(
            this,
            label = "기능",
            textSizeSp = 10f,
            minWidthDp = 51,
            minHeightDp = 30,
            padHDp = 3,
            padVDp = 3,
            onClick = { NativeBridge.nativeSwitchMenu(VK_F5) }
        )
        addRightPair(sailRightBtn, systemMenuBtn, gapDp = 5)

        // Row 2 & 3: Complete 4 Ocean Bottom-Right Actions (Item 4: 전투 / 탐색 / 정박 / 돛 전개)
        addRightPair(
            makeOceanIconBtn("전투", 516, 444, bg = 0xAA3D1C24.toInt(), stroke = 0xCCD87878.toInt()),
            makeOceanIconBtn("탐색", 548, 444),
            gapDp = 4
        )
        addRightPair(
            makeOceanIconBtn("정박", 580, 444),
            makeOceanIconBtn("돛전개", 612, 444, bg = 0xAA18343A.toInt(), stroke = 0xBB68D0D8.toInt()),
            gapDp = 7
        )

        // Primary Cancel / Confirm buttons (adapt to 항해/키 vs 마우스 mode)
        cancelActionBtn = MobilePadUi.makePadButton(
            this,
            label = "취소 (ESC)",
            bgColor = 0xAA3A1820.toInt(),
            pressedColor = 0xDDD04A4A.toInt(),
            strokeColor = 0xCCE08070.toInt(),
            textSizeSp = 11.5f,
            minWidthDp = 106,
            minHeightDp = 40,
            padHDp = 6,
            padVDp = 4,
            onPressChange = { down -> dispatchConfirmCancel(isConfirm = false, down = down) }
        )
        rightPadContainer.addView(
            cancelActionBtn,
            LinearLayout.LayoutParams(dp(106), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6)
            }
        )

        confirmActionBtn = MobilePadUi.makePadButton(
            this,
            label = "확인 (Enter)",
            bgColor = 0xAA1B334D.toInt(),
            pressedColor = 0xDDD8A838.toInt(),
            strokeColor = 0xFFE6C86E.toInt(),
            textSizeSp = 12f,
            minWidthDp = 106,
            minHeightDp = 48,
            padHDp = 6,
            padVDp = 5,
            onPressChange = { down -> dispatchConfirmCancel(isConfirm = true, down = down) }
        )
        rightPadContainer.addView(
            confirmActionBtn,
            LinearLayout.LayoutParams(dp(106), LinearLayout.LayoutParams.WRAP_CONTENT)
        )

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
     * Ultra-compact vertical side-dropdown strictly inside the right pillarbox (~108dp wide),
     * so opening the menu NEVER obstructs the 4:3 game screen (Item 2).
     * Speed multiplier lives exclusively here.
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
            textSizeSp = 10f,
            minWidthDp = 48,
            minHeightDp = 28,
            padHDp = 3,
            padVDp = 3,
            onClick = onClick
        )

        fun addMenuRow(a: TextView, b: TextView, last: Boolean = false) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
            }
            row.addView(a, LinearLayout.LayoutParams(dp(50), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                rightMargin = dp(4)
            })
            row.addView(b, LinearLayout.LayoutParams(dp(50), LinearLayout.LayoutParams.WRAP_CONTENT))
            drawerDropdown.addView(
                row,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    if (!last) bottomMargin = dp(4)
                }
            )
        }

        drawerPadToggleBtn = makeItem(if (padVisible) "패드ON" else "패드OFF") { setPadVisible(!padVisible) }
        drawerSpeedBtn = makeItem("배속${speedMult}x") { cycleSpeed() }
        drawerTouchModeBtn = makeItem(if (trackpadMode) "커서터치" else "직접터치") { setTouchMode(!trackpadMode) }
        drawerFilterBtn = makeItem(if (crispPixelMode) "픽셀" else "부드럽") { setCrispPixelMode(!crispPixelMode) }

        val keyMapBtn = makeItem("키매핑") {
            setDrawerExpanded(false)
            releaseAllInputs()
            gamepadMapper.showMappingDialog(this) { hideSystemUi() }
        }
        val audioBtn = makeItem("음량") {
            setDrawerExpanded(false)
            showAudioDialog()
        }
        val updateBtn = makeItem("업데이트") {
            setDrawerExpanded(false)
            UpdateManager.checkForUpdate(this, silent = false)
        }
        val folderBtn = makeItem("폴더") {
            setDrawerExpanded(false)
            openSafFolderPicker()
        }

        addMenuRow(drawerPadToggleBtn, drawerSpeedBtn)
        addMenuRow(drawerTouchModeBtn, drawerFilterBtn)
        addMenuRow(keyMapBtn, audioBtn)
        addMenuRow(updateBtn, folderBtn, last = true)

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

    private fun toggleDrawer() = setDrawerExpanded(!drawerExpanded)

    private fun setDrawerExpanded(expanded: Boolean) {
        drawerExpanded = expanded
        drawerDropdown.visibility = if (expanded) View.VISIBLE else View.GONE
        drawerToggleBtn.text = if (expanded) "✕ 닫기" else "⚙ 메뉴"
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
        if (stickKeyboardMode) {
            stickModeBtn.text = "항해/키"
            stickModeBtn.background = MobilePadUi.makeBg(this, 0xCC15423E.toInt(), 0xEE58E0C8.toInt())
            confirmActionBtn.text = "확인 (Enter)"
            cancelActionBtn.text = "취소 (ESC)"
        } else {
            stickModeBtn.text = "마우스"
            stickModeBtn.background = MobilePadUi.makeBg(this, 0xCC243048.toInt(), 0xEEC8A85A.toInt())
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
        padShapeBtn.text = if (useDpadMode) "십자키" else "360°"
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

    private fun setCrispPixelMode(crisp: Boolean) {
        crispPixelMode = crisp
        drawPaint.isFilterBitmap = !crisp
        drawerFilterBtn.text = if (crisp) "픽셀" else "부드럽"
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean("crisp_pixel_mode", crisp).apply()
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

    private fun cycleSpeed() {
        speedMult = when (speedMult) { 1 -> 2; 2 -> 4; else -> 1 }
        NativeBridge.nativeSetSpeedMult(speedMult)
        drawerSpeedBtn.text = "배속${speedMult}x"
        Toast.makeText(this, "게임 속도: ${speedMult}x", Toast.LENGTH_SHORT).show()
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
        val d = resources.displayMetrics.density
        val pad = (16 * d).toInt()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }

        val bgmLabel = TextView(this).apply {
            text = "배경음악 (BGM): ${if (bgmMuted) "음소거" else "$bgmVolumePct%"}"
            textSize = 14f
        }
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

        val sfxLabel = TextView(this).apply {
            text = "효과음 (SFX): $sfxVolumePct%"
            textSize = 14f
            setPadding(0, (12 * d).toInt(), 0, 0)
        }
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

        box.addView(bgmLabel)
        box.addView(bgmBar)
        box.addView(sfxLabel)
        box.addView(sfxBar)

        AlertDialog.Builder(this)
            .setTitle("음량 설정")
            .setView(box)
            .setNeutralButton(if (bgmMuted && sfxVolumePct == 0) "음소거 해제" else "전체 음소거") { _, _ ->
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
            }
            .setPositiveButton("닫기") { _, _ -> saveAudioPrefs() }
            .setOnDismissListener { hideSystemUi() }
            .show()
    }

    private fun saveAudioPrefs() {
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean("bgm_muted", bgmMuted)
            .putInt("bgm_volume_pct", bgmVolumePct)
            .putInt("sfx_volume_pct", sfxVolumePct)
            .apply()
    }

    // --- Instant Save-State (1-tap Quick Save / Quick Load + 3-Slot Manager) ---
    private fun saveStatesDir(): File = File(filesDir, "savestates").apply { mkdirs() }
    private fun slotFile(name: String): File = File(saveStatesDir(), "$name.dk4s")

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

    private fun showSaveStateDialog() {
        if (!running.get()) {
            Toast.makeText(this, "게임을 먼저 실행해 주세요", Toast.LENGTH_SHORT).show()
            return
        }
        releaseAllInputs()
        val d = resources.displayMetrics.density
        val pad = (14 * d).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (10 * d).toInt(), pad, (6 * d).toInt())
        }

        var dialog: AlertDialog? = null

        fun addSlotRow(title: String, fileKey: String, allowSave: Boolean) {
            val f = slotFile(fileKey)
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, (5 * d).toInt(), 0, (5 * d).toInt())
            }
            val infoCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            infoCol.addView(TextView(this).apply { text = title; textSize = 14f })
            infoCol.addView(TextView(this).apply {
                text = formatSlotInfo(f)
                textSize = 11.5f
                setTextColor(0xFF888888.toInt())
            })
            row.addView(infoCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

            if (allowSave) {
                row.addView(Button(this).apply {
                    text = "저장"
                    textSize = 12f
                    setOnClickListener {
                        dialog?.dismiss()
                        performSaveState(f, title)
                    }
                })
            }
            row.addView(Button(this).apply {
                text = "불러오기"
                textSize = 12f
                isEnabled = f.isFile && f.length() > 0L
                setOnClickListener {
                    dialog?.dismiss()
                    performLoadState(f, title)
                }
            })
            root.addView(row)
        }

        addSlotRow("자동 저장", "auto", allowSave = false)
        addSlotRow("슬롯 1 (빠른저장)", "slot1", allowSave = true)
        addSlotRow("슬롯 2", "slot2", allowSave = true)
        addSlotRow("슬롯 3", "slot3", allowSave = true)

        dialog = AlertDialog.Builder(this)
            .setTitle("세이브 슬롯 관리")
            .setView(root)
            .setNegativeButton("닫기", null)
            .setOnDismissListener { hideSystemUi() }
            .create()
        dialog.show()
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
        val deadzone = 0.14f
        if (mag <= deadzone) return

        val normMag = ((mag - deadzone) / (1f - deadzone)).coerceIn(0f, 1f)
        val curved = 0.25f * normMag + 0.75f * normMag * normMag
        val baseSpeed = if (hwPrecisionMod) 130f else 340f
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
        if (requestCode == REQ_PICK_FOLDER && resultCode == RESULT_OK) {
            val treeUri = data?.data ?: return
            statusLabel.visibility = View.VISIBLE
            statusLabel.text = "게임 파일 복사 중..."
            Thread {
                val targetDir = File(filesDir, "dh4pk")
                targetDir.mkdirs()
                val copied = copySafTree(treeUri, targetDir)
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

        val loaded = NativeBridge.nativeLoadGame(dir.absolutePath)
        if (!loaded) {
            statusLabel.visibility = View.VISIBLE
            statusLabel.text = "DH4PK.exe 로드 실패"
            return
        }
        try {
            assets.open("fonts/Galmuri11.ttf").use { inp ->
                NativeBridge.nativeLoadFont(inp.readBytes())
            }
        } catch (_: Exception) {
            Toast.makeText(this, "Font load warning", Toast.LENGTH_SHORT).show()
        }

        applyAudioVolumes()
        running.set(true)
        paused.set(false)
        gameThread = Thread({ runGameLoop() }, "DK4GameLoop").apply { start() }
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
        stopBgm()
        val dir = gameDir ?: return
        val bgmDir = File(dir, "bgm")
        val targetName = String.format("Track%02d.mp3", track)
        val file = bgmDir.listFiles()?.firstOrNull { it.name.equals(targetName, ignoreCase = true) } ?: return
        try {
            val bgmGain = if (bgmMuted) 0f else (bgmVolumePct / 100f).coerceIn(0f, 1f)
            mediaPlayer = MediaPlayer().apply {
                setDataSource(file.absolutePath)
                isLooping = true
                setVolume(bgmGain, bgmGain)
                prepare()
                if (!bgmMuted) start()
            }
            currentBgmTrack = track
        } catch (_: Exception) {
            stopBgm()
        }
    }

    private fun stopBgm() {
        try {
            mediaPlayer?.stop()
            mediaPlayer?.release()
        } catch (_: Exception) {}
        mediaPlayer = null
        currentBgmTrack = -1
    }

    private fun renderFrame() {
        val holder = surfaceView.holder
        if (!holder.surface.isValid) return
        val fw = NativeBridge.nativeGetFbWidth().coerceAtLeast(1)
        val fh = NativeBridge.nativeGetFbHeight().coerceAtLeast(1)
        var bmp = gameBitmap
        if (bmp == null || bmp.width != fw || bmp.height != fh) {
            bmp?.recycle()
            bmp = Bitmap.createBitmap(fw, fh, Bitmap.Config.ARGB_8888)
            gameBitmap = bmp
        }
        if (!NativeBridge.nativeBlitToBitmap(bmp)) return

        val canvas: Canvas = holder.lockCanvas() ?: return
        try {
            canvas.drawColor(Color.BLACK)
            val cw = canvas.width.toFloat()
            val ch = canvas.height.toFloat()
            val scale = minOf(cw / fw.toFloat(), ch / fh.toFloat())
            val drawW = fw * scale
            val drawH = fh * scale
            val left = (cw - drawW) * 0.5f
            val top = (ch - drawH) * 0.5f
            drawLeft = left
            drawTop = top
            drawWidth = drawW
            drawHeight = drawH
            srcRect.set(0, 0, fw, fh)
            dstRect.set(left, top, left + drawW, top + drawH)
            canvas.drawBitmap(bmp, srcRect, dstRect, drawPaint)

            if (showVirtualCursor) {
                val sx = left + (cursorX / fw.toFloat()) * drawW
                val sy = top + (cursorY / fh.toFloat()) * drawH
                MobilePadUi.drawVirtualCursor(canvas, sx, sy, scale, virtualLeftDown)
            }
        } finally {
            holder.unlockCanvasAndPost(canvas)
        }
    }

    private fun handleTouch(ev: MotionEvent): Boolean {
        if (drawerExpanded && ev.actionMasked == MotionEvent.ACTION_DOWN) {
            setDrawerExpanded(false)
        }
        val dw = drawWidth
        val dh = drawHeight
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

        val gx = (((ev.x - drawLeft) / dw) * fw).toInt().coerceIn(0, fw - 1)
        val gy = (((ev.y - drawTop) / dh) * fh).toInt().coerceIn(0, fh - 1)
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
            KeyEvent.KEYCODE_NUMPAD_8 -> { if (!isRepeat) NativeBridge.nativeKey(0x68, down); return true }
            KeyEvent.KEYCODE_NUMPAD_2 -> { if (!isRepeat) NativeBridge.nativeKey(0x62, down); return true }
            KeyEvent.KEYCODE_NUMPAD_4 -> { if (!isRepeat) NativeBridge.nativeKey(0x64, down); return true }
            KeyEvent.KEYCODE_NUMPAD_6 -> { if (!isRepeat) NativeBridge.nativeKey(0x66, down); return true }
        }
        return false
    }

    private fun stopGameLoop() {
        running.set(false)
        gameThread?.join(500)
        gameThread = null
        stopBgm()
    }

    override fun onPause() {
        super.onPause()
        releaseAllInputs()
        paused.set(true)
        NativeBridge.nativeSetAudioPaused(true)
        mediaPlayer?.pause()
        if (running.get()) {
            performSaveState(slotFile("auto"), "자동 저장", silent = true)
        }
    }

    override fun onResume() {
        super.onResume()
        hideSystemUi()
        paused.set(false)
        forceRedraw.set(true)
        NativeBridge.nativeSetAudioPaused(false)
        applyAudioVolumes()
    }

    override fun onDestroy() {
        releaseAllInputs()
        stopGameLoop()
        gameBitmap?.recycle()
        gameBitmap = null
        super.onDestroy()
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        forceRedraw.set(true)
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        forceRedraw.set(true)
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {}
}
