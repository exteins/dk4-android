package com.exteins.dk4

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.NumberFormat
import java.util.Locale

/**
 * Phase 4 Complete Remaster Hub (🏆 일지 · 도전과제 · 모드 · 샌드박스):
 *  Tab 0: 🏆 도전과제 (40종 트로피 진열장)
 *  Tab 1: 📈 항해 일지 (실시간 소지금 추이 Canvas 그래프 · 7인 주인공 기록 · 연대기)
 *  Tab 2: ⚓ 모드·개선 (수에즈·파나마 운하 조건부 개통 · 선수상 탈착 · 올스타 영입 · HD/OST 팩 관리)
 *  Tab 3: 🌟 샌드박스 (신대항해 커스텀 스타트 · 자금/함선/훈련 모디파이어)
 */
object Phase4Dialogs {

    private fun fmtNum(n: Long): String =
        NumberFormat.getNumberInstance(Locale.US).format(n)

    /** Lightweight Canvas Line Chart rendering treasury growth over the voyage. */
    private class GoldChartView(
        context: Context,
        private val points: List<ChronicleEngine.GoldPoint>
    ) : View(context) {
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF102235.toInt() }
        private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x3378B4DC
            strokeWidth = 1f
        }
        private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFD860.toInt()
            strokeWidth = 4f
            style = Paint.Style.STROKE
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x38FFD860
            style = Paint.Style.FILL
        }
        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF6CF0D8.toInt() }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFCDE6FF.toInt()
            textSize = 24f
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            canvas.drawRect(0f, 0f, w, h, bgPaint)

            val padL = 18f
            val padR = 18f
            val padT = 30f
            val padB = 30f
            val plotW = (w - padL - padR).coerceAtLeast(10f)
            val plotH = (h - padT - padB).coerceAtLeast(10f)

            for (i in 0..3) {
                val y = padT + plotH * i / 3f
                canvas.drawLine(padL, y, w - padR, y, gridPaint)
            }

            if (points.size < 2) {
                textPaint.textAlign = Paint.Align.CENTER
                canvas.drawText("항구에 입항해 항해를 진행하면 소지금 그래프가 기록됩니다", w / 2f, h / 2f + 6f, textPaint)
                return
            }

            val maxG = points.maxOf { it.gold }.coerceAtLeast(10_000L)
            val minG = points.minOf { it.gold }.coerceAtMost(maxG - 1L)
            val span = (maxG - minG).coerceAtLeast(1L).toFloat()

            val linePath = Path()
            val fillPath = Path()
            points.forEachIndexed { idx, pt ->
                val x = padL + (plotW * idx) / (points.size - 1).toFloat()
                val y = padT + plotH - ((pt.gold - minG).toFloat() / span) * plotH
                if (idx == 0) {
                    linePath.moveTo(x, y)
                    fillPath.moveTo(x, padT + plotH)
                    fillPath.lineTo(x, y)
                } else {
                    linePath.lineTo(x, y)
                    fillPath.lineTo(x, y)
                }
            }
            fillPath.lineTo(padL + plotW, padT + plotH)
            fillPath.close()

            canvas.drawPath(fillPath, fillPaint)
            canvas.drawPath(linePath, linePaint)

            points.forEachIndexed { idx, pt ->
                val x = padL + (plotW * idx) / (points.size - 1).toFloat()
                val y = padT + plotH - ((pt.gold - minG).toFloat() / span) * plotH
                canvas.drawCircle(x, y, 5f, dotPaint)
            }

            textPaint.textAlign = Paint.Align.LEFT
            canvas.drawText("최고 ${fmtNum(maxG)}G", padL, 22f, textPaint)
            textPaint.textAlign = Paint.Align.RIGHT
            canvas.drawText("최근 ${fmtNum(points.last().gold)}G", w - padR, 22f, textPaint)
            textPaint.textAlign = Paint.Align.LEFT
            canvas.drawText(points.first().label, padL, h - 8f, textPaint)
            textPaint.textAlign = Paint.Align.RIGHT
            canvas.drawText(points.last().label, w - padR, h - 8f, textPaint)
        }
    }

    fun showChronicleAndModsDialog(
        activity: Activity,
        config: RemasterConfig,
        chronicle: ChronicleEngine,
        discoveryEngine: DiscoveryEngine,
        onConfigChanged: () -> Unit,
        onImportHdPack: () -> Unit,
        onClearHdPack: () -> Unit,
        onRestartForCanal: () -> Unit,
        onDismiss: () -> Unit
    ) {
        val d = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()

        var dialog: AlertDialog? = null
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(6), dp(10), dp(12))
        }

        // Top Navy Header
        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF142A40.toInt())
            setPadding(dp(10), dp(7), dp(10), dp(7))
            addView(TextView(activity).apply {
                text = "🏆 항해 일지 · 도전과제 (${chronicle.unlockedCount()}/${chronicle.totalAchievements()}) · 모드"
                textSize = 12.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(0xFFFFDF7A.toInt())
            })
            addView(TextView(activity).apply {
                val canalStr = if (config.isCanalActive()) "운하 ON" else "원작 해로"
                val diffStr = RemasterConfig.difficultyLabel(config.difficultyMode)
                text = "최고 자금 ${fmtNum(chronicle.peakGold)}G · 대발견물 ${discoveryEngine.discoveredCount()}/${discoveryEngine.totalCount()} · $canalStr · $diffStr"
                textSize = 10.5f
                setTextColor(0xFFCDE6FF.toInt())
                setPadding(0, dp(2), 0, 0)
            })
        }
        root.addView(header, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(5) })

        // 4 Main Tabs
        val tabBar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val tabBtns = arrayOf(
            Button(activity).apply { text = "🏆 도전과제"; isAllCaps = false; textSize = 10.5f; minHeight = dp(32); minimumHeight = dp(32) },
            Button(activity).apply { text = "📈 항해일지"; isAllCaps = false; textSize = 10.5f; minHeight = dp(32); minimumHeight = dp(32) },
            Button(activity).apply { text = "⚓ 모드·개선"; isAllCaps = false; textSize = 10.5f; minHeight = dp(32); minimumHeight = dp(32) },
            Button(activity).apply { text = "🌟 샌드박스"; isAllCaps = false; textSize = 10.5f; minHeight = dp(32); minimumHeight = dp(32) }
        )
        tabBtns.forEachIndexed { idx, btn ->
            tabBar.addView(btn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (idx < 3) rightMargin = dp(2)
            })
        }
        root.addView(tabBar, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(4) })

        val subStrip = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val subScroll = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            addView(subStrip)
        }
        root.addView(subScroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(4) })

        val contentBox = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(2), dp(2), dp(2), dp(14))
        }
        root.addView(contentBox, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        val outerScroll = ScrollView(activity).apply {
            isScrollbarFadingEnabled = false
            addView(root)
        }

        var activeTab = 0
        var achCatFilter = -1

        fun makeChip(label: String, selected: Boolean, onClick: () -> Unit): TextView = TextView(activity).apply {
            text = label
            textSize = 10.5f
            setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
            setTextColor(if (selected) 0xFFFFFFFF.toInt() else 0xFF2B3E50.toInt())
            setBackgroundColor(if (selected) 0xFF1F5A8A.toInt() else 0xFFE4ECF2.toInt())
            setPadding(dp(8), dp(4), dp(8), dp(4))
            isClickable = true
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { rightMargin = dp(4) }
        }

        fun addSection(title: String) {
            contentBox.addView(TextView(activity).apply {
                text = title
                textSize = 12f
                setTypeface(null, Typeface.BOLD)
                setTextColor(0xFF143C5E.toInt())
                setPadding(dp(2), dp(6), dp(2), dp(3))
            })
        }

        fun makeCard(bgColor: Int): LinearLayout = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bgColor)
            setPadding(dp(9), dp(7), dp(9), dp(7))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(5) }
        }

        lateinit var renderTab: () -> Unit

        renderTab = {
            tabBtns.forEachIndexed { idx, b -> b.alpha = if (idx == activeTab) 1.0f else 0.62f }
            subStrip.removeAllViews()
            contentBox.removeAllViews()

            when (activeTab) {
                0 -> {
                    // Tab 0: 🏆 40종 도전과제 트로피
                    subStrip.addView(makeChip("전체 (${chronicle.unlockedCount()}/40)", achCatFilter == -1) {
                        achCatFilter = -1; renderTab()
                    })
                    ChronicleEngine.CATEGORY_NAMES.forEachIndexed { idx, name ->
                        subStrip.addView(makeChip(name, achCatFilter == idx) {
                            achCatFilter = idx; renderTab()
                        })
                    }

                    val list = ChronicleEngine.ACHIEVEMENTS
                        .filter { achCatFilter == -1 || it.cat == achCatFilter }
                        .sortedByDescending { chronicle.isUnlocked(it.id) }

                    for (ach in list) {
                        val done = chronicle.isUnlocked(ach.id)
                        val card = makeCard(if (done) 0xFFEAF7EE.toInt() else 0xFFF4F4F4.toInt())
                        card.addView(TextView(activity).apply {
                            val badge = if (done) "✅ 달성" else "🔒 미달성"
                            text = "${ach.icon} ${ach.title}   [$badge]"
                            textSize = 12f
                            setTypeface(null, Typeface.BOLD)
                            setTextColor(if (done) 0xFF1A5A32.toInt() else 0xFF555555.toInt())
                        })
                        card.addView(TextView(activity).apply {
                            text = ach.desc
                            textSize = 10.5f
                            setTextColor(if (done) 0xFF2B4A38.toInt() else 0xFF777777.toInt())
                            setPadding(0, dp(2), 0, 0)
                        })
                        contentBox.addView(card)
                    }
                }

                1 -> {
                    // Tab 1: 📈 항해 일지 & 소지금 추이 그래프
                    addSection("📈 소지금 성장 추이 그래프")
                    contentBox.addView(
                        GoldChartView(activity, chronicle.getGoldHistory()),
                        LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(135)).apply {
                            bottomMargin = dp(6)
                        }
                    )

                    addSection("🧭 누적 항해 통계")
                    val statCard = makeCard(0xFFEEF5FC.toInt())
                    val protagList = ChronicleEngine.PROTAG_NAMES.mapIndexed { i, nm ->
                        if ((chronicle.protagsMask and (1 shl i)) != 0) "★$nm" else "·$nm"
                    }.joinToString(" ")
                    statCard.addView(TextView(activity).apply {
                        text = "• 최고 소지금: ${fmtNum(chronicle.peakGold)}G\n" +
                            "• 최다 발견 도시: ${chronicle.maxDiscCities}곳 · 점유 도시: ${chronicle.maxShareCities}곳\n" +
                            "• 개척 해역: ${chronicle.maxSeasCount}/7 · 패자의 증표: ${chronicle.maxProofs}/7\n" +
                            "• 확장 대발견물: ${discoveryEngine.discoveredCount()}/${discoveryEngine.totalCount()} (보고 누적 ${fmtNum(discoveryEngine.totalGoldEarned)}G)\n" +
                            "• 해전 기록: 출격 ${chronicle.battlesEntered}회 / 생환 ${chronicle.battlesSurvived}회\n" +
                            "• 항구 입항: ${chronicle.portsVisited}회 · 최대 본대 ${chronicle.maxShips}척 · 지방함대 ${chronicle.maxRegFleets}개\n" +
                            "• 7인 주인공 기록: $protagList"
                        textSize = 11f
                        setTextColor(0xFF1F364D.toInt())
                        setLineSpacing(dp(2).toFloat(), 1.0f)
                    })
                    contentBox.addView(statCard)

                    addSection("📜 최근 항해 연대기")
                    val logs = chronicle.getChronicleLog()
                    if (logs.isEmpty()) {
                        contentBox.addView(TextView(activity).apply {
                            text = "아직 기록된 항해 일지가 없습니다. 항구를 출입항하면 자동 기록됩니다."
                            textSize = 11f
                            setTextColor(0xFF666666.toInt())
                            setPadding(dp(4), dp(8), dp(4), dp(8))
                        })
                    } else {
                        val logCard = makeCard(0xFFFFFBF0.toInt())
                        val sb = StringBuilder()
                        logs.take(20).forEachIndexed { idx, e ->
                            if (idx > 0) sb.append("\n")
                            sb.append("[").append(e.time).append("] ").append(e.text)
                        }
                        logCard.addView(TextView(activity).apply {
                            text = sb.toString()
                            textSize = 10.5f
                            setTextColor(0xFF3E3424.toInt())
                            setLineSpacing(dp(2).toFloat(), 1.0f)
                        })
                        contentBox.addView(logCard)
                    }
                }

                2 -> {
                    // Tab 2: ⚓ 운하 · 선수상 탈착 · 올스타 · 외부 HD/OST 팩
                    // 2a) Canal Mode
                    addSection("🏗 수에즈 · 파나마 운하 모드")
                    val hasCanal = NativeBridge.nativeHasCanalMap()
                    val canalCard = makeCard(if (config.isCanalActive()) 0xFFEAF7EE.toInt() else 0xFFF3F6FA.toInt())
                    canalCard.addView(TextView(activity).apply {
                        val fileState = if (hasCanal) "World_Canal.dat 감지됨 ✅" else "World_Canal.dat 없음 (게임 폴더에 복사 필요)"
                        val modeLabel = RemasterConfig.canalModeLabel(config.canalMode)
                        val activeLabel = if (config.isCanalActive()) "현재 상태: 운하 개통 활성" else "현재 상태: 원작 해로"
                        text = "$fileState\n설정: $modeLabel  |  $activeLabel"
                        textSize = 11f
                        setTextColor(0xFF223648.toInt())
                    })
                    if (hasCanal && config.canalMode == RemasterConfig.CANAL_CONDITIONAL && !config.canalUnlockedByGold) {
                        canalCard.addView(Button(activity).apply {
                            text = "🏗 운하 개통 공사 기부 (500,000G 지급 → 즉시 개통)"
                            isAllCaps = false; textSize = 11f
                            setOnClickListener {
                                val ok = NativeBridge.nativeUnlockConditionalCanal(500_000)
                                if (ok) {
                                    config.canalUnlockedByGold = true
                                    config.save()
                                    chronicle.addLog("🏗 500,000G 기부로 수에즈·파나마 운하 개통!")
                                    chronicle.save()
                                    onConfigChanged()
                                    Toast.makeText(activity, "🏗 운하 개통 완료! 항구 저장 후 재시작하면 운하 지도가 적용됩니다.", Toast.LENGTH_LONG).show()
                                    renderTab()
                                } else {
                                    Toast.makeText(activity, "소지금이 500,000G 이상 필요합니다.", Toast.LENGTH_SHORT).show()
                                }
                            }
                        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4) })
                    }
                    if (hasCanal) {
                        canalCard.addView(Button(activity).apply {
                            text = "🔄 운하/원작 해로 지도 즉시 반영 (자동저장 후 재로드)"
                            isAllCaps = false; textSize = 10.5f
                            setOnClickListener {
                                dialog?.dismiss()
                                onRestartForCanal()
                            }
                        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(3) })
                    }
                    contentBox.addView(canalCard)

                    // 2b) Figurehead Detach (선수상 탈착)
                    addSection("🗿 본대 함선 선수상 탈착 (원작 영구 고정 해소)")
                    val figCard = makeCard(0xFFFFF8EA.toInt())
                    if (!config.figureheadSwapEnabled) {
                        figCard.addView(TextView(activity).apply {
                            text = "현재 [선수상 탈착 허용]이 OFF입니다. (🎛 리마스터 설정 → ⚓ 모드·밸런스에서 ON 가능)"
                            textSize = 11f
                            setTextColor(0xFF666666.toInt())
                        })
                    } else {
                        val cmdObj = try { JSONObject(NativeBridge.nativeGetFleetCommandJson()) } catch (_: Exception) { JSONObject() }
                        val fleets = cmdObj.optJSONArray("fleets") ?: JSONArray()
                        val mainFleet = (0 until fleets.length()).mapNotNull { fleets.optJSONObject(it) }
                            .firstOrNull { it.optBoolean("isMain", false) }
                        val ships = mainFleet?.optJSONArray("ships") ?: JSONArray()
                        var mountedCount = 0
                        for (i in 0 until ships.length()) {
                            val sh = ships.optJSONObject(i) ?: continue
                            val slot = sh.optInt("slot", i)
                            val sName = sh.optString("name", "함선")
                            val figId = sh.optInt("figId", -1)
                            val figName = sh.optString("figName", "")
                            if (figId >= 0) {
                                mountedCount++
                                val row = LinearLayout(activity).apply {
                                    orientation = LinearLayout.HORIZONTAL
                                    gravity = Gravity.CENTER_VERTICAL
                                }
                                row.addView(TextView(activity).apply {
                                    text = "🚢 $sName — 🗿 ${figName.ifEmpty { "선수상 #$figId" }}"
                                    textSize = 11f
                                    setTextColor(0xFF2B3E50.toInt())
                                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                                row.addView(Button(activity).apply {
                                    text = "탈착 회수"
                                    isAllCaps = false; textSize = 10f; minHeight = dp(28); minimumHeight = dp(28)
                                    setOnClickListener {
                                        if (NativeBridge.nativeDetachFigurehead(slot)) {
                                            Toast.makeText(activity, "🗿 $figName 선수상을 인벤토리로 회수했습니다!", Toast.LENGTH_SHORT).show()
                                            renderTab()
                                        } else {
                                            Toast.makeText(activity, "선수상 탈착 실패", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                })
                                figCard.addView(row)
                            }
                        }
                        if (mountedCount == 0) {
                            figCard.addView(TextView(activity).apply {
                                text = "현재 본대 함선에 장착된 선수상이 없습니다. 선수상을 장착한 함선을 교체하기 전에 여기서 안전하게 회수할 수 있습니다!"
                                textSize = 11f
                                setTextColor(0xFF556677.toInt())
                            })
                        }
                    }
                    contentBox.addView(figCard)

                    // 2c) All-Stars Companion Recruitment
                    addSection("🌟 올스타 동료 영입 (주인공 제한 해제)")
                    val starCard = makeCard(0xFFF3F0FF.toInt())
                    if (!config.allStarsModeEnabled) {
                        starCard.addView(TextView(activity).apply {
                            text = "현재 [올스타 동료 모드]가 OFF입니다.\n🎛 리마스터 설정 → ⚓ 모드·밸런스에서 켜면 주인공 제한 없이 타 주인공 고유 동료까지 영입할 수 있습니다."
                            textSize = 11f
                            setTextColor(0xFF555566.toInt())
                        })
                    } else {
                        val guideObj = try { JSONObject(NativeBridge.nativeGetScenarioGuideJson()) } catch (_: Exception) { JSONObject() }
                        val playerForce = guideObj.optInt("playerForceId", -1)
                        val matesArr = guideObj.optJSONArray("mates") ?: JSONArray()
                        var shown = 0
                        for (i in 0 until matesArr.length()) {
                            val m = matesArr.optJSONObject(i) ?: continue
                            val id = m.optInt("id", -1)
                            val name = m.optString("name", "")
                            val fid = m.optInt("force", -1)
                            if (id !in 7..38 || name.isEmpty() || fid == playerForce) continue
                            shown++
                            val row = LinearLayout(activity).apply {
                                orientation = LinearLayout.HORIZONTAL
                                gravity = Gravity.CENTER_VERTICAL
                            }
                            row.addView(TextView(activity).apply {
                                text = "⚓ $name"
                                textSize = 11f
                                setTextColor(0xFF2B2B45.toInt())
                            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                            row.addView(Button(activity).apply {
                                text = "🤝 영입"
                                isAllCaps = false; textSize = 10f; minHeight = dp(28); minimumHeight = dp(28)
                                setOnClickListener {
                                    if (NativeBridge.nativeRecruitAllStarMate(id)) {
                                        chronicle.addLog("🌟 올스타 영입: $name 합류")
                                        chronicle.save()
                                        Toast.makeText(activity, "🌟 $name 항해사가 함대에 합류했습니다! (선원편성에서 배치 가능)", Toast.LENGTH_LONG).show()
                                        renderTab()
                                    }
                                }
                            })
                            starCard.addView(row)
                        }
                        if (shown == 0) {
                            starCard.addView(TextView(activity).apply {
                                text = "영입 가능한 모든 항해사가 이미 합류했습니다!"
                                textSize = 11f
                            })
                        }
                    }
                    contentBox.addView(starCard)

                    // 2d) External HD Portrait / CG / Custom OST Pack
                    addSection("🎨 외부 HD 초상화 · CG · 커스텀 OST 팩")
                    val hdDir = File(activity.filesDir, "hd_pack")
                    val hdFiles = if (hdDir.isDirectory) hdDir.walkTopDown().filter { it.isFile }.count() else 0
                    val hdCard = makeCard(0xFFEEF6F4.toInt())
                    hdCard.addView(TextView(activity).apply {
                        text = "적용 상태: ${if (config.hdAssetPackEnabled) "ON" else "OFF"}  |  설치된 오버라이드 파일: ${hdFiles}개\n" +
                            "지원 파일: Chara*.DK4, bustup.dk4, EventBG*.dk4, bgm/*.mp3 등 (원본 파일을 건드리지 않고 우선 로드)"
                        textSize = 10.5f
                        setTextColor(0xFF22423A.toInt())
                    })
                    val hdBtnRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                    hdBtnRow.addView(Button(activity).apply {
                        text = "📥 HD/OST 팩 ZIP 가져오기"
                        isAllCaps = false; textSize = 10.5f
                        setOnClickListener {
                            dialog?.dismiss()
                            onImportHdPack()
                        }
                    }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(4) })
                    hdBtnRow.addView(Button(activity).apply {
                        text = "🗑 팩 초기화"
                        isAllCaps = false; textSize = 10.5f
                        isEnabled = hdFiles > 0
                        setOnClickListener {
                            onClearHdPack()
                            renderTab()
                        }
                    })
                    hdCard.addView(hdBtnRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4) })
                    contentBox.addView(hdCard)
                }

                else -> {
                    // Tab 3: 🌟 신대항해 샌드박스 (Custom Start & Modifiers)
                    addSection("🌟 신대항해 커스텀 스타트 · 샌드박스")
                    val sbCard = makeCard(0xFFFFF7E6.toInt())
                    if (!config.sandboxToolsEnabled) {
                        sbCard.addView(TextView(activity).apply {
                            text = "현재 [샌드박스 커스텀 도구]가 OFF 상태입니다.\n\n원작 밸런스를 해치지 않도록 기본적으로 잠겨 있으며, 새 회차 커스텀 스타트나 자유 실험을 원하시면 [🎛 리마스터 설정 → ⚓ 모드·밸런스]에서 ON으로 전환해 주세요."
                            textSize = 11.5f
                            setTextColor(0xFF5A4824.toInt())
                        })
                    } else {
                        sbCard.addView(TextView(activity).apply {
                            text = "새 회차 시작 자금 커스텀, 함대 즉시 정비, 항해사 훈련 등을 자유롭게 적용할 수 있습니다."
                            textSize = 11f
                            setTextColor(0xFF4A3A1E.toInt())
                            setPadding(0, 0, 0, dp(6))
                        })

                        val goldRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                        for ((label, amt) in listOf("+10만G" to 100_000, "+50만G" to 500_000, "+200만G" to 2_000_000)) {
                            goldRow.addView(Button(activity).apply {
                                text = "💰 $label"
                                isAllCaps = false; textSize = 10.5f
                                setOnClickListener {
                                    if (NativeBridge.nativeApplySandboxAction(0, amt)) {
                                        Toast.makeText(activity, "💰 샌드박스 자금 $label 지급 완료!", Toast.LENGTH_SHORT).show()
                                    } else {
                                        Toast.makeText(activity, "게임에 진입한 후 사용해 주세요.", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(3) })
                        }
                        sbCard.addView(goldRow)

                        sbCard.addView(Button(activity).apply {
                            text = "🔧 본대 전 함선 내구 100% 수리 & 피로도 0 회복"
                            isAllCaps = false; textSize = 11f
                            setOnClickListener {
                                if (NativeBridge.nativeApplySandboxAction(1, 0)) {
                                    Toast.makeText(activity, "🔧 본대 전 함선 수리 및 피로 회복 완료!", Toast.LENGTH_SHORT).show()
                                } else {
                                    Toast.makeText(activity, "게임에 진입한 후 사용해 주세요.", Toast.LENGTH_SHORT).show()
                                }
                            }
                        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(5) })

                        sbCard.addView(Button(activity).apply {
                            text = "⭐ 소속 항해사 전원 6대 능력치 +5 특훈"
                            isAllCaps = false; textSize = 11f
                            setOnClickListener {
                                if (NativeBridge.nativeApplySandboxAction(2, 5)) {
                                    Toast.makeText(activity, "⭐ 소속 항해사 전원 능력치 +5 상승!", Toast.LENGTH_SHORT).show()
                                } else {
                                    Toast.makeText(activity, "게임에 진입한 후 사용해 주세요.", Toast.LENGTH_SHORT).show()
                                }
                            }
                        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4) })
                    }
                    contentBox.addView(sbCard)
                }
            }
            outerScroll.scrollTo(0, 0)
        }

        tabBtns.forEachIndexed { idx, btn ->
            btn.setOnClickListener {
                activeTab = idx
                renderTab()
            }
        }

        renderTab()

        dialog = AlertDialog.Builder(activity)
            .setTitle("🏆 항해 일지 · 도전과제 · 모드")
            .setView(outerScroll)
            .setPositiveButton("닫기", null)
            .setOnDismissListener { onDismiss() }
            .create()
        dialog.show()
    }
}
