package com.exteins.dk4

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.TextView
import kotlin.math.hypot
import kotlin.math.min

/**
 * 360-degree virtual analog stick designed to live inside the left letterbox margin.
 * Reports normalized (-1..1, -1..1) axes with deadzone and releases cleanly on UP/CANCEL.
 */
class VirtualStickView(
    context: Context,
    private val onAxisChanged: (x: Float, y: Float) -> Unit
) : View(context) {

    var keyboardMode: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    private var normX = 0f
    private var normY = 0f
    private var anchorX = 0f
    private var anchorY = 0f
    private var hasAnchor = false
    private var activePointerId = MotionEvent.INVALID_POINTER_ID

    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x5518283A
        style = Paint.Style.FILL
    }
    private val ringStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xAAC8A85A.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 3f
    }
    private val ringStrokeKeyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xCC48C8B8.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 3f
    }
    private val crossPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x44C8A85A
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }
    private val knobPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xCCD4B260.toInt()
        style = Paint.Style.FILL
    }
    private val knobKeyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xCC36A89B.toInt()
        style = Paint.Style.FILL
    }
    private val knobStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFF3CC.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 2.5f
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xAAFFF8DC.toInt()
        textAlign = Paint.Align.CENTER
        textSize = 22f
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width * 0.5f
        val cy = height * 0.5f
        val radius = min(cx, cy) * 0.86f
        val knobR = radius * 0.36f
        val maxTravel = radius - knobR * 0.72f

        canvas.drawCircle(cx, cy, radius, ringPaint)
        canvas.drawCircle(cx, cy, radius, if (keyboardMode) ringStrokeKeyPaint else ringStrokePaint)
        canvas.drawLine(cx - radius * 0.45f, cy, cx + radius * 0.45f, cy, crossPaint)
        canvas.drawLine(cx, cy - radius * 0.45f, cx, cy + radius * 0.45f, crossPaint)

        if (keyboardMode) {
            // Subtle diagonal compass ticks for 8-way ship steering / keyboard cursor
            val d1 = radius * 0.56f
            val d2 = radius * 0.74f
            canvas.drawLine(cx - d1, cy - d1, cx - d2, cy - d2, crossPaint)
            canvas.drawLine(cx + d1, cy - d1, cx + d2, cy - d2, crossPaint)
            canvas.drawLine(cx - d1, cy + d1, cx - d2, cy + d2, crossPaint)
            canvas.drawLine(cx + d1, cy + d1, cx + d2, cy + d2, crossPaint)
        }

        val kx = cx + normX * maxTravel
        val ky = cy + normY * maxTravel
        canvas.drawCircle(kx, ky, knobR, if (keyboardMode) knobKeyPaint else knobPaint)
        canvas.drawCircle(kx, ky, knobR, knobStrokePaint)

        labelPaint.textSize = (knobR * 0.62f).coerceIn(14f, 26f)
        val badge = if (keyboardMode) "항해" else "커서"
        val baseline = ky - (labelPaint.descent() + labelPaint.ascent()) * 0.5f
        canvas.drawText(badge, kx, baseline, labelPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activePointerId = event.getPointerId(0)
                parent?.requestDisallowInterceptTouchEvent(true)
                // Anchor neutral origin at touch-down so lightly touching/brushing never jumps!
                anchorX = event.x
                anchorY = event.y
                hasAnchor = true
                normX = 0f
                normY = 0f
                onAxisChanged(0f, 0f)
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val idx = event.findPointerIndex(activePointerId)
                if (idx >= 0) updateFromPoint(event.getX(idx), event.getY(idx))
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                val upId = event.getPointerId(event.actionIndex)
                if (upId == activePointerId) {
                    reset()
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                reset()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun updateFromPoint(px: Float, py: Float) {
        val cx = if (hasAnchor) anchorX else width * 0.5f
        val cy = if (hasAnchor) anchorY else height * 0.5f
        val radius = (min(width, height) * 0.44f).coerceAtLeast(1f)
        val dx = (px - cx) / radius
        val dy = (py - cy) / radius
        val mag = hypot(dx, dy)
        val innerDeadzone = 0.18f
        if (mag <= innerDeadzone) {
            normX = 0f
            normY = 0f
        } else {
            val scaled = ((mag - innerDeadzone) / (1f - innerDeadzone)).coerceIn(0f, 1f)
            normX = (dx / mag) * scaled
            normY = (dy / mag) * scaled
        }
        onAxisChanged(normX, normY)
        invalidate()
    }

    fun reset() {
        activePointerId = MotionEvent.INVALID_POINTER_ID
        hasAnchor = false
        if (normX != 0f || normY != 0f) {
            normX = 0f
            normY = 0f
            onAxisChanged(0f, 0f)
            invalidate()
        }
    }
}

/**
 * 8-way tactile virtual D-Pad (십자키) matching VirtualStickView's (-1..1, -1..1) callback.
 * Supports smooth thumb sliding across arms and highlights active direction(s).
 */
class VirtualDpadView(
    context: Context,
    private val onAxisChanged: (x: Float, y: Float) -> Unit
) : View(context) {

    var keyboardMode: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    private var outX = 0f
    private var outY = 0f
    private var activePointerId = MotionEvent.INVALID_POINTER_ID

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xAA142232.toInt()
        style = Paint.Style.FILL
    }
    private val activeKeyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xDD38B8A8.toInt()
        style = Paint.Style.FILL
    }
    private val activeMousePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xDDD4B260.toInt()
        style = Paint.Style.FILL
    }
    private val strokeKeyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xCC48C8B8.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 2.6f
    }
    private val strokeMousePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xCCC8A85A.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 2.6f
    }
    private val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xDDFFF8DC.toInt()
        style = Paint.Style.FILL
    }
    private val centerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x880C1622.toInt()
        style = Paint.Style.FILL
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val sz = min(w, h) * 0.92f
        val left = (w - sz) * 0.5f
        val top = (h - sz) * 0.5f
        val arm = sz / 3f
        val r = arm * 0.22f
        val stroke = if (keyboardMode) strokeKeyPaint else strokeMousePaint
        val activeFill = if (keyboardMode) activeKeyPaint else activeMousePaint

        // Cross base shape (horizontal + vertical rounded bars)
        canvas.drawRoundRect(left + arm, top, left + arm * 2f, top + sz, r, r, bgPaint)
        canvas.drawRoundRect(left, top + arm, left + sz, top + arm * 2f, r, r, bgPaint)

        // Active arm highlights
        if (outY < -0.2f) canvas.drawRoundRect(left + arm, top, left + arm * 2f, top + arm * 1.08f, r, r, activeFill)
        if (outY > 0.2f) canvas.drawRoundRect(left + arm, top + arm * 1.92f, left + arm * 2f, top + sz, r, r, activeFill)
        if (outX < -0.2f) canvas.drawRoundRect(left, top + arm, left + arm * 1.08f, top + arm * 2f, r, r, activeFill)
        if (outX > 0.2f) canvas.drawRoundRect(left + arm * 1.92f, top + arm, left + sz, top + arm * 2f, r, r, activeFill)

        // Crisp outer cross outline
        canvas.drawRoundRect(left + arm, top, left + arm * 2f, top + sz, r, r, stroke)
        canvas.drawRoundRect(left, top + arm, left + sz, top + arm * 2f, r, r, stroke)
        // Center recess
        canvas.drawCircle(w * 0.5f, h * 0.5f, arm * 0.34f, centerPaint)

        // Subtle directional triangles
        val cx = w * 0.5f
        val cy = h * 0.5f
        val tri = arm * 0.24f
        fun drawTri(px: Float, py: Float, dx: Float, dy: Float) {
            val p = Path().apply {
                moveTo(px + dx * tri, py + dy * tri)
                lineTo(px - dx * tri * 0.7f - dy * tri * 0.85f, py - dy * tri * 0.7f + dx * tri * 0.85f)
                lineTo(px - dx * tri * 0.7f + dy * tri * 0.85f, py - dy * tri * 0.7f - dx * tri * 0.85f)
                close()
            }
            canvas.drawPath(p, arrowPaint)
        }
        drawTri(cx, top + arm * 0.48f, 0f, -1f)
        drawTri(cx, top + sz - arm * 0.48f, 0f, 1f)
        drawTri(left + arm * 0.48f, cy, -1f, 0f)
        drawTri(left + sz - arm * 0.48f, cy, 1f, 0f)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activePointerId = event.getPointerId(0)
                parent?.requestDisallowInterceptTouchEvent(true)
                updateFromPoint(event.x, event.y)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val idx = event.findPointerIndex(activePointerId)
                if (idx >= 0) updateFromPoint(event.getX(idx), event.getY(idx))
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                if (event.getPointerId(event.actionIndex) == activePointerId) reset()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                reset()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun updateFromPoint(px: Float, py: Float) {
        val cx = width * 0.5f
        val cy = height * 0.5f
        val radius = (min(cx, cy) * 0.88f).coerceAtLeast(1f)
        val dx = (px - cx) / radius
        val dy = (py - cy) / radius
        val mag = hypot(dx, dy)
        var nx = 0f
        var ny = 0f
        if (mag > 0.22f) {
            val ux = dx / mag
            val uy = dy / mag
            if (ux < -0.38f) nx = -1f else if (ux > 0.38f) nx = 1f
            if (uy < -0.38f) ny = -1f else if (uy > 0.38f) ny = 1f
        }
        if (nx != outX || ny != outY) {
            outX = nx
            outY = ny
            onAxisChanged(outX, outY)
            invalidate()
        }
    }

    fun reset() {
        activePointerId = MotionEvent.INVALID_POINTER_ID
        if (outX != 0f || outY != 0f) {
            outX = 0f
            outY = 0f
            onAxisChanged(0f, 0f)
            invalidate()
        }
    }
}

/**
 * Converts normalized (-1..1, -1..1) stick / D-pad axes into DH4PK's native 8-way
 * keyboard directional keys (VK_NUMPAD8/2/4/6 = North/South/West/East).
 * Uses a 0.25 deadzone and generous diagonal zone (cos 67.5° ≈ 0.383) so ship steering
 * and keyboard menu navigation feel crisp without accidental drift.
 */
class KeyboardDirectionDriver(
    private val sendKey: (vk: Int, down: Boolean) -> Unit
) {
    companion object {
        const val VK_NUMPAD8 = 0x68 // Up / North
        const val VK_NUMPAD2 = 0x62 // Down / South
        const val VK_NUMPAD4 = 0x64 // Left / West
        const val VK_NUMPAD6 = 0x66 // Right / East
        private const val DEADZONE = 0.30f
        private const val DIAG_THRESHOLD = 0.38f
    }

    private var upHeld = false
    private var downHeld = false
    private var leftHeld = false
    private var rightHeld = false

    fun update(ax: Float, ay: Float) {
        val mag = hypot(ax, ay)
        var wantUp = false
        var wantDown = false
        var wantLeft = false
        var wantRight = false

        if (mag >= DEADZONE) {
            val nx = ax / mag
            val ny = ay / mag
            if (ny < -DIAG_THRESHOLD) wantUp = true
            else if (ny > DIAG_THRESHOLD) wantDown = true
            if (nx < -DIAG_THRESHOLD) wantLeft = true
            else if (nx > DIAG_THRESHOLD) wantRight = true
        }

        // Release old keys before pressing opposite keys
        if (upHeld && !wantUp) { upHeld = false; sendKey(VK_NUMPAD8, false) }
        if (downHeld && !wantDown) { downHeld = false; sendKey(VK_NUMPAD2, false) }
        if (leftHeld && !wantLeft) { leftHeld = false; sendKey(VK_NUMPAD4, false) }
        if (rightHeld && !wantRight) { rightHeld = false; sendKey(VK_NUMPAD6, false) }

        if (!upHeld && wantUp) { upHeld = true; sendKey(VK_NUMPAD8, true) }
        if (!downHeld && wantDown) { downHeld = true; sendKey(VK_NUMPAD2, true) }
        if (!leftHeld && wantLeft) { leftHeld = true; sendKey(VK_NUMPAD4, true) }
        if (!rightHeld && wantRight) { rightHeld = true; sendKey(VK_NUMPAD6, true) }
    }

    fun releaseAll() {
        update(0f, 0f)
    }
}

/**
 * Helper for creating uniform nautical-styled touch buttons with reliable press/release capture
 * (never leaves a held button stuck when finger slides off or cancels).
 */
object MobilePadUi {

    fun makeBg(context: Context, fillColor: Int, strokeColor: Int, radiusDp: Float = 8f): GradientDrawable {
        val d = context.resources.displayMetrics.density
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusDp * d
            setColor(fillColor)
            setStroke((1.3f * d).toInt().coerceAtLeast(1), strokeColor)
        }
    }

    fun makePadButton(
        context: Context,
        label: String,
        bgColor: Int = 0xAA162436.toInt(),
        pressedColor: Int = 0xDDC89E44.toInt(),
        strokeColor: Int = 0xBBC8A85A.toInt(),
        textSizeSp: Float = 11f,
        minWidthDp: Int = 50,
        minHeightDp: Int = 32,
        padHDp: Int = 6,
        padVDp: Int = 4,
        onPressChange: ((Boolean) -> Unit)? = null,
        onClick: (() -> Unit)? = null
    ): TextView {
        val d = context.resources.displayMetrics.density
        val normalBg = makeBg(context, bgColor, strokeColor)
        val downBg = makeBg(context, pressedColor, 0xFFFFF0B8.toInt())

        return TextView(context).apply {
            text = label
            textSize = textSizeSp
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            maxLines = 1
            background = normalBg
            minWidth = (minWidthDp * d).toInt()
            minHeight = (minHeightDp * d).toInt()
            val padH = (padHDp * d).toInt()
            val padV = (padVDp * d).toInt()
            setPadding(padH, padV, padH, padV)

            if (onPressChange != null) {
                var held = false
                setOnTouchListener { v, ev ->
                    when (ev.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            v.parent?.requestDisallowInterceptTouchEvent(true)
                            if (!held) {
                                held = true
                                background = downBg
                                onPressChange(true)
                            }
                            true
                        }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                            if (held) {
                                held = false
                                background = normalBg
                                onPressChange(false)
                            }
                            true
                        }
                        else -> true
                    }
                }
            } else if (onClick != null) {
                setOnTouchListener { _, ev ->
                    when (ev.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            background = downBg
                            true
                        }
                        MotionEvent.ACTION_UP -> {
                            background = normalBg
                            onClick()
                            true
                        }
                        MotionEvent.ACTION_CANCEL -> {
                            background = normalBg
                            true
                        }
                        else -> true
                    }
                }
            }
        }
    }

    /**
     * Draws a crisp high-contrast golden pointer cursor directly on the SurfaceView canvas
     * when trackpad cursor, virtual stick, or Bluetooth controller is active.
     */
    fun drawVirtualCursor(canvas: Canvas, sx: Float, sy: Float, scale: Float, pressed: Boolean) {
        val sz = (14f * scale).coerceIn(14f, 34f)
        val path = Path().apply {
            moveTo(sx, sy)
            lineTo(sx, sy + sz * 1.15f)
            lineTo(sx + sz * 0.34f, sy + sz * 0.84f)
            lineTo(sx + sz * 0.62f, sy + sz * 1.28f)
            lineTo(sx + sz * 0.80f, sy + sz * 1.18f)
            lineTo(sx + sz * 0.52f, sy + sz * 0.74f)
            lineTo(sx + sz * 0.92f, sy + sz * 0.74f)
            close()
        }
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (pressed) 0xFFFFD54F.toInt() else 0xFFFFF8DC.toInt()
            style = Paint.Style.FILL
        }
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF101820.toInt()
            style = Paint.Style.STROKE
            strokeWidth = (2.2f * (sz / 18f)).coerceAtLeast(2f)
            strokeJoin = Paint.Join.ROUND
        }
        canvas.drawPath(path, fill)
        canvas.drawPath(path, stroke)
    }
}
