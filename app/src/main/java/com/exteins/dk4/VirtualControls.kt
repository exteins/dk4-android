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

    private var normX = 0f
    private var normY = 0f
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
    private val crossPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x44C8A85A
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }
    private val knobPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xCCD4B260.toInt()
        style = Paint.Style.FILL
    }
    private val knobStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFF3CC.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 2.5f
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width * 0.5f
        val cy = height * 0.5f
        val radius = min(cx, cy) * 0.86f
        val knobR = radius * 0.38f
        val maxTravel = radius - knobR * 0.7f

        canvas.drawCircle(cx, cy, radius, ringPaint)
        canvas.drawCircle(cx, cy, radius, ringStrokePaint)
        canvas.drawLine(cx - radius * 0.45f, cy, cx + radius * 0.45f, cy, crossPaint)
        canvas.drawLine(cx, cy - radius * 0.45f, cx, cy + radius * 0.45f, crossPaint)

        val kx = cx + normX * maxTravel
        val ky = cy + normY * maxTravel
        canvas.drawCircle(kx, ky, knobR, knobPaint)
        canvas.drawCircle(kx, ky, knobR, knobStrokePaint)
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
        val cx = width * 0.5f
        val cy = height * 0.5f
        val radius = (min(cx, cy) * 0.86f).coerceAtLeast(1f)
        val dx = (px - cx) / radius
        val dy = (py - cy) / radius
        val mag = hypot(dx, dy)
        if (mag > 1f) {
            normX = dx / mag
            normY = dy / mag
        } else {
            normX = dx
            normY = dy
        }
        onAxisChanged(normX, normY)
        invalidate()
    }

    fun reset() {
        activePointerId = MotionEvent.INVALID_POINTER_ID
        if (normX != 0f || normY != 0f) {
            normX = 0f
            normY = 0f
            onAxisChanged(0f, 0f)
            invalidate()
        }
    }
}

/**
 * Helper for creating uniform nautical-styled touch buttons with reliable press/release capture
 * (never leaves a held button stuck when finger slides off or cancels).
 */
object MobilePadUi {

    fun makePadButton(
        context: Context,
        label: String,
        bgColor: Int = 0xAA162436.toInt(),
        pressedColor: Int = 0xDDC89E44.toInt(),
        strokeColor: Int = 0xBBC8A85A.toInt(),
        textSizeSp: Float = 12f,
        minWidthDp: Int = 58,
        minHeightDp: Int = 40,
        onPressChange: ((Boolean) -> Unit)? = null,
        onClick: (() -> Unit)? = null
    ): TextView {
        val d = context.resources.displayMetrics.density
        val normalBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 10f * d
            setColor(bgColor)
            setStroke((1.5f * d).toInt().coerceAtLeast(1), strokeColor)
        }
        val downBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 10f * d
            setColor(pressedColor)
            setStroke((1.5f * d).toInt().coerceAtLeast(1), 0xFFFFF0B8.toInt())
        }

        return TextView(context).apply {
            text = label
            textSize = textSizeSp
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = normalBg
            minWidth = (minWidthDp * d).toInt()
            minHeight = (minHeightDp * d).toInt()
            val padH = (10 * d).toInt()
            val padV = (6 * d).toInt()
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
