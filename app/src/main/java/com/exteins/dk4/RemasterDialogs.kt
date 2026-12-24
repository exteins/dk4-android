package com.exteins.dk4

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject

/**
 * Native Android UI modals & HUD formatters for v0.6.0 Remaster features:
 * - Item 9: Port Quick-Actions (선원 모집 / 상업 투자 / 군사 투자 / 자동 출항)
 * - Item 10: Auto-Sail Connected City Picker (자동 보급 + 출항 + 자동 이동)
 * - Item 11: Trade Good Market Price & Top-Selling Cities Overlay formatter
 * - Item 13: Scenario Companion Locator & Next Event Guide (live RAM + curated guide)
 */
object RemasterDialogs {

    /** Formats nativeGetMarketAdviceJson() into a concise 3-line Korean HUD text, or null if inactive. */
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
                "매입 ~${buyPrice}G · 현지매각 ${sellPrice}G"
            } else {
                "현지매각 ${sellPrice}G"
            }
            val line1 = "📦 $name ($cat) · 시세 ${trend}%($trendTag) · $pricePart"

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
                "⛵ 발견 추천: ${discList.joinToString(" · ")}"
            } else {
                "⛵ 발견 추천: 다른 발견 도시 없음"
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
            val line3 = "🌍 최고가: ${worldList.joinToString(" · ")}"
            "$line1\n$line2\n$line3"
        } catch (_: Exception) {
            null
        }
    }

    /** Item 9: Port Building Quick-Actions (no need to enter buildings manually). */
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
            setPadding(dp(16), dp(10), dp(16), dp(8))
        }

        box.addView(TextView(activity).apply {
            text = "현재 정박 도시: $portName\n건물에 직접 들어가지 않고 주요 명령을 바로 실행합니다."
            textSize = 12.5f
            setTextColor(0xFF444444.toInt())
            setPadding(0, 0, 0, dp(10))
        })

        fun addActionBtn(title: String, subtitle: String, actionId: Int) {
            val btn = Button(activity).apply {
                text = "$title\n$subtitle"
                isAllCaps = false
                textSize = 13f
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(10), dp(14), dp(10))
                setOnClickListener {
                    dialog?.dismiss()
                    NativeBridge.nativePortQuickAction(actionId)
                }
            }
            box.addView(btn, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6) })
        }

        addActionBtn("🍺 선원 모집 (주점)", "주점 → 선원 고용 화면으로 바로 이동", 0)
        addActionBtn("💰 상업 투자 (교역소)", "교역소 → 상업 투자(발전도) 바로 실행", 1)
        addActionBtn("⚔️ 군사 투자 (총독부/왕궁)", "왕궁/총독부 → 군사 투자(무장도) 바로 실행", 2)
        addActionBtn("⛵ 자동 출항 (항구 보급 + 출항)", "자동 보급 확인 후 즉시 바다로 출항", 3)

        dialog = AlertDialog.Builder(activity)
            .setTitle("$portName 항구 편의 기능")
            .setView(box)
            .setNegativeButton("닫기", null)
            .setOnDismissListener { onDismiss() }
            .create()
        dialog.show()
    }

    /** Item 10: Auto-Sail City Picker (connected/discovered cities only -> auto supply + depart + auto-sail). */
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
                "(항해실·망대에 동료가 배치되어 있어야 자동 이동이 동작합니다)"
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

    /** Item 13: Scenario Companion Locator & Next Event Guide (2-tab live RAM modal). */
    fun showScenarioGuideDialog(activity: Activity, onDismiss: () -> Unit) {
        val raw = NativeBridge.nativeGetScenarioGuideJson()
        val obj = try { JSONObject(raw) } catch (_: Exception) { JSONObject() }
        val protagId = obj.optInt("protagId", -1)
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
                if (m.optInt("force", 26) == 0) recruitedCount++
            }
        }

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(6))
        }

        // Summary header
        root.addView(TextView(activity).apply {
            text = "주인공: $protagName  |  현재: $curPort  |  발견 도시: ${discCities}개  |  동료: ${recruitedCount}명"
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(0xFF1A3C58.toInt())
            setPadding(0, 0, 0, dp(8))
        })

        // Top tab bar: [동료 위치/영입] | [시나리오/이벤트]
        val tabBar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val tabMatesBtn = Button(activity).apply { text = "👥 동료 위치/영입"; isAllCaps = false; textSize = 12f }
        val tabEventsBtn = Button(activity).apply { text = "🗺 다음 이벤트/증표"; isAllCaps = false; textSize = 12f }
        tabBar.addView(tabMatesBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(4) })
        tabBar.addView(tabEventsBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(tabBar)

        // Sub-filter bar for Mates tab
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

        val listBox = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, dp(8))
        }
        val scroll = ScrollView(activity).apply { addView(listBox) }
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(260)))

        var currentFilter = 0 // 0=미영입만, 1=전체, 2=영입완료

        fun renderMates() {
            filterBar.visibility = View.VISIBLE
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
                val recruited = (force == 0)
                val otherForce = (force != 0 && force != 26)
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

        tabMatesBtn.setOnClickListener { renderMates() }
        tabEventsBtn.setOnClickListener { renderEvents() }
        filtUnrecBtn.setOnClickListener { currentFilter = 0; renderMates() }
        filtAllBtn.setOnClickListener { currentFilter = 1; renderMates() }
        filtMineBtn.setOnClickListener { currentFilter = 2; renderMates() }

        renderMates()

        AlertDialog.Builder(activity)
            .setTitle("동료 위치 & 시나리오 공략")
            .setView(root)
            .setPositiveButton("닫기", null)
            .setOnDismissListener { onDismiss() }
            .show()
    }
}
