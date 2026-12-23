package com.exteins.dk4

import android.app.Activity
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
import android.provider.DocumentsContract
import android.view.Gravity
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : Activity(), SurfaceHolder.Callback {

    companion object {
        private const val REQ_PICK_FOLDER = 1001
    }

    private lateinit var rootLayout: FrameLayout
    private lateinit var surfaceView: SurfaceView
    private lateinit var statusLabel: TextView
    private lateinit var pickFolderBtn: Button
    private lateinit var speedBtn: Button
    private lateinit var bgmBtn: Button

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

    private var gameDir: File? = null
    @Volatile private var speedMult = 1
    private var bgmMuted = false
    private var mediaPlayer: MediaPlayer? = null
    private var currentBgmTrack = -1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemUi()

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

        // Compact floating control strip on right edge (Right-Click, Speed, BGM, Folder)
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
            setPadding(8, 8, 8, 8)
        }

        fun makeChip(label: String, onClick: () -> Unit): Button = Button(this).apply {
            text = label
            textSize = 11f
            setTextColor(Color.WHITE)
            setBackgroundColor(0x88222222.toInt())
            setPadding(12, 6, 12, 6)
            setOnClickListener { onClick() }
        }

        val rclickBtn = makeChip("R-Click") {
            NativeBridge.nativeMouseButton(1, true)
            surfaceView.postDelayed({ NativeBridge.nativeMouseButton(1, false) }, 60)
        }
        speedBtn = makeChip("1x") {
            speedMult = when (speedMult) { 1 -> 2; 2 -> 4; else -> 1 }
            NativeBridge.nativeSetSpeedMult(speedMult)
            speedBtn.text = "${speedMult}x"
        }
        bgmBtn = makeChip("BGM ON") {
            bgmMuted = !bgmMuted
            bgmBtn.text = if (bgmMuted) "BGM OFF" else "BGM ON"
            if (bgmMuted) mediaPlayer?.pause() else mediaPlayer?.start()
        }
        val escBtn = makeChip("ESC") {
            NativeBridge.nativeKey(0x1B, true)
            surfaceView.postDelayed({ NativeBridge.nativeKey(0x1B, false) }, 60)
        }
        pickFolderBtn = makeChip("Folder") { openSafFolderPicker() }

        listOf(rclickBtn, speedBtn, bgmBtn, escBtn, pickFolderBtn).forEach { b ->
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 6 }
            controls.addView(b, lp)
        }
        rootLayout.addView(
            controls,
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
            setBackgroundColor(0xAA000000.toInt())
            setPadding(24, 16, 24, 16)
            text = "DH4PK 게임 폴더를 선택해 주세요 (우측 상단 Folder 버튼)"
        }
        rootLayout.addView(
            statusLabel,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        )

        setContentView(rootLayout)

        val localDir = File(filesDir, "dh4pk")
        if (findExeInDir(localDir) != null) {
            startGame(localDir)
        }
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
        // Load bundled Korean pixel font from assets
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
        while (running.get()) {
            if (paused.get()) {
                Thread.sleep(30)
                lastPresentNs = System.nanoTime()
                continue
            }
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
        val gx = (((ev.x - drawLeft) / dw) * fw).toInt().coerceIn(0, fw - 1)
        val gy = (((ev.y - drawTop) / dh) * fh).toInt().coerceIn(0, fh - 1)

        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                NativeBridge.nativeMouseMove(gx, gy)
                NativeBridge.nativeMouseButton(0, true)
            }
            MotionEvent.ACTION_MOVE -> {
                NativeBridge.nativeMouseMove(gx, gy)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                NativeBridge.nativeMouseMove(gx, gy)
                NativeBridge.nativeMouseButton(0, false)
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                // Two-finger tap triggers right-click (cancel/back)
                NativeBridge.nativeMouseButton(1, true)
            }
            MotionEvent.ACTION_POINTER_UP -> {
                NativeBridge.nativeMouseButton(1, false)
            }
        }
        return true
    }

    private fun stopGameLoop() {
        running.set(false)
        gameThread?.join(500)
        gameThread = null
        stopBgm()
    }

    override fun onPause() {
        super.onPause()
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
