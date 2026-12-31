package com.exteins.dk4

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * DH2/DH3-homage 210+ Extended Discovery, Rumor Notebook & Port Report Engine.
 * - Reads extended_discoveries.tsv (supports live HotPatch overrides!).
 * - Persists unlocked rumors, discovered entries, reported entries & earned gold per protagonist
 *   in filesDir/discovery_progress_v1.json (100% non-invasive; never breaks original saves!).
 * - Integrates with real ocean Search clicks, live coordinates, officer observation stat (Intel+Luck),
 *   port entry rumor unlocking, and live RAM gold rewards via NativeBridge.nativeGrantDiscoveryGold().
 */
class DiscoveryEngine(private val context: Context) {

    companion object {
        val CATEGORY_NAMES = arrayOf("유적·건축", "자연·지형", "동식물", "난파선·보물", "전설·미스터리")
        val CATEGORY_ICONS = arrayOf("🏛", "🌋", "🦁", "⚓", "🐉")

        fun rewardGoldForStars(stars: Int): Int = when (stars) {
            1 -> 5_000
            2 -> 12_000
            3 -> 28_000
            4 -> 65_000
            else -> 150_000
        }

        fun starsText(stars: Int): String = "★".repeat(stars.coerceIn(1, 5))

        fun rankTitleForCount(count: Int): String = when {
            count >= 210 -> "👑 세계의 진리를 밝힌 자"
            count >= 150 -> "🌟 전설의 대발견가"
            count >= 100 -> "🧭 7대양의 개척자"
            count >= 60 -> "📚 대항해 박물학자"
            count >= 30 -> "🗺 왕립 지리학자"
            count >= 10 -> "⛵ 해역 탐험가"
            else -> "⚓ 견습 항해사"
        }

        fun formatCoord(lat: Int, lon: Int): String {
            val ns = if (lat >= 0) "N${abs(lat)}" else "S${abs(lat)}"
            val ew = if (lon >= 0) "E${abs(lon)}" else "W${abs(lon)}"
            return "$ns $ew"
        }

        private fun deltaLon(fromLon: Double, toLon: Double): Double {
            var d = (toLon - fromLon) % 360.0
            if (d > 180.0) d -= 360.0
            if (d < -180.0) d += 360.0
            return d
        }

        fun compassName(dLat: Double, dLon: Double): String {
            if (hypot(dLat, dLon) < 0.8) return "바로 근처"
            val deg = (Math.toDegrees(atan2(dLon, dLat)) + 360.0) % 360.0
            return when {
                deg < 22.5 || deg >= 337.5 -> "북"
                deg < 67.5 -> "북동"
                deg < 112.5 -> "동"
                deg < 157.5 -> "남동"
                deg < 202.5 -> "남"
                deg < 247.5 -> "남서"
                deg < 292.5 -> "서"
                else -> "북서"
            }
        }
    }

    data class Discovery(
        val id: Int,
        val name: String,
        val seaArea: Int,   // 0..6
        val category: Int,  // 0..4
        val stars: Int,     // 1..5
        val lat: Int,
        val lon: Int,
        val minObs: Int,    // 0 = anyone, 110..150 = high officer Intel+Luck
        val rumor: String,
        val lore: String
    ) {
        val rewardGold: Int get() = rewardGoldForStars(stars)
        val catIcon: String get() = CATEGORY_ICONS.getOrElse(category) { "🗿" }
        val catName: String get() = CATEGORY_NAMES.getOrElse(category) { "발견물" }
        val seaName: String get() = Dh4GuideData.SEA_AREA_NAMES.getOrElse(seaArea) { "해역" }
    }

    data class ProximityHit(
        val discovery: Discovery,
        val distDeg: Double,
        val compass: String,
        val inSearchRange: Boolean,
        val hasRumor: Boolean
    )

    sealed class SearchOutcome {
        data class Discovered(val discovery: Discovery, val totalCount: Int) : SearchOutcome()
        data class NeedsHigherObs(val discovery: Discovery, val curObs: Int) : SearchOutcome()
        data class WarmHint(val compass: String, val distDeg: Double, val hasRumor: Boolean) : SearchOutcome()
        object NothingNearby : SearchOutcome()
    }

    data class ReportResult(
        val count: Int,
        val goldEarned: Int,
        val rankTitle: String
    )

    private val entries = ArrayList<Discovery>()
    private val byId = HashMap<Int, Discovery>()

    // Global explorer journal persisted across sessions (shared progress or per-save safe)
    private val rumorIds = LinkedHashSet<Int>()
    private val discoveredIds = LinkedHashSet<Int>()
    private val reportedIds = LinkedHashSet<Int>()
    private val visitedPortRumorKeys = HashSet<String>()
    var totalGoldEarned: Long = 0L
        private set

    init {
        loadDatabase()
        loadProgress()
    }

    fun allEntries(): List<Discovery> = entries
    fun totalCount(): Int = entries.size
    fun discoveredCount(): Int = discoveredIds.size
    fun unreportedCount(): Int = discoveredIds.count { it !in reportedIds }
    fun rumorCount(): Int = rumorIds.size
    fun isDiscovered(id: Int): Boolean = id in discoveredIds
    fun isReported(id: Int): Boolean = id in reportedIds
    fun hasRumor(id: Int): Boolean = id in rumorIds
    fun currentRankTitle(): String = rankTitleForCount(discoveredIds.size)

    fun unreportedGoldTotal(): Int = discoveredIds
        .filter { it !in reportedIds }
        .sumOf { byId[it]?.rewardGold ?: 0 }

    /** Officer Intel+Luck scales the active ocean Search discovery radius (2.6° .. 4.4°). */
    fun detectionRadiusDeg(obsStat: Int): Double {
        val bonus = ((obsStat - 100).coerceIn(0, 140) / 140.0) * 1.8
        return 2.6 + bonus
    }

    fun loadDatabase() {
        entries.clear()
        byId.clear()
        val raw = readAssetOrHotpatch("extended_discoveries.tsv") ?: return
        for (line in raw.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
            val cols = trimmed.split('\t')
            if (cols.size < 10) continue
            val id = cols[0].toIntOrNull() ?: continue
            val d = Discovery(
                id = id,
                name = cols[1].trim(),
                seaArea = (cols[2].toIntOrNull() ?: 0).coerceIn(0, 6),
                category = (cols[3].toIntOrNull() ?: 0).coerceIn(0, 4),
                stars = (cols[4].toIntOrNull() ?: 2).coerceIn(1, 5),
                lat = cols[5].toIntOrNull() ?: 0,
                lon = cols[6].toIntOrNull() ?: 0,
                minObs = cols[7].toIntOrNull() ?: 0,
                rumor = cols[8].trim(),
                lore = cols[9].trim()
            )
            entries.add(d)
            byId[id] = d
        }
    }

    private fun readAssetOrHotpatch(relPath: String): String? {
        val patched = File(File(context.filesDir, "hotpatch/active"), relPath)
        if (patched.isFile && patched.length() > 0L) {
            try { return patched.readText(Charsets.UTF_8) } catch (_: Exception) {}
        }
        return try {
            context.assets.open("hotpatch/$relPath").bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (_: Exception) {
            null
        }
    }

    private fun progressFile(): File = File(context.filesDir, "discovery_progress_v1.json")

    fun loadProgress() {
        rumorIds.clear()
        discoveredIds.clear()
        reportedIds.clear()
        visitedPortRumorKeys.clear()
        totalGoldEarned = 0L

        val f = progressFile()
        if (!f.isFile || f.length() <= 0L) return
        try {
            val obj = JSONObject(f.readText(Charsets.UTF_8))
            totalGoldEarned = obj.optLong("totalGoldEarned", 0L)
            obj.optJSONArray("rumors")?.let { arr ->
                for (i in 0 until arr.length()) rumorIds.add(arr.optInt(i))
            }
            obj.optJSONArray("discovered")?.let { arr ->
                for (i in 0 until arr.length()) discoveredIds.add(arr.optInt(i))
            }
            obj.optJSONArray("reported")?.let { arr ->
                for (i in 0 until arr.length()) reportedIds.add(arr.optInt(i))
            }
            obj.optJSONArray("visitedPorts")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val s = arr.optString(i, "")
                    if (s.isNotEmpty()) visitedPortRumorKeys.add(s)
                }
            }
        } catch (_: Exception) {}
    }

    private fun saveProgress() {
        try {
            val obj = JSONObject().apply {
                put("totalGoldEarned", totalGoldEarned)
                put("rumors", JSONArray().apply { rumorIds.forEach { put(it) } })
                put("discovered", JSONArray().apply { discoveredIds.forEach { put(it) } })
                put("reported", JSONArray().apply { reportedIds.forEach { put(it) } })
                put("visitedPorts", JSONArray().apply { visitedPortRumorKeys.forEach { put(it) } })
            }
            progressFile().writeText(obj.toString(), Charsets.UTF_8)
        } catch (_: Exception) {}
    }

    /**
     * Called when docking at a port: unlocks up to 2 fresh DH3-style library/tavern rumors
     * in that sea area (first time visiting this port, or manually via "주점 소문 듣기").
     */
    fun collectPortRumors(portId: Int, seaArea: Int, manualRequest: Boolean = false): List<Discovery> {
        if (seaArea !in 0..6) return emptyList()
        val key = "p_${portId}_s_$seaArea"
        if (!manualRequest && key in visitedPortRumorKeys) return emptyList()
        visitedPortRumorKeys.add(key)

        val candidates = entries.filter {
            it.seaArea == seaArea && it.id !in rumorIds && it.id !in discoveredIds
        }
        if (candidates.isEmpty()) {
            saveProgress()
            return emptyList()
        }

        // Prioritize lower-star rumors first so beginners get approachable clues, then legends
        val picked = candidates
            .sortedWith(compareBy<Discovery> { it.stars }.thenBy { it.id })
            .take(if (manualRequest) 3 else 2)
        for (d in picked) rumorIds.add(d.id)
        saveProgress()
        return picked
    }

    /** Finds the nearest UNDISCOVERED extended discovery within [maxDeg]. */
    fun findNearestUndiscovered(latDeg: Double, lonDeg: Double, obsStat: Int, maxDeg: Double = 7.5): ProximityHit? {
        val searchRadius = detectionRadiusDeg(obsStat)
        var best: Discovery? = null
        var bestDist = Double.MAX_VALUE
        var bestDlat = 0.0
        var bestDlon = 0.0
        for (e in entries) {
            if (e.id in discoveredIds) continue
            val dLat = e.lat - latDeg
            val dLon = deltaLon(lonDeg, e.lon.toDouble())
            val dist = hypot(dLat, dLon)
            if (dist < bestDist) {
                bestDist = dist
                best = e
                bestDlat = dLat
                bestDlon = dLon
            }
        }
        val b = best ?: return null
        if (bestDist > maxDeg) return null
        return ProximityHit(
            discovery = b,
            distDeg = bestDist,
            compass = compassName(bestDlat, bestDlon),
            inSearchRange = bestDist <= searchRadius,
            hasRumor = b.id in rumorIds
        )
    }

    /**
     * Triggered when the player executes ocean `탐색` (or taps the Discovery Search button).
     */
    fun trySearchAt(latDeg: Double, lonDeg: Double, obsStat: Int): SearchOutcome {
        val hit = findNearestUndiscovered(latDeg, lonDeg, obsStat, maxDeg = 8.0)
            ?: return SearchOutcome.NothingNearby

        if (!hit.inSearchRange) {
            return SearchOutcome.WarmHint(hit.compass, hit.distDeg, hit.hasRumor)
        }

        val d = hit.discovery
        // For rare 4-5 star legends, check officer Intel+Luck (soft bypass if player is directly on top <= 1.2°!)
        if (d.minObs > 0 && obsStat < d.minObs && hit.distDeg > 1.2) {
            return SearchOutcome.NeedsHigherObs(d, obsStat)
        }

        discoveredIds.add(d.id)
        rumorIds.add(d.id)
        saveProgress()
        return SearchOutcome.Discovered(d, discoveredIds.size)
    }

    /**
     * Reports all unreported discoveries at a port Guild/Scholar and grants real in-game gold!
     */
    fun reportAllPending(): ReportResult {
        val pending = discoveredIds.filter { it !in reportedIds }
        if (pending.isEmpty()) {
            return ReportResult(0, 0, currentRankTitle())
        }
        val gold = pending.sumOf { byId[it]?.rewardGold ?: 0 }
        val granted = NativeBridge.nativeGrantDiscoveryGold(gold)
        if (!granted) {
            return ReportResult(0, 0, currentRankTitle())
        }
        reportedIds.addAll(pending)
        totalGoldEarned += gold.toLong()
        saveProgress()
        return ReportResult(pending.size, gold, currentRankTitle())
    }

    fun resetProgress() {
        rumorIds.clear()
        discoveredIds.clear()
        reportedIds.clear()
        visitedPortRumorKeys.clear()
        totalGoldEarned = 0L
        saveProgress()
    }
}
