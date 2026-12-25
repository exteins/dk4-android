package com.exteins.dk4

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Curated 7-Sea Discovery, Ruin, Hidden Treasure/Item & Supply Village Atlas for DH4PK.
 * Combined with live player fleet coordinates (lat10/lon10 from nativeGetGameStatusJson)
 * to power both the Sailing Proximity Radar HUD and the Discovery Atlas tab.
 */
object DiscoveryAtlas {

    data class Entry(
        val name: String,
        val seaArea: Int, // 0=북해, 1=지중해, 2=아프리카, 3=인도양, 4=동남아, 5=동아시아, 6=신대륙
        val lat: Int,     // +N, -S
        val lon: Int,     // +E, -W
        val kind: String, // "보물/장비", "발견물", "보급항"
        val hint: String
    )

    data class NearbyHit(
        val entry: Entry,
        val distDeg: Double,
        val compass: String
    )

    val ENTRIES: List<Entry> = listOf(
        // === 0. 북해 (North Sea) ===
        Entry("스톤헨지", 0, 51, -2, "발견물", "런던 서쪽 해안 인근 거석 유적"),
        Entry("네스호의 괴물", 0, 57, -5, "발견물", "에든버러 북서쪽 스코틀랜드 해안"),
        Entry("로렐라이의 암초", 0, 51, 5, "발견물", "암스테르담 남쪽 라인강 하구 인근"),
        Entry("바이킹의 성지", 0, 60, 10, "발견물", "오슬로 남쪽 피오르드 해안"),
        Entry("오로라", 0, 68, 16, "발견물", "북해 최북단 노르웨이 북부 해상"),
        Entry("성검 에스칼리버", 0, 56, -6, "보물/장비", "브리튼 북서 해안 탐색 (무기·최상급 검)"),
        Entry("로엔그린의 사벨", 0, 54, 15, "보물/장비", "뤼베크 동쪽 발트해 연안 탐색"),
        Entry("고대의 십자가", 0, 58, 16, "보물/장비", "스톡홀름 남쪽 스웨덴 해안"),
        Entry("마법의 장갑", 0, 59, 25, "보물/장비", "리가 북동쪽 핀란드만 인근"),
        Entry("보급항 레이캬비크", 0, 64, -21, "보급항", "아이슬란드 보급 거점"),
        Entry("보급항 나르비크", 0, 68, 17, "보급항", "북극항로 입구 보급항"),
        Entry("보급항 딕슨", 0, 73, 80, "보급항", "시베리아 북극해 보급항"),

        // === 1. 지중해 (Mediterranean) ===
        Entry("기자 피라미드", 1, 30, 31, "발견물", "알렉산드리아 남동쪽 나일강 유역"),
        Entry("파르테논 신전", 1, 38, 23, "발견물", "아테네 인근 아티카 반도"),
        Entry("콜로세움", 1, 41, 12, "발견물", "제노바·나폴리 사이 로마 해안"),
        Entry("폼페이 유적", 1, 40, 14, "발견물", "나폴리 남쪽 베수비오 화산 인근"),
        Entry("크노소스 궁전", 1, 35, 25, "발견물", "크레타 섬 (아테네 남쪽)"),
        Entry("알함브라 궁전", 1, 36, -4, "발견물", "세빌리아 동쪽 그라나다 해안"),
        Entry("베르사유/몽생미셸", 1, 48, -1, "발견물", "낭트 북쪽 프랑스 북서 해안"),
        Entry("성기사의 갑옷", 1, 35, 14, "보물/장비", "시칠리아 남쪽 몰타섬 인근 (최상급 방어구)"),
        Entry("여신 아테나의 방패", 1, 36, 25, "보물/장비", "에게해 산토리니 인근 해역"),
        Entry("미노타우로스의 도끼", 1, 35, 24, "보물/장비", "크레타 섬 서부 해안 탐색"),
        Entry("살라딘의 은갑옷", 1, 32, 34, "보물/장비", "베이루트 남쪽 지중해 동단 해안"),
        Entry("다마스쿠스 검", 1, 34, 35, "보물/장비", "베이루트·키프로스 인근 해역"),
        Entry("보급항 마데이라", 1, 32, -16, "보급항", "리스본 남서쪽 대서양 전진기지"),
        Entry("보급항 카나리아", 1, 28, -15, "보급항", "아프리카 항로 중간 보급항"),

        // === 2. 아프리카 (Africa) ===
        Entry("희망봉", 2, -34, 18, "발견물", "케이프타운 바로 남쪽 최남단 곶"),
        Entry("빅토리아 폭포", 2, -18, 25, "발견물", "소팔라 서쪽 내륙 방향 해안"),
        Entry("킬리만자로", 2, -3, 38, "발견물", "몸바사·말린디 인근 내륙 산맥"),
        Entry("마다가스카르 여우원숭이", 2, -18, 46, "발견물", "마다가스카르 서부 해안"),
        Entry("코엘라칸스", 2, -12, 44, "발견물", "모잠비크 해협 코모로 제도"),
        Entry("바오밥 나무", 2, 14, -17, "발견물", "베르데 곶 인근 서아프리카 해안"),
        Entry("사자왕의 검", 2, -26, 32, "보물/장비", "소팔라 남쪽 동아프리카 해안"),
        Entry("황금의 가면", 2, 5, -2, "보물/장비", "산조르제 인근 황금해안 탐색"),
        Entry("전사의 방패", 2, -33, 27, "보물/장비", "케이프타운 동쪽 해안 탐색"),
        Entry("보급항 세인트헬레나", 2, -15, -5, "보급항", "남대서양 한가운데 보급 거점"),
        Entry("보급항 모리셔스", 2, -20, 57, "보급항", "인도양 횡단 직전 보급항"),

        // === 3. 인도양 (Indian Ocean) ===
        Entry("타지마할", 3, 21, 72, "발견물", "디우·고아 북쪽 인도 서해안"),
        Entry("아잔타 석굴", 3, 19, 73, "발견물", "고아 북쪽 뭄바이 인근 해안"),
        Entry("페트라 유적", 3, 28, 35, "발견물", "홍해 최북단 아카바만 인근"),
        Entry("바빌론의 공중정원", 3, 30, 48, "발견물", "바스라 인근 페르시아만 북단"),
        Entry("스리랑카 대불", 3, 7, 80, "발견물", "세이론(실론) 섬 남부 해안"),
        Entry("페르시아의 융단/보검", 3, 26, 56, "보물/장비", "호르무즈 해협 입구 탐색"),
        Entry("신성한 향로", 3, 15, 74, "보물/장비", "고아 남쪽 캘리컷 인근 해안"),
        Entry("샤 자한의 갑옷", 3, 22, 88, "보물/장비", "캘커타 남쪽 벵골만 입구"),
        Entry("보급항 소코트라", 3, 12, 54, "보급항", "아덴 동쪽 홍해 입구 보급항"),
        Entry("보급항 디에고가르시아", 3, -7, 72, "보급항", "인도양 중앙 보급 거점"),

        // === 4. 동남아 (Southeast Asia) ===
        Entry("앙코르 와트", 4, 11, 104, "발견물", "기아딘 서쪽 캄보디아 해안"),
        Entry("보로부두르", 4, -7, 110, "발견물", "바타비아·수라바야 사이 자바섬"),
        Entry("코모도 드래곤", 4, -8, 119, "발견물", "수라바야 동쪽 소순다 열도"),
        Entry("극락조", 4, -4, 134, "발견물", "암보이나 동쪽 뉴기니 서해안"),
        Entry("오랑우탄", 4, 1, 110, "발견물", "보르네오 섬 서부 해안"),
        Entry("크리스 단검", 4, -6, 106, "보물/장비", "바타비아 인근 자바 해안 탐색"),
        Entry("라플레시아/약초", 4, 2, 101, "보물/장비", "말라카 해협 수마트라 측 해안"),
        Entry("태양의 장신구", 4, 14, 121, "보물/장비", "마닐라 인근 루손 섬 해안"),
        Entry("에어즈록(울룰루)", 4, -25, 131, "발견물", "호주 서북~남부 항해 탐색"),
        Entry("보급항 괌", 4, 13, 144, "보급항", "태평양 횡단 중간 보급항"),
        Entry("보급항 멜버른/시드니", 4, -33, 151, "보급항", "호주 남동부 보급항"),

        // === 5. 동아시아 (East Asia) ===
        Entry("만리장성", 5, 39, 119, "발견물", "천진 동쪽 발해만 연안"),
        Entry("자금성", 5, 39, 117, "발견물", "천진 내륙 방향 북경 인근"),
        Entry("후지산", 5, 35, 138, "발견물", "오사카 동쪽 시즈오카 해안"),
        Entry("석굴암/경주", 5, 35, 129, "발견물", "한양 남동쪽 한반도 남해안"),
        Entry("금각사", 5, 34, 135, "발견물", "오사카 인근 간사이 해안"),
        Entry("요도 무라마사", 5, 34, 136, "보물/장비", "오사카 동남쪽 이세만 인근 (최강급 검)"),
        Entry("손자병법서", 5, 37, 121, "보물/장비", "산둥반도 해안 탐색 (전투/전략 아이템)"),
        Entry("충무공의 검/갑옷", 5, 34, 127, "보물/장비", "한양 남쪽 다도해 연안 탐색"),
        Entry("대만의 비취", 5, 24, 121, "보물/장비", "취안저우 동쪽 대만 해안"),
        Entry("보급항 에조(홋카이도)", 5, 43, 141, "보급항", "일본 북단 북태평양 보급항"),
        Entry("보급항 코르프", 5, 60, 165, "보급항", "캄차카 반도 북동 보급항"),

        // === 6. 신대륙 (New World) ===
        Entry("테노치티틀란/치첸이트사", 6, 20, -88, "발견물", "메리다 인근 유카탄 반도"),
        Entry("마추픽추", 6, -12, -77, "발견물", "파나마 남쪽 남미 서해안"),
        Entry("이구아수 폭포", 6, -25, -48, "발견물", "리오데자네이로 남쪽 브라질 해안"),
        Entry("엘도라도 황금향", 6, 10, -66, "발견물", "카라카스·마라카이보 인근"),
        Entry("갈라파고스 거북", 6, 0, -90, "발견물", "파나마 남서쪽 적도 해상"),
        Entry("이스터섬 모아이", 6, -27, -109, "발견물", "남태평양 외딴 섬"),
        Entry("태양신의 칼/갑옷", 6, 19, -96, "보물/장비", "베라크루스 남쪽 해안 탐색"),
        Entry("카리브 해적의 보물", 6, 18, -77, "보물/장비", "자메이카(하바나 남쪽) 해역 탐색"),
        Entry("아마존의 비보", 6, 0, -50, "보물/장비", "카옌 남동쪽 아마존강 하구"),
        Entry("보급항 타히티", 6, -17, -149, "보급항", "남태평양 중앙 보급 거점"),
        Entry("보급항 하와이", 6, 21, -157, "보급항", "북태평양 중앙 보급 거점"),
        Entry("보급항 노움(알래스카)", 6, 64, -165, "보급항", "베링 해협 보급항")
    )

    fun formatCoord(latDeg: Double, lonDeg: Double): String {
        val latR = latDeg.roundToInt()
        val lonR = lonDeg.roundToInt()
        val ns = if (latR >= 0) "N${abs(latR)}" else "S${abs(latR)}"
        val ew = if (lonR >= 0) "E${abs(lonR)}" else "W${abs(lonR)}"
        return "$ns $ew"
    }

    fun formatCoordInt(lat: Int, lon: Int): String {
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

    private fun compassName(dLat: Double, dLon: Double): String {
        if (hypot(dLat, dLon) < 0.7) return "바로 근처"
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

    /** Finds the closest discovery/treasure within [maxDeg] degrees of player's (latDeg, lonDeg). */
    fun findNearest(latDeg: Double, lonDeg: Double, maxDeg: Double = 7.0): NearbyHit? {
        var best: Entry? = null
        var bestDist = Double.MAX_VALUE
        var bestDlat = 0.0
        var bestDlon = 0.0
        for (e in ENTRIES) {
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
        return NearbyHit(b, bestDist, compassName(bestDlat, bestDlon))
    }

    /** Lists all entries (optionally filtered by seaArea 0..6) sorted by distance from player. */
    fun sortedByDistance(latDeg: Double, lonDeg: Double, seaAreaFilter: Int = -1): List<NearbyHit> {
        return ENTRIES
            .filter { seaAreaFilter < 0 || it.seaArea == seaAreaFilter }
            .map { e ->
                val dLat = e.lat - latDeg
                val dLon = deltaLon(lonDeg, e.lon.toDouble())
                NearbyHit(e, hypot(dLat, dLon), compassName(dLat, dLon))
            }
            .sortedBy { it.distDeg }
    }
}
