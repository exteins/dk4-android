package com.exteins.dk4

import android.app.Activity
import android.graphics.Typeface
import android.view.Gravity
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * UI dialogs for Phase 2 Extended Discovery & Rumor System (210+ discoveries),
 * restyled in authentic DH4PK Dk4Theme antique-brass book/plaque aesthetic.
 */
object DiscoveryDialogs {

    private fun fmtGold(amount: Long): String =
        NumberFormat.getNumberInstance(Locale.US).format(amount)

    private fun deltaLon(fromLon: Double, toLon: Double): Double {
        var d = (toLon - fromLon) % 360.0
        if (d > 180.0) d -= 360.0
        if (d < -180.0) d += 360.0
        return d
    }

    /**
     * Rich discovery plaque popup shown upon discovering or inspecting a landmark/creature/relic.
     */
    fun showDiscoveryCardDialog(
        activity: Activity,
        engine: DiscoveryEngine,
        discovery: DiscoveryEngine.Discovery,
        isNewDiscovery: Boolean = true,
        onOpenJournal: (() -> Unit)? = null,
        onDismiss: () -> Unit = {}
    ) {
        fun dp(v: Int) = Dk4Theme.dp(activity, v)
        val stars = DiscoveryEngine.starsText(discovery.stars)
        val coord = DiscoveryEngine.formatCoord(discovery.lat, discovery.lon)

        val footer = mutableListOf<Dk4Theme.DialogFooterBtn>()
        if (onOpenJournal != null) {
            footer.add(Dk4Theme.DialogFooterBtn("📖 대발견물 도감", Dk4Theme.BtnStyle.PRIMARY, dismissAfter = true) {
                onOpenJournal()
            })
        }
        footer.add(Dk4Theme.DialogFooterBtn("확인", Dk4Theme.BtnStyle.GOLD, dismissAfter = true))

        Dk4Theme.showDialog(
            activity = activity,
            title = if (isNewDiscovery) "✨ 새로운 대발견물 발견!" else "📖 대발견물 기록",
            subtitle = "${discovery.seaName} ($coord)  ·  ${discovery.catName}  ·  $stars",
            useMaxHeight = false,
            footerButtons = footer,
            onDismiss = onDismiss
        ) { body, _, _, _ ->
            // Nameplate Card
            val plaque = Dk4Theme.makeCard(activity, Dk4Theme.BG_CARD_GOLD, Dk4Theme.BORDER_GOLD_BRIGHT, 14, 12)
            plaque.addView(Dk4Theme.makeTitleText(activity, "${discovery.catIcon} ${discovery.name}", Dk4Theme.TEXT_GOLD, 17f))
            plaque.addView(Dk4Theme.makeBodyText(activity, discovery.lore, Dk4Theme.TEXT_PRIMARY, 13f).apply {
                setPadding(0, dp(8), 0, 0)
            })
            body.addView(plaque, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) })

            // Rumor Quote Card
            val quoteCard = Dk4Theme.makeCard(activity, Dk4Theme.BG_CARD_ALT, Dk4Theme.BORDER_BRASS_DIM, 12, 9)
            quoteCard.addView(Dk4Theme.makeTitleText(activity, "📜 주점 · 도서관 기록", Dk4Theme.TEXT_SKY, 11f))
            quoteCard.addView(Dk4Theme.makeBodyText(activity, "\"${discovery.rumor}\"", Dk4Theme.TEXT_SECONDARY, 11.5f).apply {
                setTypeface(null, Typeface.ITALIC)
                setPadding(0, dp(3), 0, 0)
            })
            body.addView(quoteCard, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) })

            // Reward & Rank Card
            val reported = engine.isReported(discovery.id)
            val statusCard = Dk4Theme.makeCard(
                activity,
                if (reported) Dk4Theme.BG_CARD_EMERALD else Dk4Theme.BG_CARD_NAVY,
                if (reported) Dk4Theme.BORDER_EMERALD else Dk4Theme.BORDER_NAVY,
                12, 9
            )
            statusCard.addView(Dk4Theme.makeTitleText(
                activity,
                if (reported) "✅ 항구 길드 보고 완료 (+${fmtGold(discovery.rewardGold.toLong())}G 수령)"
                else "💰 항구 입항 후 길드 보고 보상: +${fmtGold(discovery.rewardGold.toLong())}G",
                if (reported) Dk4Theme.TEXT_EMERALD else Dk4Theme.TEXT_GOLD,
                12.5f
            ))
            statusCard.addView(Dk4Theme.makeBodyText(
                activity,
                "🏆 현재 칭호: ${engine.currentRankTitle()}  (${engine.discoveredCount()} / ${engine.totalCount()})",
                Dk4Theme.TEXT_SECONDARY,
                11.5f
            ).apply { setPadding(0, dp(3), 0, 0) })
            body.addView(statusCard)
        }
    }

    /**
     * Full 5-category / 7-sea Explorer's Encyclopedia, Rumor Notebook, and Port Guild Report dialog.
     */
    fun showEncyclopediaDialog(
        activity: Activity,
        engine: DiscoveryEngine,
        config: RemasterConfig,
        inPort: Boolean,
        portId: Int,
        portSeaArea: Int,
        portName: String,
        playerLat: Double,
        playerLon: Double,
        obsStat: Int,
        onDismiss: () -> Unit
    ) {
        fun dp(v: Int) = Dk4Theme.dp(activity, v)

        Dk4Theme.showDialog(
            activity = activity,
            title = "🗿 대발견물 도감 & 소문 수첩",
            subtitle = "${engine.currentRankTitle()}  ·  탐색 반경 ${"%.1f".format(engine.detectionRadiusDeg(obsStat))}°",
            useMaxHeight = true,
            footerButtons = listOf(
                Dk4Theme.DialogFooterBtn("닫기", Dk4Theme.BtnStyle.GOLD, dismissAfter = true)
            ),
            onDismiss = onDismiss
        ) { body, outerScroll, subtitleView, _ ->

            // 1) Compact Explorer Summary Bar
            val summaryCard = Dk4Theme.makeCard(activity, Dk4Theme.BG_CARD_NAVY, Dk4Theme.BORDER_NAVY, 11, 8)
            val summaryLine1 = Dk4Theme.makeTitleText(activity, "", Dk4Theme.TEXT_GOLD, 12.5f)
            val summaryLine2 = Dk4Theme.makeBodyText(activity, "", Dk4Theme.TEXT_SECONDARY, 11f)
            summaryCard.addView(summaryLine1)
            summaryCard.addView(summaryLine2.apply { setPadding(0, dp(2), 0, 0) })
            body.addView(summaryCard, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6) })

            // 2) Context Action Row (Port Report + Tavern Rumor, or Ocean Search)
            val actionBar = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            val primaryActionBtn = Dk4Theme.makeButton(activity, "", Dk4Theme.BtnStyle.EMERALD, 11.5f, 8, 8)
            val secondaryActionBtn = Dk4Theme.makeButton(activity, "", Dk4Theme.BtnStyle.PRIMARY, 11.5f, 8, 8)
            actionBar.addView(primaryActionBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(5) })
            actionBar.addView(secondaryActionBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            body.addView(actionBar, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6) })

            // 3) Main Tabs: Rumors | Discovered | All 210
            var activeTab = if (engine.unreportedCount() > 0 || engine.discoveredCount() > 0) 1 else 0
            var filterSea = -1
            var filterCat = -1

            val tabBar = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            lateinit var renderAll: () -> Unit

            val tabRumorBtn = Dk4Theme.makeTabButton(activity, "📜 소문") { activeTab = 0; renderAll(); outerScroll.scrollTo(0, 0) }
            val tabFoundBtn = Dk4Theme.makeTabButton(activity, "🏛 도감") { activeTab = 1; renderAll(); outerScroll.scrollTo(0, 0) }
            val tabAllBtn = Dk4Theme.makeTabButton(activity, "🌍 전체") { activeTab = 2; renderAll(); outerScroll.scrollTo(0, 0) }
            tabBar.addView(tabRumorBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(4) })
            tabBar.addView(tabFoundBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(4) })
            tabBar.addView(tabAllBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            body.addView(tabBar, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(5) })

            // 4) Sea & Category Filter Strips
            val seaStrip = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            body.addView(HorizontalScrollView(activity).apply {
                isHorizontalScrollBarEnabled = false
                addView(seaStrip)
            }, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(4) })

            val catStrip = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            body.addView(HorizontalScrollView(activity).apply {
                isHorizontalScrollBarEnabled = false
                addView(catStrip)
            }, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6) })

            // 5) Entry List
            val listBox = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(2), 0, dp(8))
            }
            body.addView(listBox, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))

            renderAll = render@{
                val total = engine.totalCount().coerceAtLeast(1)
                val found = engine.discoveredCount()
                val pct = ((found * 100.0) / total).roundToInt()
                val unrepCnt = engine.unreportedCount()
                val unrepGold = engine.unreportedGoldTotal()

                val locText = if (inPort) {
                    val seaLabel = Dh4GuideData.SEA_AREA_NAMES.getOrElse(portSeaArea) { "" }
                    "현재 항구: ${if (portName.isNotEmpty()) portName else "정박 중"} ($seaLabel)"
                } else {
                    "현재 해역: ${DiscoveryEngine.formatCoord(playerLat.roundToInt(), playerLon.roundToInt())}"
                }
                subtitleView.text = "👁 관찰력(지+운) $obsStat · 탐색 반경 ${"%.1f".format(engine.detectionRadiusDeg(obsStat))}°  |  $locText"
                summaryLine1.text = "🏆 ${engine.currentRankTitle()}   ($found / $total · $pct%)"
                summaryLine2.text = "미보고 ${unrepCnt}건 (+${fmtGold(unrepGold.toLong())}G)  ·  소문 ${engine.rumorCount()}건  ·  누적 보상 ${fmtGold(engine.totalGoldEarned)}G"

                // Context Action Buttons
                if (inPort) {
                    primaryActionBtn.text = if (unrepCnt > 0) "📜 길드 일괄 보고 (+${fmtGold(unrepGold.toLong())}G)" else "📜 미보고 발견물 없음"
                    primaryActionBtn.alpha = if (unrepCnt > 0) 1.0f else 0.55f
                    primaryActionBtn.setOnClickListener {
                        val res = engine.reportAllPending()
                        if (res.count > 0) {
                            Toast.makeText(activity, "💰 대발견물 ${res.count}건 보고 완료! +${fmtGold(res.goldEarned.toLong())}G 획득 (${res.rankTitle})", Toast.LENGTH_LONG).show()
                            renderAll()
                        } else {
                            Toast.makeText(activity, "보고할 대발견물이 없거나 게임이 로드되지 않았습니다.", Toast.LENGTH_SHORT).show()
                        }
                    }

                    val seaLabel = Dh4GuideData.SEA_AREA_NAMES.getOrElse(portSeaArea) { "해역" }
                    secondaryActionBtn.text = "🍺 주점 소문 듣기 ($seaLabel)"
                    secondaryActionBtn.alpha = if (portSeaArea in 0..6) 1.0f else 0.55f
                    secondaryActionBtn.setOnClickListener {
                        if (portSeaArea !in 0..6) return@setOnClickListener
                        val unlocked = engine.collectPortRumors(portId, portSeaArea, manualRequest = true)
                        if (unlocked.isNotEmpty()) {
                            val names = unlocked.joinToString(", ") { it.name }
                            Toast.makeText(activity, "📜 새 탐험 소문 ${unlocked.size}건 입수: $names", Toast.LENGTH_LONG).show()
                            activeTab = 0
                            filterSea = portSeaArea
                            renderAll()
                        } else {
                            Toast.makeText(activity, "$seaLabel 해역의 모든 소문을 이미 수집했습니다!", Toast.LENGTH_SHORT).show()
                        }
                    }
                } else {
                    primaryActionBtn.text = "🔍 현재 위치 정밀 탐색"
                    primaryActionBtn.alpha = 1.0f
                    primaryActionBtn.setOnClickListener {
                        when (val res = engine.trySearchAt(playerLat, playerLon, obsStat)) {
                            is DiscoveryEngine.SearchOutcome.Discovered -> {
                                renderAll()
                                showDiscoveryCardDialog(activity, engine, res.discovery, isNewDiscovery = true)
                            }
                            is DiscoveryEngine.SearchOutcome.NeedsHigherObs -> {
                                Toast.makeText(activity, "👁 희귀 대발견물 감지! 관찰력 ${res.discovery.minObs}+ 필요 (현재 ${res.curObs}) — 더 가까이 접근해 보세요", Toast.LENGTH_LONG).show()
                            }
                            is DiscoveryEngine.SearchOutcome.WarmHint -> {
                                Toast.makeText(activity, "🧭 파수대 보고: ${res.compass}쪽 약 ${"%.1f".format(res.distDeg)}° 방향에 미발견 기척!", Toast.LENGTH_LONG).show()
                            }
                            DiscoveryEngine.SearchOutcome.NothingNearby -> {
                                Toast.makeText(activity, "주변 해역에는 미발견 대발견물 반응이 없습니다.", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }

                    secondaryActionBtn.text = if (unrepCnt > 0) "🏛 미보고 ${unrepCnt}건 (입항 시 보고)" else "🏛 항구 입항 시 보고·소문"
                    secondaryActionBtn.alpha = 0.85f
                    secondaryActionBtn.setOnClickListener {
                        Toast.makeText(
                            activity,
                            if (unrepCnt > 0) "아무 항구에나 입항해 도감을 열면 +${fmtGold(unrepGold.toLong())}G를 즉시 받을 수 있습니다!"
                            else "항구에 입항하면 주점·도서관 소문을 듣고 발견물을 보고할 수 있습니다.",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }

                // Tab labels & active styling
                val rumorPendingCount = engine.allEntries().count { engine.hasRumor(it.id) && !engine.isDiscovered(it.id) }
                tabRumorBtn.text = "📜 소문 ($rumorPendingCount)"
                tabFoundBtn.text = "🏛 도감 ($found)"
                tabAllBtn.text = "🌍 전체 (${engine.totalCount()})"
                Dk4Theme.styleTabButton(activity, tabRumorBtn, activeTab == 0)
                Dk4Theme.styleTabButton(activity, tabFoundBtn, activeTab == 1)
                Dk4Theme.styleTabButton(activity, tabAllBtn, activeTab == 2)

                // Sea Chips
                seaStrip.removeAllViews()
                fun addSeaChip(lbl: String, seaVal: Int) {
                    val c = Dk4Theme.makeChip(activity, lbl, filterSea == seaVal) { filterSea = seaVal; renderAll() }
                    seaStrip.addView(c, LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { rightMargin = dp(4) })
                }
                addSeaChip("전해역", -1)
                Dh4GuideData.SEA_AREA_NAMES.forEachIndexed { idx, name -> addSeaChip(name, idx) }

                // Category Chips
                catStrip.removeAllViews()
                fun addCatChip(lbl: String, catVal: Int) {
                    val c = Dk4Theme.makeChip(activity, lbl, filterCat == catVal) { filterCat = catVal; renderAll() }
                    catStrip.addView(c, LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { rightMargin = dp(4) })
                }
                addCatChip("전분류", -1)
                DiscoveryEngine.CATEGORY_NAMES.forEachIndexed { idx, name ->
                    addCatChip("${DiscoveryEngine.CATEGORY_ICONS[idx]} $name", idx)
                }

                // Filtered Entry List
                listBox.removeAllViews()
                val all = engine.allEntries().filter { e ->
                    (filterSea == -1 || e.seaArea == filterSea) &&
                        (filterCat == -1 || e.category == filterCat)
                }
                val shown = when (activeTab) {
                    0 -> all.filter { engine.hasRumor(it.id) && !engine.isDiscovered(it.id) }
                    1 -> all.filter { engine.isDiscovered(it.id) }
                        .sortedWith(compareBy<DiscoveryEngine.Discovery> { engine.isReported(it.id) }.thenByDescending { it.stars })
                    else -> all
                }

                if (shown.isEmpty()) {
                    val emptyCard = Dk4Theme.makeCard(activity, Dk4Theme.BG_CARD_ALT, Dk4Theme.BORDER_BRASS_DIM, 14, 18)
                    val emptyMsg = when (activeTab) {
                        0 -> "수집된 미발견 소문이 없습니다.\n항구에 입항하거나 상단 [🍺 주점 소문 듣기]를 눌러 단서를 얻어보세요!"
                        1 -> "아직 발견한 대발견물이 없습니다.\n소문을 따라 해역에 접근한 뒤 해상 [탐색] 버튼을 눌러보세요!"
                        else -> "선택한 필터 조건에 해당하는 항목이 없습니다."
                    }
                    emptyCard.addView(Dk4Theme.makeBodyText(activity, emptyMsg, Dk4Theme.TEXT_MUTED, 12f).apply {
                        gravity = Gravity.CENTER
                    })
                    listBox.addView(emptyCard)
                    return@render
                }

                for (item in shown) {
                    val isFound = engine.isDiscovered(item.id)
                    val isRep = engine.isReported(item.id)
                    val isRumor = engine.hasRumor(item.id)
                    val stars = DiscoveryEngine.starsText(item.stars)
                    val coordStr = DiscoveryEngine.formatCoord(item.lat, item.lon)

                    val (fill, stroke) = when {
                        isFound && !isRep -> Dk4Theme.BG_CARD_GOLD to Dk4Theme.BORDER_GOLD_BRIGHT
                        isFound -> Dk4Theme.BG_CARD_EMERALD to Dk4Theme.BORDER_EMERALD
                        isRumor -> Dk4Theme.BG_CARD_NAVY to Dk4Theme.BORDER_NAVY
                        else -> Dk4Theme.BG_CARD_ALT to Dk4Theme.BORDER_BRASS_DIM
                    }
                    val card = Dk4Theme.makeCard(activity, fill, stroke, 11, 8)

                    when {
                        isFound -> {
                            val top = LinearLayout(activity).apply {
                                orientation = LinearLayout.HORIZONTAL
                                gravity = Gravity.CENTER_VERTICAL
                            }
                            top.addView(
                                Dk4Theme.makeTitleText(
                                    activity,
                                    "${item.catIcon} ${item.name}  $stars",
                                    if (isRep) Dk4Theme.TEXT_EMERALD else Dk4Theme.TEXT_GOLD,
                                    12.5f
                                ),
                                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(6) }
                            )
                            top.addView(Dk4Theme.makeBadge(
                                activity,
                                if (isRep) "✅ 보고완료" else "💰 +${fmtGold(item.rewardGold.toLong())}G",
                                0xFF14181F.toInt(),
                                if (isRep) Dk4Theme.TEXT_EMERALD else Dk4Theme.TEXT_GOLD,
                                stroke
                            ))
                            card.addView(top)
                            card.addView(Dk4Theme.makeBodyText(activity, "${item.seaName} ($coordStr) · ${item.catName}", Dk4Theme.TEXT_MUTED, 10.5f).apply {
                                setPadding(0, dp(2), 0, 0)
                            })
                            card.addView(Dk4Theme.makeBodyText(activity, item.lore, Dk4Theme.TEXT_SECONDARY, 11.5f).apply {
                                setPadding(0, dp(3), 0, 0)
                            })
                            card.isClickable = true
                            card.setOnClickListener {
                                showDiscoveryCardDialog(activity, engine, item, isNewDiscovery = false)
                            }
                        }

                        isRumor -> {
                            card.addView(Dk4Theme.makeTitleText(activity, "📜 ${item.catIcon} ${item.name}  $stars  (${item.seaName})", Dk4Theme.TEXT_SKY, 12.5f))
                            card.addView(Dk4Theme.makeBodyText(activity, "\"${item.rumor}\"", Dk4Theme.TEXT_PRIMARY, 11.5f).apply {
                                setTypeface(null, Typeface.ITALIC)
                                setPadding(0, dp(3), 0, dp(3))
                            })
                            val hintParts = ArrayList<String>()
                            hintParts.add("예상 보상 +${fmtGold(item.rewardGold.toLong())}G")
                            if (item.minObs > 0) hintParts.add("권장 관찰력 ${item.minObs}+")
                            if (config.discoveryCoordHintEnabled) {
                                val dLat = item.lat - playerLat
                                val dLon = deltaLon(playerLon, item.lon.toDouble())
                                val dist = hypot(dLat, dLon)
                                val dir = DiscoveryEngine.compassName(dLat, dLon)
                                hintParts.add("📍 $coordStr ($dir ${"%.1f".format(dist)}°)")
                            } else {
                                hintParts.add("소문 추리 모드 (좌표 숨김)")
                            }
                            card.addView(Dk4Theme.makeBodyText(activity, hintParts.joinToString("  ·  "), Dk4Theme.TEXT_GOLD, 10.5f))
                        }

                        else -> {
                            card.addView(Dk4Theme.makeTitleText(activity, "❓ ${item.catIcon} 미발견 (${item.seaName} · ${item.catName})  $stars", Dk4Theme.TEXT_MUTED, 12f))
                            val sub = if (config.discoveryCoordHintEnabled) {
                                "힌트: ${item.rumor}  |  📍 $coordStr"
                            } else {
                                "${item.seaName} 해역 항구의 주점·도서관에서 소문을 수집해 보세요."
                            }
                            card.addView(Dk4Theme.makeBodyText(activity, sub, Dk4Theme.TEXT_MUTED, 10.5f).apply {
                                setPadding(0, dp(2), 0, 0)
                            })
                        }
                    }

                    listBox.addView(card, LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(5) })
                }
            }

            renderAll()
        }
    }
}
