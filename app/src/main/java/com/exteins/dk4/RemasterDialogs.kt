package com.exteins.dk4

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Typeface
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.text.NumberFormat
import java.util.Locale

/**
 * Native Android UI modals & HUD formatters for Remaster features:
 * - Port Quick-Actions (2x3 grid: 선원 모집 / 상업 투자 / 군사 투자 / 여관 휴식 / 선박 수리 / 자동 출항)
 * - World Dashboard (🔥 유행/시세 · 🏙 도시/점유율 검색+출항 · ⚔ 세력 현황)
 * - Auto-Sail Connected City Picker (자동 보급 + 출항 + 자동 이동)
 * - Trade Good Market Price & Top-Selling Cities Overlay formatter (with 🔥 boom tags)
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

    /** Port Building Quick-Actions: compact scrollable 2x2 grid so 군사투자/자동출항 are never clipped. */
    fun showPortQuickActionsDialog(activity: Activity, onDismiss: () -> Unit) {
        val status = try { JSONObject(NativeBridge.nativeGetGameStatusJson()) } catch (_: Exception) { JSONObject() }
        val scene = status.optString("scene", "")
        val portName = status.optString("portName", "항구")

        if (scene != "port") {
            Toast.makeText(activity, "항구 안에서만 사용할 수 있습니다 (현재: 해상/기타)", Toast.LENGTH_SHORT).show()
            onDismiss()
            return
        }

        val d = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()

        var dialog: AlertDialog? = null
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(8), dp(14), dp(8))
        }

        box.addView(TextView(activity).apply {
            text = "현재 정박: $portName — 건물 인사·메뉴 없이 대상 화면을 바로 엽니다."
            textSize = 12f
            setTextColor(0xFF444444.toInt())
            setPadding(0, 0, 0, dp(8))
        })

        fun makeActionBtn(title: String, sub: String, actionId: Int): Button = Button(activity).apply {
            text = "$title\n$sub"
            isAllCaps = false
            textSize = 12.5f
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(10), dp(8), dp(10))
            setOnClickListener {
                dialog?.dismiss()
                NativeBridge.nativePortQuickAction(actionId)
                onDismiss()
            }
        }

        fun addGridRow(a: Button, b: Button) {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            row.addView(a, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                rightMargin = dp(6)
            })
            row.addView(b, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            box.addView(row, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6) })
        }

        addGridRow(
            makeActionBtn("🍺 선원 모집", "주점 바로가기", 0),
            makeActionBtn("💰 상업 투자", "교역소 20칸 바로열기", 1)
        )
        addGridRow(
            makeActionBtn("⚔️ 군사 투자", "총독부 20칸 바로열기", 2),
            makeActionBtn("🛏 여관 휴식", "계속 숙박 바로열기", 4)
        )
        addGridRow(
            makeActionBtn("🔧 선박 수리", "조선소 수리 바로열기", 5),
            makeActionBtn("⛵ 자동 출항", "보급 후 바다로", 3)
        )

        val scroll = ScrollView(activity).apply { addView(box) }
        dialog = AlertDialog.Builder(activity)
            .setTitle("$portName 항구 편의 기능")
            .setView(scroll)
            .setNeutralButton("🌍 세계 현황") { _, _ ->
                showWorldDashboardDialog(activity, onDismiss)
            }
            .setNegativeButton("닫기") { _, _ -> onDismiss() }
            .setOnCancelListener { onDismiss() }
            .create()
        dialog.show()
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

        val d = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()

        var dialog: AlertDialog? = null
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(8), dp(14), dp(8))
        }

        content.addView(TextView(activity).apply {
            text = "출발지: ${if (curPortName.isNotEmpty()) curPortName else "현재 항구"} · 연결 도시 ${arr.length()}곳\n" +
                "목적지를 누르면 자동 보급 → 출항 → 자동 이동을 바로 시작합니다.\n" +
                "(측량실에 측량사·조타실에 조타수가 배치되어 있어야 자동 이동이 동작합니다)"
            textSize = 12f
            setTextColor(0xFF444444.toInt())
            setPadding(0, 0, 0, dp(8))
        })

        for (i in 0 until arr.length()) {
            val c = arr.getJSONObject(i)
            val cid = c.optInt("id", -1)
            val name = c.optString("name", "")
            val region = c.optString("region", "")
            val dev = c.optInt("dev", 0)
            val mil = c.optInt("mil", 0)
            val seaIdx = c.optInt("seaArea", 1).coerceIn(0, Dh4GuideData.SEA_AREA_NAMES.lastIndex)
            val seaName = Dh4GuideData.SEA_AREA_NAMES[seaIdx]

            val btn = Button(activity).apply {
                text = "⚓ $name  [$seaName · $region]   발전 $dev / 무장 $mil"
                isAllCaps = false
                textSize = 12.5f
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(8), dp(12), dp(8))
                setOnClickListener {
                    AlertDialog.Builder(activity)
                        .setTitle("자동항해 출발")
                        .setMessage("'$name' ($region)으로 자동 보급 후 출항할까요?")
                        .setPositiveButton("출항") { _, _ ->
                            dialog?.dismiss()
                            NativeBridge.nativeStartAutoSail(cid)
                            Toast.makeText(activity, "$name(으)로 자동항해 준비 중...", Toast.LENGTH_SHORT).show()
                        }
                        .setNegativeButton("취소", null)
                        .show()
                }
            }
            content.addView(btn, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(4) })
        }

        val scroll = ScrollView(activity).apply { addView(content) }
        dialog = AlertDialog.Builder(activity)
            .setTitle("자동항해 목적지 선택")
            .setView(scroll)
            .setNeutralButton("자동 출항(수동)") { _, _ ->
                NativeBridge.nativePortQuickAction(3)
            }
            .setNegativeButton("닫기", null)
            .setOnDismissListener { onDismiss() }
            .create()
        dialog.show()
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

        val d = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()

        var recruitedCount = 0
        val liveMates = mutableListOf<JSONObject>()
        if (matesArr != null) {
            for (i in 0 until matesArr.length()) {
                val m = matesArr.getJSONObject(i)
                liveMates.add(m)
                if (m.optInt("force", 26) == playerForceId) recruitedCount++
            }
        }

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(6))
        }

        root.addView(TextView(activity).apply {
            text = "주인공: $protagName  |  현재: $curPort  |  발견 도시: ${discCities}개  |  동료: ${recruitedCount}명"
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(0xFF1A3C58.toInt())
            setPadding(0, 0, 0, dp(8))
        })

        val statusObj = try { JSONObject(NativeBridge.nativeGetGameStatusJson()) } catch (_: Exception) { JSONObject() }
        val playerLat = statusObj.optInt("lat10", 387) / 10.0
        val playerLon = statusObj.optInt("lon10", -91) / 10.0

        val tabBar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val tabMatesBtn = Button(activity).apply { text = "👥 동료"; isAllCaps = false; textSize = 11.5f }
        val tabEventsBtn = Button(activity).apply { text = "🗺 이벤트"; isAllCaps = false; textSize = 11.5f }
        val tabAtlasBtn = Button(activity).apply { text = "🧭 발견물"; isAllCaps = false; textSize = 11.5f }
        tabBar.addView(tabMatesBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(3) })
        tabBar.addView(tabEventsBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(3) })
        tabBar.addView(tabAtlasBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(tabBar)

        val filterBar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(4))
        }
        val filtUnrecBtn = Button(activity).apply { text = "미영입만"; isAllCaps = false; textSize = 11f }
        val filtAllBtn = Button(activity).apply { text = "전체 32명"; isAllCaps = false; textSize = 11f }
        val filtMineBtn = Button(activity).apply { text = "영입완료"; isAllCaps = false; textSize = 11f }
        filterBar.addView(filtUnrecBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(3) })
        filterBar.addView(filtAllBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(3) })
        filterBar.addView(filtMineBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(filterBar)

        val atlasFilterRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(3), 0, dp(3))
        }
        val atlasFilterScroll = HorizontalScrollView(activity).apply {
            visibility = View.GONE
            isHorizontalScrollBarEnabled = false
            addView(atlasFilterRow)
        }
        root.addView(atlasFilterScroll)

        val listBox = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, dp(10))
        }
        root.addView(listBox, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        val outerScroll = ScrollView(activity).apply {
            isScrollbarFadingEnabled = false
            addView(root)
        }

        var currentFilter = 0 // 0=미영입만, 1=전체, 2=영입완료
        var atlasSeaFilter = -1 // -1=전체, 0..6=해역별

        fun renderMates() {
            filterBar.visibility = View.VISIBLE
            atlasFilterScroll.visibility = View.GONE
            listBox.removeAllViews()
            if (liveMates.isEmpty()) {
                listBox.addView(TextView(activity).apply {
                    text = "게임을 시작한 뒤 시나리오에 진입하면 실시간 동료 정보가 표시됩니다."
                    textSize = 12.5f
                    setPadding(dp(4), dp(8), dp(4), dp(8))
                })
                return
            }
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
                    "체${statsArr.optInt(0)} 민${statsArr.optInt(1)} 매${statsArr.optInt(2)} 지${statsArr.optInt(3)} 정${statsArr.optInt(4)} 운${statsArr.optInt(5)}"
                } else ""

                val card = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setBackgroundColor(if (recruited) 0xFFEAF7EE.toInt() else 0xFFF4F6FA.toInt())
                    setPadding(dp(10), dp(7), dp(10), dp(7))
                }
                card.addView(TextView(activity).apply {
                    text = "$statusBadge  $name  (${g?.role ?: "항해사"})"
                    textSize = 13f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(if (recruited) 0xFF196634.toInt() else 0xFF1C2E42.toInt())
                })
                if (g != null) {
                    card.addView(TextView(activity).apply {
                        text = "위치: ${g.location}\n조건: ${g.condition}"
                        textSize = 11.5f
                        setTextColor(0xFF333333.toInt())
                    })
                }
                if (statsTxt.isNotEmpty()) {
                    card.addView(TextView(activity).apply {
                        text = "능력치: $statsTxt"
                        textSize = 11f
                        setTextColor(0xFF607080.toInt())
                    })
                }
                listBox.addView(card, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(5) })
            }
        }

        fun renderEvents() {
            filterBar.visibility = View.GONE
            atlasFilterScroll.visibility = View.GONE
            listBox.removeAllViews()
            val steps = Dh4GuideData.getEventsForProtagonist(protagId)
            for (st in steps) {
                val areaVisited = (seaMask and (1 shl st.seaArea)) != 0
                val areaName = Dh4GuideData.SEA_AREA_NAMES.getOrElse(st.seaArea) { "해역" }
                val badge = if (areaVisited) "⭐ 진행 가능 ($areaName)" else "🧭 미개척 ($areaName)"

                val card = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setBackgroundColor(if (areaVisited) 0xFFFFF8E6.toInt() else 0xFFF3F5F8.toInt())
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                }
                card.addView(TextView(activity).apply {
                    text = "$badge — ${st.title}"
                    textSize = 13f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(if (areaVisited) 0xFF7A4B00.toInt() else 0xFF283848.toInt())
                })
                card.addView(TextView(activity).apply {
                    text = "장소: ${st.location}\n조건: ${st.condition}\n팁: ${st.detail}"
                    textSize = 11.5f
                    setTextColor(0xFF333333.toInt())
                })
                listBox.addView(card, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(6) })
            }
        }

        fun renderAtlas() {
            filterBar.visibility = View.GONE
            atlasFilterScroll.visibility = View.VISIBLE
            listBox.removeAllViews()

            listBox.addView(TextView(activity).apply {
                text = "현재 함대 좌표: ${DiscoveryAtlas.formatCoord(playerLat, playerLon)} (가까운 순 정렬)"
                textSize = 11.5f
                setTextColor(0xFF225577.toInt())
                setPadding(dp(2), 0, dp(2), dp(6))
            })

            val hits = DiscoveryAtlas.sortedByDistance(playerLat, playerLon, atlasSeaFilter)
            for (h in hits) {
                val e = h.entry
                val areaName = Dh4GuideData.SEA_AREA_NAMES.getOrElse(e.seaArea) { "해역" }
                val icon = when (e.kind) {
                    "보물/장비" -> "💎"
                    "보급항" -> "⚓"
                    else -> "🗿"
                }
                val bg = when {
                    h.distDeg <= 7.0 -> 0xFFFFF4DA.toInt()
                    e.kind == "보물/장비" -> 0xFFF3EFFA.toInt()
                    else -> 0xFFF4F6FA.toInt()
                }
                val coord = DiscoveryAtlas.formatCoordInt(e.lat, e.lon)
                val distStr = String.format(Locale.US, "%s %.1f°", h.compass, h.distDeg)

                val card = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setBackgroundColor(bg)
                    setPadding(dp(10), dp(6), dp(10), dp(6))
                }
                card.addView(TextView(activity).apply {
                    text = "$icon ${e.name}  [$areaName · ${e.kind}]"
                    textSize = 12.5f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(if (e.kind == "보물/장비") 0xFF4A2478.toInt() else 0xFF1C2E42.toInt())
                })
                card.addView(TextView(activity).apply {
                    text = "좌표: $coord  |  거리: $distStr\n${e.hint}"
                    textSize = 11.5f
                    setTextColor(0xFF333333.toInt())
                })
                listBox.addView(card, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(4) })
            }
        }

        // Build sea-area chips for Discovery Atlas
        val areaLabels = listOf(-1 to "전체") + Dh4GuideData.SEA_AREA_NAMES.mapIndexed { idx, s -> idx to s }
        for ((areaId, label) in areaLabels) {
            val chip = Button(activity).apply {
                text = label
                isAllCaps = false
                textSize = 10.5f
                setPadding(dp(8), dp(4), dp(8), dp(4))
                setOnClickListener {
                    atlasSeaFilter = areaId
                    renderAtlas()
                }
            }
            atlasFilterRow.addView(chip, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { rightMargin = dp(3) })
        }

        tabMatesBtn.setOnClickListener { renderMates(); outerScroll.scrollTo(0, 0) }
        tabEventsBtn.setOnClickListener { renderEvents(); outerScroll.scrollTo(0, 0) }
        tabAtlasBtn.setOnClickListener { renderAtlas(); outerScroll.scrollTo(0, 0) }
        filtUnrecBtn.setOnClickListener { currentFilter = 0; renderMates() }
        filtAllBtn.setOnClickListener { currentFilter = 1; renderMates() }
        filtMineBtn.setOnClickListener { currentFilter = 2; renderMates() }

        renderMates()

        AlertDialog.Builder(activity)
            .setTitle("동료 · 이벤트 · 발견물 도감")
            .setView(outerScroll)
            .setNeutralButton("🌍 세계 현황") { _, _ ->
                showWorldDashboardDialog(activity, onDismiss)
            }
            .setPositiveButton("닫기") { _, _ -> onDismiss() }
            .setOnCancelListener { onDismiss() }
            .show()
    }

    /**
     * World City · Boom · Force · Market Share Searchable Dashboard (v0.9.0).
     * Tab 1: 🔥 유행/시세 — Active booming cities & hot categories across the 7 seas.
     * Tab 2: 🏙 도시/점유율 — Searchable city directory with My Cities / Free Share filters & 1-tap Auto-Sail.
     * Tab 3: ⚔ 세력 현황 — Live ranking of all active forces by shares, cities, and gold.
     */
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

        val d = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val numFmt = NumberFormat.getNumberInstance(Locale.US)

        var dialog: AlertDialog? = null

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(6))
        }

        root.addView(TextView(activity).apply {
            text = "$playerForceName  |  유행 ${boomCount}곳  |  내 도시 ${myCitiesCount}곳  |  발견 ${discCount}/${allCities.size}"
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(0xFF1A3C58.toInt())
            setPadding(0, 0, 0, dp(6))
        })

        val tabBar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val tabBoomBtn = Button(activity).apply { text = "🔥 유행/시세"; isAllCaps = false; textSize = 11.5f }
        val tabCityBtn = Button(activity).apply { text = "🏙 도시/점유율"; isAllCaps = false; textSize = 11.5f }
        val tabForceBtn = Button(activity).apply { text = "⚔ 세력 현황"; isAllCaps = false; textSize = 11.5f }
        tabBar.addView(tabBoomBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(3) })
        tabBar.addView(tabCityBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(3) })
        tabBar.addView(tabForceBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(tabBar)

        // Search & Filter controls (shown on City tab)
        val cityControls = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, dp(4), 0, dp(4))
        }
        val searchBox = EditText(activity).apply {
            hint = "도시명 · 지역 · 유행품 검색..."
            textSize = 12.5f
            isSingleLine = true
            setPadding(dp(10), dp(6), dp(10), dp(6))
        }
        cityControls.addView(searchBox, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        val filterRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val fAllBtn = Button(activity).apply { text = "전체"; isAllCaps = false; textSize = 10.5f }
        val fMineBtn = Button(activity).apply { text = "내 도시"; isAllCaps = false; textSize = 10.5f }
        val fFreeBtn = Button(activity).apply { text = "미계약(빈)"; isAllCaps = false; textSize = 10.5f }
        val fDiscBtn = Button(activity).apply { text = "발견만"; isAllCaps = false; textSize = 10.5f }
        filterRow.addView(fAllBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(2) })
        filterRow.addView(fMineBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(2) })
        filterRow.addView(fFreeBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(2) })
        filterRow.addView(fDiscBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        cityControls.addView(filterRow)
        root.addView(cityControls)

        val listBox = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, dp(10))
        }
        root.addView(listBox, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        val outerScroll = ScrollView(activity).apply {
            isScrollbarFadingEnabled = false
            addView(root)
        }

        var cityFilter = 0 // 0=전체, 1=내 도시, 2=미계약, 3=발견만
        var searchQuery = ""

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

            val bgColor = when {
                boom.isNotEmpty() -> 0xFFFFF2DC.toInt()
                pShare > 0 -> 0xFFEAF7EE.toInt()
                else -> 0xFFF4F6FA.toInt()
            }

            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundColor(bgColor)
                setPadding(dp(9), dp(6), dp(8), dp(6))
            }

            val infoCol = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            val discTag = if (disc) "★" else "·"
            val boomTag = if (boom.isNotEmpty()) "  🔥 $boom" else if (highlightBoom && hotCat.isNotEmpty()) "  📈 $hotCat ${hotTrend}%" else ""
            infoCol.addView(TextView(activity).apply {
                text = "$discTag $name [$areaName·$region]$boomTag"
                textSize = 12.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(if (boom.isNotEmpty()) 0xFF9A3400.toInt() else 0xFF1C2E42.toInt())
            })
            val topDesc = if (topForce.isNotEmpty()) "1위 $topForce(${topShare}%)" else "무소속"
            val shareDesc = "내 점유 ${pShare}% · 빈 ${freeShare}% · $topDesc"
            val statDesc = "발전 $dev / 무장 $mil" + if (hotCat.isNotEmpty() && !highlightBoom) " · 📈$hotCat ${hotTrend}%" else ""
            infoCol.addView(TextView(activity).apply {
                text = "$shareDesc\n$statDesc"
                textSize = 11f
                setTextColor(0xFF404A56.toInt())
            })
            row.addView(infoCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

            if (inPort && disc && cid != curPortId) {
                row.addView(Button(activity).apply {
                    text = "출항"
                    isAllCaps = false
                    textSize = 11f
                    setPadding(dp(8), dp(4), dp(8), dp(4))
                    setOnClickListener {
                        dialog?.dismiss()
                        NativeBridge.nativeStartAutoSail(cid)
                        Toast.makeText(activity, "$name(으)로 자동항해 출발!", Toast.LENGTH_SHORT).show()
                        onDismiss()
                    }
                })
            }

            listBox.addView(row, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(4) })
        }

        fun renderBooms() {
            cityControls.visibility = View.GONE
            listBox.removeAllViews()
            val booming = allCities.filter { it.optString("boom", "").isNotEmpty() }
            val hotTrendCities = allCities
                .filter { it.optString("boom", "").isEmpty() && it.optInt("hotTrend", 100) >= 115 }
                .sortedByDescending { it.optInt("hotTrend", 100) }
                .take(25)

            if (booming.isEmpty()) {
                listBox.addView(TextView(activity).apply {
                    text = "현재 전세계에 유행(🔥) 발생 도시가 없습니다.\n아래는 시세가 높은(115%+) 주목 도시입니다."
                    textSize = 12f
                    setTextColor(0xFF555555.toInt())
                    setPadding(dp(4), dp(4), dp(4), dp(8))
                })
            } else {
                listBox.addView(TextView(activity).apply {
                    text = "🔥 현재 유행 중인 도시 (${booming.size}곳) — 매각가 약 1.5배!"
                    textSize = 12f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(0xFF9A3400.toInt())
                    setPadding(dp(2), 0, dp(2), dp(5))
                })
                for (c in booming) addCityCard(c, highlightBoom = true)
            }

            if (hotTrendCities.isNotEmpty()) {
                listBox.addView(TextView(activity).apply {
                    text = "📈 고시세 주목 도시 (카테고리 시세 115%+)"
                    textSize = 12f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(0xFF1A4C6E.toInt())
                    setPadding(dp(2), dp(8), dp(2), dp(5))
                })
                for (c in hotTrendCities) addCityCard(c, highlightBoom = true)
            }
        }

        fun renderCities() {
            cityControls.visibility = View.VISIBLE
            listBox.removeAllViews()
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
                listBox.addView(TextView(activity).apply {
                    text = "조건에 맞는 도시가 없습니다."
                    textSize = 12.5f
                    setPadding(dp(6), dp(12), dp(6), dp(12))
                })
                return
            }
            for (c in filtered) addCityCard(c, highlightBoom = false)
        }

        fun renderForces() {
            cityControls.visibility = View.GONE
            listBox.removeAllViews()
            for ((idx, f) in allForces.withIndex()) {
                val fname = f.optString("name", "")
                val gold = f.optLong("gold", 0L)
                val cities = f.optInt("cities", 0)
                val shares = f.optInt("shares", 0)
                val isPlayer = f.optBoolean("isPlayer", false)

                val card = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setBackgroundColor(if (isPlayer) 0xFFE6F3FF.toInt() else 0xFFF4F6FA.toInt())
                    setPadding(dp(10), dp(7), dp(10), dp(7))
                }
                card.addView(TextView(activity).apply {
                    val crown = if (isPlayer) "👑 " else ""
                    text = "${idx + 1}위  $crown$fname"
                    textSize = 13f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(if (isPlayer) 0xFF0E4A8A.toInt() else 0xFF1C2E42.toInt())
                })
                card.addView(TextView(activity).apply {
                    text = "보유 도시: ${cities}개  |  총 점유율 합계: ${shares}%  |  자금: ${numFmt.format(gold)}G"
                    textSize = 11.5f
                    setTextColor(0xFF3A4654.toInt())
                })
                listBox.addView(card, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(4) })
            }
        }

        searchBox.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                searchQuery = s?.toString() ?: ""
                renderCities()
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        tabBoomBtn.setOnClickListener { renderBooms(); outerScroll.scrollTo(0, 0) }
        tabCityBtn.setOnClickListener { renderCities(); outerScroll.scrollTo(0, 0) }
        tabForceBtn.setOnClickListener { renderForces(); outerScroll.scrollTo(0, 0) }
        fAllBtn.setOnClickListener { cityFilter = 0; renderCities() }
        fMineBtn.setOnClickListener { cityFilter = 1; renderCities() }
        fFreeBtn.setOnClickListener { cityFilter = 2; renderCities() }
        fDiscBtn.setOnClickListener { cityFilter = 3; renderCities() }

        renderBooms()

        dialog = AlertDialog.Builder(activity)
            .setTitle("🌍 세계 현황 (유행 · 도시 · 세력)")
            .setView(outerScroll)
            .setPositiveButton("닫기") { _, _ -> onDismiss() }
            .setOnCancelListener { onDismiss() }
            .create()
        dialog.show()
    }
}
