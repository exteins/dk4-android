package com.exteins.dk4

import android.app.Activity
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
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.hypot

class MainActivity : Activity(), SurfaceHolder.Callback {

    companion object {
        private const val REQ_PICK_FOLDER = 1001
        private const val PREFS_NAME = "dk4_prefs"
        private const val LONG_PRESS_MS = 420L
    }

    private lateinit var rootLayout: FrameLayout
    private lateinit var surfaceView: SurfaceView
    private lateinit var statusLabel: TextView
    private lateinit var leftPadContainer: LinearLayout
    private lateinit var rightPadContainer: LinearLayout
    private lateinit var drawerItemsContainer: LinearLayout
    private lateinit var drawerToggleBtn: TextView
    private lateinit var virtualStick: VirtualStickView

    private lateinit var touchModeBtn: TextView
    private lateinit var drawerTouchModeBtn: TextView
    private lateinit var drawerPadToggleBtn: TextView
    private lateinit var speedBtn: TextView
    private lateinit var drawerSpeedBtn: TextView
    private lateinit var bgmBtn: TextView

    private val uiHandler = Handler(Looper.getMainLooper())
    private val running = AtomicBoolean(false)
    private val paused = AtomicBoolean(false)
    private val forceRedraw = AtomicBoolean(true)
    private var gameThread: Thread? = null

    private var gameBitmap: Bitmap? = null
    private val drawPaint = Paint(Paint.FILTER_BITMAP_FLAG)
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

    // Unified stick axes (virtual stick + Bluetooth controller left stick / hat)
    @Volatile private var vStickX = 0f
    @Volatile private var vStickY = 0f
    @Volatile private var hwStickX = 0f
    @Volatile private var hwStickY = 0f
    @Volatile private var hwHatX = 0f
    @Volatile private var hwHatY = 0f
    @Volatile private var hwPrecisionMod = false

    // Touch gesture tracking (UI thread only)
    private var trackpadMode = false
    private var padVisible = true
    private var drawerExpanded = false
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
    @Volatile private var speedMult = 1
    private var bgmMuted = false
    private var mediaPlayer: MediaPlayer? = null
    private var currentBgmTrack = -1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemUi()

        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        trackpadMode = prefs.getBoolean("trackpad_mode", false)
        padVisible = prefs.getBoolean("pad_visible", true)
        bgmMuted = prefs.getBoolean("bgm_muted", false)
        showVirtualCursor = trackpadMode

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

        // --- Left Letterbox Margin Pad (Virtual 360 Stick + Cursor Mode Toggle) ---
        leftPadContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM
            setPadding(dp(8), dp(8), dp(8), dp(14))
        }

        touchModeBtn = MobilePadUi.makePadButton(
            this,
            label = if (trackpadMode) "커서 모드" else "직접 터치",
            textSizeSp = 11f,
            minWidthDp = 82,
            minHeightDp = 34,
            onClick = { setTouchMode(!trackpadMode) }
        )
        leftPadContainer.addView(
            touchModeBtn,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        )

        virtualStick = VirtualStickView(this) { ax, ay ->
            vStickX = ax
            vStickY = ay
            if (ax != 0f || ay != 0f) {
                showVirtualCursor = true
            }
        }
        leftPadContainer.addView(
            virtualStick,
            LinearLayout.LayoutParams(dp(116), dp(116))
        )

        rootLayout.addView(
            leftPadContainer,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.START
            )
        )

        // --- Right Letterbox Margin Action Pad (ESC / Speed + Large L-Click / R-Click) ---
        rightPadContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END or Gravity.BOTTOM
            setPadding(dp(8), dp(8), dp(10), dp(14))
        }

        val topActionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        val escBtn = MobilePadUi.makePadButton(
            this,
            label = "ESC",
            textSizeSp = 11f,
            minWidthDp = 46,
            minHeightDp = 34,
            onPressChange = { down -> NativeBridge.nativeKey(0x1B, down) }
        )
        speedBtn = MobilePadUi.makePadButton(
            this,
            label = "${speedMult}x",
            textSizeSp = 11f,
            minWidthDp = 44,
            minHeightDp = 34,
            onClick = { cycleSpeed() }
        )
        topActionRow.addView(
            escBtn,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { rightMargin = dp(6) }
        )
        topActionRow.addView(
            speedBtn,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )
        rightPadContainer.addView(
            topActionRow,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        )

        val rClickBtn = MobilePadUi.makePadButton(
            this,
            label = "취소 (우)",
            bgColor = 0xAA3A1820.toInt(),
            pressedColor = 0xDDD04A4A.toInt(),
            strokeColor = 0xCCE08070.toInt(),
            textSizeSp = 13f,
            minWidthDp = 96,
            minHeightDp = 46,
            onPressChange = { down ->
                if (down) syncCursorToGuest()
                NativeBridge.nativeMouseButton(1, down)
            }
        )
        rightPadContainer.addView(
            rClickBtn,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        )

        val lClickBtn = MobilePadUi.makePadButton(
            this,
            label = "확인 (좌)",
            bgColor = 0xAA1B334D.toInt(),
            pressedColor = 0xDDD8A838.toInt(),
            strokeColor = 0xFFE6C86E.toInt(),
            textSizeSp = 14f,
            minWidthDp = 96,
            minHeightDp = 54,
            onPressChange = { down ->
                virtualLeftDown = down
                if (down) syncCursorToGuest()
                NativeBridge.nativeMouseButton(0, down)
            }
        )
        rightPadContainer.addView(
            lClickBtn,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        rootLayout.addView(
            rightPadContainer,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.END
            )
        )

        // --- Top-Right Collapsible System Drawer (◀) ---
        val drawerBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL or Gravity.END
            setPadding(dp(6), dp(6), dp(8), dp(6))
        }

        drawerItemsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
        }

        drawerPadToggleBtn = MobilePadUi.makePadButton(
            this,
            label = if (padVisible) "패드 ON" else "패드 OFF",
            textSizeSp = 11f,
            minWidthDp = 58,
            minHeightDp = 32,
            onClick = { setPadVisible(!padVisible) }
        )
        drawerTouchModeBtn = MobilePadUi.makePadButton(
            this,
            label = if (trackpadMode) "커서" else "직접",
            textSizeSp = 11f,
            minWidthDp = 46,
            minHeightDp = 32,
            onClick = { setTouchMode(!trackpadMode) }
        )
        drawerSpeedBtn = MobilePadUi.makePadButton(
            this,
            label = "${speedMult}x",
            textSizeSp = 11f,
            minWidthDp = 38,
            minHeightDp = 32,
            onClick = { cycleSpeed() }
        )
        bgmBtn = MobilePadUi.makePadButton(
            this,
            label = if (bgmMuted) "BGM OFF" else "BGM ON",
            textSizeSp = 11f,
            minWidthDp = 62,
            minHeightDp = 32,
            onClick = { toggleBgm() }
        )
        val folderBtn = MobilePadUi.makePadButton(
            this,
            label = "폴더",
            textSizeSp = 11f,
            minWidthDp = 46,
            minHeightDp = 32,
            onClick = { openSafFolderPicker() }
        )

        listOf(drawerPadToggleBtn, drawerTouchModeBtn, drawerSpeedBtn, bgmBtn, folderBtn).forEach { b ->
            drawerItemsContainer.addView(
                b,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { rightMargin = dp(5) }
            )
        }

        drawerToggleBtn = MobilePadUi.makePadButton(
            this,
            label = "◀",
            textSizeSp = 12f,
            minWidthDp = 34,
            minHeightDp = 32,
            onClick = { toggleDrawer() }
        )
        drawerBar.addView(drawerItemsContainer)
        drawerBar.addView(drawerToggleBtn)

        rootLayout.addView(
            drawerBar,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.END
            )
        )

        statusLabel = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 15f
            gravity = Gravity.CENTER
            setBackgroundColor(0xCC0D1824.toInt())
            setPadding(dp(20), dp(14), dp(20), dp(14))
            text = "DH4PK 게임 폴더를 선택해 주세요 (우측 상단 ◀ → 폴더)"
        }
        rootLayout.addView(
            statusLabel,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        )

        applyPadVisibility()
        setContentView(rootLayout)

        val localDir = File(filesDir, "dh4pk")
        if (findExeInDir(localDir) != null) {
            startGame(localDir)
        } else {
            // Expand drawer automatically on first launch so Folder button is immediately visible
            setDrawerExpanded(true)
        }
    }

    private fun toggleDrawer() = setDrawerExpanded(!drawerExpanded)

    private fun setDrawerExpanded(expanded: Boolean) {
        drawerExpanded = expanded
        drawerItemsContainer.visibility = if (expanded) View.VISIBLE else View.GONE
        drawerToggleBtn.text = if (expanded) "▶" else "◀"
    }

    private fun setTouchMode(useTrackpad: Boolean) {
        releaseAllInputs()
        trackpadMode = useTrackpad
        showVirtualCursor = useTrackpad
        touchModeBtn.text = if (useTrackpad) "커서 모드" else "직접 터치"
        drawerTouchModeBtn.text = if (useTrackpad) "커서" else "직접"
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
        drawerPadToggleBtn.text = if (padVisible) "패드 ON" else "패드 OFF"
    }

    private fun cycleSpeed() {
        speedMult = when (speedMult) { 1 -> 2; 2 -> 4; else -> 1 }
        NativeBridge.nativeSetSpeedMult(speedMult)
        speedBtn.text = "${speedMult}x"
        drawerSpeedBtn.text = "${speedMult}x"
    }

    private fun toggleBgm() {
        bgmMuted = !bgmMuted
        bgmBtn.text = if (bgmMuted) "BGM OFF" else "BGM ON"
        if (bgmMuted) mediaPlayer?.pause() else mediaPlayer?.start()
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean("bgm_muted", bgmMuted).apply()
    }

    private fun cancelLongPress() {
        longPressRunnable?.let { uiHandler.removeCallbacks(it) }
        longPressRunnable = null
    }

    private fun releaseAllInputs() {
        cancelLongPress()
        virtualStick.reset()
        vStickX = 0f; vStickY = 0f
        hwStickX = 0f; hwStickY = 0f
        hwHatX = 0f; hwHatY = 0f
        hwPrecisionMod = false
        directLeftHeld = false
        virtualLeftDown = false
        NativeBridge.nativeMouseButton(0, false)
        NativeBridge.nativeMouseButton(1, false)
        NativeBridge.nativeKey(0x1B, false)
    }

    private fun syncCursorToGuest() {
        val fw = NativeBridge.nativeGetFbWidth().coerceAtLeast(1)
        val fh = NativeBridge.nativeGetFbHeight().coerceAtLeast(1)
        val gx = cursorX.toInt().coerceIn(0, fw - 1)
        val gy = cursorY.toInt().coerceIn(0, fh - 1)
        NativeBridge.nativeMouseMove(gx, gy)
    }

    private fun processStickCursor(dtSec: Float) {
        val ax = when {
            hypot(vStickX, vStickY) > 0.01f -> vStickX
            hypot(hwStickX, hwStickY) > 0.01f -> hwStickX
            else -> hwHatX
        }
        val ay = when {
            hypot(vStickX, vStickY) > 0.01f -> vStickY
            hypot(hwStickX, hwStickY) > 0.01f -> hwStickY
            else -> hwHatY
        }
        val mag = hypot(ax, ay)
        val deadzone = 0.14f
        if (mag <= deadzone) return

        val normMag = ((mag - deadzone) / (1f - deadzone)).coerceIn(0f, 1f)
        // Smooth quadratic speed curve: pixel-precise near center, fast at full tilt
        val curved = 0.25f * normMag + 0.75f * normMag * normMag
        val baseSpeed = if (hwPrecisionMod) 130f else 340f // guest pixels/sec
        val step = baseSpeed * curved * dtSec.coerceIn(0.004f, 0.05f)
        val fw = NativeBridge.nativeGetFbWidth().coerceAtLeast(1).toFloat()
        val fh = NativeBridge.nativeGetFbHeight().coerceAtLeast(1).toFloat()

        cursorX = (cursorX + (ax / mag) * step).coerceIn(0f, fw - 1f)
        cursorY = (cursorY + (ay / mag) * step).coerceIn(0f, fh - 1f)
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
            processStickCursor(dtSec)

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
            mediaPlayer = MediaPlayer().apply {
                setDataSource(file.absolutePath)
                isLooping = true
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
        val dw = drawWidth
        val dh = drawHeight
        if (dw <= 1f || dh <= 1f) return false
        val fw = NativeBridge.nativeGetFbWidth().coerceAtLeast(1)
        val fh = NativeBridge.nativeGetFbHeight().coerceAtLeast(1)
        val moveSlop = 14f * resources.displayMetrics.density

        if (trackpadMode) {
            // Trackpad virtual cursor mode: drag moves cursor smoothly, tap = L-Click, long-press / 2-finger = R-Click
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
                MotionEvent.ACTION_CANCEL -> {
                    cancelLongPress()
                }
                MotionEvent.ACTION_POINTER_DOWN -> {
                    cancelLongPress()
                    touchLongPressed = true
                    syncCursorToGuest()
                    NativeBridge.nativeMouseButton(1, true)
                }
                MotionEvent.ACTION_POINTER_UP -> {
                    NativeBridge.nativeMouseButton(1, false)
                }
            }
            return true
        }

        // Direct touch mode: tap/hold/drag = L-Click (continuous ocean steering & sliders), 2-finger tap = R-Click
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
            MotionEvent.ACTION_POINTER_UP -> {
                NativeBridge.nativeMouseButton(1, false)
            }
        }
        return true
    }

    // --- Bluetooth / USB Hardware Gamepad Support ---
    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        val isJoystick = (event.source and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK ||
            (event.source and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
        if (isJoystick && event.action == MotionEvent.ACTION_MOVE) {
            val sx = event.getAxisValue(MotionEvent.AXIS_X)
            val sy = event.getAxisValue(MotionEvent.AXIS_Y)
            val hx = event.getAxisValue(MotionEvent.AXIS_HAT_X)
            val hy = event.getAxisValue(MotionEvent.AXIS_HAT_Y)
            hwStickX = if (abs(sx) > 0.10f) sx else 0f
            hwStickY = if (abs(sy) > 0.10f) sy else 0f
            hwHatX = if (abs(hx) > 0.10f) hx else 0f
            hwHatY = if (abs(hy) > 0.10f) hy else 0f
            return true
        }
        return super.onGenericMotionEvent(event)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (event.repeatCount > 0) return handleGamepadKey(keyCode, true, isRepeat = true) || super.onKeyDown(keyCode, event)
        return handleGamepadKey(keyCode, true, isRepeat = false) || super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        return handleGamepadKey(keyCode, false, isRepeat = false) || super.onKeyUp(keyCode, event)
    }

    private fun handleGamepadKey(keyCode: Int, down: Boolean, isRepeat: Boolean): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_BUTTON_A -> {
                if (!isRepeat) {
                    virtualLeftDown = down
                    showVirtualCursor = true
                    if (down) syncCursorToGuest()
                    NativeBridge.nativeMouseButton(0, down)
                }
                return true
            }
            KeyEvent.KEYCODE_BUTTON_B -> {
                if (!isRepeat) {
                    showVirtualCursor = true
                    if (down) syncCursorToGuest()
                    NativeBridge.nativeMouseButton(1, down)
                }
                return true
            }
            KeyEvent.KEYCODE_BUTTON_X -> {
                if (!isRepeat) {
                    showVirtualCursor = true
                    if (down) syncCursorToGuest()
                    NativeBridge.nativeMouseButton(0, down)
                }
                return true
            }
            KeyEvent.KEYCODE_BUTTON_Y, KeyEvent.KEYCODE_BUTTON_START -> {
                if (!isRepeat) NativeBridge.nativeKey(0x1B, down)
                return true
            }
            KeyEvent.KEYCODE_BUTTON_L1 -> {
                hwPrecisionMod = down
                return true
            }
            KeyEvent.KEYCODE_BUTTON_R1 -> {
                if (down && !isRepeat) cycleSpeed()
                return true
            }
            KeyEvent.KEYCODE_BUTTON_SELECT -> {
                if (down && !isRepeat) setPadVisible(!padVisible)
                return true
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> { hwHatX = if (down) -1f else 0f; return true }
            KeyEvent.KEYCODE_DPAD_RIGHT -> { hwHatX = if (down) 1f else 0f; return true }
            KeyEvent.KEYCODE_DPAD_UP -> { hwHatY = if (down) -1f else 0f; return true }
            KeyEvent.KEYCODE_DPAD_DOWN -> { hwHatY = if (down) 1f else 0f; return true }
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
    }

    override fun onResume() {
        super.onResume()
        hideSystemUi()
        paused.set(false)
        forceRedraw.set(true)
        NativeBridge.nativeSetAudioPaused(false)
        if (!bgmMuted) mediaPlayer?.start()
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
