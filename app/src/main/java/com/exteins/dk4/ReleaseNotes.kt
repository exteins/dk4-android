package com.exteins.dk4

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * In-app version-by-version Release Notes viewer accessible from ⚙ 메뉴 → 패치노트.
 */
object ReleaseNotes {

    data class VersionEntry(
        val version: String,
        val date: String,
        val title: String,
        val items: List<String>
    )

    val HISTORY: List<VersionEntry> = listOf(
        VersionEntry(
            version = "v2.0.0",
            date = "2026-12-31",
            title = "리마스터 Phase 4 완결판 — 운하·밸런스·올스타·HD/OST 팩·40종 도전과제·항해일지·샌드박스 + 전 다이얼로그 스크롤 수정",
            items = listOf(
                "전 다이얼로그 가로 화면 스크롤 잘림 완전 수정: [🎛 리마스터 설정], [⚔ 전략 본부], [🗿 대발견물 도감], [🌍 세계 현황], [동료/공략], [🏆 일지·모드] 모두 단일 외부 스크롤로 개편해 모바일 가로 화면에서도 맨 아래 항목까지 막힘없이 스크롤됩니다",
                "수에즈·파나마 운하 확장 모드 (개별 ON/OFF): 원본 World_Canal.dat를 VFS 우회로 자동 인식해 [OFF(원작) / 즉시 개통 / 조건부 50만G 개통] 3단계로 선택 가능",
                "난이도 & AI 밸런스 프리셋 (개별 설정): [클래식(원작) / 리마스터 밸런스 / 패자 하드코어] 지원 — 중후반 라이벌 세력 자금 및 비전투 함선 내구도를 보정해 끝까지 긴장감 있는 패권 경쟁 유지",
                "원작 고질적 불편 룰 개선 (개별 ON/OFF): [선수상 자유 탈착·회수]로 기존 선수상을 버리지 않고 보관함으로 안전 회수 가능, [올스타 동료 모드]로 타 주인공 전용 동료까지 원하는 시점에 영입 가능",
                "외부 HD 그래픽 · 커스텀 OST 리소스 팩 (개별 ON/OFF): [🏆 일지·모드 → ⚓ 모드·개선]에서 유저가 준비한 ZIP 팩을 선택하면 VFS 오버라이드(초상화/이벤트CG/배경) 및 커스텀 BGM(Track01~35 .mp3/.ogg/.wav)을 즉시 적용",
                "40종 도전과제 트로피 진열장 & 항해 일지 (⚙ 메뉴 → 🏆 일지·모드): 탐험·교역·함대·대발견·패권·전설 6개 카테고리 40종 도전과제 실시간 달성 알림, 실시간 소지금 성장 그래프(Canvas 차트), 7인 주인공별 최고 기록 및 항해 연대기 자동 기록",
                "신대항해 커스텀 스타트 샌드박스 (개별 ON/OFF): 시작 자금 지원(+10만G/+50만G), 전 함선 즉시 수리·피로 0, 전 항해사 능력치 +15 훈련 부스트 등 2회차 자유 플레이 도구 제공",
                "실행 모드 선택 런처에 [⚔ 패자 확장 모드] 프리셋 카드 추가, 세이브 백업 ZIP에 도전과제·항해일지 자동 포함, 게임패드 키매핑(일지·모드) 지원"
            )
        ),
        VersionEntry(
            version = "v1.2.0",
            date = "2026-12-31",
            title = "리마스터 Phase 3 — 전략 본부(황금 항로 · 지방함대 관제 · 항해사 A/B · 장비 도감) & 전술 해전 HUD",
            items = listOf(
                "황금 교역 항로 플래너 (⚙ 메뉴 → ⚔ 전략 본부 → 💰 황금항로): 발견된 도시의 실시간 시세·유행(🔥)·거리를 계산해 [현재 항구 출발 최고 수익 TOP 6]와 [전세계 발견 도시 황금 왕복 항로 TOP 8]을 추천하며, 버튼 한 번으로 자동항해 즉시 출항 가능",
                "본대 & 지방함대 통합 관제실 (⚓ 함대관제): 본대와 최대 6개 지방함대의 위치/목적지, 함선별 내구도·선원·식량/물·피로도·적재 교역품을 한 화면에서 실시간 모니터링",
                "전술 해전 오버레이 HUD (개별 ON/OFF): 포격전·백병전·일기토 돌입 시 화면 상단에 아군 함대 vs 교전 적 함대의 함선별 실시간 내구도(🟢/🟡/🔴)와 총 선원 수를 깔끔하게 비교 표시",
                "항해사 A/B 경험치 시각화 & 원터치 선실 배치 추천 (👥 항해사): 숨겨진 A계열(체·민·매) vs B계열(정·지·운) 경험치 비율을 게이지로 표시하고, [⛵ 항속 / ⚔ 전투 / 💰 교역 / ⚖ A/B 균형 육성] 4가지 모드의 최적 선실 배치를 자동 추천",
                "208종 장비 통합 도감·비교 관리자 (🗡 장비도감): 무기·방어구·장비품·선수상의 실제 숨겨진 보너스 수치(검투/방어/조타/망대/측량/포격/회계 등), 장착 항해사, 판매 길드 도시 및 숨겨진 보물 위치를 한눈에 비교",
                "모든 Phase 3 기능은 [🎛 리마스터 설정 → 편의·계기판]에서 개별 ON/OFF 가능하며 게임패드 키매핑(전략 본부)도 지원"
            )
        ),
        VersionEntry(
            version = "v1.1.0",
            date = "2026-12-31",
            title = "리마스터 Phase 2 — 대항해시대 2·3 오마주 210종 확장 대발견물 · 주점 소문 · 항구 보고 보상",
            items = listOf(
                "7대양 × 30종 = 총 210종 확장 대발견물 DB 탑재 (북해·지중해·아프리카·인도양·동남아·동아시아·신대륙): 🏛 유적·건축 / 🌋 자연·지형 / 🦁 동식물 / ⚓ 난파선·보물 / 🐉 전설·미스터리 5대 분류와 1~5성 난이도, 역사·고증 해설 수록",
                "주점·도서관 소문 수집 시스템: 각 해역 항구에 입항하거나 [⚙ 메뉴 → 대발견물 → 🍺 주점 소문 듣기]를 누르면 해당 해역의 대발견물 소문이 수첩에 기록됩니다",
                "실제 해상 [탐색] 연동 & 관찰력 반영: 항해 중 미발견 대발견물 근처에 접근하면 상단 레이더에 황금색 [✨ 탐색!] 반응이 뜨고, 해상 탐색 시 발견 축하 카드 팝업이 열립니다 (함대 항해사의 지력+운에 따라 탐색 반경 2.6°~4.4° 확장, 희귀 전설은 높은 관찰력 또는 근접 탐색 필요)",
                "항구 길드·학자 일괄 보고 & 실제 게임 소지금 보상: 발견 후 아무 항구에 입항해 도감에서 [📜 길드 일괄 보고]를 누르면 등급별 보상(★1 5,000G ~ ★5 150,000G)이 실제 게임 자금으로 즉시 지급되며 7단계 탐험가 칭호가 승급됩니다",
                "100% 비침습 & 개별 ON/OFF: [🎛 리마스터 설정 → 편의·계기판]에서 '확장 대발견물(210종)'과 '좌표 스포일러 표시(OFF 시 소문 추리)'를 각각 켜고 끌 수 있으며, 원본 세이브 파일과 완전히 호환되고 ZIP 백업에도 자동 포함됩니다"
            )
        ),
        VersionEntry(
            version = "v1.0.0",
            date = "2026-12-31",
            title = "리마스터 Phase 1 — 실행 모드 선택 · 통합 리마스터 설정 센터 · GPU 셰이더 · 환경음 · 라이브 계기판",
            items = listOf(
                "실행 모드 선택 런처 추가: 앱 시작 시 [✨ 리마스터 모드] vs [🏛 원본 + 편의성 모드] 중 선택 가능 (매번 묻기 ON/OFF 지원)",
                "통합 [🎛 리마스터 설정 센터] 신설 (⚙ 메뉴 최상단): 모든 그래픽·사운드·편의·계기판·화면 기능을 3개 탭에서 개별 ON/OFF 및 원터치 프리셋(리마스터 / 원본+편의 / 순정 All OFF)으로 전환",
                "OpenGL ES GPU 업스케일링 셰이더 엔진 탑재: [원작 도트(Nearest)] · [부드러운 보간] · [선명 업스케일(CAS Sharp)] · [수채화 보존 HD(Smart Edge)] 4종 셰이더 실시간 전환",
                "항해 색감 보정 & 동적 분위기 톤: 바다 청량감/수채화 명료도 보정 및 항구 따뜻한 빛·해전 긴장 비네팅 효과 (개별 ON/OFF)",
                "동적 환경음(Ambient Soundscape) & BGM 크로스페이드: 해상 파도·항구 갈매기·해전 바람/포성 스테레오 환경음(APK 용량 증가 0KB)과 부드러운 BGM 페이드 전환 추가",
                "좌측 여백 라이브 항해 계기판(Side-Cockpit HUD): 가로 모드 좌측 검은 여백에 현재 항구/좌표·소지금·풍향·식량/물·피로도·유행 도시 수를 실시간 표시 (개별 ON/OFF)"
            )
        ),
        VersionEntry(
            version = "v0.9.0",
            date = "2026-12-25",
            title = "올인원 대항해 리마스터 — 세계 현황 · 발견물 레이더 · 해전/교역 원터치 · 세로 한손 모드",
            items = listOf(
                "실시간 유행(🔥) 시세 & 세계 현황 대시보드 (⚙ 메뉴 → 세계현황): 전세계 97개 도시의 유행품·고시세 카테고리, 내 도시/미계약(빈) 점유율 필터·검색·원터치 자동항해 출항, 전체 세력 순위와 자금을 한눈에 확인",
                "교역소 원터치 일괄매각/최대매입 추가: 교역소 우측 단축 바에 [💰 일괄매각] · [📦 최대매입] 버튼 추가 및 시세 배너에 유행 도시 🔥 표시·1.5배 추정가 반영",
                "7대 해역 발견물·보물 근접 레이더 & 도감: 항해 중 실시간 위도/경도로 7° 이내 발견물·숨겨진 보물·보급항 방향과 거리를 상단 HUD에 표시하고, [동료/공략 → 🧭 발견물] 탭에서 가까운 순으로 검색 가능",
                "고배속 항해 안전 가드: 식량/물 5일 이하, 피로도 80 이상, 또는 해전 돌입 시 상단 경고 HUD 표시 + 자동으로 1x 감속 (화면/패드 설정에서 ON/OFF)",
                "항구 편의 2×3 확장: 기존 선원 모집·상업 투자·군사 투자에 더해 [🛏 여관 휴식] · [🔧 선박 수리] 즉시 EIP 훅 팝업 추가",
                "해전(포격전·백병전·일기토) 자동 인식 & 전용 단축 바: 해전 진입 시 자동 1x 감속 및 우측 여백에 전투 확인/1x/취소 단축 바 표시",
                "항구 입항 자동저장 3슬롯 순환 링: 항구에 들어갈 때마다 최근 3곳(도시명·시각 표시)을 자동 백업해 해전 패배나 실수 시 즉시 복구",
                "인게임 폰트 프리셋 실시간 전환 (⚙ 메뉴 → 화면/패드): [하이브리드(12px 픽셀 + 16px 고딕)] · [전체 픽셀] · [전체 고딕] 중 취향에 따라 즉시 전환",
                "패드 투명도 조절(35%~100%) & 세로 한손 모드(Portrait): 게임 재시작 없이 가로↔세로 모드 즉시 전환, 세로 모드에서는 4:3 화면을 상단에 고정해 하단 패드가 화면을 전혀 가리지 않음",
                "세이브 ZIP 백업 & 복원 (슬롯 관리 → 📤 내보내기 / 📥 복원): 원본 게임 세이브(savedat*.dk4) + 인스턴트 세이브스테이트 + 키매핑/설정을 ZIP 한 파일로 기기 이전·보관 가능"
            )
        ),
        VersionEntry(
            version = "v0.8.0",
            date = "2026-12-24",
            title = "듀얼 웨이트 고대비 폰트 & 깃허브 마이너 핫패치 업데이트",
            items = listOf(
                "메뉴·상태창 가독성 대폭 개선: 12px 메뉴(항로도·보급·숙박·선박 수리·출항)와 우측 상태창(식량·물·선원·피로·날짜·특산품)에 나눔바른고딕 Bold + 고대비 감마 커브를 적용해 어두운 배경에서도 또렷한 순백색으로 출력, 16px 대화창은 나눔바른고딕 Regular로 깔끔하게 유지",
                "마이너 업데이트 핫패치 지원: 폰트·렌더링 튜닝·패치노트 등 마이너 패치는 GitHub Releases에서 가벼운 패치 ZIP만 받아 APK 재설치 없이 앱 안에서 즉시 적용 (자동 백업 및 부팅 크래시 롤백 내장)",
                "메이저 업데이트 자동 분기: 네이티브 C++ 엔진이나 UI 구조가 변경되는 업데이트는 기존 서명 APK 덮어쓰기 설치로 자동 전환",
                "폰트 경량 서브셋 최적화(한글 전체 11,172자 + 기호 + 기본 한자)로 Regular + Bold 2종 탑재에도 APK 용량을 5MB 미만으로 유지"
            )
        ),
        VersionEntry(
            version = "v0.7.1",
            date = "2026-12-24",
            title = "나눔바른고딕 안티앨리어싱 폰트 · 단축 바 위치 이동 · 창 이동 추적",
            items = listOf(
                "폰트 가독성 전면 개선: 도트 폰트(Galmuri11) 대신 무료 고딕 폰트인 나눔바른고딕(NanumBarunGothic)으로 교체하고 부드러운 안티앨리어싱 알파블렌딩을 적용",
                "투자/교역/자동이동 단축 바 위치 이동: 4:3 게임 화면 상단(투자 금액 표시줄)을 가리던 단축 바를 우측 검은 여백(⚙ 메뉴 바로 아래) 2줄 카드로 옮겨 게임 화면을 전혀 가리지 않도록 개선",
                "이동된 창 동적 좌표 추적: 상업/군사 투자 창이나 교역소 창을 드래그해 다른 위치로 옮겨도 RAM의 실시간 창 원점(+0x3C/+0x40)을 읽어 [💰 최대(20칸)] · [✔ 결정] · [↺ 다시] 버튼이 정확히 동작하도록 수정"
            )
        ),
        VersionEntry(
            version = "v0.7.0",
            date = "2026-12-24",
            title = "즉시 항구 편의 · 자동 돛 조정 · 투자/교역 원터치 결정 · 플레이테스트 개선",
            items = listOf(
                "항구 편의 즉시 팝업(EIP 훅) 개선: 선원 모집 · 상업 투자 · 군사 투자가 인사말/메뉴 단계를 건너뛰고 바로 열리며, 항구 편의 창을 2×2 스크롤 레이아웃으로 정리해 버튼 잘림 해결",
                "자동출항 연타 꼬임 방지: 진행 중 재진입 차단 및 항구 외부 자동 종료 가드 적용",
                "수동항해 '자동 돛 조정(자동돛)' 토글 추가: 좌측 패드·⚙ 메뉴·키매핑에서 ON 시 풍향과 선박 진행 방향에 맞춰 최적 돛 각도를 자동 추적",
                "상업/군사 투자·교역소 원터치 상단 바 추가: 커서를 '결정'으로 옮기기 번거로운 창에서 [💰 최대(20칸)] · [✔ 결정] · [↺ 다시] · [✕ 취소] 바로 실행",
                "항구 자동이동(자동항해 지도) 개선: ESC/취소 키로 바로 입항 복귀 및 상단 원터치 [⚓ 입항한다] · [🌊 바다위로] 버튼 제공",
                "교역소 시세 안내 정확도 개선: 미개방/미판매 빈 슬롯 교역품이 노출되던 버그 수정, 혼동되던 현지매각가 문구 정리 및 '방문 도시 추천' 표기 개선",
                "동료 위치/시나리오 공략 주인공 인식 수정: 7명 전 주인공(교타로·웃딘·티알 포함)의 실시간 세력 ID를 정확히 판별",
                "자동항해 불가 사유 메시지 정확도 개선: 측량실(측량사)·조타실(조타수) 미배치 안내로 수정",
                "360° 아날로그 스틱 감도 완화: 터치 시작점 기준 상대 이동 + 데드존 확대 + 3차 감속 커브로 미세 조작성 향상"
            )
        ),
        VersionEntry(
            version = "v0.6.0",
            date = "2026-12-24",
            title = "대형 리마스터 & 가상패드/기능패드 전환",
            items = listOf(
                "360° 아날로그 스틱 및 십자키 크기 확대 (110dp → 132dp)로 조작감 개선",
                "가상패드 ↔ 기능패드 원터치 전환 버튼 추가 (가상패드 모드에서는 A/B/X/Y · L1/L2/R1/R2 · START/SELECT 버튼 노출 및 커스텀 키매핑/콤보 지원)",
                "항구 편의 바로가기 추가: 건물에 직접 들어가지 않아도 주점 선원 모집 · 교역소 상업 투자 · 왕궁/총독부 군사 투자 · 자동 출항 즉시 실행",
                "자동항해 도시 선택창 추가: 연결(발견)된 도시 목록에서 목적지 선택 시 자동 보급 → 출항 → 자동 이동까지 원스톱 실행",
                "교역소 실시간 시세 & 최고가 추천 도시 안내 배너 추가 (발견 도시 TOP 3 + 전세계 최고가 TOP 3, ⚙ 메뉴 ON/OFF 지원)",
                "시나리오 동료 위치/영입 상태(실시간 RAM 연동) 및 다음 이벤트·패자의 증표 공략 가이드 추가 (⚙ 메뉴 ON/OFF 지원)",
                "인앱 패치노트 메뉴 추가 및 GitHub 릴리스 자동 패치노트 연동"
            )
        ),
        VersionEntry(
            version = "v0.5.0",
            date = "2026-12-24",
            title = "조작감·UI 전면 개편 및 키매핑 콤보",
            items = listOf(
                "해상 돛 좌/우 회전(L1/R1 및 가상버튼) 이중 채널 입력 및 GetKeyState 토글 비트 수정",
                "상단 ⚙ 메뉴 슬림 세로 드롭다운 개편 및 배속 버튼을 메뉴 내부로 이동",
                "좌상단 빠른 저장 / 빠른 로드 / 슬롯 관리 전용 바 분리",
                "해상 4대 명령 버튼 완비 (전투 · 탐색 · 정박 · 돛전개), 불필요한 Tab 버튼 제거",
                "십자키 ↔ 360° 스틱 전환 및 블루투스 컨트롤러 키매핑(2버튼 조합 R1+A, L1+R1 등) 지원",
                "메뉴 열린 상태에서 다른 메뉴 버튼 누르면 자동 닫기 후 즉시 전환"
            )
        ),
        VersionEntry(
            version = "v0.4.0",
            date = "2026-12-24",
            title = "인스턴트 세이브스테이트 & 자동 업데이트",
            items = listOf(
                "즉시 저장/불러오기(zlib 세이브스테이트, 자동저장 + 슬롯 1~3)",
                "픽셀 선명 필터(Nearest) / 부드럽게 전환 및 BGM/SFX 개별 음량 조절",
                "GitHub Releases 연동 인앱 자동 업데이트 확인 및 APK 설치 지원"
            )
        ),
        VersionEntry(
            version = "v0.3.0",
            date = "2026-12-23",
            title = "해상 선박 렌더링·폰트 선명화·앱 브랜딩",
            items = listOf(
                "해상 항해 중 선박이 간헐적으로 사라지던 D3D 미러링/컬링 이슈 수정",
                "한글 비트맵 픽셀 폰트(Galmuri11) 선명도 대폭 향상",
                "앱 이름 '대항해시대4 PK' 및 전용 아이콘 적용, 고정 서명 키로 덮어쓰기 업데이트 지원"
            )
        ),
        VersionEntry(
            version = "v0.2.0",
            date = "2026-12-23",
            title = "경량 Win32 HLE 실행기 최초 릴리스",
            items = listOf(
                "5MB 미만 경량 안드로이드 네이티브 x86/Win32 HLE 실행기 구동 성공",
                "KoeiLZ / 렌더링 핫루프 네이티브 가속 적용으로 끊김 및 화면 전환 지연 개선",
                "DirectSound/CD-Audio(Track01~MP3) 오디오 및 SAF 폴더 불러오기 지원"
            )
        )
    )

    fun showDialog(activity: Activity, onDismiss: () -> Unit = {}) {
        val d = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()

        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(12))
        }

        val apkVer = HotPatchManager.currentApkVersion(activity)
        val patchVer = HotPatchManager.activePatchVersion(activity)
        val verText = if (patchVer != null && UpdateManager.compareSemver(patchVer, apkVer) > 0) {
            "현재 버전: v$patchVer (APK v$apkVer + 핫패치 적용됨)"
        } else {
            "현재 설치 버전: v$apkVer"
        }

        content.addView(TextView(activity).apply {
            text = verText
            textSize = 12.5f
            setTextColor(0xFF4A789C.toInt())
            setTypeface(null, Typeface.BOLD)
            setPadding(0, 0, 0, dp(10))
        })

        val extraNotes = HotPatchManager.loadHotPatchReleaseNotes(activity)
        val merged = (extraNotes + HISTORY).distinctBy { it.version }

        for (entry in merged) {
            content.addView(TextView(activity).apply {
                text = "${entry.version}  (${entry.date}) — ${entry.title}"
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
                setTextColor(0xFF1A3650.toInt())
                setPadding(0, dp(8), 0, dp(4))
            })
            val bullets = entry.items.joinToString("\n") { "• $it" }
            content.addView(TextView(activity).apply {
                text = bullets
                textSize = 12.5f
                setTextColor(0xFF2B2B2B.toInt())
                setLineSpacing(dp(2).toFloat(), 1.0f)
                setPadding(dp(4), 0, 0, dp(6))
            })
        }

        val scroll = ScrollView(activity).apply { addView(content) }
        AlertDialog.Builder(activity)
            .setTitle("업데이트 노트 (패치노트)")
            .setView(scroll)
            .setPositiveButton("닫기", null)
            .setOnDismissListener { onDismiss() }
            .show()
    }
}
