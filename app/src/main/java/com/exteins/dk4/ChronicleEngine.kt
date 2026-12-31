package com.exteins.dk4

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Phase 4 Voyage Chronicle, Treasury History Graph & 40-Achievement Trophy Engine.
 * Persists in filesDir/voyage_chronicle_v1.json (100% non-invasive; auto-included in ZIP backup).
 */
class ChronicleEngine(private val context: Context) {

    data class AchievementDef(
        val id: String,
        val cat: Int, // 0=항해·탐험, 1=대발견물, 2=교역·부호, 3=해전·함대, 4=동료·육성, 5=패자·마스터
        val icon: String,
        val title: String,
        val desc: String,
        val check: (StatsSnapshot) -> Boolean
    )

    data class StatsSnapshot(
        val peakGold: Long,
        val maxDiscCities: Int,
        val maxShareCities: Int,
        val maxSeasCount: Int,
        val maxShips: Int,
        val maxRegFleets: Int,
        val maxMates: Int,
        val maxOwnedItems: Int,
        val maxProofs: Int,
        val battlesEntered: Int,
        val battlesSurvived: Int,
        val portsVisited: Int,
        val protagsMask: Int,
        val extDiscCount: Int,
        val extReportGold: Long,
        val canalUnlocked: Boolean,
        val hardModeActive: Boolean
    )

    data class GoldPoint(val label: String, val gold: Long)
    data class LogEntry(val time: String, val text: String)

    companion object {
        val CATEGORY_NAMES = arrayOf("⛵ 항해·탐험", "🗿 대발견물", "💰 교역·부호", "⚔ 해전·함대", "👥 동료·육성", "👑 패자·마스터")
        val PROTAG_NAMES = arrayOf("라파엘", "호드람", "릴", "마리아", "교타로", "웃딘", "티알")

        val ACHIEVEMENTS: List<AchievementDef> = listOf(
            // 0: ⛵ 항해·탐험 (8)
            AchievementDef("voy_first_port", 0, "⚓", "첫 출항의 닻", "항구 입항 1회 이상 기록") { it.portsVisited >= 1 },
            AchievementDef("voy_cities_10", 0, "🗺", "해역의 방랑자", "도시 10곳 이상 발견") { it.maxDiscCities >= 10 },
            AchievementDef("voy_cities_25", 0, "🧭", "대륙 횡단 항해사", "도시 25곳 이상 발견") { it.maxDiscCities >= 25 },
            AchievementDef("voy_cities_50", 0, "🌍", "세계 지도의 완성자", "도시 50곳 이상 발견") { it.maxDiscCities >= 50 },
            AchievementDef("voy_cities_80", 0, "🌟", "전세계 기항 마스터", "도시 80곳 이상 발견") { it.maxDiscCities >= 80 },
            AchievementDef("voy_seas_3", 0, "🌊", "3대양 개척", "3개 이상 해역 항구 발견") { it.maxSeasCount >= 3 },
            AchievementDef("voy_seas_5", 0, "🌊", "5대양의 선구자", "5개 이상 해역 항구 발견") { it.maxSeasCount >= 5 },
            AchievementDef("voy_seas_7", 0, "🌐", "7대양 세계 일주", "전세계 7대 해역 모두 도달") { it.maxSeasCount >= 7 },

            // 1: 🗿 대발견물 (7)
            AchievementDef("disc_1", 1, "🗿", "역사의 첫 페이지", "확장 대발견물 1종 발견") { it.extDiscCount >= 1 },
            AchievementDef("disc_10", 1, "🔎", "해역 박물학자", "확장 대발견물 10종 발견") { it.extDiscCount >= 10 },
            AchievementDef("disc_30", 1, "📚", "왕립 지리학회 회원", "확장 대발견물 30종 발견") { it.extDiscCount >= 30 },
            AchievementDef("disc_60", 1, "🏛", "위대한 탐험가", "확장 대발견물 60종 발견") { it.extDiscCount >= 60 },
            AchievementDef("disc_100", 1, "🌟", "세기의 대발견가", "확장 대발견물 100종 발견") { it.extDiscCount >= 100 },
            AchievementDef("disc_150", 1, "🏆", "전설을 밝힌 자", "확장 대발견물 150종 발견") { it.extDiscCount >= 150 },
            AchievementDef("disc_210", 1, "👑", "세계의 모든 진리", "210종 확장 대발견물 올 컴플리트!") { it.extDiscCount >= 210 },

            // 2: 💰 교역·부호 (7)
            AchievementDef("gold_50k", 2, "💰", "초보 상인의 첫 목돈", "소지금 50,000G 달성") { it.peakGold >= 50_000L },
            AchievementDef("gold_250k", 2, "💰", "이름난 대상인", "소지금 250,000G 달성") { it.peakGold >= 250_000L },
            AchievementDef("gold_1m", 2, "💎", "백만장자 제독", "소지금 1,000,000G 달성") { it.peakGold >= 1_000_000L },
            AchievementDef("gold_5m", 2, "💎", "황금 함대의 주인", "소지금 5,000,000G 달성") { it.peakGold >= 5_000_000L },
            AchievementDef("gold_20m", 2, "🏦", "세계를 움직이는 거상", "소지금 20,000,000G 달성") { it.peakGold >= 20_000_000L },
            AchievementDef("share_10", 2, "🏙", "해상 상회의 확장", "점유율 보유 도시 10곳 달성") { it.maxShareCities >= 10 },
            AchievementDef("share_30", 2, "🏰", "대해양 상업 제국", "점유율 보유 도시 30곳 달성") { it.maxShareCities >= 30 },

            // 3: ⚔ 해전·함대 (7)
            AchievementDef("ship_3", 3, "⛵", "선단의 시작", "본대 함선 3척 이상 편성") { it.maxShips >= 3 },
            AchievementDef("ship_5", 3, "🚢", "완편 5척 기함대", "본대 함선 5척 풀 편성") { it.maxShips >= 5 },
            AchievementDef("reg_1", 3, "🧭", "첫 지방함대 창설", "지방함대 1개 이상 운용") { it.maxRegFleets >= 1 },
            AchievementDef("reg_3", 3, "⚓", "다해역 동시 지휘", "지방함대 3개 이상 운용") { it.maxRegFleets >= 3 },
            AchievementDef("bat_1", 3, "⚔", "첫 포성의 세례", "해전 1회 이상 치르기") { it.battlesEntered >= 1 },
            AchievementDef("bat_win_5", 3, "🛡", "역전의 해군 제독", "해전 5회 이상 생존·승리") { it.battlesSurvived >= 5 },
            AchievementDef("bat_win_20", 3, "🔥", "무적함대의 지휘관", "해전 20회 이상 생존·승리") { it.battlesSurvived >= 20 },

            // 4: 👥 동료·육성 (5)
            AchievementDef("mate_5", 4, "🤝", "든든한 선원단", "동료 항해사 5명 이상 영입") { it.maxMates >= 5 },
            AchievementDef("mate_12", 4, "👥", "드림팀 항해사단", "동료 항해사 12명 이상 영입") { it.maxMates >= 12 },
            AchievementDef("mate_20", 4, "🌟", "전설의 항해사 집결", "동료 항해사 20명 이상 영입") { it.maxMates >= 20 },
            AchievementDef("item_5", 4, "🗡", "보물 사냥꾼", "장비·아이템 5종 이상 보유") { it.maxOwnedItems >= 5 },
            AchievementDef("item_20", 4, "👑", "박물관장급 컬렉터", "장비·아이템 20종 이상 보유") { it.maxOwnedItems >= 20 },

            // 5: 👑 패자·마스터 (6)
            AchievementDef("proof_1", 5, "🏅", "첫 패자의 증표", "패자의 증표 1개 획득") { it.maxProofs >= 1 },
            AchievementDef("proof_4", 5, "🎖", "4대양의 패자", "패자의 증표 4개 획득") { it.maxProofs >= 4 },
            AchievementDef("proof_7", 5, "👑", "7대양의 진정한 패자", "패자의 증표 7개 모두 획득!") { it.maxProofs >= 7 },
            AchievementDef("canal_open", 5, "🏗", "운하의 개척자", "수에즈·파나마 운하 모드 개통") { it.canalUnlocked },
            AchievementDef("hard_mode", 5, "💀", "패자 하드코어 도전자", "리마스터 밸런스/하드코어 모드로 항해") { it.hardModeActive },
            AchievementDef("protags_3", 5, "🎭", "다채로운 항해 서사", "3명 이상의 주인공으로 항해 기록") { Integer.bitCount(it.protagsMask) >= 3 }
        )
    }

    var peakGold: Long = 0L; private set
    var maxDiscCities: Int = 0; private set
    var maxShareCities: Int = 0; private set
    var maxSeasCount: Int = 0; private set
    var maxShips: Int = 0; private set
    var maxRegFleets: Int = 0; private set
    var maxMates: Int = 0; private set
    var maxOwnedItems: Int = 0; private set
    var maxProofs: Int = 0; private set
    var battlesEntered: Int = 0; private set
    var battlesSurvived: Int = 0; private set
    var portsVisited: Int = 0; private set
    var protagsMask: Int = 0; private set

    private val unlockedIds = LinkedHashSet<String>()
    private val goldHistory = ArrayList<GoldPoint>()
    private val chronicleLog = ArrayList<LogEntry>()
    private var lastPortIdLogged: Int = -1
    private var wasInBattle: Boolean = false
    private var lastHistoryMs: Long = 0L

    init {
        load()
    }

    private fun file(): File = File(context.filesDir, "voyage_chronicle_v1.json")

    fun isUnlocked(id: String): Boolean = id in unlockedIds
    fun unlockedCount(): Int = unlockedIds.size
    fun totalAchievements(): Int = ACHIEVEMENTS.size
    fun getGoldHistory(): List<GoldPoint> = goldHistory.toList()
    fun getChronicleLog(): List<LogEntry> = chronicleLog.toList()

    private fun nowStamp(): String =
        SimpleDateFormat("MM/dd HH:mm", Locale.US).format(Date())

    fun addLog(text: String) {
        chronicleLog.add(0, LogEntry(nowStamp(), text))
        while (chronicleLog.size > 60) chronicleLog.removeAt(chronicleLog.size - 1)
    }

    fun load() {
        unlockedIds.clear()
        goldHistory.clear()
        chronicleLog.clear()
        val f = file()
        if (!f.isFile || f.length() <= 0L) return
        try {
            val o = JSONObject(f.readText(Charsets.UTF_8))
            peakGold = o.optLong("peakGold", 0L)
            maxDiscCities = o.optInt("maxDiscCities", 0)
            maxShareCities = o.optInt("maxShareCities", 0)
            maxSeasCount = o.optInt("maxSeasCount", 0)
            maxShips = o.optInt("maxShips", 0)
            maxRegFleets = o.optInt("maxRegFleets", 0)
            maxMates = o.optInt("maxMates", 0)
            maxOwnedItems = o.optInt("maxOwnedItems", 0)
            maxProofs = o.optInt("maxProofs", 0)
            battlesEntered = o.optInt("battlesEntered", 0)
            battlesSurvived = o.optInt("battlesSurvived", 0)
            portsVisited = o.optInt("portsVisited", 0)
            protagsMask = o.optInt("protagsMask", 0)

            o.optJSONArray("unlocked")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val s = arr.optString(i, "")
                    if (s.isNotEmpty()) unlockedIds.add(s)
                }
            }
            o.optJSONArray("goldHistory")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val p = arr.optJSONObject(i) ?: continue
                    goldHistory.add(GoldPoint(p.optString("l", ""), p.optLong("g", 0L)))
                }
            }
            o.optJSONArray("log")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val e = arr.optJSONObject(i) ?: continue
                    chronicleLog.add(LogEntry(e.optString("t", ""), e.optString("m", "")))
                }
            }
        } catch (_: Exception) {}
    }

    fun save() {
        try {
            val o = JSONObject().apply {
                put("peakGold", peakGold)
                put("maxDiscCities", maxDiscCities)
                put("maxShareCities", maxShareCities)
                put("maxSeasCount", maxSeasCount)
                put("maxShips", maxShips)
                put("maxRegFleets", maxRegFleets)
                put("maxMates", maxMates)
                put("maxOwnedItems", maxOwnedItems)
                put("maxProofs", maxProofs)
                put("battlesEntered", battlesEntered)
                put("battlesSurvived", battlesSurvived)
                put("portsVisited", portsVisited)
                put("protagsMask", protagsMask)
                put("unlocked", JSONArray().apply { unlockedIds.forEach { put(it) } })
                put("goldHistory", JSONArray().apply {
                    goldHistory.forEach { put(JSONObject().put("l", it.label).put("g", it.gold)) }
                })
                put("log", JSONArray().apply {
                    chronicleLog.forEach { put(JSONObject().put("t", it.time).put("m", it.text)) }
                })
            }
            file().writeText(o.toString(), Charsets.UTF_8)
        } catch (_: Exception) {}
    }

    /**
     * Polled periodically from MainActivity; updates lifetime records, treasury chart snapshots,
     * and returns any newly unlocked Achievements so MainActivity can toast them!
     */
    fun onStatusUpdate(
        statusObj: JSONObject,
        discoveryEngine: DiscoveryEngine,
        config: RemasterConfig
    ): List<AchievementDef> {
        val scene = statusObj.optString("scene", "")
        if (scene != "port" && scene != "ocean" && scene != "battle") return emptyList()

        var dirty = false
        val gold = statusObj.optLong("gold", 0L)
        val discCities = statusObj.optInt("discCities", 0)
        val shareCities = statusObj.optInt("shareCities", 0)
        val seaMask = statusObj.optInt("seaMask", 0)
        val seasCount = Integer.bitCount(seaMask and 0x7F)
        val ships = statusObj.optInt("shipCount", 0)
        val regFleets = statusObj.optInt("regFleets", 0)
        val mates = statusObj.optInt("mates", 0)
        val ownedItems = statusObj.optInt("ownedItems", 0)
        val proofs = statusObj.optInt("proofs", 0)
        val protagId = statusObj.optInt("protagId", -1)
        val portId = statusObj.optInt("portId", -1)
        val portName = statusObj.optString("portName", "")

        if (gold > peakGold) { peakGold = gold; dirty = true }
        if (discCities > maxDiscCities) { maxDiscCities = discCities; dirty = true }
        if (shareCities > maxShareCities) { maxShareCities = shareCities; dirty = true }
        if (seasCount > maxSeasCount) { maxSeasCount = seasCount; dirty = true }
        if (ships > maxShips) { maxShips = ships; dirty = true }
        if (regFleets > maxRegFleets) { maxRegFleets = regFleets; dirty = true }
        if (mates > maxMates) { maxMates = mates; dirty = true }
        if (ownedItems > maxOwnedItems) { maxOwnedItems = ownedItems; dirty = true }
        if (proofs > maxProofs) { maxProofs = proofs; dirty = true }
        if (protagId in 0..6) {
            val nextMask = protagsMask or (1 shl protagId)
            if (nextMask != protagsMask) {
                protagsMask = nextMask
                addLog("⛵ ${PROTAG_NAMES[protagId]} 항해 개시")
                dirty = true
            }
        }

        // Port visit counter & treasury graph point
        if (scene == "port" && portId >= 0 && portId != lastPortIdLogged) {
            lastPortIdLogged = portId
            portsVisited++
            if (portName.isNotEmpty()) {
                addLog("⚓ $portName 입항 (소지금 ${String.format(Locale.US, "%,d", gold)}G)")
            }
            recordGoldPoint(portName.ifEmpty { "항구" }, gold)
            dirty = true
        } else if (scene == "ocean") {
            lastPortIdLogged = -1
            val now = System.currentTimeMillis()
            if (gold > 0 && now - lastHistoryMs > 120_000L) {
                recordGoldPoint("항해", gold)
                dirty = true
            }
        }

        // Battle enter / survive tracking
        val inBattle = (scene == "battle")
        if (inBattle && !wasInBattle) {
            battlesEntered++
            addLog("⚔ 해전 돌입!")
            dirty = true
        } else if (!inBattle && wasInBattle && (scene == "ocean" || scene == "port")) {
            battlesSurvived++
            addLog("🛡 해전 생환 완료")
            dirty = true
        }
        wasInBattle = inBattle

        val snap = StatsSnapshot(
            peakGold = peakGold,
            maxDiscCities = maxDiscCities,
            maxShareCities = maxShareCities,
            maxSeasCount = maxSeasCount,
            maxShips = maxShips,
            maxRegFleets = maxRegFleets,
            maxMates = maxMates,
            maxOwnedItems = maxOwnedItems,
            maxProofs = maxProofs,
            battlesEntered = battlesEntered,
            battlesSurvived = battlesSurvived,
            portsVisited = portsVisited,
            protagsMask = protagsMask,
            extDiscCount = discoveryEngine.discoveredCount(),
            extReportGold = discoveryEngine.totalGoldEarned,
            canalUnlocked = config.isCanalActive(),
            hardModeActive = config.difficultyMode > 0
        )

        val newlyUnlocked = ArrayList<AchievementDef>()
        if (config.achievementsEnabled) {
            for (ach in ACHIEVEMENTS) {
                if (ach.id !in unlockedIds && ach.check(snap)) {
                    unlockedIds.add(ach.id)
                    newlyUnlocked.add(ach)
                    addLog("🏆 도전과제 달성: ${ach.title}")
                    dirty = true
                }
            }
        }

        if (dirty) save()
        return newlyUnlocked
    }

    private fun recordGoldPoint(label: String, gold: Long) {
        lastHistoryMs = System.currentTimeMillis()
        if (goldHistory.isNotEmpty() && goldHistory.last().gold == gold && goldHistory.last().label == label) return
        goldHistory.add(GoldPoint(label.take(4), gold))
        while (goldHistory.size > 24) goldHistory.removeAt(0)
    }
}
