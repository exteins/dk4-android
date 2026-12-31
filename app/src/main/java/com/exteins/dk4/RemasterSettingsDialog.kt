package com.exteins.dk4

import android.app.Activity
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast

/**
 * Unified Remaster Launch Mode Picker & 4-Tab Remaster Control Center styled in Dk4Theme.
 * Every single visual, audio, HUD, strategy, mod, and in-game menu integration feature
 * can be toggled ON/OFF independently with instant live preview.
 */
object RemasterSettingsDialog {

    /**
     * Shown on app launch (when askModeOnLaunch == true) so the user can pick:
     *  1) ✨ 리마스터 모드 (추천)
     *  2) ⚔ 패자 확장 모드 (운하 · 밸런스 · 올스타)
     *  3) 🏛 원본 + 편의성 모드 (클래식)
     */
    fun showLaunchModeDialog(
        activity: Activity,
        config: RemasterConfig,
        onConfigApplied: () -> Unit,
        onStartGame: () -> Unit
    ) {
        fun dp(v: Int) = Dk4Theme.dp(activity, v)
        var closeDialog: (() -> Unit)? = null

        Dk4Theme.showDialog(
            activity = activity,
            title = "⚓ 대항해시대4 PK — 실행 모드 선택",
            subtitle = "플레이 중에도 ⚙ 메뉴 또는 인게임 기능(F5) → 리마스터 설정에서 개별 ON/OFF 가능",
            cancelable = false,
            useMaxHeight = false,
            footerButtons = listOf(
                Dk4Theme.DialogFooterBtn("🎛 세부 설정", Dk4Theme.BtnStyle.SECONDARY, dismissAfter = true) {
                    showControlCenter(activity, config, onConfigApplied) { onStartGame() }
                },
                Dk4Theme.DialogFooterBtn("이전 설정 그대로 시작", Dk4Theme.BtnStyle.GOLD, dismissAfter = true) {
                    onConfigApplied()
                    onStartGame()
                }
            )
        ) { body, _, _, dismiss ->
            closeDialog = dismiss

            fun addModeCard(
                title: String,
                badge: String,
                desc: String,
                fill: Int,
                stroke: Int,
                titleColor: Int,
                onClick: () -> Unit
            ) {
                val card = Dk4Theme.makeCard(activity, fill, stroke, padHDp = 13, padVDp = 10).apply {
                    isClickable = true
                    isFocusable = true
                    setOnClickListener { onClick() }
                }
                val topRow = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                topRow.addView(
                    Dk4Theme.makeTitleText(activity, title, titleColor, 13.5f),
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                )
                topRow.addView(Dk4Theme.makeBadge(activity, badge, 0xFF141C2E.toInt(), Dk4Theme.TEXT_GOLD, stroke))
                card.addView(topRow)
                card.addView(Dk4Theme.makeBodyText(activity, desc, Dk4Theme.TEXT_SECONDARY, 11.5f).apply {
                    setPadding(0, dp(4), 0, 0)
                })
                body.addView(card, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(7) })
            }

            addModeCard(
                title = "✨ 리마스터 모드",
                badge = "추천",
                desc = "• GPU 선명 업스케일(CAS) · 색감/분위기 보정 · 파도/항구/해전 환경음\n• 210종 확장 대발견물 · 인게임 정보(F3) 도감 통합 · 전략본부 · 40종 도전과제\n• 원작 해로 및 원작 밸런스 유지 (운하·난이도는 설정에서 언제든 ON)",
                fill = Dk4Theme.BG_CARD_NAVY,
                stroke = Dk4Theme.BORDER_GOLD_BRIGHT,
                titleColor = Dk4Theme.TEXT_GOLD
            ) {
                config.applyRemasterPreset()
                onConfigApplied()
                closeDialog?.invoke()
                Toast.makeText(activity, "✨ 리마스터 모드로 시작합니다", Toast.LENGTH_SHORT).show()
                onStartGame()
            }

            addModeCard(
                title = "⚔ 패자 확장 모드",
                badge = "풀옵션",
                desc = "• 리마스터 풀옵션 + 수에즈·파나마 운하(World_Canal.dat) 개통\n• AI 리마스터 밸런스 보정 · 선수상 자유 탈착 · 올스타 동료 영입 ON",
                fill = Dk4Theme.BG_CARD_PURPLE,
                stroke = Dk4Theme.BORDER_PURPLE,
                titleColor = Dk4Theme.TEXT_LAVENDER
            ) {
                config.applyConquerorFullPreset()
                onConfigApplied()
                closeDialog?.invoke()
                Toast.makeText(activity, "⚔ 패자 확장 모드로 시작합니다", Toast.LENGTH_SHORT).show()
                onStartGame()
            }

            addModeCard(
                title = "🏛 원본 + 편의성 모드",
                badge = "클래식",
                desc = "• 1999년 원작 도트 그래픽 & 원작 오디오 & 원작 메뉴 그대로 유지\n• 시세 도우미 · 동료 공략 · 레이더 · 안전감속 · 단축 바만 활성화",
                fill = Dk4Theme.BG_CARD_GOLD,
                stroke = Dk4Theme.BORDER_BRASS,
                titleColor = Dk4Theme.TEXT_PRIMARY
            ) {
                config.applyClassicQolPreset()
                onConfigApplied()
                closeDialog?.invoke()
                Toast.makeText(activity, "🏛 원본 + 편의성 모드로 시작합니다", Toast.LENGTH_SHORT).show()
                onStartGame()
            }

            val askRow = Dk4Theme.makeToggleRow(
                activity,
                title = "매번 앱 실행 시 모드 선택 창 표시",
                subtitle = "OFF 시 현재 선택된 프리셋으로 즉시 실행됩니다",
                initialChecked = config.askModeOnLaunch
            ) { checked ->
                config.askModeOnLaunch = checked
                config.save()
            }
            body.addView(askRow, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(2) })
        }
    }

    /**
     * Unified 4-Tab Remaster Control Center (🎛 리마스터 설정 센터).
     */
    fun showControlCenter(
        activity: Activity,
        config: RemasterConfig,
        onConfigChanged: () -> Unit,
        onDismiss: () -> Unit
    ) {
        fun dp(v: Int) = Dk4Theme.dp(activity, v)

        Dk4Theme.showDialog(
            activity = activity,
            title = "🎛 리마스터 설정 센터",
            subtitle = "현재 모드: ${RemasterConfig.modeLabel(config.activeModePreset)}  ·  모든 기능 개별 ON/OFF 실시간 반영",
            useMaxHeight = true,
            footerButtons = listOf(
                Dk4Theme.DialogFooterBtn("닫기", Dk4Theme.BtnStyle.GOLD, dismissAfter = true)
            ),
            onDismiss = onDismiss
        ) { body, outerScroll, subtitleView, _ ->

            fun refreshSubtitle() {
                subtitleView.text = "현재 모드: ${RemasterConfig.modeLabel(config.activeModePreset)}  ·  모든 기능 개별 ON/OFF 실시간 반영"
            }

            // 1) Quick One-Tap Presets Strip
            val presetRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            val pRemaster = Dk4Theme.makeButton(activity, "✨ 리마스터", Dk4Theme.BtnStyle.GOLD, 10.5f, 6, 6)
            val pConqueror = Dk4Theme.makeButton(activity, "⚔ 패자확장", Dk4Theme.BtnStyle.PRIMARY, 10.5f, 6, 6)
            val pClassic = Dk4Theme.makeButton(activity, "🏛 원본+편의", Dk4Theme.BtnStyle.SECONDARY, 10.5f, 6, 6)
            val pOriginal = Dk4Theme.makeButton(activity, "📼 순정 OFF", Dk4Theme.BtnStyle.SECONDARY, 10.5f, 6, 6)
            presetRow.addView(pRemaster, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(4) })
            presetRow.addView(pConqueror, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(4) })
            presetRow.addView(pClassic, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(4) })
            presetRow.addView(pOriginal, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            body.addView(presetRow, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6) })

            // 2) 4-Tab Bar
            val tabBar = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            var currentTab = 0
            val contentBox = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(6), 0, dp(8))
            }

            lateinit var renderCurrentTab: () -> Unit

            val tabBtns = listOf("🎨 그래픽·음향", "🧭 편의·도감", "⚓ 모드·밸런스", "🎮 화면·패드").mapIndexed { idx, lbl ->
                Dk4Theme.makeTabButton(activity, lbl) {
                    currentTab = idx
                    renderCurrentTab()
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
            ))
            body.addView(contentBox, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))

            fun markCustomAndApply() {
                config.activeModePreset = RemasterConfig.MODE_CUSTOM
                config.save()
                refreshSubtitle()
                onConfigChanged()
            }

            fun addSection(title: String) {
                contentBox.addView(Dk4Theme.makeSectionHeader(activity, title, topMarginDp = 7))
            }

            fun addToggle(title: String, desc: String, checked: Boolean, onChange: (Boolean) -> Unit) {
                val row = Dk4Theme.makeToggleRow(activity, title, desc, checked) { isChecked ->
                    onChange(isChecked)
                    markCustomAndApply()
                }
                contentBox.addView(row, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(5) })
            }

            fun addChoiceCard(
                title: String,
                subtitle: String,
                options: List<Pair<Int, String>>,
                selectedValue: Int,
                onSelect: (Int) -> Unit
            ) {
                val card = Dk4Theme.makeCard(activity, Dk4Theme.BG_CARD, Dk4Theme.BORDER_BRASS_DIM, padHDp = 11, padVDp = 9)
                card.addView(Dk4Theme.makeTitleText(activity, title, Dk4Theme.TEXT_GOLD, 12.5f))
                if (subtitle.isNotEmpty()) {
                    card.addView(Dk4Theme.makeBodyText(activity, subtitle, Dk4Theme.TEXT_MUTED, 10.5f).apply {
                        setPadding(0, dp(2), 0, dp(6))
                    })
                }
                val optGrid = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
                var idx = 0
                while (idx < options.size) {
                    val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                    for (col in 0..1) {
                        if (idx >= options.size) break
                        val (value, label) = options[idx]
                        val active = (value == selectedValue)
                        val btn = Dk4Theme.makeButton(
                            activity,
                            label = if (active) "✓ $label" else label,
                            style = if (active) Dk4Theme.BtnStyle.GOLD else Dk4Theme.BtnStyle.SECONDARY,
                            textSizeSp = 11f,
                            padHDp = 6,
                            padVDp = 7
                        ) {
                            onSelect(value)
                            markCustomAndApply()
                            renderCurrentTab()
                        }
                        row.addView(btn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                            if (col == 0 && idx + 1 < options.size) rightMargin = dp(5)
                        })
                        idx++
                    }
                    optGrid.addView(row, LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(4) })
                }
                card.addView(optGrid)
                contentBox.addView(card, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(6) })
            }

            fun addSliderCard(title: String, value: Int, minVal: Int, maxVal: Int, suffix: String, onChanged: (Int) -> Unit) {
                val card = Dk4Theme.makeCard(activity, Dk4Theme.BG_CARD, Dk4Theme.BORDER_BRASS_DIM, padHDp = 11, padVDp = 8)
                val lbl = Dk4Theme.makeTitleText(activity, "$title: $value$suffix", Dk4Theme.TEXT_PRIMARY, 12f)
                card.addView(lbl)
                val bar = SeekBar(activity).apply {
                    max = maxVal - minVal
                    progress = (value - minVal).coerceIn(0, max)
                    setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                            val v = p + minVal
                            lbl.text = "$title: $v$suffix"
                            if (fromUser) onChanged(v)
                        }
                        override fun onStartTrackingTouch(sb: SeekBar?) {}
                        override fun onStopTrackingTouch(sb: SeekBar?) {
                            config.save()
                            onConfigChanged()
                        }
                    })
                }
                card.addView(bar, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(4) })
                contentBox.addView(card, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(6) })
            }

            renderCurrentTab = {
                tabBtns.forEachIndexed { idx, b -> Dk4Theme.styleTabButton(activity, b, idx == currentTab) }
                contentBox.removeAllViews()

                when (currentTab) {
                    0 -> {
                        addSection("GPU 화질 업스케일 & 색감")
                        addChoiceCard(
                            title = "실시간 GPU 업스케일 셰이더",
                            subtitle = "OpenGL ES 2.0 하드웨어 가속 필터 (즉시 반영)",
                            options = listOf(
                                RemasterConfig.SHADER_NEAREST to "원작 도트",
                                RemasterConfig.SHADER_BILINEAR to "부드러운 보간",
                                RemasterConfig.SHADER_CAS_SHARP to "선명 업스케일 (추천)",
                                RemasterConfig.SHADER_SMART_HD to "수채화 보존 HD"
                            ),
                            selectedValue = config.shaderMode
                        ) { config.shaderMode = it }

                        addToggle("수채화 색감 보정 (Vivid)", "16비트 원작 색상을 풍부하고 생생하게 보정", config.vividColorEnabled) {
                            config.vividColorEnabled = it
                        }
                        addToggle("장면별 분위기 효과", "항해(청량) · 항구(따뜻함) · 해전(긴장감) 미세 톤 연출", config.sceneAtmosphereEnabled) {
                            config.sceneAtmosphereEnabled = it
                        }

                        addSection("폰트 & 사운드 리마스터")
                        addChoiceCard(
                            title = "인게임 한글 폰트 프리셋",
                            subtitle = "작은 상태창과 대사창 가독성 취향에 맞게 선택",
                            options = listOf(
                                HotPatchManager.FONT_PRESET_HYBRID to "하이브리드 (추천)",
                                HotPatchManager.FONT_PRESET_PIXEL to "전체 픽셀 (Galmuri)",
                                HotPatchManager.FONT_PRESET_GOTHIC to "전체 고딕 (나눔바른)"
                            ),
                            selectedValue = config.fontPreset
                        ) { config.fontPreset = it }

                        addToggle("실시간 바다·항구·해전 환경음", "파도·바람·항구 갈매기·해전 웅장함을 스테레오 합성", config.ambientAudioEnabled) {
                            config.ambientAudioEnabled = it
                        }
                        addSliderCard("환경음 볼륨", config.ambientVolumePct, 0, 100, "%") {
                            config.ambientVolumePct = it
                            onConfigChanged()
                        }
                        addToggle("BGM 부드러운 크로스페이드", "항구↔바다↔해전 전환 시 배경음악 페이드 인/아웃", config.bgmCrossfadeEnabled) {
                            config.bgmCrossfadeEnabled = it
                        }
                    }

                    1 -> {
                        addSection("인게임 메뉴 통합 & 대발견물")
                        addToggle(
                            "인게임 정보(F3) · 기능(F5) 메뉴 통합",
                            "게임 내 [정보] 메뉴에 '대발견물 도감·전략 본부·항해 일지', [기능] 메뉴에 '리마스터 설정' 항목을 직접 추가",
                            config.ingameMenuIntegrationEnabled
                        ) { config.ingameMenuIntegrationEnabled = it }

                        addToggle(
                            "확장 대발견물 시스템 (7대양 210종)",
                            "항구 주점 소문 · 해상 탐색 발견 카드 · 길드 일괄 보고(+G 보상)",
                            config.extendedDiscoveryEnabled
                        ) { config.extendedDiscoveryEnabled = it }

                        addToggle(
                            "소문 수첩 좌표 스포일러 표시",
                            "OFF 시 소문 문구로 추리 탐색 · ON 시 정확한 위도/경도·방위 표시",
                            config.discoveryCoordHintEnabled
                        ) { config.discoveryCoordHintEnabled = it }

                        addSection("전략 본부 & 해전·항해 계기판")
                        addToggle("⚔ 전략 본부 (황금항로·지방함대·항해사·장비)", "황금 교역 항로, 지방함대 관제, 항해사 A/B 게이지, 208종 장비 비교", config.strategyHubEnabled) {
                            config.strategyHubEnabled = it
                        }
                        addToggle("⚡ 전략본부 선실 추천 배치 원터치 적용", "항해사 탭에서 [추천 배치 바로 적용] 버튼으로 기함 선실에 즉시 배치", config.cabinAutoAssignEnabled) {
                            config.cabinAutoAssignEnabled = it
                        }
                        addToggle("🧭 장비도감 보물 좌표 자동이동", "좌표 힌트 ON 상태에서 미보유 보물 카드의 [자동이동] 버튼으로 최단 항구·좌표 자동 조타", config.treasureAutoSailEnabled) {
                            config.treasureAutoSailEnabled = it
                        }
                        addToggle("⚔ 전술 해전 오버레이 HUD", "포격전·백병전·일기토 시 아군 vs 적 함선별 내구도·선원 실시간 표시", config.tacticalBattleHudEnabled) {
                            config.tacticalBattleHudEnabled = it
                        }
                        addToggle("좌측 레터박스 라이브 계기판", "가로 화면 좌측 여백에 날짜·자금·식량/물·선원·피로도·풍향 상시 표시", config.sideCockpitEnabled) {
                            config.sideCockpitEnabled = it
                        }
                        addToggle("교역소 시세 & 추천 매각 도시", "교역품 선택 시 현재 시세 및 최고가 추천 도시 상단 안내", config.tradeAdvisorEnabled) {
                            config.tradeAdvisorEnabled = it
                        }
                        addToggle("해상 발견물 레이더 & 위험 경고", "미발견 대발견물 근접 감지, 식량·물·피로도 경고 배너", config.radarEnabled) {
                            config.radarEnabled = it
                        }
                        addToggle("위험·해전 자동 1x 감속", "해전 돌입 또는 보급 위험 시 배속을 자동으로 1배속 감속", config.safetySlowdownEnabled) {
                            config.safetySlowdownEnabled = it
                        }
                        addToggle("수동 항해 자동 돛 조정", "수동 항해 중 풍향에 맞춰 돛 각도를 자동으로 최적 유지", config.autoSailTrimEnabled) {
                            config.autoSailTrimEnabled = it
                        }
                        addToggle("상황별 단축 액션 바", "투자 20칸·일괄매각·최대구매·입항/바다위로 원터치 바 표시", config.contextualBarEnabled) {
                            config.contextualBarEnabled = it
                        }
                        addToggle("동료 위치 & 시나리오 공략 버튼", "오른쪽 기능패드에 동료·이벤트·발견물 도감 빠른 버튼 표시", config.scenarioGuideEnabled) {
                            config.scenarioGuideEnabled = it
                        }
                        addToggle("입항 시 자동 3슬롯 링 세이브", "항구 입항 때마다 백업 슬롯 1→2→3 자동 순환 저장", config.autoPortSaveEnabled) {
                            config.autoPortSaveEnabled = it
                        }
                    }

                    2 -> {
                        addSection("운하 확장 & 난이도 밸런스")
                        val hasCanal = NativeBridge.nativeHasCanalMap()
                        addChoiceCard(
                            title = "🌊 수에즈·파나마 운하 확장 (World_Canal.dat)",
                            subtitle = if (hasCanal) "게임 폴더에서 World_Canal.dat 감지됨 (변경 후 재시작 시 반영)" else "게임 폴더에 World_Canal.dat가 없어 원작 해로로 유지됩니다",
                            options = listOf(
                                RemasterConfig.CANAL_OFF to "OFF (원작 해로)",
                                RemasterConfig.CANAL_IMMEDIATE to "즉시 개통 (ON)",
                                RemasterConfig.CANAL_CONDITIONAL to "조건부 (50만G)"
                            ),
                            selectedValue = config.canalMode
                        ) { config.canalMode = it }

                        addChoiceCard(
                            title = "⚔ 난이도 & AI 밸런스 프리셋",
                            subtitle = "중·후반 라이벌 세력 자금 및 비전투 함선 내구도 자동 보정",
                            options = listOf(
                                RemasterConfig.DIFF_CLASSIC to "클래식 (원작)",
                                RemasterConfig.DIFF_BALANCE to "리마스터 밸런스",
                                RemasterConfig.DIFF_HARDCORE to "패자 하드코어"
                            ),
                            selectedValue = config.difficultyMode
                        ) { config.difficultyMode = it }

                        addSection("원작 편의 룰 · 리소스 팩 · 일지")
                        addToggle("🦁 선수상 자유 탈착·회수", "장착 중인 선수상을 버리지 않고 보관함으로 회수 (🏆 일지·모드)", config.figureheadSwapEnabled) {
                            config.figureheadSwapEnabled = it
                        }
                        addToggle("👥 올스타 동료 모드", "주인공 제한 없이 모든 항해사를 영입 가능 (🏆 일지·모드)", config.allStarsModeEnabled) {
                            config.allStarsModeEnabled = it
                        }
                        addToggle("🎨 외부 HD 그래픽 · 커스텀 OST 팩", "hd_pack 폴더의 고해상도 이미지·커스텀 BGM을 원본보다 우선 로드", config.hdAssetPackEnabled) {
                            config.hdAssetPackEnabled = it
                        }
                        addToggle("🏆 40종 도전과제 & 항해 일지 알림", "도전과제 실시간 달성 토스트 알림 및 항해 일지·성장 그래프 기록", config.achievementsEnabled) {
                            config.achievementsEnabled = it
                        }
                        addToggle("🌟 신대항해 샌드박스 도구", "자금 지원·함대 수리·항해사 훈련 부스트 도구 활성화 (🏆 일지·모드)", config.sandboxToolsEnabled) {
                            config.sandboxToolsEnabled = it
                        }
                    }

                    3 -> {
                        addSection("화면 방향 & 패드 스타일")
                        addToggle("세로 한손 플레이 모드 (Portrait)", "상단 4:3 게임 화면 + 하단 한손 조작 컨트롤러 배치", config.portraitMode) {
                            config.portraitMode = it
                        }
                        addSliderCard("가상 패드 투명도", config.padAlphaPct, 35, 100, "%") {
                            config.padAlphaPct = it
                            onConfigChanged()
                        }
                        addToggle("앱 시작 시 실행 모드 선택 창 표시", "리마스터 / 패자확장 / 원본+편의 모드를 시작할 때 선택", config.askModeOnLaunch) {
                            config.askModeOnLaunch = it
                        }
                    }
                }
            }

            pRemaster.setOnClickListener {
                config.applyRemasterPreset()
                refreshSubtitle()
                onConfigChanged()
                renderCurrentTab()
                Toast.makeText(activity, "✨ 리마스터 추천 프리셋 적용 완료", Toast.LENGTH_SHORT).show()
            }
            pConqueror.setOnClickListener {
                config.applyConquerorFullPreset()
                refreshSubtitle()
                onConfigChanged()
                renderCurrentTab()
                Toast.makeText(activity, "⚔ 패자 확장판 프리셋 적용 완료", Toast.LENGTH_SHORT).show()
            }
            pClassic.setOnClickListener {
                config.applyClassicQolPreset()
                refreshSubtitle()
                onConfigChanged()
                renderCurrentTab()
                Toast.makeText(activity, "🏛 원본 + 편의성 프리셋 적용 완료", Toast.LENGTH_SHORT).show()
            }
            pOriginal.setOnClickListener {
                config.applyPureOriginalPreset()
                refreshSubtitle()
                onConfigChanged()
                renderCurrentTab()
                Toast.makeText(activity, "📼 순정 원작 프리셋 (All OFF) 적용 완료", Toast.LENGTH_SHORT).show()
            }

            renderCurrentTab()
        }
    }
}
