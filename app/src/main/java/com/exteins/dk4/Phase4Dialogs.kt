package com.exteins.dk4

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.NumberFormat
import java.util.Locale

/**
 * Phase 4 Complete Remaster Hub (🏆 일지 · 도전과제 · 모드 · 샌드박스) restyled in Dk4Theme:
 *  Tab 0: 🏆 도전과제 (40종 트로피 진열장)
 *  Tab 1: 📈 항해 일지 (실시간 소지금 추이 Canvas 그래프 · 7인 주인공 기록 · 연대기)
 *  Tab 2: ⚓ 모드·개선 (수에즈·파나마 운하 조건부 개통 · 선수상 탈착 · 올스타 영입 · HD/OST 팩 관리)
 *  Tab 3: 🌟 샌드박스 (신대항해 커스텀 스타트 · 자금/함선/훈련 모디파이어)
 */
object Phase4Dialogs {

    private fun fmtNum(n: Long): String =
        NumberFormat.getNumberInstance(Locale.US).format(n)

    /** Lightweight Canvas Line Chart styled to match DH4PK antique-brass & royal navy palette. */
    private class GoldChartView(
        context: Context,
        private val points: List<ChronicleEngine.GoldPoint>
    ) : View(context) {
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF131926.toInt() }
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Dk4Theme.BORDER_BRASS
            strokeWidth = 3f
            style = Paint.Style.STROKE
        }
        private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x30C8A65C
            strokeWidth = 1f
        }
        private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFF6D87E.toInt()
            strokeWidth = 4f
            style = Paint.Style.STROKE
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x36F6D87E
            style = Paint.Style.FILL
        }
        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF7BE6A8.toInt() }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFE8DFCE.toInt()
            textSize = 24f
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            canvas.drawRect(0f, 0f, w, h, bgPaint)
            canvas.drawRect(1.5f, 1.5f, w - 1.5f, h - 1.5f, borderPaint)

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
        fun dp(v: Int) = Dk4Theme.dp(activity, v)
        val canalStr = if (config.isCanalActive()) "운하 ON" else "원작 해로"
        val diffStr = RemasterConfig.difficultyLabel(config.difficultyMode)

        Dk4Theme.showDialog(
            activity = activity,
            title = "🏆 항해 일지 · 도전과제 (${chronicle.unlockedCount()}/${chronicle.totalAchievements()}) · 모드",
            subtitle = "최고 자금 ${fmtNum(chronicle.peakGold)}G  ·  대발견물 ${discoveryEngine.discoveredCount()}/${discoveryEngine.totalCount()}  ·  $canalStr  ·  $diffStr",
            useMaxHeight = true,
            footerButtons = listOf(
                Dk4Theme.DialogFooterBtn("닫기", Dk4Theme.BtnStyle.GOLD, dismissAfter = true)
            ),
            onDismiss = onDismiss
        ) { body, outerScroll, _, dismiss ->

            var activeTab = 0
            var achCatFilter = -1

            val tabBar = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            val subStrip = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            val contentBox = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(2), 0, dp(8))
            }

            lateinit var renderTab: () -> Unit

            val tabBtns = listOf("🏆 도전과제", "📈 항해일지", "⚓ 모드·개선", "🌟 샌드박스").mapIndexed { idx, lbl ->
                Dk4Theme.makeTabButton(activity, lbl) {
                    activeTab = idx
                    renderTab()
                    outerScroll.scrollTo(0, 0)
                }
            }
            tabBtns.forEachIndexed { idx, btn ->
                tabBar.addView(btn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < 3) rightMargin = dp(4)
                })
            }
            body.addView(tabBar, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(5) })

            body.addView(HorizontalScrollView(activity).apply {
                isHorizontalScrollBarEnabled = false
                addView(subStrip)
            }, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(5) })

            body.addView(contentBox, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))

            fun addSubChip(label: String, selected: Boolean, onClick: () -> Unit) {
                val c = Dk4Theme.makeChip(activity, label, selected, onClick)
                subStrip.addView(c, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { rightMargin = dp(4) })
            }

            fun addCard(fill: Int, stroke: Int): LinearLayout =
                Dk4Theme.makeCard(activity, fill, stroke, 11, 8).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(6) }
                }

            renderTab = {
                tabBtns.forEachIndexed { idx, b -> Dk4Theme.styleTabButton(activity, b, idx == activeTab) }
                subStrip.removeAllViews()
                contentBox.removeAllViews()

                when (activeTab) {
                    0 -> {
                        addSubChip("전체 (${chronicle.unlockedCount()}/40)", achCatFilter == -1) {
                            achCatFilter = -1; renderTab()
                        }
                        ChronicleEngine.CATEGORY_NAMES.forEachIndexed { idx, name ->
                            addSubChip(name, achCatFilter == idx) {
                                achCatFilter = idx; renderTab()
                            }
                        }

                        val list = ChronicleEngine.ACHIEVEMENTS
                            .filter { achCatFilter == -1 || it.cat == achCatFilter }
                            .sortedByDescending { chronicle.isUnlocked(it.id) }

                        for (ach in list) {
                            val done = chronicle.isUnlocked(ach.id)
                            val card = addCard(
                                if (done) Dk4Theme.BG_CARD_EMERALD else Dk4Theme.BG_CARD_ALT,
                                if (done) Dk4Theme.BORDER_EMERALD else Dk4Theme.BORDER_BRASS_DIM
                            )
                            val top = LinearLayout(activity).apply {
                                orientation = LinearLayout.HORIZONTAL
                                gravity = Gravity.CENTER_VERTICAL
                            }
                            top.addView(
                                Dk4Theme.makeTitleText(activity, "${ach.icon} ${ach.title}", if (done) Dk4Theme.TEXT_GOLD else Dk4Theme.TEXT_MUTED, 12.5f),
                                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(6) }
                            )
                            top.addView(Dk4Theme.makeBadge(
                                activity,
                                if (done) "✅ 달성" else "🔒 미달성",
                                0xFF14181F.toInt(),
                                if (done) Dk4Theme.TEXT_EMERALD else Dk4Theme.TEXT_MUTED,
                                if (done) Dk4Theme.BORDER_EMERALD else Dk4Theme.BORDER_BRASS_DIM
                            ))
                            card.addView(top)
                            card.addView(Dk4Theme.makeBodyText(
                                activity,
                                ach.desc,
                                if (done) Dk4Theme.TEXT_SECONDARY else Dk4Theme.TEXT_MUTED,
                                11f
                            ).apply { setPadding(0, dp(3), 0, 0) })
                            contentBox.addView(card)
                        }
                    }

                    1 -> {
                        contentBox.addView(Dk4Theme.makeSectionHeader(activity, "📈 소지금 성장 추이 그래프", 2))
                        contentBox.addView(
                            GoldChartView(activity, chronicle.getGoldHistory()),
                            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(140)).apply {
                                bottomMargin = dp(6)
                            }
                        )

                        contentBox.addView(Dk4Theme.makeSectionHeader(activity, "🧭 누적 항해 통계", 4))
                        val statCard = addCard(Dk4Theme.BG_CARD_NAVY, Dk4Theme.BORDER_NAVY)
                        val protagList = ChronicleEngine.PROTAG_NAMES.mapIndexed { i, nm ->
                            if ((chronicle.protagsMask and (1 shl i)) != 0) "★$nm" else "·$nm"
                        }.joinToString("  ")
                        statCard.addView(Dk4Theme.makeBodyText(
                            activity,
                            "• 최고 소지금: ${fmtNum(chronicle.peakGold)}G\n" +
                                "• 최다 발견 도시: ${chronicle.maxDiscCities}곳  ·  점유 도시: ${chronicle.maxShareCities}곳\n" +
                                "• 개척 해역: ${chronicle.maxSeasCount}/7  ·  패자의 증표: ${chronicle.maxProofs}/7\n" +
                                "• 확장 대발견물: ${discoveryEngine.discoveredCount()}/${discoveryEngine.totalCount()} (보고 누적 ${fmtNum(discoveryEngine.totalGoldEarned)}G)\n" +
                                "• 해전 기록: 출격 ${chronicle.battlesEntered}회 / 생환 ${chronicle.battlesSurvived}회\n" +
                                "• 항구 입항: ${chronicle.portsVisited}회  ·  최대 본대 ${chronicle.maxShips}척  ·  지방함대 ${chronicle.maxRegFleets}개\n" +
                                "• 7인 주인공 기록: $protagList",
                            Dk4Theme.TEXT_PRIMARY,
                            11.5f
                        ))
                        contentBox.addView(statCard)

                        contentBox.addView(Dk4Theme.makeSectionHeader(activity, "📜 최근 항해 연대기", 4))
                        val logs = chronicle.getChronicleLog()
                        if (logs.isEmpty()) {
                            val empty = addCard(Dk4Theme.BG_CARD_ALT, Dk4Theme.BORDER_BRASS_DIM)
                            empty.addView(Dk4Theme.makeBodyText(activity, "아직 기록된 항해 일지가 없습니다. 항구를 출입항하면 자동 기록됩니다.", Dk4Theme.TEXT_MUTED, 11.5f))
                            contentBox.addView(empty)
                        } else {
                            val logCard = addCard(Dk4Theme.BG_CARD_GOLD, Dk4Theme.BORDER_BRASS)
                            val sb = StringBuilder()
                            logs.take(20).forEachIndexed { idx, e ->
                                if (idx > 0) sb.append("\n")
                                sb.append("[").append(e.time).append("] ").append(e.text)
                            }
                            logCard.addView(Dk4Theme.makeBodyText(activity, sb.toString(), Dk4Theme.TEXT_SECONDARY, 11f))
                            contentBox.addView(logCard)
                        }
                    }

                    2 -> {
                        // 2a) Canal Mode
                        contentBox.addView(Dk4Theme.makeSectionHeader(activity, "🏗 수에즈 · 파나마 운하 모드", 2))
                        val hasCanal = NativeBridge.nativeHasCanalMap()
                        val canalCard = addCard(
                            if (config.isCanalActive()) Dk4Theme.BG_CARD_EMERALD else Dk4Theme.BG_CARD_NAVY,
                            if (config.isCanalActive()) Dk4Theme.BORDER_EMERALD else Dk4Theme.BORDER_NAVY
                        )
                        val fileState = if (hasCanal) "World_Canal.dat 감지됨 ✅" else "World_Canal.dat 없음 (게임 폴더에 복사 필요)"
                        val modeLabel = RemasterConfig.canalModeLabel(config.canalMode)
                        val activeLabel = if (config.isCanalActive()) "현재 상태: 운하 개통 활성" else "현재 상태: 원작 해로"
                        canalCard.addView(Dk4Theme.makeBodyText(activity, "$fileState\n설정: $modeLabel  |  $activeLabel", Dk4Theme.TEXT_PRIMARY, 11.5f))

                        if (hasCanal && config.canalMode == RemasterConfig.CANAL_CONDITIONAL && !config.canalUnlockedByGold) {
                            canalCard.addView(
                                Dk4Theme.makeButton(activity, "🏗 운하 개통 공사 기부 (500,000G 지급 → 즉시 개통)", Dk4Theme.BtnStyle.GOLD, 11.5f, 10, 8) {
                                    val ok = NativeBridge.nativeUnlockConditionalCanal(500_000)
                                    if (ok) {
                                        config.canalUnlockedByGold = true
                                        config.save()
                                        chronicle.addLog("🏗 500,000G 기부로 수에즈·파나마 운하 개통!")
                                        chronicle.save()
                                        onConfigChanged()
                                        Toast.makeText(activity, "🏗 운하 개통 완료! 재시작하면 운하 지도가 적용됩니다.", Toast.LENGTH_LONG).show()
                                        renderTab()
                                    } else {
                                        Toast.makeText(activity, "소지금이 500,000G 이상 필요합니다.", Toast.LENGTH_SHORT).show()
                                    }
                                },
                                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(7) }
                            )
                        }
                        if (hasCanal) {
                            canalCard.addView(
                                Dk4Theme.makeButton(activity, "🔄 운하/원작 해로 지도 즉시 반영 (재시작)", Dk4Theme.BtnStyle.PRIMARY, 11f, 10, 7) {
                                    dismiss()
                                    onRestartForCanal()
                                },
                                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
                            )
                        }
                        contentBox.addView(canalCard)

                        // 2b) Figurehead Detach
                        contentBox.addView(Dk4Theme.makeSectionHeader(activity, "🗿 본대 함선 선수상 탈착·회수", 4))
                        val figCard = addCard(Dk4Theme.BG_CARD_GOLD, Dk4Theme.BORDER_BRASS)
                        if (!config.figureheadSwapEnabled) {
                            figCard.addView(Dk4Theme.makeBodyText(activity, "현재 [선수상 자유 탈착]이 OFF입니다. (🎛 리마스터 설정 → ⚓ 모드·밸런스에서 ON 가능)", Dk4Theme.TEXT_MUTED, 11f))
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
                                        setPadding(0, dp(3), 0, dp(3))
                                    }
                                    row.addView(
                                        Dk4Theme.makeBodyText(activity, "🚢 $sName — 🗿 ${figName.ifEmpty { "선수상 #$figId" }}", Dk4Theme.TEXT_PRIMARY, 11.5f),
                                        LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) }
                                    )
                                    row.addView(Dk4Theme.makeButton(activity, "탈착 회수", Dk4Theme.BtnStyle.CONFIRM, 10.5f, 10, 6) {
                                        if (NativeBridge.nativeDetachFigurehead(slot)) {
                                            Toast.makeText(activity, "🗿 $figName 선수상을 인벤토리로 회수했습니다!", Toast.LENGTH_SHORT).show()
                                            renderTab()
                                        } else {
                                            Toast.makeText(activity, "선수상 탈착 실패", Toast.LENGTH_SHORT).show()
                                        }
                                    })
                                    figCard.addView(row)
                                }
                            }
                            if (mountedCount == 0) {
                                figCard.addView(Dk4Theme.makeBodyText(activity, "현재 본대 함선에 장착된 선수상이 없습니다. 함선 교체 전에 여기서 안전하게 회수할 수 있습니다.", Dk4Theme.TEXT_MUTED, 11f))
                            }
                        }
                        contentBox.addView(figCard)

                        // 2c) All-Stars Companion Recruitment
                        contentBox.addView(Dk4Theme.makeSectionHeader(activity, "🌟 올스타 동료 영입 (주인공 제한 해제)", 4))
                        val starCard = addCard(Dk4Theme.BG_CARD_PURPLE, Dk4Theme.BORDER_PURPLE)
                        if (!config.allStarsModeEnabled) {
                            starCard.addView(Dk4Theme.makeBodyText(activity, "현재 [올스타 동료 모드]가 OFF입니다.\n🎛 리마스터 설정 → ⚓ 모드·밸런스에서 켜면 타 주인공 전용 동료까지 영입할 수 있습니다.", Dk4Theme.TEXT_MUTED, 11f))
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
                                    setPadding(0, dp(3), 0, dp(3))
                                }
                                row.addView(
                                    Dk4Theme.makeBodyText(activity, "⚓ $name", Dk4Theme.TEXT_PRIMARY, 11.5f),
                                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) }
                                )
                                row.addView(Dk4Theme.makeButton(activity, "🤝 영입", Dk4Theme.BtnStyle.EMERALD, 10.5f, 10, 5) {
                                    if (NativeBridge.nativeRecruitAllStarMate(id)) {
                                        chronicle.addLog("🌟 올스타 영입: $name 합류")
                                        chronicle.save()
                                        Toast.makeText(activity, "🌟 $name 항해사가 함대에 합류했습니다!", Toast.LENGTH_LONG).show()
                                        renderTab()
                                    }
                                })
                                starCard.addView(row)
                            }
                            if (shown == 0) {
                                starCard.addView(Dk4Theme.makeBodyText(activity, "영입 가능한 모든 항해사가 이미 합류했습니다!", Dk4Theme.TEXT_EMERALD, 11.5f))
                            }
                        }
                        contentBox.addView(starCard)

                        // 2d) External HD / OST Pack
                        contentBox.addView(Dk4Theme.makeSectionHeader(activity, "🎨 외부 HD 초상화 · CG · 커스텀 OST 팩", 4))
                        val hdDir = File(activity.filesDir, "hd_pack")
                        val hdFiles = if (hdDir.isDirectory) hdDir.walkTopDown().filter { it.isFile }.count() else 0
                        val hdCard = addCard(Dk4Theme.BG_CARD_EMERALD, Dk4Theme.BORDER_EMERALD)
                        hdCard.addView(Dk4Theme.makeBodyText(
                            activity,
                            "적용 상태: ${if (config.hdAssetPackEnabled) "ON" else "OFF"}  ·  설치된 오버라이드 파일: ${hdFiles}개\n" +
                                "지원 파일: Chara*.DK4, bustup.dk4, EventBG*.dk4, bgm/Track01~35 (.mp3/.ogg/.wav)",
                            Dk4Theme.TEXT_SECONDARY,
                            11f
                        ))
                        val hdBtnRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                        hdBtnRow.addView(
                            Dk4Theme.makeButton(activity, "📥 HD/OST 팩 ZIP 가져오기", Dk4Theme.BtnStyle.GOLD, 11f, 10, 7) {
                                dismiss()
                                onImportHdPack()
                            },
                            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(6) }
                        )
                        hdBtnRow.addView(
                            Dk4Theme.makeButton(activity, "🗑 팩 초기화", Dk4Theme.BtnStyle.DANGER, 11f, 10, 7) {
                                if (hdFiles > 0) {
                                    onClearHdPack()
                                    renderTab()
                                }
                            }.apply { alpha = if (hdFiles > 0) 1f else 0.45f }
                        )
                        hdCard.addView(hdBtnRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(7) })
                        contentBox.addView(hdCard)
                    }

                    else -> {
                        contentBox.addView(Dk4Theme.makeSectionHeader(activity, "🌟 신대항해 커스텀 스타트 · 샌드박스", 2))
                        val sbCard = addCard(Dk4Theme.BG_CARD_GOLD, Dk4Theme.BORDER_BRASS)
                        if (!config.sandboxToolsEnabled) {
                            sbCard.addView(Dk4Theme.makeBodyText(
                                activity,
                                "현재 [샌드박스 커스텀 도구]가 OFF 상태입니다.\n\n원작 밸런스를 해치지 않도록 기본 잠금되어 있으며, 2회차 자유 플레이나 커스텀 스타트를 원하시면 [🎛 리마스터 설정 → ⚓ 모드·밸런스]에서 ON으로 전환해 주세요.",
                                Dk4Theme.TEXT_SECONDARY,
                                11.5f
                            ))
                        } else {
                            sbCard.addView(Dk4Theme.makeBodyText(
                                activity,
                                "새 회차 시작 자금 커스텀, 함대 즉시 정비, 항해사 능력치 특훈을 즉시 적용할 수 있습니다.",
                                Dk4Theme.TEXT_SECONDARY,
                                11.5f
                            ).apply { setPadding(0, 0, 0, dp(8)) })

                            val goldRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                            val goldOpts = listOf("+10만G" to 100_000, "+50만G" to 500_000, "+200만G" to 2_000_000)
                            goldOpts.forEachIndexed { idx, (label, amt) ->
                                goldRow.addView(
                                    Dk4Theme.makeButton(activity, "💰 $label", Dk4Theme.BtnStyle.GOLD, 11f, 6, 8) {
                                        if (NativeBridge.nativeApplySandboxAction(0, amt)) {
                                            Toast.makeText(activity, "💰 샌드박스 자금 $label 지급 완료!", Toast.LENGTH_SHORT).show()
                                        } else {
                                            Toast.makeText(activity, "게임에 진입한 후 사용해 주세요.", Toast.LENGTH_SHORT).show()
                                        }
                                    },
                                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                                        if (idx < goldOpts.lastIndex) rightMargin = dp(5)
                                    }
                                )
                            }
                            sbCard.addView(goldRow)

                            sbCard.addView(
                                Dk4Theme.makeButton(activity, "🔧 본대 전 함선 내구 100% 수리 & 피로도 0 회복", Dk4Theme.BtnStyle.EMERALD, 11.5f, 10, 8) {
                                    if (NativeBridge.nativeApplySandboxAction(1, 0)) {
                                        Toast.makeText(activity, "🔧 본대 전 함선 수리 및 피로 회복 완료!", Toast.LENGTH_SHORT).show()
                                    } else {
                                        Toast.makeText(activity, "게임에 진입한 후 사용해 주세요.", Toast.LENGTH_SHORT).show()
                                    }
                                },
                                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(7) }
                            )

                            sbCard.addView(
                                Dk4Theme.makeButton(activity, "⭐ 소속 항해사 전원 6대 능력치 +5 특훈", Dk4Theme.BtnStyle.PRIMARY, 11.5f, 10, 8) {
                                    if (NativeBridge.nativeApplySandboxAction(2, 5)) {
                                        Toast.makeText(activity, "⭐ 소속 항해사 전원 능력치 +5 상승!", Toast.LENGTH_SHORT).show()
                                    } else {
                                        Toast.makeText(activity, "게임에 진입한 후 사용해 주세요.", Toast.LENGTH_SHORT).show()
                                    }
                                },
                                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
                            )
                        }
                        contentBox.addView(sbCard)
                    }
                }
            }

            renderTab()
        }
    }
}
