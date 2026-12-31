package com.exteins.dk4

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast

/**
 * 1) Startup Launch Mode Picker (✨ 리마스터 모드 vs 🏛 원본 + 편의성 모드)
 * 2) Unified Remaster Control Center (🎛 리마스터 설정) where every feature can be toggled ON/OFF independently.
 */
object RemasterSettingsDialog {

    /**
     * Shown on app launch before starting the game (if config.askModeOnLaunch == true),
     * letting the user pick Remaster Mode, Classic+QoL Mode, or jump straight into detailed settings.
     */
    fun showLaunchModeDialog(
        activity: Activity,
        config: RemasterConfig,
        onConfigApplied: () -> Unit,
        onStartGame: () -> Unit
    ) {
        val d = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()

        var dialog: AlertDialog? = null
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(8))
        }

        root.addView(TextView(activity).apply {
            text = "플레이할 모드를 선택해 주세요.\n(게임 중에도 우측 상단 ⚙ → 🎛 리마스터에서 모든 항목을 개별 ON/OFF 할 수 있습니다)"
            textSize = 12f
            setTextColor(0xFF444444.toInt())
            setPadding(0, 0, 0, dp(10))
        })

        fun makeModeCard(
            title: String,
            desc: String,
            bgColor: Int,
            titleColor: Int,
            onClick: () -> Unit
        ): LinearLayout = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bgColor)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            isClickable = true
            isFocusable = true
            addView(TextView(activity).apply {
                text = title
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
                setTextColor(titleColor)
            })
            addView(TextView(activity).apply {
                text = desc
                textSize = 11.5f
                setTextColor(0xFF333333.toInt())
                setPadding(0, dp(3), 0, 0)
            })
            setOnClickListener { onClick() }
        }

        val remasterCard = makeModeCard(
            title = "✨ 리마스터 모드 (추천)",
            desc = "• GPU 선명 업스케일(CAS) · 색감·분위기 보정 · 파도/항구/해전 환경음\n• 210종 확장 대발견물 · 주점 소문 · 항구 보고 보상\n• 황금항로·지방함대·항해사 A/B·장비 도감 + 전술 해전 HUD 전부 ON",
            bgColor = 0xFFE6F4FF.toInt(),
            titleColor = 0xFF0E4A8A.toInt()
        ) {
            config.applyRemasterPreset()
            onConfigApplied()
            dialog?.dismiss()
            Toast.makeText(activity, "✨ 리마스터 모드로 시작합니다", Toast.LENGTH_SHORT).show()
            onStartGame()
        }

        val classicQolCard = makeModeCard(
            title = "🏛 원본 + 편의성 모드 (클래식)",
            desc = "• 1999년 원작 도트 그래픽 & 원작 오디오 그대로 유지\n• GPU 색감·환경음·계기판 OFF / 시세·공략·레이더·안전감속·단축 바만 ON",
            bgColor = 0xFFFFF6E5.toInt(),
            titleColor = 0xFF7A4B00.toInt()
        ) {
            config.applyClassicQolPreset()
            onConfigApplied()
            dialog?.dismiss()
            Toast.makeText(activity, "🏛 원본 + 편의성 모드로 시작합니다", Toast.LENGTH_SHORT).show()
            onStartGame()
        }

        root.addView(remasterCard, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(8) })

        root.addView(classicQolCard, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(8) })

        val cbAsk = CheckBox(activity).apply {
            text = "매번 앱 실행 시 모드 선택 창 표시"
            textSize = 12f
            isChecked = config.askModeOnLaunch
            setOnCheckedChangeListener { _, checked ->
                config.askModeOnLaunch = checked
                config.save()
            }
        }
        root.addView(cbAsk)

        val scroll = ScrollView(activity).apply { addView(root) }
        dialog = AlertDialog.Builder(activity)
            .setTitle("⚓ 대항해시대4 PK 실행 모드")
            .setView(scroll)
            .setCancelable(false)
            .setNeutralButton("🎛 세부 설정") { _, _ ->
                showControlCenter(activity, config, onConfigApplied) {
                    onStartGame()
                }
            }
            .setNegativeButton("이전 설정 그대로") { _, _ ->
                onConfigApplied()
                onStartGame()
            }
            .create()
        dialog.show()
    }

    /**
     * Unified Remaster Control Center (🎛 리마스터 설정).
     * Hosts 1-tap Presets + 3 clean category tabs where EVERY feature has an individual ON/OFF switch.
     */
    fun showControlCenter(
        activity: Activity,
        config: RemasterConfig,
        onConfigChanged: () -> Unit,
        onDismiss: () -> Unit
    ) {
        val d = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(6))
        }

        // Preset Quick-Bar
        val presetBar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(6))
        }
        val pRemasterBtn = Button(activity).apply { text = "✨ 리마스터"; isAllCaps = false; textSize = 11f }
        val pClassicBtn = Button(activity).apply { text = "🏛 원본+편의"; isAllCaps = false; textSize = 11f }
        val pPureBtn = Button(activity).apply { text = "📼 순정(OFF)"; isAllCaps = false; textSize = 11f }
        presetBar.addView(pRemasterBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(3) })
        presetBar.addView(pClassicBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(3) })
        presetBar.addView(pPureBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(presetBar)

        // Category Tabs
        val tabBar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(4))
        }
        val tabVisualBtn = Button(activity).apply { text = "🎨 그래픽·음향"; isAllCaps = false; textSize = 11.5f }
        val tabQolBtn = Button(activity).apply { text = "🧭 편의·계기판"; isAllCaps = false; textSize = 11.5f }
        val tabCtrlBtn = Button(activity).apply { text = "🎮 화면·패드"; isAllCaps = false; textSize = 11.5f }
        tabBar.addView(tabVisualBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(3) })
        tabBar.addView(tabQolBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(3) })
        tabBar.addView(tabCtrlBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(tabBar)

        val contentBox = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4), dp(4), dp(4), dp(8))
        }
        val scroll = ScrollView(activity).apply { addView(contentBox) }
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(265)))

        var activeTab = 0

        fun addHeader(title: String) {
            contentBox.addView(TextView(activity).apply {
                text = title
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
                setTextColor(0xFF1A4C6E.toInt())
                setPadding(0, dp(8), 0, dp(3))
            })
        }

        fun addToggle(label: String, checked: Boolean, onToggle: (Boolean) -> Unit) {
            contentBox.addView(CheckBox(activity).apply {
                text = label
                textSize = 12f
                isChecked = checked
                setOnCheckedChangeListener { _, isChecked ->
                    config.activeModePreset = RemasterConfig.MODE_CUSTOM
                    onToggle(isChecked)
                    config.save()
                    onConfigChanged()
                }
            })
        }

        fun renderCurrentTab() {
            contentBox.removeAllViews()
            when (activeTab) {
                0 -> {
                    addHeader("🖼 GPU 업스케일링 셰이더 (OpenGL ES)")
                    val shaderGroup = RadioGroup(activity).apply { orientation = RadioGroup.VERTICAL }
                    val rNear = RadioButton(activity).apply {
                        id = View.generateViewId()
                        text = "원작 도트 (Sharp Nearest) — 1:1 픽셀 원본"
                        textSize = 11.5f
                    }
                    val rBilin = RadioButton(activity).apply {
                        id = View.generateViewId()
                        text = "부드러운 보간 (Bilinear)"
                        textSize = 11.5f
                    }
                    val rCas = RadioButton(activity).apply {
                        id = View.generateViewId()
                        text = "선명 업스케일 (CAS Sharp) — 또렷한 붓터치·텍스트 (추천)"
                        textSize = 11.5f
                    }
                    val rSmart = RadioButton(activity).apply {
                        id = View.generateViewId()
                        text = "수채화 보존 HD (Smart Edge) — 대각선 계단 완화 + 선명화"
                        textSize = 11.5f
                    }
                    shaderGroup.addView(rNear)
                    shaderGroup.addView(rBilin)
                    shaderGroup.addView(rCas)
                    shaderGroup.addView(rSmart)
                    shaderGroup.check(
                        when (config.shaderMode) {
                            RemasterConfig.SHADER_NEAREST -> rNear.id
                            RemasterConfig.SHADER_BILINEAR -> rBilin.id
                            RemasterConfig.SHADER_SMART_HD -> rSmart.id
                            else -> rCas.id
                        }
                    )
                    shaderGroup.setOnCheckedChangeListener { _, cid ->
                        config.activeModePreset = RemasterConfig.MODE_CUSTOM
                        config.shaderMode = when (cid) {
                            rNear.id -> RemasterConfig.SHADER_NEAREST
                            rBilin.id -> RemasterConfig.SHADER_BILINEAR
                            rSmart.id -> RemasterConfig.SHADER_SMART_HD
                            else -> RemasterConfig.SHADER_CAS_SHARP
                        }
                        config.save()
                        onConfigChanged()
                    }
                    contentBox.addView(shaderGroup)

                    addHeader("🌅 색감 · 분위기 · 사운드")
                    addToggle("항해 색감 보정 (선명한 바다·생생한 톤업)", config.vividColorEnabled) {
                        config.vividColorEnabled = it
                    }
                    addToggle("동적 분위기 톤 (항구 따뜻한 빛 · 해전 긴장 비네팅)", config.sceneAtmosphereEnabled) {
                        config.sceneAtmosphereEnabled = it
                    }
                    addToggle("동적 환경음 (해상 파도 · 항구 갈매기 · 해전 포성)", config.ambientAudioEnabled) {
                        config.ambientAudioEnabled = it
                    }
                    addToggle("BGM 부드러운 크로스페이드 전환", config.bgmCrossfadeEnabled) {
                        config.bgmCrossfadeEnabled = it
                    }

                    val ambLabel = TextView(activity).apply {
                        text = "🌊 환경음 볼륨: ${config.ambientVolumePct}%"
                        textSize = 12f
                        setPadding(dp(4), dp(6), 0, dp(2))
                    }
                    val ambBar = SeekBar(activity).apply {
                        max = 100
                        progress = config.ambientVolumePct
                        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                            override fun onProgressChanged(sb: SeekBar?, value: Int, fromUser: Boolean) {
                                if (!fromUser) return
                                config.ambientVolumePct = value
                                ambLabel.text = "🌊 환경음 볼륨: ${config.ambientVolumePct}%"
                                onConfigChanged()
                            }
                            override fun onStartTrackingTouch(sb: SeekBar?) {}
                            override fun onStopTrackingTouch(sb: SeekBar?) { config.save() }
                        })
                    }
                    contentBox.addView(ambLabel)
                    contentBox.addView(ambBar)

                    addHeader("🔤 폰트 스타일 (실시간 즉시 전환)")
                    val fontGroup = RadioGroup(activity).apply { orientation = RadioGroup.VERTICAL }
                    val fHybrid = RadioButton(activity).apply {
                        id = View.generateViewId()
                        text = "하이브리드 — 메뉴 12px 픽셀 + 대화 16px 고딕 (추천)"
                        textSize = 11.5f
                    }
                    val fPixel = RadioButton(activity).apply {
                        id = View.generateViewId()
                        text = "전체 픽셀 (Galmuri11)"
                        textSize = 11.5f
                    }
                    val fGothic = RadioButton(activity).apply {
                        id = View.generateViewId()
                        text = "전체 고딕 (나눔바른고딕)"
                        textSize = 11.5f
                    }
                    fontGroup.addView(fHybrid)
                    fontGroup.addView(fPixel)
                    fontGroup.addView(fGothic)
                    fontGroup.check(
                        when (config.fontPreset) {
                            HotPatchManager.FONT_PRESET_PIXEL -> fPixel.id
                            HotPatchManager.FONT_PRESET_GOTHIC -> fGothic.id
                            else -> fHybrid.id
                        }
                    )
                    fontGroup.setOnCheckedChangeListener { _, cid ->
                        config.activeModePreset = RemasterConfig.MODE_CUSTOM
                        config.fontPreset = when (cid) {
                            fPixel.id -> HotPatchManager.FONT_PRESET_PIXEL
                            fGothic.id -> HotPatchManager.FONT_PRESET_GOTHIC
                            else -> HotPatchManager.FONT_PRESET_HYBRID
                        }
                        config.save()
                        onConfigChanged()
                    }
                    contentBox.addView(fontGroup)
                }

                1 -> {
                    addHeader("🧭 실시간 HUD · 계기판")
                    addToggle("좌측 여백 라이브 항해 계기판 (소지금·좌표·풍향·식량/물)", config.sideCockpitEnabled) {
                        config.sideCockpitEnabled = it
                    }
                    addToggle("교역소 실시간 시세 · 유행(🔥) · 추천도시 배너", config.tradeAdvisorEnabled) {
                        config.tradeAdvisorEnabled = it
                    }
                    addToggle("항해 중 발견물 · 숨겨진 보물 근접 레이더", config.radarEnabled) {
                        config.radarEnabled = it
                    }
                    addToggle("투자 · 교역 · 자동이동 · 해전 우측 원터치 단축 바", config.contextualBarEnabled) {
                        config.contextualBarEnabled = it
                    }

                    addHeader("🗿 대발견물 · 탐험 (210종 확장)")
                    addToggle("확장 대발견물 · 주점 소문 · 항구 길드 보고 보상 (210종)", config.extendedDiscoveryEnabled) {
                        config.extendedDiscoveryEnabled = it
                    }
                    addToggle("미발견 대발견물 · 숨겨진 장비 좌표 스포일러 표시 (OFF 시 추리)", config.discoveryCoordHintEnabled) {
                        config.discoveryCoordHintEnabled = it
                    }

                    addHeader("⚔ 전략 본부 · 전술 해전 HUD")
                    addToggle("전술 해전 오버레이 HUD (아군·적군 함선 내구도/선원 비교)", config.tacticalBattleHudEnabled) {
                        config.tacticalBattleHudEnabled = it
                    }
                    addToggle("전략 본부 메뉴 표시 (황금항로·지방함대·항해사 A/B·장비 도감)", config.strategyHubEnabled) {
                        config.strategyHubEnabled = it
                    }

                    addHeader("⚓ 항해 · 편의 · 세이브 자동화")
                    addToggle("동료 위치 · 시나리오 공략 · 발견물 도감 버튼 표시", config.scenarioGuideEnabled) {
                        config.scenarioGuideEnabled = it
                    }
                    addToggle("수동항해 자동 돛 조정 (풍향 자동 추적)", config.autoSailTrimEnabled) {
                        config.autoSailTrimEnabled = it
                    }
                    addToggle("안전 자동 감속 (식량·물 5일↓ / 피로 80+ / 해전 시 1x)", config.safetySlowdownEnabled) {
                        config.safetySlowdownEnabled = it
                    }
                    addToggle("항구 입항 자동저장 3슬롯 순환 링", config.autoPortSaveEnabled) {
                        config.autoPortSaveEnabled = it
                    }
                }

                else -> {
                    addHeader("📱 화면 방향 · 런처")
                    addToggle("세로 한손 모드 (상단 4:3 게임화면 · 하단 패드)", config.portraitMode) {
                        config.portraitMode = it
                    }
                    addToggle("앱 시작 시 [리마스터 / 원본+편의성] 모드 선택 창 표시", config.askModeOnLaunch) {
                        config.askModeOnLaunch = it
                    }

                    addHeader("🎚 패드 투명도")
                    val alphaLabel = TextView(activity).apply {
                        text = "패드 투명도: ${config.padAlphaPct}%"
                        textSize = 12.5f
                        setPadding(dp(4), dp(4), 0, dp(2))
                    }
                    val alphaBar = SeekBar(activity).apply {
                        max = 65 // 35..100
                        progress = (config.padAlphaPct - 35).coerceIn(0, 65)
                        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                            override fun onProgressChanged(sb: SeekBar?, value: Int, fromUser: Boolean) {
                                if (!fromUser) return
                                config.padAlphaPct = (value + 35).coerceIn(35, 100)
                                alphaLabel.text = "패드 투명도: ${config.padAlphaPct}%"
                                onConfigChanged()
                            }
                            override fun onStartTrackingTouch(sb: SeekBar?) {}
                            override fun onStopTrackingTouch(sb: SeekBar?) { config.save() }
                        })
                    }
                    contentBox.addView(alphaLabel)
                    contentBox.addView(alphaBar)
                }
            }
        }

        pRemasterBtn.setOnClickListener {
            config.applyRemasterPreset()
            onConfigChanged()
            renderCurrentTab()
            Toast.makeText(activity, "✨ 리마스터 추천 프리셋 적용", Toast.LENGTH_SHORT).show()
        }
        pClassicBtn.setOnClickListener {
            config.applyClassicQolPreset()
            onConfigChanged()
            renderCurrentTab()
            Toast.makeText(activity, "🏛 원본 + 편의성 프리셋 적용", Toast.LENGTH_SHORT).show()
        }
        pPureBtn.setOnClickListener {
            config.applyPureOriginalPreset()
            onConfigChanged()
            renderCurrentTab()
            Toast.makeText(activity, "📼 순정 원작 모드 (모든 확장 기능 OFF)", Toast.LENGTH_SHORT).show()
        }

        tabVisualBtn.setOnClickListener { activeTab = 0; renderCurrentTab() }
        tabQolBtn.setOnClickListener { activeTab = 1; renderCurrentTab() }
        tabCtrlBtn.setOnClickListener { activeTab = 2; renderCurrentTab() }

        renderCurrentTab()

        AlertDialog.Builder(activity)
            .setTitle("🎛 리마스터 설정 센터 (${RemasterConfig.modeLabel(config.activeModePreset)})")
            .setView(root)
            .setPositiveButton("닫기", null)
            .setOnDismissListener { onDismiss() }
            .show()
    }
}
