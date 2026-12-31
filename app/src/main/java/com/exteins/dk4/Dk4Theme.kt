package com.exteins.dk4

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Unified 대항해시대4 PK In-Game Aesthetic Design System (v2.1.0).
 * Palette derived directly from DH4PK's authentic UI frames:
 *  - Antique dark bronze-obsidian window backdrop & brass double borders
 *  - Royal indigo-navy beveled menu bars & crimson-ruby active accents
 *  - High-contrast warm ivory & antique gold typography for effortless mobile readability
 */
object Dk4Theme {

    // Core Surfaces
    const val BG_WINDOW = 0xFF171310.toInt()
    const val BG_HEADER_TOP = 0xFF233158.toInt()
    const val BG_HEADER_BOT = 0xFF131B32.toInt()
    const val BG_FOOTER = 0xFF12100D.toInt()
    const val BG_CARD = 0xFF231E18.toInt()
    const val BG_CARD_ALT = 0xFF1D1915.toInt()
    const val BG_CARD_GOLD = 0xFF2D2416.toInt()
    const val BG_CARD_NAVY = 0xFF1A253A.toInt()
    const val BG_CARD_EMERALD = 0xFF162B22.toInt()
    const val BG_CARD_CRIMSON = 0xFF2E181D.toInt()
    const val BG_CARD_PURPLE = 0xFF241A33.toInt()
    const val BG_INPUT = 0xFF13100D.toInt()

    // Borders & Accents
    const val BORDER_BRASS = 0xFFC8A65C.toInt()
    const val BORDER_BRASS_DIM = 0xFF5D4F38.toInt()
    const val BORDER_GOLD_BRIGHT = 0xFFF0CE72.toInt()
    const val BORDER_NAVY = 0xFF5C82B8.toInt()
    const val BORDER_EMERALD = 0xFF4CA87B.toInt()
    const val BORDER_CRIMSON = 0xFFC45B63.toInt()
    const val BORDER_PURPLE = 0xFF8E6AC4.toInt()
    const val DIVIDER = 0x44C8A65C

    // Typography
    const val TEXT_PRIMARY = 0xFFF7F1E3.toInt()
    const val TEXT_GOLD = 0xFFF6D87E.toInt()
    const val TEXT_SECONDARY = 0xFFD4C9B4.toInt()
    const val TEXT_MUTED = 0xFF9C907B.toInt()
    const val TEXT_EMERALD = 0xFF7BE6A8.toInt()
    const val TEXT_SKY = 0xFF8CCCF8.toInt()
    const val TEXT_CORAL = 0xFFFF9880.toInt()
    const val TEXT_LAVENDER = 0xFFD2B4FF.toInt()

    enum class BtnStyle {
        PRIMARY,    // Royal Indigo-Navy with brass trim (classic DH4PK menu bar)
        GOLD,       // Illuminated Gold-Navy (highlighted / primary CTA)
        CONFIRM,    // Crimson-Ruby bevel (DH4PK "결정" button)
        EMERALD,    // Sail / Report / Apply positive action
        SECONDARY,  // Subtle antique bronze-slate button
        DANGER      // Destructive / Reset action
    }

    fun dp(ctx: Context, v: Int): Int = (v * ctx.resources.displayMetrics.density).toInt()
    fun dpF(ctx: Context, v: Float): Float = v * ctx.resources.displayMetrics.density

    fun cardBg(
        ctx: Context,
        fillColor: Int = BG_CARD,
        strokeColor: Int = BORDER_BRASS_DIM,
        radiusDp: Float = 7f,
        strokeDp: Float = 1f
    ): GradientDrawable = GradientDrawable().apply {
        setColor(fillColor)
        cornerRadius = dpF(ctx, radiusDp)
        setStroke(dpF(ctx, strokeDp).toInt().coerceAtLeast(1), strokeColor)
    }

    fun bevelDrawable(
        ctx: Context,
        topColor: Int,
        botColor: Int,
        strokeColor: Int,
        radiusDp: Float = 6f,
        strokeDp: Float = 1.2f
    ): GradientDrawable = GradientDrawable(
        GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(topColor, botColor)
    ).apply {
        cornerRadius = dpF(ctx, radiusDp)
        setStroke(dpF(ctx, strokeDp).toInt().coerceAtLeast(1), strokeColor)
    }

    fun makeCard(
        ctx: Context,
        fillColor: Int = BG_CARD,
        strokeColor: Int = BORDER_BRASS_DIM,
        padHDp: Int = 11,
        padVDp: Int = 9
    ): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        background = cardBg(ctx, fillColor, strokeColor)
        setPadding(dp(ctx, padHDp), dp(ctx, padVDp), dp(ctx, padHDp), dp(ctx, padVDp))
    }

    private data class BtnPalette(
        val nTop: Int,
        val nBot: Int,
        val pTop: Int,
        val pBot: Int,
        val stroke: Int,
        val textCol: Int
    )

    fun makeButton(
        ctx: Context,
        label: String,
        style: BtnStyle = BtnStyle.PRIMARY,
        textSizeSp: Float = 11.5f,
        padHDp: Int = 10,
        padVDp: Int = 7,
        onClick: () -> Unit = {}
    ): TextView {
        val (nTop, nBot, pTop, pBot, stroke, textCol) = when (style) {
            BtnStyle.PRIMARY -> BtnPalette(0xFF334475.toInt(), 0xFF1C2647.toInt(), 0xFF475E9C.toInt(), 0xFF283766.toInt(), 0xFFA6B4D6.toInt(), TEXT_PRIMARY)
            BtnStyle.GOLD -> BtnPalette(0xFF3E4D7C.toInt(), 0xFF222E54.toInt(), 0xFF5668A2.toInt(), 0xFF2E3F72.toInt(), BORDER_GOLD_BRIGHT, TEXT_GOLD)
            BtnStyle.CONFIRM -> BtnPalette(0xFF7B2A36.toInt(), 0xFF4B151E.toInt(), 0xFF9E3848.toInt(), 0xFF631C28.toInt(), 0xFFE08B78.toInt(), TEXT_PRIMARY)
            BtnStyle.EMERALD -> BtnPalette(0xFF22634B.toInt(), 0xFF143E2F.toInt(), 0xFF2E8262.toInt(), 0xFF1B523E.toInt(), 0xFF6ED2A4.toInt(), TEXT_PRIMARY)
            BtnStyle.SECONDARY -> BtnPalette(0xFF2C261E.toInt(), 0xFF1E1A14.toInt(), 0xFF3D3428.toInt(), 0xFF2A241B.toInt(), 0xFF7A6A4E.toInt(), TEXT_SECONDARY)
            BtnStyle.DANGER -> BtnPalette(0xFF5C2026.toInt(), 0xFF3A1217.toInt(), 0xFF7A2B33.toInt(), 0xFF4E1920.toInt(), BORDER_CRIMSON, TEXT_CORAL)
        }
        val normal = bevelDrawable(ctx, nTop, nBot, stroke, radiusDp = 6f, strokeDp = 1.2f)
        val pressed = bevelDrawable(ctx, pTop, pBot, BORDER_GOLD_BRIGHT, radiusDp = 6f, strokeDp = 1.4f)
        val states = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), pressed)
            addState(intArrayOf(), normal)
        }
        return TextView(ctx).apply {
            text = label
            textSize = textSizeSp
            setTypeface(null, Typeface.BOLD)
            setTextColor(textCol)
            gravity = Gravity.CENTER
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
            background = states
            setPadding(dp(ctx, padHDp), dp(ctx, padVDp), dp(ctx, padHDp), dp(ctx, padVDp))
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }
    }

    fun styleTabButton(ctx: Context, btn: TextView, active: Boolean) {
        if (active) {
            btn.background = bevelDrawable(
                ctx, 0xFF364B82.toInt(), 0xFF1F2D54.toInt(), BORDER_GOLD_BRIGHT, radiusDp = 6f, strokeDp = 1.6f
            )
            btn.setTextColor(TEXT_GOLD)
        } else {
            btn.background = bevelDrawable(
                ctx, 0xFF23293E.toInt(), 0xFF171C2B.toInt(), BORDER_BRASS_DIM, radiusDp = 6f, strokeDp = 1f
            )
            btn.setTextColor(0xFFB4BED2.toInt())
        }
    }

    fun makeTabButton(ctx: Context, label: String, onClick: () -> Unit): TextView = TextView(ctx).apply {
        text = label
        textSize = 11.5f
        setTypeface(null, Typeface.BOLD)
        gravity = Gravity.CENTER
        isSingleLine = true
        ellipsize = TextUtils.TruncateAt.END
        setPadding(dp(ctx, 6), dp(ctx, 8), dp(ctx, 6), dp(ctx, 8))
        isClickable = true
        isFocusable = true
        styleTabButton(ctx, this, false)
        setOnClickListener { onClick() }
    }

    fun styleChip(ctx: Context, chip: TextView, active: Boolean) {
        if (active) {
            chip.background = bevelDrawable(
                ctx, 0xFF6B2632.toInt(), 0xFF42151E.toInt(), BORDER_GOLD_BRIGHT, radiusDp = 14f, strokeDp = 1.3f
            )
            chip.setTextColor(TEXT_GOLD)
        } else {
            chip.background = bevelDrawable(
                ctx, 0xFF26221C.toInt(), 0xFF1B1813.toInt(), BORDER_BRASS_DIM, radiusDp = 14f, strokeDp = 1f
            )
            chip.setTextColor(TEXT_SECONDARY)
        }
    }

    fun makeChip(ctx: Context, label: String, active: Boolean = false, onClick: () -> Unit): TextView =
        TextView(ctx).apply {
            text = label
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            isSingleLine = true
            setPadding(dp(ctx, 10), dp(ctx, 5), dp(ctx, 10), dp(ctx, 5))
            isClickable = true
            isFocusable = true
            styleChip(ctx, this, active)
            setOnClickListener { onClick() }
        }

    fun makeSectionHeader(ctx: Context, title: String, topMarginDp: Int = 8): LinearLayout =
        LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(ctx, 2), dp(ctx, topMarginDp), dp(ctx, 2), dp(ctx, 5))
            addView(TextView(ctx).apply {
                text = title
                textSize = 12f
                setTypeface(null, Typeface.BOLD)
                setTextColor(TEXT_GOLD)
            })
            addView(View(ctx).apply {
                setBackgroundColor(DIVIDER)
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(ctx, 1).coerceAtLeast(1)).apply {
                topMargin = dp(ctx, 3)
            })
        }

    fun makeTitleText(ctx: Context, text: String, color: Int = TEXT_PRIMARY, sizeSp: Float = 13f): TextView =
        TextView(ctx).apply {
            this.text = text
            textSize = sizeSp
            setTypeface(null, Typeface.BOLD)
            setTextColor(color)
        }

    fun makeBodyText(ctx: Context, text: String, color: Int = TEXT_SECONDARY, sizeSp: Float = 11.5f): TextView =
        TextView(ctx).apply {
            this.text = text
            textSize = sizeSp
            setTextColor(color)
            setLineSpacing(dpF(ctx, 2.5f), 1.0f)
        }

    fun makeBadge(ctx: Context, text: String, bgColor: Int, textColor: Int, strokeColor: Int = bgColor): TextView =
        TextView(ctx).apply {
            this.text = text
            textSize = 10f
            setTypeface(null, Typeface.BOLD)
            setTextColor(textColor)
            background = cardBg(ctx, bgColor, strokeColor, radiusDp = 4f, strokeDp = 1f)
            setPadding(dp(ctx, 6), dp(ctx, 2), dp(ctx, 6), dp(ctx, 2))
        }

    fun makeSearchInput(ctx: Context, hintText: String): EditText = EditText(ctx).apply {
        hint = hintText
        textSize = 12.5f
        isSingleLine = true
        setTextColor(TEXT_PRIMARY)
        setHintTextColor(TEXT_MUTED)
        background = cardBg(ctx, BG_INPUT, BORDER_BRASS_DIM, radiusDp = 6f, strokeDp = 1f)
        setPadding(dp(ctx, 10), dp(ctx, 7), dp(ctx, 10), dp(ctx, 7))
    }

    /**
     * Clean, spacious, high-readability toggle row with explicit ON/OFF brass pill.
     * Much clearer and easier to tap on mobile than stock Android CheckBox.
     */
    fun makeToggleRow(
        ctx: Context,
        title: String,
        subtitle: String,
        initialChecked: Boolean,
        onToggle: (Boolean) -> Unit
    ): LinearLayout {
        var checked = initialChecked
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            setPadding(dp(ctx, 11), dp(ctx, 8), dp(ctx, 10), dp(ctx, 8))
        }

        val textCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val titleTv = makeTitleText(ctx, title, TEXT_PRIMARY, 12.5f)
        textCol.addView(titleTv)
        if (subtitle.isNotEmpty()) {
            textCol.addView(makeBodyText(ctx, subtitle, TEXT_MUTED, 10.5f).apply {
                setPadding(0, dp(ctx, 2), 0, 0)
            })
        }
        row.addView(textCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            rightMargin = dp(ctx, 10)
        })

        val pill = TextView(ctx).apply {
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            minWidth = dp(ctx, 48)
            setPadding(dp(ctx, 9), dp(ctx, 5), dp(ctx, 9), dp(ctx, 5))
        }
        row.addView(pill)

        fun applyVisual() {
            if (checked) {
                row.background = cardBg(ctx, BG_CARD_NAVY, BORDER_NAVY, radiusDp = 7f, strokeDp = 1f)
                pill.text = "ON"
                pill.setTextColor(TEXT_GOLD)
                pill.background = bevelDrawable(ctx, 0xFF246950.toInt(), 0xFF154231.toInt(), 0xFF74DBA8.toInt(), radiusDp = 12f, strokeDp = 1.2f)
            } else {
                row.background = cardBg(ctx, BG_CARD_ALT, BORDER_BRASS_DIM, radiusDp = 7f, strokeDp = 1f)
                pill.text = "OFF"
                pill.setTextColor(TEXT_MUTED)
                pill.background = cardBg(ctx, 0xFF1A1714.toInt(), 0xFF4A4032.toInt(), radiusDp = 12f, strokeDp = 1f)
            }
        }
        applyVisual()

        row.setOnClickListener {
            checked = !checked
            applyVisual()
            onToggle(checked)
        }
        return row
    }

    data class DialogFooterBtn(
        val label: String,
        val style: BtnStyle = BtnStyle.SECONDARY,
        val dismissAfter: Boolean = true,
        val onClick: () -> Unit = {}
    )

    data class DialogHandle(
        val dialog: AlertDialog,
        val scrollView: ScrollView,
        val body: LinearLayout,
        val subtitleView: TextView
    )

    /**
     * Builds and shows an authentic DH4PK antique-brass framed dialog with:
     *  - Custom indigo-navy header with gold title, optional subtitle, and ✕ close pill
     *  - Single full-height smooth outer ScrollView (never clips on landscape phones)
     *  - Custom bottom action bar (no stock white Android AlertDialog chrome)
     *  - Wide responsive width (~92% of screen width, capped at 660dp)
     */
    fun showDialog(
        activity: Activity,
        title: String,
        subtitle: String = "",
        cancelable: Boolean = true,
        useMaxHeight: Boolean = true,
        footerButtons: List<DialogFooterBtn> = listOf(DialogFooterBtn("닫기", BtnStyle.PRIMARY, dismissAfter = true)),
        onDismiss: () -> Unit = {},
        buildBody: (body: LinearLayout, scroll: ScrollView, subtitleView: TextView, dismiss: () -> Unit) -> Unit
    ): DialogHandle {
        var dlg: AlertDialog? = null
        var dismissedNotified = false
        fun notifyDismissOnce() {
            if (!dismissedNotified) {
                dismissedNotified = true
                onDismiss()
            }
        }

        // Outer Antique Brass Frame
        val frame = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg(activity, BG_WINDOW, BORDER_BRASS, radiusDp = 10f, strokeDp = 2f)
        }

        // Header Bar
        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(BG_HEADER_TOP, BG_HEADER_BOT)
            ).apply {
                cornerRadii = floatArrayOf(
                    dpF(activity, 8f), dpF(activity, 8f),
                    dpF(activity, 8f), dpF(activity, 8f),
                    0f, 0f, 0f, 0f
                )
            }
            setPadding(dp(activity, 13), dp(activity, 9), dp(activity, 10), dp(activity, 9))
        }
        val titleCol = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        titleCol.addView(TextView(activity).apply {
            text = title
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(TEXT_GOLD)
        })
        val subtitleView = TextView(activity).apply {
            text = subtitle
            textSize = 11f
            setTextColor(0xFFC9D6EB.toInt())
            visibility = if (subtitle.isNotEmpty()) View.VISIBLE else View.GONE
            setPadding(0, dp(activity, 2), 0, 0)
        }
        titleCol.addView(subtitleView)
        header.addView(titleCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            rightMargin = dp(activity, 8)
        })
        if (cancelable) {
            val closeBtn = makeButton(activity, "✕", BtnStyle.SECONDARY, textSizeSp = 12f, padHDp = 9, padVDp = 4) {
                dlg?.dismiss()
            }
            header.addView(closeBtn)
        }
        frame.addView(header)

        // Brass rule under header
        frame.addView(View(activity).apply {
            setBackgroundColor(BORDER_BRASS)
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(activity, 1).coerceAtLeast(1)))

        // Single Outer ScrollView (pinned header & footer, full smooth scroll across landscape & portrait)
        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(activity, 12), dp(activity, 8), dp(activity, 12), dp(activity, 12))
        }
        val scrollView = ScrollView(activity).apply {
            isScrollbarFadingEnabled = false
            isFillViewport = false
            addView(body)
        }
        frame.addView(
            scrollView,
            if (useMaxHeight) {
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            } else {
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
        )

        // Footer Bar
        if (footerButtons.isNotEmpty()) {
            frame.addView(View(activity).apply {
                setBackgroundColor(DIVIDER)
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(activity, 1).coerceAtLeast(1)))

            val footer = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
                background = GradientDrawable().apply {
                    setColor(BG_FOOTER)
                    cornerRadii = floatArrayOf(
                        0f, 0f, 0f, 0f,
                        dpF(activity, 8f), dpF(activity, 8f),
                        dpF(activity, 8f), dpF(activity, 8f)
                    )
                }
                setPadding(dp(activity, 10), dp(activity, 7), dp(activity, 10), dp(activity, 7))
            }
            footerButtons.forEachIndexed { idx, fb ->
                val btn = makeButton(activity, fb.label, fb.style, textSizeSp = 11.5f, padHDp = 12, padVDp = 7) {
                    if (fb.dismissAfter) dlg?.dismiss()
                    fb.onClick()
                }
                footer.addView(btn, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (idx > 0) leftMargin = dp(activity, 6)
                })
            }
            frame.addView(footer)
        }

        buildBody(body, scrollView, subtitleView) { dlg?.dismiss() }

        val dialog = AlertDialog.Builder(activity)
            .setView(frame)
            .setCancelable(cancelable)
            .create()
        dlg = dialog
        dialog.setOnDismissListener { notifyDismissOnce() }
        dialog.setOnCancelListener { notifyDismissOnce() }
        dialog.show()

        // Strip stock Android dialog background and size responsively for landscape & portrait
        dialog.window?.let { win ->
            win.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            val dm = activity.resources.displayMetrics
            val maxW = minOf((dm.widthPixels * 0.93f).toInt(), dp(activity, 680))
            val maxH = (dm.heightPixels * 0.92f).toInt()
            if (useMaxHeight) {
                win.setLayout(maxW, maxH)
            } else {
                win.setLayout(maxW, WindowManager.LayoutParams.WRAP_CONTENT)
                frame.post {
                    if (frame.height > maxH) {
                        win.setLayout(maxW, maxH)
                    }
                }
            }
        }
        return DialogHandle(dialog, scrollView, body, subtitleView)
    }
}
