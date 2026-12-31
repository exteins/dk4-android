package com.exteins.dk4

import android.app.Activity
import android.view.Gravity
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Phase 3 Strategy & Fleet Command Hub (⚔ 전략 본부) restyled in authentic DH4PK Dk4Theme:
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
        val str: Int,
        val agi: Int,
        val cha: Int,
        val intel: Int,
        val spi: Int,
        val luck: Int,
        val equips: List<String>
    )

    private data class FlagshipCabin(
        val slot: Int,
        val kind: Int,
        var occupantId: Int
    )

    private data class CabinRec(
        val slot: Int,         // actual flagship cabin slot (0..30), or -1 if preview-only
        val cabin: String,
        val typeTag: String,
        val officerId: Int,
        val officerName: String,
        val score: Int,
        val reason: String
    )

    private fun cabinKindInfo(kind: Int): Triple<String, String, (OfficerInfo) -> Int> = when (kind) {
        0 -> Triple("돛대 (조범·항속)", "A") { it.agi * 2 + it.str }
        1 -> Triple("파수대 (망대·시야)", "A") { it.agi + it.luck + it.intel }
        2 -> Triple("갑판 (생명·보조)", "A") { it.str * 2 + it.cha }
        3 -> Triple("측량실 (자동항해·항속)", "B") { it.intel * 2 + it.spi }
        4 -> Triple("조타실 (키·항속 핵심)", "A") { it.agi * 2 + it.str }
        6 -> Triple("부관실 (명령·교섭)", "B") { it.cha * 2 + it.intel }
        7 -> Triple("해병대기실 (백병전)", "A") { it.str * 2 + it.agi }
        8 -> Triple("무장포대 (포격 화력)", "A") { it.agi * 2 + it.spi }
        13 -> Triple("재목실 (목공·수리)", "A") { it.str * 2 + it.intel }
        14 -> Triple("진료실 (의무·회복)", "B") { it.spi * 2 + it.intel }
        15 -> Triple("조리실 (식량 절약)", "B") { it.cha + it.luck + it.spi }
        17 -> Triple("사육실 (식량 보급)", "B") { it.cha + it.intel + it.luck }
        18 -> Triple("예배실 (피로·재난 방지)", "B") { it.spi * 2 + it.cha }
        19 -> Triple("참모실 (전술·함대방어)", "B") { it.intel * 2 + it.spi }
        20 -> Triple("회계실 (시세·이익 UP)", "B") { it.intel * 2 + it.cha }
        else -> Triple("선실 #$kind", "A") { it.str + it.agi + it.intel }
    }

    private fun computeCabinRecommendations(
        officers: List<OfficerInfo>,
        cabins: List<FlagshipCabin>,
        regionalAdmirals: Set<Int>,
        preset: Int
    ): List<CabinRec> {
        if (officers.isEmpty()) return emptyList()

        // Priority order of CabinKind IDs per preset
        val kindPriority: List<Int> = when (preset) {
            0 -> listOf(4, 3, 1, 0, 15, 13, 14, 6, 18, 20, 19, 8, 7, 17, 2)       // ⛵ 항속 특화
            1 -> listOf(8, 7, 19, 4, 13, 14, 3, 1, 6, 0, 18, 15, 20, 2, 17)       // ⚔ 전투 특화
            2 -> listOf(20, 6, 4, 3, 15, 18, 1, 17, 14, 13, 0, 19, 8, 7, 2)       // 💰 교역 특화
            else -> listOf(4, 3, 8, 20, 1, 19, 13, 14, 0, 6, 7, 15, 18, 17, 2)    // ⚖ A/B 균형 육성
        }

        // Exclude protagonist (stays in 함장실 kind==5) & regional fleet admirals
        val pool = officers.filter { !it.isProtag && it.id !in regionalAdmirals }
        if (pool.isEmpty()) return emptyList()

        // Build ordered list of real assignable flagship cabin slots (excluding 함장실 kind==5)
        val realSlots = cabins.filter { it.kind != 5 }.sortedBy { c ->
            val idx = kindPriority.indexOf(c.kind)
            if (idx >= 0) idx else 99
        }

        val usedIds = HashSet<Int>()
        val result = ArrayList<CabinRec>()

        for (cab in realSlots) {
            val candidates = pool.filter { it.id !in usedIds }
            if (candidates.isEmpty()) break
            val (name, typeTag, scorer) = cabinKindInfo(cab.kind)
            val picked = candidates.maxByOrNull { o ->
                var score = scorer(o)
                if (preset == 3) {
                    val total = (o.aExp + o.bExp).coerceAtLeast(1L)
                    val aRatio = o.aExp.toDouble() / total.toDouble()
                    if (typeTag == "A" && aRatio < 0.45) score += 80
                    if (typeTag == "B" && aRatio > 0.55) score += 80
                }
                score
            } ?: break
            usedIds.add(picked.id)
            val baseScore = scorer(picked) / 3
            val reason = if (preset == 3) {
                val tot = (picked.aExp + picked.bExp).coerceAtLeast(1L)
                val aPct = ((picked.aExp * 100.0) / tot).roundToInt()
                "현재 A:${aPct}% / B:${100 - aPct}% → ${typeTag}계열 보강"
            } else {
                "적성 지수 $baseScore (체${picked.str}·민${picked.agi}·매${picked.cha}·지${picked.intel}·정${picked.spi})"
            }
            result.add(CabinRec(cab.slot, name, typeTag, picked.id, picked.name, baseScore, reason))
        }
        return result
    }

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
        val cabinsArr = cmdObj.optJSONArray("cabins") ?: JSONArray()
        val regAdmArr = cmdObj.optJSONArray("regionalAdmirals") ?: JSONArray()

        val flagshipCabins = ArrayList<FlagshipCabin>()
        for (i in 0 until cabinsArr.length()) {
            val c = cabinsArr.optJSONObject(i) ?: continue
            flagshipCabins.add(FlagshipCabin(c.optInt("slot", -1), c.optInt("kind", -1), c.optInt("occ", -1)))
        }
        val regionalAdmirals = HashSet<Int>()
        for (i in 0 until regAdmArr.length()) {
            regionalAdmirals.add(regAdmArr.optInt(i, -1))
        }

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

        fun dp(v: Int) = Dk4Theme.dp(activity, v)
        val regionalCnt = (fleetsArr.length() - 1).coerceAtLeast(0)

        Dk4Theme.showDialog(
            activity = activity,
            title = "⚔ $forceName 전략 본부   |   💰 ${fmtNum(gold)}G",
            subtitle = "함대 ${fleetsArr.length()}개 (지방함대 ${regionalCnt}개)  ·  항해사 ${officers.size}명  ·  발견 도시 ${routesObj.optInt("discoveredCount", 0)}곳",
            useMaxHeight = true,
            footerButtons = listOf(
                Dk4Theme.DialogFooterBtn("닫기", Dk4Theme.BtnStyle.GOLD, dismissAfter = true)
            ),
            onDismiss = onDismiss
        ) { body, outerScroll, _, dismiss ->

            var activeTab = initialTab.coerceIn(0, 3)
            var cabinPreset = 3
            var itemFilter = 0

            val tabBar = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            val subStrip = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            val listBox = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(2), 0, dp(8))
            }

            lateinit var renderTab: () -> Unit

            val tabBtns = listOf("💰 황금항로", "⚓ 함대관제", "👥 항해사", "🗡 장비도감").mapIndexed { idx, lbl ->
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

            body.addView(listBox, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))

            fun addCard(fill: Int, stroke: Int): LinearLayout =
                Dk4Theme.makeCard(activity, fill, stroke, 11, 8).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(6) }
                }

            fun addSubChip(label: String, selected: Boolean, onClick: () -> Unit) {
                val c = Dk4Theme.makeChip(activity, label, selected, onClick)
                subStrip.addView(c, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { rightMargin = dp(4) })
            }

            fun startSailTo(cityId: Int, cityName: String) {
                dismiss()
                NativeBridge.nativeStartAutoSail(cityId)
                Toast.makeText(activity, "⛵ $cityName(으)로 자동항해를 요청했습니다", Toast.LENGTH_SHORT).show()
            }

            renderTab = {
                tabBtns.forEachIndexed { idx, b -> Dk4Theme.styleTabButton(activity, b, idx == activeTab) }
                subStrip.removeAllViews()
                listBox.removeAllViews()

                when (activeTab) {
                    0 -> {
                        val inPort = routesObj.optBoolean("inPort", false)
                        val curPortId = routesObj.optInt("curPortId", -1)
                        val curPortName = routesObj.optString("curPortName", "")
                        val fromCur = routesObj.optJSONArray("fromCurrent") ?: JSONArray()
                        val roundTrips = routesObj.optJSONArray("roundTrips") ?: JSONArray()

                        if (fromCur.length() > 0) {
                            listBox.addView(Dk4Theme.makeSectionHeader(activity, "⚓ 현재 항구(${curPortName.ifEmpty { "출발지" }}) 출발 최고 수익 TOP ${fromCur.length()}", 2))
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

                                val card = addCard(
                                    if (boom) Dk4Theme.BG_CARD_GOLD else Dk4Theme.BG_CARD_NAVY,
                                    if (boom) Dk4Theme.BORDER_GOLD_BRIGHT else Dk4Theme.BORDER_NAVY
                                )
                                val top = LinearLayout(activity).apply {
                                    orientation = LinearLayout.HORIZONTAL
                                    gravity = Gravity.CENTER_VERTICAL
                                }
                                top.addView(
                                    Dk4Theme.makeTitleText(activity, "${i + 1}. 📦 $good → $toName ($toRegion)", if (boom) Dk4Theme.TEXT_GOLD else Dk4Theme.TEXT_PRIMARY, 12.5f),
                                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(6) }
                                )
                                if (boom) {
                                    top.addView(Dk4Theme.makeBadge(activity, "🔥 유행", 0xFF5A2218.toInt(), Dk4Theme.TEXT_GOLD, Dk4Theme.BORDER_GOLD_BRIGHT))
                                }
                                card.addView(top)
                                card.addView(Dk4Theme.makeBodyText(
                                    activity,
                                    "매입 ${fmtNum(buy.toLong())}G → 매각 ${fmtNum(sell.toLong())}G  ·  개당 +${fmtNum(profit.toLong())}G  ·  거리 $dist",
                                    Dk4Theme.TEXT_EMERALD,
                                    11f
                                ).apply { setPadding(0, dp(3), 0, 0) })
                                if (inPort && toId >= 0) {
                                    card.addView(
                                        Dk4Theme.makeButton(activity, "⛵ $toName(으)로 즉시 자동항해 출항", Dk4Theme.BtnStyle.EMERALD, 11f, 10, 6) {
                                            startSailTo(toId, toName)
                                        },
                                        LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
                                    )
                                }
                                listBox.addView(card)
                            }
                        }

                        listBox.addView(Dk4Theme.makeSectionHeader(activity, "🔁 발견 도시 황금 왕복 항로 TOP ${roundTrips.length()} (효율순)", 6))
                        if (roundTrips.length() == 0) {
                            val empty = addCard(Dk4Theme.BG_CARD_ALT, Dk4Theme.BORDER_BRASS_DIM)
                            empty.addView(Dk4Theme.makeBodyText(
                                activity,
                                "아직 발견한 도시가 적어 왕복 항로를 계산할 수 없습니다.\n도시를 2곳 이상 방문하면 실시간 황금 항로가 자동 추천됩니다.",
                                Dk4Theme.TEXT_MUTED, 11.5f
                            ))
                            listBox.addView(empty)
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
                                val card = addCard(
                                    if (hasBoom) Dk4Theme.BG_CARD_GOLD else Dk4Theme.BG_CARD_EMERALD,
                                    if (hasBoom) Dk4Theme.BORDER_GOLD_BRIGHT else Dk4Theme.BORDER_EMERALD
                                )
                                card.addView(Dk4Theme.makeTitleText(
                                    activity,
                                    "${i + 1}. $aName ⇄ $bName   (왕복 +${fmtNum(tot.toLong())}G/개 · 거리 $dist)",
                                    if (hasBoom) Dk4Theme.TEXT_GOLD else Dk4Theme.TEXT_EMERALD,
                                    12.5f
                                ))
                                val b1 = if (abBoom) " 🔥유행" else ""
                                val b2 = if (baBoom) " 🔥유행" else ""
                                card.addView(Dk4Theme.makeBodyText(
                                    activity,
                                    "• $aName → $bName: [$abGood] (+${fmtNum(abProf.toLong())}G$b1)\n• $bName → $aName: [$baGood] (+${fmtNum(baProf.toLong())}G$b2)",
                                    Dk4Theme.TEXT_SECONDARY,
                                    11f
                                ).apply { setPadding(0, dp(3), 0, 0) })
                                if (inPort) {
                                    val btnRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                                    if (aId >= 0 && aId != curPortId) {
                                        btnRow.addView(
                                            Dk4Theme.makeButton(activity, "⛵ $aName 출항", Dk4Theme.BtnStyle.EMERALD, 10.5f, 10, 6) {
                                                startSailTo(aId, aName)
                                            },
                                            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = dp(6) }
                                        )
                                    }
                                    if (bId >= 0 && bId != curPortId) {
                                        btnRow.addView(
                                            Dk4Theme.makeButton(activity, "⛵ $bName 출항", Dk4Theme.BtnStyle.EMERALD, 10.5f, 10, 6) {
                                                startSailTo(bId, bName)
                                            }
                                        )
                                    }
                                    if (btnRow.childCount > 0) {
                                        card.addView(btnRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
                                    }
                                }
                                listBox.addView(card)
                            }
                        }
                    }

                    1 -> {
                        if (fleetsArr.length() == 0) {
                            val empty = addCard(Dk4Theme.BG_CARD_ALT, Dk4Theme.BORDER_BRASS_DIM)
                            empty.addView(Dk4Theme.makeBodyText(activity, "현재 활성화된 함대 정보가 없습니다. 게임에 진입한 뒤 확인해 주세요.", Dk4Theme.TEXT_MUTED, 12f))
                            listBox.addView(empty)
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

                                val card = addCard(
                                    if (isMain) Dk4Theme.BG_CARD_NAVY else Dk4Theme.BG_CARD_GOLD,
                                    if (isMain) Dk4Theme.BORDER_NAVY else Dk4Theme.BORDER_BRASS
                                )
                                val titleTag = if (isMain) "👑 본대" else "🧭 지방함대 #$regionalCount"
                                val locStr = when {
                                    curPort.isNotEmpty() && tgtPort.isNotEmpty() && tgtPort != curPort -> "$curPort → $tgtPort"
                                    curPort.isNotEmpty() -> "거점/정박: $curPort"
                                    else -> "해상 ${fmtCoord10(lat10, lon10)}"
                                }
                                card.addView(Dk4Theme.makeTitleText(
                                    activity,
                                    "$titleTag — $adm  (${ships.length()}척 · 선원 ${totalCrew}명)",
                                    if (isMain) Dk4Theme.TEXT_GOLD else Dk4Theme.TEXT_PRIMARY,
                                    13f
                                ))
                                val hpPct = if (totalMaxHp > 0) (totalHp * 100 / totalMaxHp) else 100
                                card.addView(Dk4Theme.makeBodyText(
                                    activity,
                                    "📍 $locStr  ·  전체 내구 $totalHp/$totalMaxHp (${hpPct}%)",
                                    Dk4Theme.TEXT_SKY,
                                    11f
                                ).apply { setPadding(0, dp(2), 0, dp(5)) })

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
                                    card.addView(Dk4Theme.makeBodyText(
                                        activity,
                                        "$hpIcon $sName ($cls)  내구 $hp/$maxHp($pct%) · 선원 $crew · 🍖$food 💧$water 😓$fat$cargoLine",
                                        if (pct < 35 || fat >= 75) Dk4Theme.TEXT_CORAL else Dk4Theme.TEXT_SECONDARY,
                                        11f
                                    ).apply { setPadding(dp(4), dp(2), 0, dp(2)) })
                                }
                                listBox.addView(card)
                            }

                            if (regionalCount == 0) {
                                val tip = addCard(Dk4Theme.BG_CARD_ALT, Dk4Theme.BORDER_BRASS_DIM)
                                tip.addView(Dk4Theme.makeBodyText(
                                    activity,
                                    "💡 아직 편성된 지방함대가 없습니다.\n항구 조선소에서 예비 함선과 부관급 항해사로 지방함대를 결성하면 이곳에서 위치·내구·적재 화물을 한눈에 관제할 수 있습니다.",
                                    Dk4Theme.TEXT_MUTED, 11f
                                ))
                                listBox.addView(tip)
                            }
                        }
                    }

                    2 -> {
                        val presetNames = arrayOf("⛵ 항속 특화", "⚔ 전투 특화", "💰 교역 특화", "⚖ A/B 균형 육성")
                        presetNames.forEachIndexed { idx, label ->
                            addSubChip(label, cabinPreset == idx) {
                                cabinPreset = idx
                                renderTab()
                            }
                        }

                        val recs = computeCabinRecommendations(officers, flagshipCabins, regionalAdmirals, cabinPreset)
                        val cabBySlot = flagshipCabins.associateBy { it.slot }
                        val officerNameById = officers.associate { it.id to it.name }

                        listBox.addView(Dk4Theme.makeSectionHeader(activity, "🧭 기함 추천 선실 배치 (${presetNames[cabinPreset]})", 2))
                        if (recs.isEmpty()) {
                            val empty = addCard(Dk4Theme.BG_CARD_ALT, Dk4Theme.BORDER_BRASS_DIM)
                            empty.addView(Dk4Theme.makeBodyText(activity, "배치할 본대 동료 항해사 또는 기함 선실이 없습니다.", Dk4Theme.TEXT_MUTED, 11.5f))
                            listBox.addView(empty)
                        } else {
                            val recCard = addCard(Dk4Theme.BG_CARD_EMERALD, Dk4Theme.BORDER_EMERALD)
                            for (r in recs) {
                                val curOccId = cabBySlot[r.slot]?.occupantId ?: -1
                                val curTag = when {
                                    curOccId == r.officerId -> " ✓"
                                    curOccId >= 0 -> " (현재: ${officerNameById[curOccId] ?: "타인"})"
                                    else -> " (공석)"
                                }
                                recCard.addView(Dk4Theme.makeBodyText(
                                    activity,
                                    "• ${r.cabin} → ${r.officerName}$curTag  ·  ${r.reason}",
                                    Dk4Theme.TEXT_PRIMARY,
                                    11f
                                ).apply { setPadding(0, dp(2), 0, dp(2)) })
                            }
                            if (config.cabinAutoAssignEnabled) {
                                recCard.addView(
                                    Dk4Theme.makeButton(
                                        activity,
                                        "⚡ 추천 배치 바로 적용 (${recs.size}명 · 주인공 함장실 유지)",
                                        Dk4Theme.BtnStyle.GOLD,
                                        11.5f, 10, 8
                                    ) {
                                        val slots = IntArray(recs.size) { recs[it].slot }
                                        val charIds = IntArray(recs.size) { recs[it].officerId }
                                        val applied = NativeBridge.nativeApplyCabinAssignments(slots, charIds)
                                        if (applied > 0) {
                                            for (c in flagshipCabins) {
                                                if (c.kind != 5) c.occupantId = -1
                                            }
                                            for (r in recs) {
                                                cabBySlot[r.slot]?.occupantId = r.officerId
                                            }
                                            Toast.makeText(
                                                activity,
                                                "✅ 기함 선실 추천 배치 완료! (${applied}명 배치 · 선원편성 화면에서 확인 가능)",
                                                Toast.LENGTH_LONG
                                            ).show()
                                            renderTab()
                                        } else {
                                            Toast.makeText(activity, "선실 배치를 적용하지 못했습니다 (게임 진입 후 시도해 주세요)", Toast.LENGTH_SHORT).show()
                                        }
                                    },
                                    LinearLayout.LayoutParams(
                                        LinearLayout.LayoutParams.MATCH_PARENT,
                                        LinearLayout.LayoutParams.WRAP_CONTENT
                                    ).apply { topMargin = dp(7) }
                                )
                            } else {
                                recCard.addView(Dk4Theme.makeBodyText(
                                    activity,
                                    "※ 원터치 배치 적용이 OFF입니다 (🎛 리마스터 설정 → 편의·도감에서 ON 가능)",
                                    Dk4Theme.TEXT_MUTED, 10f
                                ).apply { setPadding(0, dp(4), 0, 0) })
                            }
                            listBox.addView(recCard)
                        }

                        listBox.addView(Dk4Theme.makeSectionHeader(activity, "👥 소속 항해사 A/B 경험치 균형 & 능력치 (${officers.size}명)", 6))
                        for (o in officers) {
                            val totalExp = (o.aExp + o.bExp).coerceAtLeast(1L)
                            val aRatio = o.aExp.toDouble() / totalExp.toDouble()
                            val aPct = (aRatio * 100.0).roundToInt()
                            val bPct = 100 - aPct
                            val imbalanced = (o.aExp + o.bExp >= 200L) && (aPct >= 62 || bPct >= 62)
                            val balanceAdvice = when {
                                o.aExp + o.bExp < 200L -> "초기 성장 단계 (자유 배치)"
                                aPct >= 62 -> "⚠️ A편중 → 측량·회계·참모·의무실(B) 권장"
                                bPct >= 62 -> "⚠️ B편중 → 조타·망대·포격·돌격실(A) 권장"
                                else -> "✅ A/B 성장 균형 양호"
                            }

                            val card = addCard(
                                if (o.isProtag) Dk4Theme.BG_CARD_GOLD else Dk4Theme.BG_CARD,
                                if (o.isProtag) Dk4Theme.BORDER_GOLD_BRIGHT else Dk4Theme.BORDER_BRASS_DIM
                            )
                            val icon = if (o.isProtag) "👑" else if (o.id in regionalAdmirals) "🧭" else "⚓"
                            val regTag = if (o.id in regionalAdmirals) "  [지방함대장]" else ""
                            card.addView(Dk4Theme.makeTitleText(
                                activity,
                                "$icon ${o.name}$regTag   Lv.${o.lv}   HP ${o.hp}",
                                if (o.isProtag) Dk4Theme.TEXT_GOLD else Dk4Theme.TEXT_PRIMARY,
                                12.5f
                            ))
                            card.addView(Dk4Theme.makeBodyText(
                                activity,
                                "체${o.str} · 민${o.agi} · 매${o.cha}   |   지${o.intel} · 정${o.spi} · 운${o.luck}",
                                Dk4Theme.TEXT_SECONDARY,
                                11f
                            ).apply { setPadding(0, dp(2), 0, dp(2)) })
                            card.addView(Dk4Theme.makeBodyText(
                                activity,
                                "A(체·민·매) ${makeGaugeBar(aRatio, 10)} B(정·지·운)   [$aPct% : $bPct%]\n$balanceAdvice",
                                if (imbalanced) Dk4Theme.TEXT_CORAL else Dk4Theme.TEXT_EMERALD,
                                10.5f
                            ))
                            if (o.equips.isNotEmpty()) {
                                card.addView(Dk4Theme.makeBodyText(
                                    activity,
                                    "🗡 장착: ${o.equips.joinToString(", ")}",
                                    Dk4Theme.TEXT_SKY,
                                    10.5f
                                ).apply { setPadding(0, dp(3), 0, 0) })
                            }
                            listBox.addView(card)
                        }
                    }

                    else -> {
                        val filterLabels = arrayOf("🎒 보유·장착", "⚔ 무기", "🛡 방어구", "🧭 장비품", "🗿 선수상", "🗺 숨겨진 보물")
                        filterLabels.forEachIndexed { idx, label ->
                            addSubChip(label, itemFilter == idx) {
                                itemFilter = idx
                                renderTab()
                            }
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
                            val empty = addCard(Dk4Theme.BG_CARD_ALT, Dk4Theme.BORDER_BRASS_DIM)
                            empty.addView(Dk4Theme.makeBodyText(
                                activity,
                                if (itemFilter == 0) "현재 보유하거나 장착 중인 장비가 없습니다.\n상단 [⚔ 무기 / 🛡 방어구 / 🧭 장비품 / 🗺 숨겨진 보물]에서 전체 성능과 입수처를 비교해 보세요!"
                                else "해당 분류에 표시할 장비가 없습니다.",
                                Dk4Theme.TEXT_MUTED, 11.5f
                            ).apply { gravity = Gravity.CENTER })
                            listBox.addView(empty)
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
                                val wx = it.optInt("wx", 0)
                                val wy = it.optInt("wy", 0)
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
                                        if (config.discoveryCoordHintEnabled) "🗺 $seaName 보물 (${fmtCoord10(lat10, lon10)})"
                                        else "🗺 $seaName 탐색 보물 (설정에서 좌표 힌트 ON 가능)"
                                    }
                                    else -> "📜 길드·이벤트·보물지도 입수 (${fmtNum(price)}G)"
                                }

                                val (fill, stroke) = when {
                                    eqBy.isNotEmpty() -> Dk4Theme.BG_CARD_EMERALD to Dk4Theme.BORDER_EMERALD
                                    owned -> Dk4Theme.BG_CARD_NAVY to Dk4Theme.BORDER_NAVY
                                    else -> Dk4Theme.BG_CARD to Dk4Theme.BORDER_BRASS_DIM
                                }
                                val card = addCard(fill, stroke)
                                val top = LinearLayout(activity).apply {
                                    orientation = LinearLayout.HORIZONTAL
                                    gravity = Gravity.CENTER_VERTICAL
                                }
                                top.addView(
                                    Dk4Theme.makeTitleText(activity, "${itemCatIcon(cat)} $name", if (owned) Dk4Theme.TEXT_GOLD else Dk4Theme.TEXT_PRIMARY, 12.5f),
                                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(6) }
                                )
                                top.addView(Dk4Theme.makeBadge(activity, effectStr, 0xFF141820.toInt(), Dk4Theme.TEXT_SKY, stroke))
                                card.addView(top)

                                val canAutoNav = config.discoveryCoordHintEnabled &&
                                    config.treasureAutoSailEnabled &&
                                    hasCoord && !owned && wx > 0 && wy > 0

                                if (canAutoNav) {
                                    val botRow = LinearLayout(activity).apply {
                                        orientation = LinearLayout.HORIZONTAL
                                        gravity = Gravity.CENTER_VERTICAL
                                        setPadding(0, dp(4), 0, 0)
                                    }
                                    botRow.addView(
                                        Dk4Theme.makeBodyText(activity, locStr, Dk4Theme.TEXT_GOLD, 11f),
                                        LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) }
                                    )
                                    botRow.addView(Dk4Theme.makeButton(activity, "🧭 자동이동", Dk4Theme.BtnStyle.EMERALD, 10.5f, 10, 5) {
                                        dismiss()
                                        val res = NativeBridge.nativeStartCoordAutoSail(wx, wy, name)
                                        val msg = when {
                                            res.startsWith("ocean:") -> "🧭 [$name] 좌표로 해상 자동조타를 시작합니다! (방향키 조작 시 즉시 중단)"
                                            res.startsWith("depart:") -> "⛵ 가장 가까운 항구에서 보급 출항 후 [$name] 좌표로 자동조타합니다!"
                                            res.startsWith("port:") -> "⛵ [$name]에 가장 가까운 발견 항구 [${res.removePrefix("port:")}](으)로 자동항해 출발! 도착 후 다시 [자동이동]을 누르면 좌표까지 조타합니다"
                                            res.startsWith("err:") -> res.removePrefix("err:")
                                            else -> res
                                        }
                                        Toast.makeText(activity, msg, Toast.LENGTH_LONG).show()
                                    })
                                    card.addView(botRow)
                                } else {
                                    card.addView(Dk4Theme.makeBodyText(activity, locStr, Dk4Theme.TEXT_SECONDARY, 11f).apply {
                                        setPadding(0, dp(3), 0, 0)
                                    })
                                }
                                listBox.addView(card)
                            }
                        }
                    }
                }
            }

            renderTab()
        }
    }
}
