package com.exteins.dk4

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Typeface
import android.view.Gravity
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * UI dialogs for Phase 2 Extended Discovery & Rumor System (210+ discoveries):
 * 1) Celebration Discovery Card popup when a new discovery is found via ocean Search.
 * 2) 5-Category / 7-Sea Explorer's Encyclopedia, Tavern Rumor Notebook & Port Guild Report UI.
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
     * Rich celebration popup shown immediately upon discovering a new landmark/creature/relic.
     */
    fun showDiscoveryCardDialog(
        activity: Activity,
        engine: DiscoveryEngine,
        discovery: DiscoveryEngine.Discovery,
        isNewDiscovery: Boolean = true,
        onOpenJournal: (() -> Unit)? = null,
        onDismiss: () -> Unit = {}
    ) {
        val d = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFFFFF9EC.toInt())
        }

        // Top Nautical Banner
        val banner = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF15324E.toInt())
            setPadding(dp(16), dp(12), dp(16), dp(12))
            addView(TextView(activity).apply {
                text = if (isNewDiscovery) {
                    "✨ 새로운 대발견물 발견!"
                } else {
                    "📖 대발견물 기록"
                }
                textSize = 11.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(0xFFFFD86B.toInt())
            })
            addView(TextView(activity).apply {
                text = "${discovery.catIcon} ${discovery.name}"
                textSize = 18f
                setTypeface(null, Typeface.BOLD)
                setTextColor(0xFFFFFFFF.toInt())
                setPadding(0, dp(3), 0, dp(2))
            })
            addView(TextView(activity).apply {
                val stars = DiscoveryEngine.starsText(discovery.stars)
                val coord = DiscoveryEngine.formatCoord(discovery.lat, discovery.lon)
                text = "$stars   |   ${discovery.seaName} ($coord)   |   ${discovery.catName}"
                textSize = 11.5f
                setTextColor(0xFFCDE6FF.toInt())
            })
        }
        root.addView(banner)

        // Lore & Details Body
        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }

        body.addView(TextView(activity).apply {
            text = discovery.lore
            textSize = 13f
            setTextColor(0xFF232323.toInt())
            setLineSpacing(dp(3).toFloat(), 1.0f)
            setPadding(0, 0, 0, dp(10))
        })

        // Rumor Quote Box
        body.addView(TextView(activity).apply {
            text = "📜 주점·도서관 기록: \"${discovery.rumor}\""
            textSize = 11.5f
            setTypeface(null, Typeface.ITALIC)
            setTextColor(0xFF5A4A2E.toInt())
            setBackgroundColor(0xFFF3E8CF.toInt())
            setPadding(dp(10), dp(7), dp(10), dp(7))
        })

        // Reward & Rank Box
        val reported = engine.isReported(discovery.id)
        val statusText = if (reported) {
            "✅ 항구 길드 보고 완료 (보상 ${fmtGold(discovery.rewardGold.toLong())}G 수령)"
        } else {
            "💰 항구 입항 후 길드 보고 보상: +${fmtGold(discovery.rewardGold.toLong())}G"
        }
        body.addView(TextView(activity).apply {
            text = "$statusText\n🏆 ${engine.currentRankTitle()}  (${engine.discoveredCount()} / ${engine.totalCount()})"
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(if (reported) 0xFF1F6F3D.toInt() else 0xFF8C4A00.toInt())
            setPadding(0, dp(10), 0, 0)
        })

        root.addView(body)

        val builder = AlertDialog.Builder(activity)
            .setView(ScrollView(activity).apply { addView(root) })
            .setPositiveButton("확인", null)
            .setOnDismissListener { onDismiss() }

        if (onOpenJournal != null) {
            builder.setNeutralButton("📖 대발견물 도감") { _, _ ->
                onOpenJournal()
            }
        }
        builder.show()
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
        val d = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(6), dp(10), dp(4))
        }

        // 1) Explorer Header Summary Card
        val headerCard = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF142A40.toInt())
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        val headerLine1 = TextView(activity).apply {
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(0xFFFFDF7A.toInt())
        }
        val headerLine2 = TextView(activity).apply {
            textSize = 11f
            setTextColor(0xFFE3F0FF.toInt())
            setPadding(0, dp(2), 0, 0)
        }
        val headerLine3 = TextView(activity).apply {
            textSize = 10.5f
            setTextColor(0xFFA8CCE8.toInt())
            setPadding(0, dp(2), 0, 0)
        }
        headerCard.addView(headerLine1)
        headerCard.addView(headerLine2)
        headerCard.addView(headerLine3)
        root.addView(headerCard, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(6) })

        // 2) Context Action Row (Port Report + Tavern Rumor, or Ocean Search)
        val actionBar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val primaryActionBtn = Button(activity).apply {
            isAllCaps = false
            textSize = 11f
            setPadding(dp(6), dp(2), dp(6), dp(2))
            minHeight = dp(34)
            minimumHeight = dp(34)
        }
        val secondaryActionBtn = Button(activity).apply {
            isAllCaps = false
            textSize = 11f
            setPadding(dp(6), dp(2), dp(6), dp(2))
            minHeight = dp(34)
            minimumHeight = dp(34)
        }
        actionBar.addView(primaryActionBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(4) })
        actionBar.addView(secondaryActionBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(actionBar, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(5) })

        // 3) Main Tabs: Rumors | Discovered | All 210
        val tabBar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val tabRumorBtn = Button(activity).apply {
            isAllCaps = false; textSize = 11f; minHeight = dp(32); minimumHeight = dp(32)
        }
        val tabFoundBtn = Button(activity).apply {
            isAllCaps = false; textSize = 11f; minHeight = dp(32); minimumHeight = dp(32)
        }
        val tabAllBtn = Button(activity).apply {
            isAllCaps = false; textSize = 11f; minHeight = dp(32); minimumHeight = dp(32)
        }
        tabBar.addView(tabRumorBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(3) })
        tabBar.addView(tabFoundBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(3) })
        tabBar.addView(tabAllBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(tabBar, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(4) })

        // 4) Sea & Category Filter Strips
        var activeTab = if (engine.unreportedCount() > 0 || engine.discoveredCount() > 0) 1 else 0
        var filterSea = -1   // -1 = all, 0..6
        var filterCat = -1   // -1 = all, 0..4

        val seaStrip = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val seaScroll = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            addView(seaStrip)
        }
        root.addView(seaScroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(3) })

        val catStrip = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val catScroll = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            addView(catStrip)
        }
        root.addView(catScroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(4) })

        // 5) Entry List inside single outer ScrollView (prevents clipping on landscape phones!)
        val listBox = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(2), dp(2), dp(2), dp(14))
        }
        root.addView(listBox, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))
        val outerScroll = ScrollView(activity).apply {
            isScrollbarFadingEnabled = false
            addView(root)
        }

        lateinit var renderAll: () -> Unit

        fun makeChip(label: String, selected: Boolean, onClick: () -> Unit): TextView {
            return TextView(activity).apply {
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
        }

        renderAll = render@{
            val total = engine.totalCount().coerceAtLeast(1)
            val found = engine.discoveredCount()
            val pct = ((found * 100.0) / total).roundToInt()
            val unrepCnt = engine.unreportedCount()
            val unrepGold = engine.unreportedGoldTotal()

            headerLine1.text = "${engine.currentRankTitle()}   ($found / $total · $pct%)"
            headerLine2.text = "미보고 ${unrepCnt}건 (+${fmtGold(unrepGold.toLong())}G) | 소문 ${engine.rumorCount()}건 | 누적 ${fmtGold(engine.totalGoldEarned)}G"
            val locText = if (inPort) {
                val seaLabel = Dh4GuideData.SEA_AREA_NAMES.getOrElse(portSeaArea) { "" }
                "현재 항구: ${if (portName.isNotEmpty()) portName else "정박 중"} ($seaLabel)"
            } else {
                "현재 해역: ${DiscoveryEngine.formatCoord(playerLat.roundToInt(), playerLon.roundToInt())}"
            }
            headerLine3.text = "👁 관찰력(지+운): $obsStat (탐색 반경 ${"%.1f".format(engine.detectionRadiusDeg(obsStat))}°)  |  $locText"

            // Context Action Buttons
            if (inPort) {
                primaryActionBtn.text = if (unrepCnt > 0) {
                    "📜 길드 일괄 보고 (+${fmtGold(unrepGold.toLong())}G)"
                } else {
                    "📜 미보고 발견물 없음"
                }
                primaryActionBtn.isEnabled = unrepCnt > 0
                primaryActionBtn.setOnClickListener {
                    val res = engine.reportAllPending()
                    if (res.count > 0) {
                        Toast.makeText(
                            activity,
                            "💰 대발견물 ${res.count}건 보고 완료! +${fmtGold(res.goldEarned.toLong())}G 획득 (${res.rankTitle})",
                            Toast.LENGTH_LONG
                        ).show()
                        renderAll()
                    } else {
                        Toast.makeText(activity, "보고할 대발견물이 없거나 게임이 로드되지 않았습니다.", Toast.LENGTH_SHORT).show()
                    }
                }

                val seaLabel = Dh4GuideData.SEA_AREA_NAMES.getOrElse(portSeaArea) { "해역" }
                secondaryActionBtn.text = "🍺 주점 소문 듣기 ($seaLabel)"
                secondaryActionBtn.isEnabled = portSeaArea in 0..6
                secondaryActionBtn.setOnClickListener {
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
                primaryActionBtn.isEnabled = true
                primaryActionBtn.setOnClickListener {
                    when (val res = engine.trySearchAt(playerLat, playerLon, obsStat)) {
                        is DiscoveryEngine.SearchOutcome.Discovered -> {
                            renderAll()
                            showDiscoveryCardDialog(activity, engine, res.discovery, isNewDiscovery = true)
                        }
                        is DiscoveryEngine.SearchOutcome.NeedsHigherObs -> {
                            Toast.makeText(
                                activity,
                                "👁 근처에 희귀 대발견물이 있으나 관찰력(지+운) ${res.discovery.minObs} 이상 필요 (현재 ${res.curObs}) — 더 가까이 접근해 탐색해 보세요!",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                        is DiscoveryEngine.SearchOutcome.WarmHint -> {
                            Toast.makeText(
                                activity,
                                "🧭 파수대 보고: ${res.compass}쪽 약 ${"%.1f".format(res.distDeg)}° 방향에 미발견 기척이 있습니다!",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                        DiscoveryEngine.SearchOutcome.NothingNearby -> {
                            Toast.makeText(activity, "주변 해역에는 미발견 대발견물 반응이 없습니다.", Toast.LENGTH_SHORT).show()
                        }
                    }
                }

                secondaryActionBtn.text = if (unrepCnt > 0) {
                    "🏛 미보고 ${unrepCnt}건 (입항 시 보고)"
                } else {
                    "🏛 항구 입항 시 보고·소문"
                }
                secondaryActionBtn.isEnabled = true
                secondaryActionBtn.setOnClickListener {
                    Toast.makeText(
                        activity,
                        if (unrepCnt > 0) "아무 항구에나 입항해 도감을 열면 +${fmtGold(unrepGold.toLong())}G를 즉시 받을 수 있습니다!"
                        else "항구에 입항하면 해역 주점·도서관 소문을 듣고 발견물을 보고할 수 있습니다.",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }

            // Tab labels & highlights
            val rumorPendingCount = engine.allEntries().count { engine.hasRumor(it.id) && !engine.isDiscovered(it.id) }
            tabRumorBtn.text = "📜 소문 ($rumorPendingCount)"
            tabFoundBtn.text = "🏛 도감 ($found)"
            tabAllBtn.text = "🌍 전체 (${engine.totalCount()})"
            tabRumorBtn.alpha = if (activeTab == 0) 1.0f else 0.65f
            tabFoundBtn.alpha = if (activeTab == 1) 1.0f else 0.65f
            tabAllBtn.alpha = if (activeTab == 2) 1.0f else 0.65f

            // Filter Chips: Seas
            seaStrip.removeAllViews()
            seaStrip.addView(makeChip("전해역", filterSea == -1) { filterSea = -1; renderAll() })
            Dh4GuideData.SEA_AREA_NAMES.forEachIndexed { idx, name ->
                val shortName = name.replace("아프리카", "아프리")
                seaStrip.addView(makeChip(shortName, filterSea == idx) { filterSea = idx; renderAll() })
            }

            // Filter Chips: Categories
            catStrip.removeAllViews()
            catStrip.addView(makeChip("전분류", filterCat == -1) { filterCat = -1; renderAll() })
            DiscoveryEngine.CATEGORY_NAMES.forEachIndexed { idx, name ->
                val icon = DiscoveryEngine.CATEGORY_ICONS[idx]
                catStrip.addView(makeChip("$icon$name", filterCat == idx) { filterCat = idx; renderAll() })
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
                val emptyMsg = when (activeTab) {
                    0 -> "수집된 미발견 소문이 없습니다.\n항구에 입항하거나 상단 [🍺 주점 소문 듣기]를 눌러 단서를 얻어보세요!"
                    1 -> "아직 발견한 대발견물이 없습니다.\n소문을 따라 해역에 접근한 뒤 해상 [탐색] 버튼을 눌러보세요!"
                    else -> "선택한 필터 조건에 해당하는 항목이 없습니다."
                }
                listBox.addView(TextView(activity).apply {
                    text = emptyMsg
                    textSize = 12f
                    setTextColor(0xFF666666.toInt())
                    gravity = Gravity.CENTER
                    setPadding(dp(12), dp(28), dp(12), dp(28))
                })
                return@render
            }

            for (item in shown) {
                val isFound = engine.isDiscovered(item.id)
                val isRep = engine.isReported(item.id)
                val isRumor = engine.hasRumor(item.id)
                val stars = DiscoveryEngine.starsText(item.stars)
                val coordStr = DiscoveryEngine.formatCoord(item.lat, item.lon)

                val card = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    val bg = when {
                        isFound && !isRep -> 0xFFFFF4D9.toInt()
                        isFound -> 0xFFEAF7EE.toInt()
                        isRumor -> 0xFFF3F6FA.toInt()
                        else -> 0xFFF5F5F5.toInt()
                    }
                    setBackgroundColor(bg)
                    setPadding(dp(9), dp(7), dp(9), dp(7))
                }

                when {
                    isFound -> {
                        val badge = if (isRep) "✅ 보고완료" else "💰 미보고 +${fmtGold(item.rewardGold.toLong())}G"
                        card.addView(TextView(activity).apply {
                            text = "${item.catIcon} ${item.name}  $stars   [$badge]"
                            textSize = 12f
                            setTypeface(null, Typeface.BOLD)
                            setTextColor(if (isRep) 0xFF1A5A32.toInt() else 0xFF8C4A00.toInt())
                        })
                        card.addView(TextView(activity).apply {
                            text = "${item.seaName} ($coordStr) · ${item.catName}"
                            textSize = 10.5f
                            setTextColor(0xFF4A5A6A.toInt())
                        })
                        card.addView(TextView(activity).apply {
                            text = item.lore
                            textSize = 11f
                            setTextColor(0xFF2B2B2B.toInt())
                            setPadding(0, dp(2), 0, 0)
                        })
                        card.isClickable = true
                        card.setOnClickListener {
                            showDiscoveryCardDialog(activity, engine, item, isNewDiscovery = false)
                        }
                    }

                    isRumor -> {
                        card.addView(TextView(activity).apply {
                            text = "📜 ${item.catIcon} ${item.name}  $stars  (${item.seaName})"
                            textSize = 12f
                            setTypeface(null, Typeface.BOLD)
                            setTextColor(0xFF1B3F66.toInt())
                        })
                        card.addView(TextView(activity).apply {
                            text = "\"${item.rumor}\""
                            textSize = 11f
                            setTypeface(null, Typeface.ITALIC)
                            setTextColor(0xFF333333.toInt())
                            setPadding(0, dp(2), 0, dp(2))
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
                            hintParts.add("📍 소문 추리 모드")
                        }
                        card.addView(TextView(activity).apply {
                            text = hintParts.joinToString("  |  ")
                            textSize = 10f
                            setTextColor(0xFF5A6B7C.toInt())
                        })
                    }

                    else -> {
                        val title = if (config.discoveryCoordHintEnabled) {
                            "❓ ${item.name}  $stars  ($coordStr)"
                        } else {
                            "❓ ???  $stars  (${item.seaName} · ${item.catName})"
                        }
                        card.addView(TextView(activity).apply {
                            text = title
                            textSize = 11.5f
                            setTypeface(null, Typeface.BOLD)
                            setTextColor(0xFF666666.toInt())
                        })
                        card.addView(TextView(activity).apply {
                            text = if (config.discoveryCoordHintEnabled) {
                                "\"${item.rumor}\""
                            } else {
                                "${item.seaName} 해역 항구의 주점·도서관에서 소문을 수집하거나 직접 탐색하세요."
                            }
                            textSize = 10.5f
                            setTextColor(0xFF7A7A7A.toInt())
                            setPadding(0, dp(1), 0, 0)
                        })
                    }
                }

                listBox.addView(card, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(5) })
            }
        }

        tabRumorBtn.setOnClickListener { activeTab = 0; renderAll() }
        tabFoundBtn.setOnClickListener { activeTab = 1; renderAll() }
        tabAllBtn.setOnClickListener { activeTab = 2; renderAll() }

        renderAll()

        AlertDialog.Builder(activity)
            .setTitle("🗿 대발견물 도감 · 주점 소문 (${engine.discoveredCount()}/${engine.totalCount()})")
            .setView(outerScroll)
            .setPositiveButton("닫기", null)
            .setOnDismissListener { onDismiss() }
            .show()
    }
}
