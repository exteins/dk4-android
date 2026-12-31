package com.exteins.dk4

import android.app.Activity
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.Toast
import org.json.JSONObject
import java.text.NumberFormat
import java.util.Locale

/**
 * Native Android UI modals & HUD formatters for Remaster features restyled in Dk4Theme:
 * - Port Quick-Actions (2x3 grid: 선원 모집 / 상업 투자 / 군사 투자 / 여관 휴식 / 선박 수리 / 자동 출항)
 * - World Dashboard (🔥 유행/시세 · 🏙 도시/점유율 검색+출항 · ⚔ 세력 현황)
 * - Auto-Sail Connected City Picker (자동 보급 + 출항 + 자동 이동)
 * - Trade Good Market Price & Top-Selling Cities Overlay formatter
 * - Scenario Companion Locator, Next Event Guide & 7-Sea Discovery/Treasure Atlas
 */
object RemasterDialogs {

    /** Formats nativeGetMarketAdviceJson() into a clear 3-line Korean HUD text, or null if inactive. */
    fun formatTradeAdvice(jsonStr: String): String? {
        if (jsonStr.isBlank()) return null
        return try {
            val obj = JSONObject(jsonStr)
            val name = obj.optString("name", "")
            if (name.isEmpty()) return null
            val cat = obj.optString("cat", "")
            val trend = obj.optInt("trend", 100)
            val buyPrice = obj.optInt("buyPrice", 0)
            val sellPrice = obj.optInt("sellPrice", 0)

            val trendTag = when {
                trend <= 90 -> "저렴"
                trend >= 110 -> "비쌈"
                else -> "보통"
            }
            val pricePart = if (buyPrice > 0) {
                "매입가 ~${buyPrice}G · 시세 ${trend}%($trendTag)"
            } else {
                "이 도시 매각가 ~${sellPrice}G · 시세 ${trend}%($trendTag)"
            }
            val line1 = "📦 $name ($cat) · $pricePart"

            val discArr = obj.optJSONArray("discoveredTop")
            val discList = mutableListOf<String>()
            if (discArr != null) {
                for (i in 0 until discArr.length()) {
                    val c = discArr.getJSONObject(i)
                    val p = c.optInt("price", 0)
                    val profit = if (buyPrice > 0) " (+${p - buyPrice})" else ""
                    discList.add("${c.optString("name")} ${p}G$profit")
                }
            }
            val line2 = if (discList.isNotEmpty()) {
                "⛵ 방문 도시 추천: ${discList.joinToString(" · ")}"
            } else {
                "⛵ 방문 도시 추천: 다른 방문 도시 없음"
            }

            val worldArr = obj.optJSONArray("worldTop")
            val worldList = mutableListOf<String>()
            if (worldArr != null) {
                for (i in 0 until worldArr.length()) {
                    val c = worldArr.getJSONObject(i)
                    val star = if (c.optBoolean("discovered", false)) "★" else ""
                    worldList.add("$star${c.optString("name")}(${c.optString("region")}) ${c.optInt("price")}G")
                }
            }
            val line3 = "🌍 전세계 최고가: ${worldList.joinToString(" · ")}"
            "$line1\n$line2\n$line3"
        } catch (_: Exception) {
            null
        }
    }

    /** Port Building Quick-Actions: 2x3 antique-brass button grid. */
    fun showPortQuickActionsDialog(activity: Activity, onDismiss: () -> Unit) {
        val status = try { JSONObject(NativeBridge.nativeGetGameStatusJson()) } catch (_: Exception) { JSONObject() }
        val scene = status.optString("scene", "")
        val portName = status.optString("portName", "항구")

        if (scene != "port") {
            Toast.makeText(activity, "항구 안에서만 사용할 수 있습니다 (현재: 해상/기타)", Toast.LENGTH_SHORT).show()
            onDismiss()
            return
        }

        fun dp(v: Int) = Dk4Theme.dp(activity, v)
        var openWorldAfter = false

        Dk4Theme.showDialog(
            activity = activity,
            title = "⚓ $portName 항구 편의 기능",
            subtitle = "건물 인사·메뉴 없이 대상 화면을 바로 엽니다",
            useMaxHeight = false,
            footerButtons = listOf(
                Dk4Theme.DialogFooterBtn("🌍 세계 현황", Dk4Theme.BtnStyle.PRIMARY, dismissAfter = true) {
                    openWorldAfter = true
                    showWorldDashboardDialog(activity, onDismiss)
                },
                Dk4Theme.DialogFooterBtn("닫기", Dk4Theme.BtnStyle.GOLD, dismissAfter = true)
            ),
            onDismiss = { if (!openWorldAfter) onDismiss() }
        ) { body, _, _, dismiss ->

            fun makeActionTile(title: String, sub: String, actionId: Int, fill: Int, stroke: Int): LinearLayout =
                Dk4Theme.makeCard(activity, fill, stroke, 10, 10).apply {
                    gravity = Gravity.CENTER
                    isClickable = true
                    isFocusable = true
                    addView(Dk4Theme.makeTitleText(activity, title, Dk4Theme.TEXT_GOLD, 13f).apply {
                        gravity = Gravity.CENTER
                    })
                    addView(Dk4Theme.makeBodyText(activity, sub, Dk4Theme.TEXT_SECONDARY, 10.5f).apply {
                        gravity = Gravity.CENTER
                        setPadding(0, dp(2), 0, 0)
                    })
                    setOnClickListener {
                        dismiss()
                        NativeBridge.nativePortQuickAction(actionId)
                    }
                }

            fun addRow(a: LinearLayout, b: LinearLayout) {
                val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                row.addView(a, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(6) })
                row.addView(b, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                body.addView(row, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(6) })
            }

            addRow(
                makeActionTile("🍺 선원 모집", "주점 바로가기", 0, Dk4Theme.BG_CARD_NAVY, Dk4Theme.BORDER_NAVY),
                makeActionTile("💰 상업 투자", "교역소 20칸 바로열기", 1, Dk4Theme.BG_CARD_GOLD, Dk4Theme.BORDER_BRASS)
            )
            addRow(
                makeActionTile("⚔️ 군사 투자", "총독부 20칸 바로열기", 2, Dk4Theme.BG_CARD_CRIMSON, Dk4Theme.BORDER_CRIMSON),
                makeActionTile("🛏 여관 휴식", "계속 숙박 바로열기", 4, Dk4Theme.BG_CARD_PURPLE, Dk4Theme.BORDER_PURPLE)
            )
            addRow(
                makeActionTile("🔧 선박 수리", "조선소 수리 바로열기", 5, Dk4Theme.BG_CARD, Dk4Theme.BORDER_BRASS_DIM),
                makeActionTile("⛵ 자동 출항", "보급 후 바다로", 3, Dk4Theme.BG_CARD_EMERALD, Dk4Theme.BORDER_EMERALD)
            )
        }
    }

    /** Auto-Sail City Picker (connected/discovered cities only -> auto supply + depart + auto-sail). */
    fun showAutoSailDialog(activity: Activity, onDismiss: () -> Unit) {
        val raw = NativeBridge.nativeGetConnectedCitiesJson()
        val obj = try { JSONObject(raw) } catch (_: Exception) { JSONObject() }
        val inPort = obj.optBoolean("inPort", false)
        val inAutoSail = obj.optBoolean("inAutoSail", false)
        val curPortName = obj.optString("curPortName", "")
        val arr = obj.optJSONArray("cities")

        if (!inPort && !inAutoSail) {
            Toast.makeText(activity, "항구 안에서 자동항해를 선택하면 자동 보급 후 출항합니다.", Toast.LENGTH_LONG).show()
            onDismiss()
            return
        }
        if (arr == null || arr.length() == 0) {
            Toast.makeText(activity, "자동항해 가능한 연결 도시가 아직 없습니다.", Toast.LENGTH_SHORT).show()
            onDismiss()
            return
        }

        fun dp(v: Int) = Dk4Theme.dp(activity, v)

        Dk4Theme.showDialog(
            activity = activity,
            title = "⛵ 자동항해 목적지 선택",
            subtitle = "출발지: ${if (curPortName.isNotEmpty()) curPortName else "현재 항구"}  ·  연결 도시 ${arr.length()}곳",
            useMaxHeight = true,
            footerButtons = listOf(
                Dk4Theme.DialogFooterBtn("⛵ 자동 출항(수동)", Dk4Theme.BtnStyle.EMERALD, dismissAfter = true) {
                    NativeBridge.nativePortQuickAction(3)
                },
                Dk4Theme.DialogFooterBtn("닫기", Dk4Theme.BtnStyle.GOLD, dismissAfter = true)
            ),
            onDismiss = onDismiss
        ) { body, _, _, dismiss ->
            val infoCard = Dk4Theme.makeCard(activity, Dk4Theme.BG_CARD_ALT, Dk4Theme.BORDER_BRASS_DIM, 11, 8)
            infoCard.addView(Dk4Theme.makeBodyText(
                activity,
                "목적지를 누르면 자동 보급 → 출항 → 자동 이동을 바로 시작합니다.\n(측량실에 측량사·조타실에 조타수가 배치되어 있어야 자동 이동이 동작합니다)",
                Dk4Theme.TEXT_SECONDARY, 11f
            ))
            body.addView(infoCard, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(7) })

            for (i in 0 until arr.length()) {
                val c = arr.getJSONObject(i)
                val cid = c.optInt("id", -1)
                val name = c.optString("name", "")
                val region = c.optString("region", "")
                val dev = c.optInt("dev", 0)
                val mil = c.optInt("mil", 0)
                val seaIdx = c.optInt("seaArea", 1).coerceIn(0, Dh4GuideData.SEA_AREA_NAMES.lastIndex)
                val seaName = Dh4GuideData.SEA_AREA_NAMES[seaIdx]

                val card = Dk4Theme.makeCard(activity, Dk4Theme.BG_CARD_NAVY, Dk4Theme.BORDER_NAVY, 11, 8)
                val row = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val col = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
                col.addView(Dk4Theme.makeTitleText(activity, "⚓ $name  [$seaName · $region]", Dk4Theme.TEXT_GOLD, 12.5f))
                col.addView(Dk4Theme.makeBodyText(activity, "발전 $dev  /  무장 $mil", Dk4Theme.TEXT_SECONDARY, 10.5f).apply {
                    setPadding(0, dp(2), 0, 0)
                })
                row.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) })
                row.addView(Dk4Theme.makeButton(activity, "⛵ 출항", Dk4Theme.BtnStyle.EMERALD, 11f, 11, 6) {
                    Dk4Theme.showDialog(
                        activity = activity,
                        title = "⛵ 자동항해 출발 확인",
                        subtitle = "$name ($seaName · $region)",
                        useMaxHeight = false,
                        footerButtons = listOf(
                            Dk4Theme.DialogFooterBtn("취소", Dk4Theme.BtnStyle.SECONDARY, dismissAfter = true),
                            Dk4Theme.DialogFooterBtn("출항", Dk4Theme.BtnStyle.EMERALD, dismissAfter = true) {
                                dismiss()
                                NativeBridge.nativeStartAutoSail(cid)
                                Toast.makeText(activity, "$name(으)로 자동항해 준비 중...", Toast.LENGTH_SHORT).show()
                            }
                        )
                    ) { cBody, _, _, _ ->
                        cBody.addView(Dk4Theme.makeBodyText(activity, "'$name' ($region)으로 자동 보급 후 즉시 출항할까요?", Dk4Theme.TEXT_PRIMARY, 12.5f))
                    }
                })
                card.addView(row)
                body.addView(card, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(5) })
            }
        }
    }

    /** Scenario Companion Locator & Next Event Guide (works accurately for all 7 protagonists). */
    fun showScenarioGuideDialog(activity: Activity, onDismiss: () -> Unit) {
        val raw = NativeBridge.nativeGetScenarioGuideJson()
        val obj = try { JSONObject(raw) } catch (_: Exception) { JSONObject() }
        val protagId = obj.optInt("protagId", -1)
        val playerForceId = obj.optInt("playerForceId", 0)
        val protagName = obj.optString("protagName", "").ifEmpty {
            if (protagId in Dh4GuideData.PROTAG_NAMES.indices) Dh4GuideData.PROTAG_NAMES[protagId] else "시나리오 미진입"
        }
        val curPort = obj.optString("curPortName", "-")
        val discCities = obj.optInt("discoveredCities", 0)
        val seaMask = obj.optInt("seaAreaMask", 0)
        val matesArr = obj.optJSONArray("mates")

        fun dp(v: Int) = Dk4Theme.dp(activity, v)

        var recruitedCount = 0
        val liveMates = mutableListOf<JSONObject>()
        if (matesArr != null) {
            for (i in 0 until matesArr.length()) {
                val m = matesArr.getJSONObject(i)
                liveMates.add(m)
                if (m.optInt("force", 26) == playerForceId) recruitedCount++
            }
        }

        val statusObj = try { JSONObject(NativeBridge.nativeGetGameStatusJson()) } catch (_: Exception) { JSONObject() }
        val playerLat = statusObj.optInt("lat10", 387) / 10.0
        val playerLon = statusObj.optInt("lon10", -91) / 10.0

        var openWorldAfter = false

        Dk4Theme.showDialog(
            activity = activity,
            title = "📖 동료 · 이벤트 · 원작 발견물 가이드",
            subtitle = "주인공: $protagName  ·  현재: $curPort  ·  발견 도시 ${discCities}개  ·  동료 ${recruitedCount}명",
            useMaxHeight = true,
            footerButtons = listOf(
                Dk4Theme.DialogFooterBtn("🌍 세계 현황", Dk4Theme.BtnStyle.PRIMARY, dismissAfter = true) {
                    openWorldAfter = true
                    showWorldDashboardDialog(activity, onDismiss)
                },
                Dk4Theme.DialogFooterBtn("닫기", Dk4Theme.BtnStyle.GOLD, dismissAfter = true)
            ),
            onDismiss = { if (!openWorldAfter) onDismiss() }
        ) { body, outerScroll, _, _ ->

            var activeTab = 0
            var currentFilter = 0
            var atlasSeaFilter = -1

            val tabBar = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
            val subStrip = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            val listBox = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(2), 0, dp(8))
            }

            lateinit var renderCurrent: () -> Unit

            val tabBtns = listOf("👥 동료", "🗺 이벤트", "🧭 원작 발견물").mapIndexed { idx, lbl ->
                Dk4Theme.makeTabButton(activity, lbl) {
                    activeTab = idx
                    renderCurrent()
                    outerScroll.scrollTo(0, 0)
                }
            }
            tabBtns.forEachIndexed { idx, b ->
                tabBar.addView(b, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < tabBtns.lastIndex) rightMargin = dp(4)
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

            fun addSubChip(label: String, selected: Boolean, onClick: () -> Unit) {
                val c = Dk4Theme.makeChip(activity, label, selected, onClick)
                subStrip.addView(c, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { rightMargin = dp(4) })
            }

            renderCurrent = {
                tabBtns.forEachIndexed { idx, b -> Dk4Theme.styleTabButton(activity, b, idx == activeTab) }
                subStrip.removeAllViews()
                listBox.removeAllViews()

                when (activeTab) {
                    0 -> {
                        listOf(0 to "미영입만", 1 to "전체 32명", 2 to "영입완료").forEach { (f, lbl) ->
                            addSubChip(lbl, currentFilter == f) { currentFilter = f; renderCurrent() }
                        }
                        if (liveMates.isEmpty()) {
                            val empty = Dk4Theme.makeCard(activity, Dk4Theme.BG_CARD_ALT, Dk4Theme.BORDER_BRASS_DIM, 12, 14)
                            empty.addView(Dk4Theme.makeBodyText(activity, "게임을 시작한 뒤 시나리오에 진입하면 실시간 동료 정보가 표시됩니다.", Dk4Theme.TEXT_MUTED, 12f))
                            listBox.addView(empty)
                        } else {
                            for (m in liveMates) {
                                val id = m.optInt("id", -1)
                                val name = m.optString("name", "")
                                val force = m.optInt("force", 26)
                                val recruited = (force == playerForceId)
                                val otherForce = (force != playerForceId && force != 26)
                                if (currentFilter == 0 && recruited) continue
                                if (currentFilter == 2 && !recruited) continue

                                val g = Dh4GuideData.MATES[id]
                                val statusBadge = when {
                                    recruited -> "✅ 영입완료"
                                    otherForce -> "🔒 타세력/특수"
                                    else -> "📍 영입가능"
                                }
                                val statsArr = m.optJSONArray("stats")
                                val statsTxt = if (statsArr != null && statsArr.length() >= 6) {
                                    "체${statsArr.optInt(0)} · 민${statsArr.optInt(1)} · 매${statsArr.optInt(2)} · 지${statsArr.optInt(3)} · 정${statsArr.optInt(4)} · 운${statsArr.optInt(5)}"
                                } else ""

                                val (fill, stroke) = when {
                                    recruited -> Dk4Theme.BG_CARD_EMERALD to Dk4Theme.BORDER_EMERALD
                                    otherForce -> Dk4Theme.BG_CARD_ALT to Dk4Theme.BORDER_BRASS_DIM
                                    else -> Dk4Theme.BG_CARD_NAVY to Dk4Theme.BORDER_NAVY
                                }
                                val card = Dk4Theme.makeCard(activity, fill, stroke, 11, 8)
                                val top = LinearLayout(activity).apply {
                                    orientation = LinearLayout.HORIZONTAL
                                    gravity = Gravity.CENTER_VERTICAL
                                }
                                top.addView(
                                    Dk4Theme.makeTitleText(activity, "$name  (${g?.role ?: "항해사"})", if (recruited) Dk4Theme.TEXT_EMERALD else Dk4Theme.TEXT_GOLD, 12.5f),
                                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(6) }
                                )
                                top.addView(Dk4Theme.makeBadge(activity, statusBadge, 0xFF141820.toInt(), if (recruited) Dk4Theme.TEXT_EMERALD else Dk4Theme.TEXT_SKY, stroke))
                                card.addView(top)
                                if (g != null) {
                                    card.addView(Dk4Theme.makeBodyText(activity, "위치: ${g.location}\n조건: ${g.condition}", Dk4Theme.TEXT_SECONDARY, 11f).apply {
                                        setPadding(0, dp(3), 0, 0)
                                    })
                                }
                                if (statsTxt.isNotEmpty()) {
                                    card.addView(Dk4Theme.makeBodyText(activity, "능력치: $statsTxt", Dk4Theme.TEXT_MUTED, 10.5f).apply {
                                        setPadding(0, dp(2), 0, 0)
                                    })
                                }
                                listBox.addView(card, LinearLayout.LayoutParams(
                                    LinearLayout.LayoutParams.MATCH_PARENT,
                                    LinearLayout.LayoutParams.WRAP_CONTENT
                                ).apply { bottomMargin = dp(5) })
                            }
                        }
                    }

                    1 -> {
                        val steps = Dh4GuideData.getEventsForProtagonist(protagId)
                        for (st in steps) {
                            val areaVisited = (seaMask and (1 shl st.seaArea)) != 0
                            val areaName = Dh4GuideData.SEA_AREA_NAMES.getOrElse(st.seaArea) { "해역" }
                            val badge = if (areaVisited) "⭐ 진행 가능 ($areaName)" else "🧭 미개척 ($areaName)"

                            val card = Dk4Theme.makeCard(
                                activity,
                                if (areaVisited) Dk4Theme.BG_CARD_GOLD else Dk4Theme.BG_CARD,
                                if (areaVisited) Dk4Theme.BORDER_GOLD_BRIGHT else Dk4Theme.BORDER_BRASS_DIM,
                                11, 8
                            )
                            card.addView(Dk4Theme.makeTitleText(activity, "$badge — ${st.title}", if (areaVisited) Dk4Theme.TEXT_GOLD else Dk4Theme.TEXT_PRIMARY, 12.5f))
                            card.addView(Dk4Theme.makeBodyText(activity, "장소: ${st.location}\n조건: ${st.condition}\n팁: ${st.detail}", Dk4Theme.TEXT_SECONDARY, 11f).apply {
                                setPadding(0, dp(3), 0, 0)
                            })
                            listBox.addView(card, LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT
                            ).apply { bottomMargin = dp(6) })
                        }
                    }

                    else -> {
                        val areaLabels = listOf(-1 to "전체") + Dh4GuideData.SEA_AREA_NAMES.mapIndexed { idx, s -> idx to s }
                        for ((areaId, label) in areaLabels) {
                            addSubChip(label, atlasSeaFilter == areaId) { atlasSeaFilter = areaId; renderCurrent() }
                        }

                        listBox.addView(Dk4Theme.makeBodyText(
                            activity,
                            "현재 함대 좌표: ${DiscoveryAtlas.formatCoord(playerLat, playerLon)} (가까운 순 정렬)",
                            Dk4Theme.TEXT_SKY, 11f
                        ).apply { setPadding(dp(2), 0, dp(2), dp(6)) })

                        val hits = DiscoveryAtlas.sortedByDistance(playerLat, playerLon, atlasSeaFilter)
                        for (h in hits) {
                            val e = h.entry
                            val areaName = Dh4GuideData.SEA_AREA_NAMES.getOrElse(e.seaArea) { "해역" }
                            val icon = when (e.kind) {
                                "보물/장비" -> "💎"
                                "보급항" -> "⚓"
                                else -> "🗿"
                            }
                            val (fill, stroke) = when {
                                h.distDeg <= 7.0 -> Dk4Theme.BG_CARD_GOLD to Dk4Theme.BORDER_GOLD_BRIGHT
                                e.kind == "보물/장비" -> Dk4Theme.BG_CARD_PURPLE to Dk4Theme.BORDER_PURPLE
                                else -> Dk4Theme.BG_CARD to Dk4Theme.BORDER_BRASS_DIM
                            }
                            val coord = DiscoveryAtlas.formatCoordInt(e.lat, e.lon)
                            val distStr = String.format(Locale.US, "%s %.1f°", h.compass, h.distDeg)

                            val card = Dk4Theme.makeCard(activity, fill, stroke, 11, 8)
                            card.addView(Dk4Theme.makeTitleText(
                                activity,
                                "$icon ${e.name}  [$areaName · ${e.kind}]",
                                if (e.kind == "보물/장비") Dk4Theme.TEXT_LAVENDER else Dk4Theme.TEXT_GOLD,
                                12.5f
                            ))
                            card.addView(Dk4Theme.makeBodyText(activity, "좌표: $coord  ·  거리: $distStr\n${e.hint}", Dk4Theme.TEXT_SECONDARY, 11f).apply {
                                setPadding(0, dp(2), 0, 0)
                            })
                            listBox.addView(card, LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT
                            ).apply { bottomMargin = dp(5) })
                        }
                    }
                }
            }

            renderCurrent()
        }
    }

    /** World City · Boom · Force · Market Share Searchable Dashboard restyled in Dk4Theme. */
    fun showWorldDashboardDialog(activity: Activity, onDismiss: () -> Unit) {
        val raw = NativeBridge.nativeGetWorldDashboardJson()
        val obj = try { JSONObject(raw) } catch (_: Exception) { JSONObject() }
        val citiesArr = obj.optJSONArray("cities")
        val forcesArr = obj.optJSONArray("forces")
        if (citiesArr == null || citiesArr.length() == 0) {
            Toast.makeText(activity, "시나리오에 진입한 뒤 세계 현황을 확인할 수 있습니다.", Toast.LENGTH_SHORT).show()
            onDismiss()
            return
        }

        val status = try { JSONObject(NativeBridge.nativeGetGameStatusJson()) } catch (_: Exception) { JSONObject() }
        val inPort = status.optString("scene", "") == "port"
        val curPortId = obj.optInt("curPortId", -1)
        val playerForceName = obj.optString("playerForceName", "내 세력")

        val allCities = mutableListOf<JSONObject>()
        for (i in 0 until citiesArr.length()) allCities.add(citiesArr.getJSONObject(i))

        val allForces = mutableListOf<JSONObject>()
        if (forcesArr != null) {
            for (i in 0 until forcesArr.length()) allForces.add(forcesArr.getJSONObject(i))
        }
        allForces.sortByDescending { it.optInt("shares", 0) }

        val boomCount = allCities.count { it.optString("boom", "").isNotEmpty() }
        val myCitiesCount = allCities.count { it.optInt("pShare", 0) > 0 }
        val discCount = allCities.count { it.optBoolean("disc", false) }

        fun dp(v: Int) = Dk4Theme.dp(activity, v)
        val numFmt = NumberFormat.getNumberInstance(Locale.US)

        Dk4Theme.showDialog(
            activity = activity,
            title = "🌍 세계 현황 — 유행 · 도시 · 세력",
            subtitle = "$playerForceName  ·  유행 ${boomCount}곳  ·  내 도시 ${myCitiesCount}곳  ·  발견 ${discCount}/${allCities.size}",
            useMaxHeight = true,
            footerButtons = listOf(
                Dk4Theme.DialogFooterBtn("닫기", Dk4Theme.BtnStyle.GOLD, dismissAfter = true)
            ),
            onDismiss = onDismiss
        ) { body, outerScroll, _, dismiss ->

            var activeTab = 0
            var cityFilter = 0
            var searchQuery = ""

            val tabBar = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
            val cityControls = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                visibility = View.GONE
                setPadding(0, dp(4), 0, dp(5))
            }
            val searchBox = Dk4Theme.makeSearchInput(activity, "도시명 · 지역 · 유행품 검색...")
            cityControls.addView(searchBox, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(5) })

            val filterStrip = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            cityControls.addView(HorizontalScrollView(activity).apply {
                isHorizontalScrollBarEnabled = false
                addView(filterStrip)
            })

            val listBox = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(2), 0, dp(8))
            }

            lateinit var renderTab: () -> Unit

            val tabBtns = listOf("🔥 유행/시세", "🏙 도시/점유율", "⚔ 세력 현황").mapIndexed { idx, lbl ->
                Dk4Theme.makeTabButton(activity, lbl) {
                    activeTab = idx
                    renderTab()
                    outerScroll.scrollTo(0, 0)
                }
            }
            tabBtns.forEachIndexed { idx, b ->
                tabBar.addView(b, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < tabBtns.lastIndex) rightMargin = dp(4)
                })
            }
            body.addView(tabBar, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(4) })
            body.addView(cityControls)
            body.addView(listBox, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))

            fun addCityCard(c: JSONObject, highlightBoom: Boolean) {
                val cid = c.optInt("id", -1)
                val name = c.optString("name", "")
                val region = c.optString("region", "")
                val areaIdx = c.optInt("area", 1).coerceIn(0, Dh4GuideData.SEA_AREA_NAMES.lastIndex)
                val areaName = Dh4GuideData.SEA_AREA_NAMES[areaIdx]
                val disc = c.optBoolean("disc", false)
                val dev = c.optInt("dev", 0)
                val mil = c.optInt("mil", 0)
                val pShare = c.optInt("pShare", 0)
                val freeShare = c.optInt("freeShare", 0)
                val topForce = c.optString("topForce", "")
                val topShare = c.optInt("topShare", 0)
                val boom = c.optString("boom", "")
                val hotCat = c.optString("hotCat", "")
                val hotTrend = c.optInt("hotTrend", 100)

                val (fill, stroke) = when {
                    boom.isNotEmpty() -> Dk4Theme.BG_CARD_GOLD to Dk4Theme.BORDER_GOLD_BRIGHT
                    pShare > 0 -> Dk4Theme.BG_CARD_EMERALD to Dk4Theme.BORDER_EMERALD
                    else -> Dk4Theme.BG_CARD to Dk4Theme.BORDER_BRASS_DIM
                }

                val card = Dk4Theme.makeCard(activity, fill, stroke, 10, 8)
                val row = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val infoCol = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
                val discTag = if (disc) "★" else "·"
                val boomTag = if (boom.isNotEmpty()) "  🔥 $boom" else if (highlightBoom && hotCat.isNotEmpty()) "  📈 $hotCat ${hotTrend}%" else ""
                infoCol.addView(Dk4Theme.makeTitleText(
                    activity,
                    "$discTag $name [$areaName·$region]$boomTag",
                    if (boom.isNotEmpty()) Dk4Theme.TEXT_GOLD else Dk4Theme.TEXT_PRIMARY,
                    12.5f
                ))
                val topDesc = if (topForce.isNotEmpty()) "1위 $topForce(${topShare}%)" else "무소속"
                val shareDesc = "내 점유 ${pShare}% · 빈 ${freeShare}% · $topDesc"
                val statDesc = "발전 $dev / 무장 $mil" + if (hotCat.isNotEmpty() && !highlightBoom) " · 📈$hotCat ${hotTrend}%" else ""
                infoCol.addView(Dk4Theme.makeBodyText(activity, "$shareDesc\n$statDesc", Dk4Theme.TEXT_SECONDARY, 10.5f).apply {
                    setPadding(0, dp(2), 0, 0)
                })
                row.addView(infoCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) })

                if (inPort && disc && cid != curPortId) {
                    row.addView(Dk4Theme.makeButton(activity, "⛵ 출항", Dk4Theme.BtnStyle.EMERALD, 11f, 10, 6) {
                        dismiss()
                        NativeBridge.nativeStartAutoSail(cid)
                        Toast.makeText(activity, "$name(으)로 자동항해 출발!", Toast.LENGTH_SHORT).show()
                    })
                }
                card.addView(row)
                listBox.addView(card, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(5) })
            }

            renderTab = {
                tabBtns.forEachIndexed { idx, b -> Dk4Theme.styleTabButton(activity, b, idx == activeTab) }
                cityControls.visibility = if (activeTab == 1) View.VISIBLE else View.GONE
                listBox.removeAllViews()

                when (activeTab) {
                    0 -> {
                        val booming = allCities.filter { it.optString("boom", "").isNotEmpty() }
                        val hotTrendCities = allCities
                            .filter { it.optString("boom", "").isEmpty() && it.optInt("hotTrend", 100) >= 115 }
                            .sortedByDescending { it.optInt("hotTrend", 100) }
                            .take(25)

                        if (booming.isEmpty()) {
                            val note = Dk4Theme.makeCard(activity, Dk4Theme.BG_CARD_ALT, Dk4Theme.BORDER_BRASS_DIM, 11, 9)
                            note.addView(Dk4Theme.makeBodyText(activity, "현재 전세계에 유행(🔥) 발생 도시가 없습니다.\n아래는 시세가 높은(115%+) 주목 도시입니다.", Dk4Theme.TEXT_MUTED, 11.5f))
                            listBox.addView(note, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) })
                        } else {
                            listBox.addView(Dk4Theme.makeSectionHeader(activity, "🔥 현재 유행 중인 도시 (${booming.size}곳) — 매각가 약 1.5배!", 2))
                            for (c in booming) addCityCard(c, highlightBoom = true)
                        }

                        if (hotTrendCities.isNotEmpty()) {
                            listBox.addView(Dk4Theme.makeSectionHeader(activity, "📈 고시세 주목 도시 (카테고리 시세 115%+)", 6))
                            for (c in hotTrendCities) addCityCard(c, highlightBoom = true)
                        }
                    }

                    1 -> {
                        filterStrip.removeAllViews()
                        listOf(0 to "전체", 1 to "내 도시", 2 to "미계약(빈)", 3 to "발견만").forEach { (f, lbl) ->
                            val chip = Dk4Theme.makeChip(activity, lbl, cityFilter == f) { cityFilter = f; renderTab() }
                            filterStrip.addView(chip, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = dp(4) })
                        }

                        val q = searchQuery.trim().lowercase()
                        val filtered = allCities.filter { c ->
                            val passFilter = when (cityFilter) {
                                1 -> c.optInt("pShare", 0) > 0
                                2 -> c.optInt("freeShare", 0) > 0
                                3 -> c.optBoolean("disc", false)
                                else -> true
                            }
                            if (!passFilter) return@filter false
                            if (q.isEmpty()) return@filter true
                            val areaName = Dh4GuideData.SEA_AREA_NAMES.getOrElse(c.optInt("area", 0)) { "" }
                            c.optString("name", "").lowercase().contains(q) ||
                                c.optString("region", "").lowercase().contains(q) ||
                                c.optString("boom", "").lowercase().contains(q) ||
                                c.optString("topForce", "").lowercase().contains(q) ||
                                areaName.lowercase().contains(q)
                        }.sortedWith(
                            compareByDescending<JSONObject> { it.optBoolean("disc", false) }
                                .thenByDescending { it.optInt("pShare", 0) }
                                .thenByDescending { it.optInt("freeShare", 0) }
                        )

                        if (filtered.isEmpty()) {
                            val empty = Dk4Theme.makeCard(activity, Dk4Theme.BG_CARD_ALT, Dk4Theme.BORDER_BRASS_DIM, 12, 14)
                            empty.addView(Dk4Theme.makeBodyText(activity, "조건에 맞는 도시가 없습니다.", Dk4Theme.TEXT_MUTED, 12f))
                            listBox.addView(empty)
                        } else {
                            for (c in filtered) addCityCard(c, highlightBoom = false)
                        }
                    }

                    else -> {
                        for ((idx, f) in allForces.withIndex()) {
                            val fname = f.optString("name", "")
                            val gold = f.optLong("gold", 0L)
                            val cities = f.optInt("cities", 0)
                            val shares = f.optInt("shares", 0)
                            val isPlayer = f.optBoolean("isPlayer", false)

                            val card = Dk4Theme.makeCard(
                                activity,
                                if (isPlayer) Dk4Theme.BG_CARD_NAVY else Dk4Theme.BG_CARD,
                                if (isPlayer) Dk4Theme.BORDER_GOLD_BRIGHT else Dk4Theme.BORDER_BRASS_DIM,
                                11, 8
                            )
                            val crown = if (isPlayer) "👑 " else ""
                            card.addView(Dk4Theme.makeTitleText(
                                activity,
                                "${idx + 1}위   $crown$fname",
                                if (isPlayer) Dk4Theme.TEXT_GOLD else Dk4Theme.TEXT_PRIMARY,
                                13f
                            ))
                            card.addView(Dk4Theme.makeBodyText(
                                activity,
                                "보유 도시: ${cities}개  ·  총 점유율 합계: ${shares}%  ·  자금: ${numFmt.format(gold)}G",
                                Dk4Theme.TEXT_SECONDARY,
                                11f
                            ).apply { setPadding(0, dp(2), 0, 0) })
                            listBox.addView(card, LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT
                            ).apply { bottomMargin = dp(5) })
                        }
                    }
                }
            }

            searchBox.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    searchQuery = s?.toString() ?: ""
                    if (activeTab == 1) renderTab()
                }
                override fun afterTextChanged(s: Editable?) {}
            })

            renderTab()
        }
    }
}
