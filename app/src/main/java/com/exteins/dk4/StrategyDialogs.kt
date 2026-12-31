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
import org.json.JSONArray
import org.json.JSONObject
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Phase 3 Strategy & Fleet Command Hub (⚔ 전략 본부):
 *  Tab 0: 💰 황금 항로 — Live current-port TOP 6 exports & world discovered round-trip TOP 8 + 1-tap auto-sail
 *  Tab 1: ⚓ 함대 관제 — Main Fleet + all Regional Fleets (지방함대) HP/crew/supply/cargo dashboard
 *  Tab 2: 👥 항해사·선실 — Officer A/B EXP balance gauges + 4-mode optimal cabin assignment recommender
 *  Tab 3: 🗡 장비 도감 — 208-item equipment comparison, hidden stat bonuses, equip status & shop/treasure tracker
 */
object StrategyDialogs {

    private fun fmtNum(n: Long): String =
        NumberFormat.getNumberInstance(Locale.US).format(n)

    private fun fmtCoord10(lat10: Int, lon10: Int): String {
        val lat = lat10 / 10.0
        val lon = lon10 / 10.0
        val ns = if (lat >= 0) "N${abs(lat).roundToInt()}" else "S${abs(lat).roundToInt()}"
        val ew = if (lon >= 0) "E${abs(lon).roundToInt()}" else "W${abs(lon).roundToInt()}"
        return "$ns $ew"
    }

    private fun accessoryStatLabel(statType: Int): String = when (statType) {
        0 -> "조타·항속"
        1 -> "망대·관찰"
        2 -> "부관·설득"
        3 -> "측량술"
        4 -> "조선·수리"
        5 -> "선원·조범"
        6 -> "교역·협상"
        7 -> "선장·통솔"
        8 -> "포격·명중"
        13 -> "목공·수리"
        14 -> "의무·치료"
        15 -> "조리·보급"
        17 -> "사육·탐험"
        18 -> "예배·신앙"
        19 -> "참모·전술"
        20 -> "회계·상업"
        else -> "특수 능력"
    }

    private fun itemCatIcon(cat: Int): String = when (cat) {
        1 -> "✨"
        2 -> "⚔"
        3 -> "🛡"
        4 -> "🧭"
        5 -> "🗿"
        8 -> "👑"
        else -> "📦"
    }

    private fun itemCatName(cat: Int): String = when (cat) {
        1 -> "특수장비"
        2 -> "무기"
        3 -> "방어구"
        4 -> "장비품"
        5 -> "선수상"
        8 -> "패자의증표"
        else -> "아이템"
    }

    private fun makeGaugeBar(ratio: Double, width: Int = 10): String {
        val filled = (ratio.coerceIn(0.0, 1.0) * width).roundToInt()
        return "█".repeat(filled) + "░".repeat(width - filled)
    }

    private data class OfficerInfo(
        val id: Int,
        val name: String,
        val isProtag: Boolean,
        val lv: Int,
        val hp: Int,
        val aExp: Long,
        val bExp: Long,
        val str: Int,   // 체력
        val agi: Int,   // 민첩
        val cha: Int,   // 매력
        val intel: Int, // 지력
        val spi: Int,   // 정신
        val luck: Int,  // 운
        val equips: List<String>
    )

    private data class CabinRec(
        val cabin: String,
        val typeTag: String, // A or B
        val officerName: String,
        val score: Int,
        val reason: String
    )

    /**
     * Computes optimal non-overlapping cabin assignments for recruited officers
     * across 4 user-selectable presets: 0=항속, 1=전투, 2=교역, 3=A/B 균형 육성.
     */
    private fun computeCabinRecommendations(officers: List<OfficerInfo>, preset: Int): List<CabinRec> {
        if (officers.isEmpty()) return emptyList()

        data class CabinSpec(
            val name: String,
            val typeTag: String, // "A" grows 체/민/매, "B" grows 정/지/운
            val weight: Int,
            val scorer: (OfficerInfo) -> Int
        )

        val specs = when (preset) {
            0 -> listOf( // ⛵ 항속 특화
                CabinSpec("조타실 (항속 핵심)", "A", 10) { it.agi * 2 + it.str },
                CabinSpec("측량실 (자동항해·항속)", "B", 10) { it.intel * 2 + it.spi },
                CabinSpec("망대 (시야·발견)", "A", 9) { it.agi + it.luck + it.intel },
                CabinSpec("조리실 (식량 절약)", "B", 8) { it.cha + it.luck + it.spi },
                CabinSpec("목공실 (내구 회복)", "A", 7) { it.str * 2 + it.intel },
                CabinSpec("의무실 (피로·괴혈병)", "B", 7) { it.spi * 2 + it.intel },
                CabinSpec("부관실 (명령 보조)", "B", 6) { it.cha * 2 + it.intel }
            )
            1 -> listOf( // ⚔ 전투 특화
                CabinSpec("포격대 (포격 화력)", "A", 10) { it.agi * 2 + it.spi },
                CabinSpec("돌격대 (백병전 핵심)", "A", 10) { it.str * 2 + it.agi },
                CabinSpec("참모실 (전술·함대방어)", "B", 9) { it.intel * 2 + it.spi },
                CabinSpec("조타실 (회피·기동)", "A", 9) { it.agi * 2 + it.str },
                CabinSpec("목공실 (전투 중 수리)", "A", 8) { it.str * 2 + it.intel },
                CabinSpec("의무실 (선원 회복)", "B", 8) { it.spi * 2 + it.intel },
                CabinSpec("갑판·선장 보조", "A", 7) { it.str + it.cha + it.spi }
            )
            2 -> listOf( // 💰 교역 특화
                CabinSpec("회계실 (시세·이익 UP)", "B", 10) { it.intel * 2 + it.cha },
                CabinSpec("부관실 (교섭·할인)", "B", 9) { it.cha * 2 + it.intel },
                CabinSpec("조타실 (항해 시간 단축)", "A", 9) { it.agi * 2 + it.str },
                CabinSpec("측량실 (안전 자동항해)", "B", 9) { it.intel * 2 + it.spi },
                CabinSpec("조리실 (장거리 보급)", "B", 8) { it.cha + it.luck + it.spi },
                CabinSpec("예배실 (피로·재난 방지)", "B", 7) { it.spi * 2 + it.cha },
                CabinSpec("망대 (해적 회피·발견)", "A", 6) { it.agi + it.luck + it.intel }
            )
            else -> listOf( // ⚖ A/B 균형 육성
                CabinSpec("조타실 (A경험치 육성)", "A", 10) { it.agi * 2 + it.str },
                CabinSpec("측량실 (B경험치 육성)", "B", 10) { it.intel * 2 + it.spi },
                CabinSpec("포격대 (A경험치 육성)", "A", 9) { it.agi + it.str + it.spi },
                CabinSpec("회계실 (B경험치 육성)", "B", 9) { it.intel * 2 + it.cha },
                CabinSpec("망대 (A경험치 육성)", "A", 8) { it.agi + it.luck + it.intel },
                CabinSpec("참모실 (B경험치 육성)", "B", 8) { it.intel + it.spi * 2 },
                CabinSpec("목공실 (A경험치 육성)", "A", 7) { it.str * 2 + it.intel },
                CabinSpec("의무실 (B경험치 육성)", "B", 7) { it.spi * 2 + it.intel }
            )
        }

        val usedIds = HashSet<Int>()
        val result = ArrayList<CabinRec>()
        // Protagonist normally holds Captain seat; prioritize mates for sub-cabins first, fallback to protag if solo
        val pool = officers.filter { !it.isProtag }.ifEmpty { officers }

        for (spec in specs) {
            val candidates = pool.filter { it.id !in usedIds }
            if (candidates.isEmpty()) break
            val picked = candidates.maxByOrNull { o ->
                var score = spec.scorer(o)
                if (preset == 3) {
                    // Strongly reward placing A-lagging officers in A cabins and B-lagging officers in B cabins
                    val total = (o.aExp + o.bExp).coerceAtLeast(1L)
                    val aRatio = o.aExp.toDouble() / total.toDouble()
                    if (spec.typeTag == "A" && aRatio < 0.45) score += 80
                    if (spec.typeTag == "B" && aRatio > 0.55) score += 80
                }
                score
            } ?: break
            usedIds.add(picked.id)
            val baseScore = spec.scorer(picked) / 3
            val reason = if (preset == 3) {
                val tot = (picked.aExp + picked.bExp).coerceAtLeast(1L)
                val aPct = ((picked.aExp * 100.0) / tot).roundToInt()
                "현재 A:${aPct}% / B:${100 - aPct}% → ${spec.typeTag}계열 보강"
            } else {
                "적성 지수 $baseScore (체${picked.str}·민${picked.agi}·매${picked.cha}·지${picked.intel}·정${picked.spi})"
            }
            result.add(CabinRec(spec.name, spec.typeTag, picked.name, baseScore, reason))
        }
        return result
    }

    /**
     * Opens the unified 4-tab Strategy & Fleet Command Hub.
     * [initialTab]: 0=황금항로, 1=함대관제, 2=항해사/선실, 3=장비도감
     */
    fun showStrategyHubDialog(
        activity: Activity,
        config: RemasterConfig,
        initialTab: Int = 0,
        onDismiss: () -> Unit
    ) {
        val routesObj = try { JSONObject(NativeBridge.nativeGetTradeRoutesJson()) } catch (_: Exception) { JSONObject() }
        val cmdObj = try { JSONObject(NativeBridge.nativeGetFleetCommandJson()) } catch (_: Exception) { JSONObject() }

        val forceName = cmdObj.optString("playerForceName", "내 세력")
        val gold = cmdObj.optLong("gold", 0L)
        val fleetsArr = cmdObj.optJSONArray("fleets") ?: JSONArray()
        val officersArr = cmdObj.optJSONArray("officers") ?: JSONArray()
        val itemsArr = cmdObj.optJSONArray("items") ?: JSONArray()

        val officers = ArrayList<OfficerInfo>()
        for (i in 0 until officersArr.length()) {
            val o = officersArr.optJSONObject(i) ?: continue
            val st = o.optJSONArray("stats")
            val eqArr = o.optJSONArray("equips")
            val eqList = ArrayList<String>()
            if (eqArr != null) {
                for (j in 0 until eqArr.length()) {
                    val nm = eqArr.optJSONObject(j)?.optString("name", "") ?: ""
                    if (nm.isNotEmpty()) eqList.add(nm)
                }
            }
            officers.add(
                OfficerInfo(
                    id = o.optInt("id", 0),
                    name = o.optString("name", "항해사"),
                    isProtag = o.optBoolean("isProtag", false),
                    lv = o.optInt("lv", 1),
                    hp = o.optInt("hp", 50),
                    aExp = o.optLong("aExp", 0L),
                    bExp = o.optLong("bExp", 0L),
                    str = st?.optInt(0, 50) ?: 50,
                    agi = st?.optInt(1, 50) ?: 50,
                    cha = st?.optInt(2, 50) ?: 50,
                    intel = st?.optInt(3, 50) ?: 50,
                    spi = st?.optInt(4, 50) ?: 50,
                    luck = st?.optInt(5, 50) ?: 50,
                    equips = eqList
                )
            )
        }

        val d = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()

        var dialog: AlertDialog? = null
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(6), dp(10), dp(4))
        }

        // Top Navy Summary Header
        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF142A40.toInt())
            setPadding(dp(10), dp(7), dp(10), dp(7))
            addView(TextView(activity).apply {
                text = "⚔ $forceName 전략 본부   |   💰 ${fmtNum(gold)}G"
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
                setTextColor(0xFFFFDF7A.toInt())
            })
            val regionalCnt = (fleetsArr.length() - 1).coerceAtLeast(0)
            addView(TextView(activity).apply {
                text = "함대 ${fleetsArr.length()}개 (지방함대 ${regionalCnt}개)  ·  소속 항해사 ${officers.size}명  ·  발견 도시 ${routesObj.optInt("discoveredCount", 0)}곳"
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
            Button(activity).apply { text = "💰 황금항로"; isAllCaps = false; textSize = 10.5f; minHeight = dp(32); minimumHeight = dp(32) },
            Button(activity).apply { text = "⚓ 함대관제"; isAllCaps = false; textSize = 10.5f; minHeight = dp(32); minimumHeight = dp(32) },
            Button(activity).apply { text = "👥 항해사"; isAllCaps = false; textSize = 10.5f; minHeight = dp(32); minimumHeight = dp(32) },
            Button(activity).apply { text = "🗡 장비도감"; isAllCaps = false; textSize = 10.5f; minHeight = dp(32); minimumHeight = dp(32) }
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

        // Sub-filter strip (used by Tab 2 Cabin Presets & Tab 3 Item Categories)
        val subStrip = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val subScroll = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            addView(subStrip)
        }
        root.addView(subScroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(4) })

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

        var activeTab = initialTab.coerceIn(0, 3)
        var cabinPreset = 3  // Default: ⚖ A/B 균형 육성
        var itemFilter = 0   // 0=보유·장착, 1=무기, 2=방어구, 3=장비품, 4=선수상, 5=보물좌표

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

        fun addSectionTitle(title: String) {
            listBox.addView(TextView(activity).apply {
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

        fun startSailTo(cityId: Int, cityName: String) {
            dialog?.dismiss()
            NativeBridge.nativeStartAutoSail(cityId)
            Toast.makeText(activity, "⛵ $cityName(으)로 자동항해를 요청했습니다", Toast.LENGTH_SHORT).show()
            onDismiss()
        }

        lateinit var renderTab: () -> Unit

        renderTab = {
            tabBtns.forEachIndexed { idx, b -> b.alpha = if (idx == activeTab) 1.0f else 0.62f }
            subStrip.removeAllViews()
            listBox.removeAllViews()

            when (activeTab) {
                0 -> {
                    // Tab 0: 💰 황금 교역 항로 플래너
                    val inPort = routesObj.optBoolean("inPort", false)
                    val curPortId = routesObj.optInt("curPortId", -1)
                    val curPortName = routesObj.optString("curPortName", "")
                    val fromCur = routesObj.optJSONArray("fromCurrent") ?: JSONArray()
                    val roundTrips = routesObj.optJSONArray("roundTrips") ?: JSONArray()

                    if (fromCur.length() > 0) {
                        addSectionTitle("⚓ 현재 항구(${curPortName.ifEmpty { "출발지" }}) 출발 최고 수익 TOP ${fromCur.length()}")
                        for (i in 0 until fromCur.length()) {
                            val r = fromCur.optJSONObject(i) ?: continue
                            val toId = r.optInt("toId", -1)
                            val toName = r.optString("toName", "")
                            val toRegion = r.optString("toRegion", "")
                            val good = r.optString("good", "")
                            val buy = r.optInt("buy", 0)
                            val sell = r.optInt("sell", 0)
                            val profit = r.optInt("profit", 0)
                            val dist = r.optInt("dist", 0)
                            val boom = r.optBoolean("boom", false)

                            val card = makeCard(if (boom) 0xFFFFF1DB.toInt() else 0xFFEEF7FF.toInt())
                            card.addView(TextView(activity).apply {
                                val boomTag = if (boom) " 🔥유행!" else ""
                                text = "${i + 1}. 📦 $good → $toName ($toRegion)$boomTag"
                                textSize = 12f
                                setTypeface(null, Typeface.BOLD)
                                setTextColor(if (boom) 0xFF9C3D00.toInt() else 0xFF153B66.toInt())
                            })
                            card.addView(TextView(activity).apply {
                                text = "매입 ${fmtNum(buy.toLong())}G → 매각 ${fmtNum(sell.toLong())}G  |  개당 +${fmtNum(profit.toLong())}G  |  거리 $dist"
                                textSize = 10.5f
                                setTextColor(0xFF333333.toInt())
                                setPadding(0, dp(2), 0, 0)
                            })
                            if (inPort && toId >= 0) {
                                card.addView(Button(activity).apply {
                                    text = "⛵ $toName(으)로 즉시 자동항해 출항"
                                    isAllCaps = false
                                    textSize = 10.5f
                                    minHeight = dp(30)
                                    minimumHeight = dp(30)
                                    setOnClickListener { startSailTo(toId, toName) }
                                }, LinearLayout.LayoutParams(
                                    LinearLayout.LayoutParams.WRAP_CONTENT,
                                    LinearLayout.LayoutParams.WRAP_CONTENT
                                ).apply { topMargin = dp(4) })
                            }
                            listBox.addView(card)
                        }
                    }

                    addSectionTitle("🔁 발견 도시 황금 왕복 항로 TOP ${roundTrips.length()} (효율순)")
                    if (roundTrips.length() == 0) {
                        listBox.addView(TextView(activity).apply {
                            text = "아직 발견한 도시가 적어 왕복 항로를 계산할 수 없습니다.\n도시를 2곳 이상 방문하면 실시간 황금 항로가 자동 추천됩니다!"
                            textSize = 11.5f
                            setTextColor(0xFF666666.toInt())
                            setPadding(dp(8), dp(16), dp(8), dp(16))
                        })
                    } else {
                        for (i in 0 until roundTrips.length()) {
                            val t = roundTrips.optJSONObject(i) ?: continue
                            val aId = t.optInt("aId", -1)
                            val bId = t.optInt("bId", -1)
                            val aName = t.optString("aName", "")
                            val bName = t.optString("bName", "")
                            val abGood = t.optString("abGood", "")
                            val abProf = t.optInt("abProfit", 0)
                            val abBoom = t.optBoolean("abBoom", false)
                            val baGood = t.optString("baGood", "")
                            val baProf = t.optInt("baProfit", 0)
                            val baBoom = t.optBoolean("baBoom", false)
                            val tot = t.optInt("totalProfit", 0)
                            val dist = t.optInt("dist", 0)

                            val hasBoom = abBoom || baBoom
                            val card = makeCard(if (hasBoom) 0xFFFFF4DC.toInt() else 0xFFF3F7F2.toInt())
                            card.addView(TextView(activity).apply {
                                text = "${i + 1}. $aName ⇄ $bName   (왕복 +${fmtNum(tot.toLong())}G/개 · 거리 $dist)"
                                textSize = 12f
                                setTypeface(null, Typeface.BOLD)
                                setTextColor(0xFF1A4B2E.toInt())
                            })
                            card.addView(TextView(activity).apply {
                                val b1 = if (abBoom) " 🔥유행" else ""
                                val b2 = if (baBoom) " 🔥유행" else ""
                                text = "• $aName → $bName: [$abGood] (+${fmtNum(abProf.toLong())}G$b1)\n• $bName → $aName: [$baGood] (+${fmtNum(baProf.toLong())}G$b2)"
                                textSize = 10.5f
                                setTextColor(0xFF333333.toInt())
                                setPadding(0, dp(2), 0, 0)
                            })
                            if (inPort) {
                                val btnRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                                if (aId >= 0 && aId != curPortId) {
                                    btnRow.addView(Button(activity).apply {
                                        text = "⛵ $aName 출항"
                                        isAllCaps = false; textSize = 10f; minHeight = dp(28); minimumHeight = dp(28)
                                        setOnClickListener { startSailTo(aId, aName) }
                                    }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = dp(4) })
                                }
                                if (bId >= 0 && bId != curPortId) {
                                    btnRow.addView(Button(activity).apply {
                                        text = "⛵ $bName 출항"
                                        isAllCaps = false; textSize = 10f; minHeight = dp(28); minimumHeight = dp(28)
                                        setOnClickListener { startSailTo(bId, bName) }
                                    })
                                }
                                if (btnRow.childCount > 0) {
                                    card.addView(btnRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(3) })
                                }
                            }
                            listBox.addView(card)
                        }
                    }
                }

                1 -> {
                    // Tab 1: ⚓ 본대 & 지방함대 통합 관제실
                    if (fleetsArr.length() == 0) {
                        listBox.addView(TextView(activity).apply {
                            text = "현재 활성화된 함대 정보가 없습니다. 게임을 로드한 뒤 확인해 주세요."
                            textSize = 12f
                            setTextColor(0xFF666666.toInt())
                            setPadding(dp(8), dp(20), dp(8), dp(20))
                        })
                    } else {
                        var regionalCount = 0
                        for (i in 0 until fleetsArr.length()) {
                            val fl = fleetsArr.optJSONObject(i) ?: continue
                            val isMain = fl.optBoolean("isMain", false)
                            if (!isMain) regionalCount++
                            val adm = fl.optString("admiral", "함대장")
                            val curPort = fl.optString("curPort", "")
                            val tgtPort = fl.optString("targetPort", "")
                            val lat10 = fl.optInt("lat10", 0)
                            val lon10 = fl.optInt("lon10", 0)
                            val ships = fl.optJSONArray("ships") ?: JSONArray()

                            var totalHp = 0
                            var totalMaxHp = 0
                            var totalCrew = 0
                            for (s in 0 until ships.length()) {
                                val sh = ships.optJSONObject(s) ?: continue
                                totalHp += sh.optInt("hp", 0)
                                totalMaxHp += sh.optInt("maxHp", 1)
                                totalCrew += sh.optInt("crew", 0)
                            }

                            val card = makeCard(if (isMain) 0xFFEAF4FF.toInt() else 0xFFFFF7E6.toInt())
                            val titleTag = if (isMain) "👑 본대" else "🧭 지방함대 #$regionalCount"
                            val locStr = when {
                                curPort.isNotEmpty() && tgtPort.isNotEmpty() && tgtPort != curPort -> "$curPort → $tgtPort"
                                curPort.isNotEmpty() -> "거점/정박: $curPort"
                                else -> "해상 ${fmtCoord10(lat10, lon10)}"
                            }
                            card.addView(TextView(activity).apply {
                                text = "$titleTag — $adm  (${ships.length()}척 · 선원 ${totalCrew}명)"
                                textSize = 12.5f
                                setTypeface(null, Typeface.BOLD)
                                setTextColor(if (isMain) 0xFF0E437A.toInt() else 0xFF7A4800.toInt())
                            })
                            card.addView(TextView(activity).apply {
                                val hpPct = if (totalMaxHp > 0) (totalHp * 100 / totalMaxHp) else 100
                                text = "📍 $locStr  |  전체 내구 $totalHp/$totalMaxHp (${hpPct}%)"
                                textSize = 10.5f
                                setTextColor(0xFF455A64.toInt())
                                setPadding(0, dp(1), 0, dp(4))
                            })

                            for (s in 0 until ships.length()) {
                                val sh = ships.optJSONObject(s) ?: continue
                                val sName = sh.optString("name", "함선")
                                val cls = sh.optString("cls", "")
                                val hp = sh.optInt("hp", 0)
                                val maxHp = sh.optInt("maxHp", 1).coerceAtLeast(1)
                                val pct = (hp * 100) / maxHp
                                val crew = sh.optInt("crew", 0)
                                val food = sh.optInt("food", 0)
                                val water = sh.optInt("water", 0)
                                val fat = sh.optInt("fat", 0)
                                val cargo = sh.optJSONArray("cargo")

                                val hpIcon = when {
                                    pct >= 65 -> "🟢"
                                    pct >= 35 -> "🟡"
                                    else -> "🔴"
                                }
                                val cargoItems = ArrayList<String>()
                                if (cargo != null) {
                                    for (c in 0 until cargo.length()) {
                                        val cg = cargo.optJSONObject(c) ?: continue
                                        cargoItems.add("${cg.optString("good")}×${cg.optInt("qty")}")
                                    }
                                }
                                val cargoLine = if (cargoItems.isNotEmpty()) "\n   📦 적재: ${cargoItems.joinToString(", ")}" else ""
                                card.addView(TextView(activity).apply {
                                    text = "$hpIcon $sName ($cls)  내구 $hp/$maxHp($pct%) · 선원 $crew · 🍖$food 💧$water 😓$fat$cargoLine"
                                    textSize = 10.5f
                                    setTextColor(if (pct < 35 || fat >= 75) 0xFFB01E1E.toInt() else 0xFF263238.toInt())
                                    setPadding(dp(4), dp(2), 0, dp(2))
                                })
                            }
                            listBox.addView(card)
                        }

                        if (regionalCount == 0) {
                            listBox.addView(TextView(activity).apply {
                                text = "💡 아직 편성된 지방함대가 없습니다.\n항구 조선소에서 예비 함선과 부관급 항해사로 지방함대를 결성하면 이곳에서 모든 지방함대의 위치·내구·적재 화물을 한눈에 관제할 수 있습니다."
                                textSize = 11f
                                setTextColor(0xFF556677.toInt())
                                setBackgroundColor(0xFFF2F5F8.toInt())
                                setPadding(dp(9), dp(7), dp(9), dp(7))
                            })
                        }
                    }
                }

                2 -> {
                    // Tab 2: 👥 항해사 A/B 성장 시각화 & 원터치 선실 자동 배치 추천
                    val presetNames = arrayOf("⛵ 항속 특화", "⚔ 전투 특화", "💰 교역 특화", "⚖ A/B 균형 육성")
                    presetNames.forEachIndexed { idx, label ->
                        subStrip.addView(makeChip(label, cabinPreset == idx) {
                            cabinPreset = idx
                            renderTab()
                        })
                    }

                    val recs = computeCabinRecommendations(officers, cabinPreset)
                    addSectionTitle("🧭 추천 선실 배치 (${presetNames[cabinPreset]})")
                    if (recs.isEmpty()) {
                        listBox.addView(TextView(activity).apply {
                            text = "소속 항해사가 없습니다."
                            textSize = 11.5f
                            setPadding(dp(6), dp(8), dp(6), dp(8))
                        })
                    } else {
                        val recCard = makeCard(0xFFEAF6EE.toInt())
                        for (r in recs) {
                            recCard.addView(TextView(activity).apply {
                                text = "• ${r.cabin} → ${r.officerName}  (${r.reason})"
                                textSize = 10.5f
                                setTextColor(0xFF1D472B.toInt())
                                setPadding(0, dp(1), 0, dp(1))
                            })
                        }
                        listBox.addView(recCard)
                    }

                    addSectionTitle("👥 소속 항해사 A/B 경험치 균형 & 능력치 (${officers.size}명)")
                    for (o in officers) {
                        val totalExp = (o.aExp + o.bExp).coerceAtLeast(1L)
                        val aRatio = o.aExp.toDouble() / totalExp.toDouble()
                        val aPct = (aRatio * 100.0).roundToInt()
                        val bPct = 100 - aPct
                        val balanceAdvice = when {
                            o.aExp + o.bExp < 200L -> "초기 성장 단계 (자유 배치)"
                            aPct >= 62 -> "⚠️ A편중 → 측량·회계·참모·의무실(B) 권장"
                            bPct >= 62 -> "⚠️ B편중 → 조타·망대·포격·돌격실(A) 권장"
                            else -> "✅ A/B 성장 균형 양호"
                        }

                        val card = makeCard(if (o.isProtag) 0xFFFFF8E1.toInt() else 0xFFF4F7FA.toInt())
                        card.addView(TextView(activity).apply {
                            val icon = if (o.isProtag) "👑" else "⚓"
                            text = "$icon ${o.name}   Lv.${o.lv}   HP ${o.hp}"
                            textSize = 12f
                            setTypeface(null, Typeface.BOLD)
                            setTextColor(0xFF173A5E.toInt())
                        })
                        card.addView(TextView(activity).apply {
                            text = "체${o.str} · 민${o.agi} · 매${o.cha}  |  지${o.intel} · 정${o.spi} · 운${o.luck}"
                            textSize = 10.5f
                            setTextColor(0xFF2B3E50.toInt())
                            setPadding(0, dp(2), 0, dp(1))
                        })
                        card.addView(TextView(activity).apply {
                            text = "A(체·민·매) ${makeGaugeBar(aRatio, 10)} B(정·지·운)   [$aPct% : $bPct%]\n$balanceAdvice"
                            textSize = 10f
                            setTextColor(if (aPct >= 62 || bPct >= 62) 0xFFA44800.toInt() else 0xFF2E6B3E.toInt())
                        })
                        if (o.equips.isNotEmpty()) {
                            card.addView(TextView(activity).apply {
                                text = "🗡 장착 장비: ${o.equips.joinToString(", ")}"
                                textSize = 10f
                                setTextColor(0xFF455A64.toInt())
                                setPadding(0, dp(2), 0, 0)
                            })
                        }
                        listBox.addView(card)
                    }
                }

                else -> {
                    // Tab 3: 🗡 장비 도감 · 효과 비교 관리자
                    val filterLabels = arrayOf("🎒 보유·장착", "⚔ 무기", "🛡 방어구", "🧭 장비품", "🗿 선수상", "🗺 숨겨진 보물")
                    filterLabels.forEachIndexed { idx, label ->
                        subStrip.addView(makeChip(label, itemFilter == idx) {
                            itemFilter = idx
                            renderTab()
                        })
                    }

                    val parsed = ArrayList<JSONObject>()
                    for (i in 0 until itemsArr.length()) {
                        val it = itemsArr.optJSONObject(i) ?: continue
                        val cat = it.optInt("cat", 0)
                        val owned = it.optBoolean("owned", false)
                        val hasCoord = it.optBoolean("hasCoord", false)
                        val match = when (itemFilter) {
                            0 -> owned
                            1 -> cat == 2
                            2 -> cat == 3
                            3 -> cat == 4 || cat == 1
                            4 -> cat == 5
                            else -> hasCoord && !owned
                        }
                        if (match) parsed.add(it)
                    }
                    parsed.sortWith(
                        compareByDescending<JSONObject> { it.optBoolean("owned", false) }
                            .thenByDescending { it.optInt("bonus", 0) }
                            .thenByDescending { it.optLong("price", 0L) }
                    )

                    if (parsed.isEmpty()) {
                        listBox.addView(TextView(activity).apply {
                            text = if (itemFilter == 0) {
                                "현재 보유하거나 장착 중인 장비가 없습니다.\n상단 [⚔ 무기 / 🛡 방어구 / 🧭 장비품 / 🗺 숨겨진 보물] 탭에서 전체 성능과 입수처를 비교해 보세요!"
                            } else {
                                "해당 분류에 표시할 장비가 없습니다."
                            }
                            textSize = 11.5f
                            setTextColor(0xFF666666.toInt())
                            gravity = Gravity.CENTER
                            setPadding(dp(12), dp(24), dp(12), dp(24))
                        })
                    } else {
                        for (it in parsed) {
                            val name = it.optString("name", "")
                            val cat = it.optInt("cat", 0)
                            val price = it.optLong("price", 0L)
                            val statType = it.optInt("stat", 0)
                            val bonus = it.optInt("bonus", 0)
                            val owned = it.optBoolean("owned", false)
                            val eqBy = it.optString("eqBy", "")
                            val shop = it.optString("shop", "")
                            val hasCoord = it.optBoolean("hasCoord", false)
                            val lat10 = it.optInt("lat10", 0)
                            val lon10 = it.optInt("lon10", 0)
                            val sea = it.optInt("sea", 8)

                            val effectStr = when {
                                cat == 2 && bonus > 0 -> "⚔ 검투 +$bonus"
                                cat == 3 && bonus > 0 -> "🛡 방어 +$bonus"
                                cat == 4 && bonus > 0 -> "✨ ${accessoryStatLabel(statType)} +$bonus"
                                cat == 5 -> "🗿 함선 선수상 특수효과"
                                cat == 1 -> "✨ 항해·함대 특수효과"
                                else -> itemCatName(cat)
                            }
                            val locStr = when {
                                eqBy.isNotEmpty() -> "✅ 장착 중 ($eqBy)"
                                owned -> "🎒 보유 중 (미장착)"
                                shop.isNotEmpty() -> "🏪 $shop 길드 (${fmtNum(price)}G)"
                                hasCoord -> {
                                    val seaName = Dh4GuideData.SEA_AREA_NAMES.getOrElse(sea) { "해역" }
                                    if (config.discoveryCoordHintEnabled) {
                                        "🗺 $seaName 보물 (${fmtCoord10(lat10, lon10)})"
                                    } else {
                                        "🗺 $seaName 탐색 보물 (설정에서 좌표 힌트 ON 가능)"
                                    }
                                }
                                else -> "📜 길드·이벤트·보물지도 입수 (${fmtNum(price)}G)"
                            }

                            val card = makeCard(
                                when {
                                    eqBy.isNotEmpty() -> 0xFFE8F6EC.toInt()
                                    owned -> 0xFFEAF4FF.toInt()
                                    else -> 0xFFF6F6F6.toInt()
                                }
                            )
                            card.addView(TextView(activity).apply {
                                text = "${itemCatIcon(cat)} $name   [$effectStr]"
                                textSize = 12f
                                setTypeface(null, Typeface.BOLD)
                                setTextColor(if (owned) 0xFF144B2A.toInt() else 0xFF2B3E50.toInt())
                            })
                            card.addView(TextView(activity).apply {
                                text = locStr
                                textSize = 10.5f
                                setTextColor(0xFF4A5A6A.toInt())
                                setPadding(0, dp(2), 0, 0)
                            })
                            listBox.addView(card)
                        }
                    }
                }
            }
        }

        tabBtns.forEachIndexed { idx, btn ->
            btn.setOnClickListener {
                activeTab = idx
                renderTab()
            }
        }

        renderTab()

        dialog = AlertDialog.Builder(activity)
            .setTitle("⚔ 전략 본부 — 황금항로 · 함대 · 항해사 · 장비")
            .setView(outerScroll)
            .setPositiveButton("닫기", null)
            .setOnDismissListener { onDismiss() }
            .create()
        dialog.show()
    }
}
