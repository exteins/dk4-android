package com.exteins.dk4

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject

/**
 * All bindable DH4PK hardware gamepad actions.
 */
enum class Dk4Action(val label: String, val holdable: Boolean = false) {
    CONFIRM("확인 (Enter / 좌클릭)", holdable = true),
    CANCEL("취소 (ESC / 우클릭)", holdable = true),
    SAIL_LEFT("돛 좌회전 ◀", holdable = true),
    SAIL_RIGHT("돛 우회전 ▶", holdable = true),
    MENU_CHART("항로도 (F1)"),
    MENU_DECK("갑판 (F2)"),
    MENU_INFO("정보 (F3)"),
    MENU_CREW("선원편성 (F4)"),
    MENU_SYSTEM("기능 (F5)"),
    OCEAN_BATTLE("해상: 전투"),
    OCEAN_SEARCH("해상: 탐색"),
    OCEAN_ANCHOR("해상: 정박/닻"),
    OCEAN_SAIL_TOGGLE("해상: 돛 전개/반개"),
    QUICK_SAVE("빠른 저장 (슬롯 1)"),
    QUICK_LOAD("빠른 로드 (슬롯 1)"),
    PORT_QUICK_MENU("항구 편의 (모집/투자/출항)"),
    AUTO_SAIL_MENU("자동항해 (도시 선택)"),
    SCENARIO_GUIDE("동료/이벤트 공략 가이드"),
    WORLD_DASHBOARD("세계 현황 (유행/도시/세력)"),
    DISCOVERY_JOURNAL("대발견물 도감 · 주점 소문 · 보고"),
    STRATEGY_HUB("전략 본부 (황금항로/함대/항해사/장비)"),
    CHRONICLE_MODS("항해 일지 · 도전과제 · 모드"),
    TOGGLE_AUTO_SAIL_TRIM("수동항해: 자동 돛 조정 ON/OFF"),
    MODAL_CONFIRM("투자/교역 결정 (바로 확정)"),
    CYCLE_SPEED("배속 전환 (1x/2x/4x)"),
    TOGGLE_STICK_MODE("스틱 모드 (항해↔마우스)"),
    PRECISION_MOD("정밀 커서 (홀드)", holdable = true)
}

/**
 * Represents either a single button (modKey == 0) or a 2-button combo chord (modKey + mainKey).
 */
data class KeyChord(val modKey: Int, val mainKey: Int) {
    fun format(): String {
        if (mainKey == 0) return "미지정"
        return if (modKey == 0) {
            GamepadMapper.buttonName(mainKey)
        } else {
            "${GamepadMapper.buttonName(modKey)} + ${GamepadMapper.buttonName(mainKey)}"
        }
    }

    fun toPrefValue(): String = "$modKey,$mainKey"

    companion object {
        val UNBOUND = KeyChord(0, 0)
        fun fromPrefValue(s: String): KeyChord {
            val parts = s.split(",")
            if (parts.size != 2) return UNBOUND
            return KeyChord(parts[0].toIntOrNull() ?: 0, parts[1].toIntOrNull() ?: 0)
        }
    }
}

/**
 * Manages customizable hardware gamepad bindings including 2-button combos
 * (e.g., R1+A, L2+B, L1+R1), persistent SharedPreferences storage, runtime chord resolution,
 * and an interactive capture dialog.
 */
class GamepadMapper(private val context: Context) {

    companion object {
        private const val PREF_KEY = "gamepad_bindings_json_v1"

        val SUPPORTED_BUTTONS = setOf(
            KeyEvent.KEYCODE_BUTTON_A,
            KeyEvent.KEYCODE_BUTTON_B,
            KeyEvent.KEYCODE_BUTTON_X,
            KeyEvent.KEYCODE_BUTTON_Y,
            KeyEvent.KEYCODE_BUTTON_L1,
            KeyEvent.KEYCODE_BUTTON_R1,
            KeyEvent.KEYCODE_BUTTON_L2,
            KeyEvent.KEYCODE_BUTTON_R2,
            KeyEvent.KEYCODE_BUTTON_START,
            KeyEvent.KEYCODE_BUTTON_SELECT,
            KeyEvent.KEYCODE_BUTTON_THUMBL,
            KeyEvent.KEYCODE_BUTTON_THUMBR
        )

        fun buttonName(keyCode: Int): String = when (keyCode) {
            KeyEvent.KEYCODE_BUTTON_A -> "A"
            KeyEvent.KEYCODE_BUTTON_B -> "B"
            KeyEvent.KEYCODE_BUTTON_X -> "X"
            KeyEvent.KEYCODE_BUTTON_Y -> "Y"
            KeyEvent.KEYCODE_BUTTON_L1 -> "L1"
            KeyEvent.KEYCODE_BUTTON_R1 -> "R1"
            KeyEvent.KEYCODE_BUTTON_L2 -> "L2"
            KeyEvent.KEYCODE_BUTTON_R2 -> "R2"
            KeyEvent.KEYCODE_BUTTON_START -> "START"
            KeyEvent.KEYCODE_BUTTON_SELECT -> "SELECT"
            KeyEvent.KEYCODE_BUTTON_THUMBL -> "L3"
            KeyEvent.KEYCODE_BUTTON_THUMBR -> "R3"
            else -> KeyEvent.keyCodeToString(keyCode).removePrefix("KEYCODE_")
        }

        fun defaultBindings(): Map<Dk4Action, KeyChord> = mapOf(
            Dk4Action.CONFIRM to KeyChord(0, KeyEvent.KEYCODE_BUTTON_A),
            Dk4Action.CANCEL to KeyChord(0, KeyEvent.KEYCODE_BUTTON_B),
            Dk4Action.MENU_CHART to KeyChord(0, KeyEvent.KEYCODE_BUTTON_X),
            Dk4Action.MENU_DECK to KeyChord(0, KeyEvent.KEYCODE_BUTTON_Y),
            Dk4Action.SAIL_LEFT to KeyChord(0, KeyEvent.KEYCODE_BUTTON_L1),
            Dk4Action.SAIL_RIGHT to KeyChord(0, KeyEvent.KEYCODE_BUTTON_R1),
            Dk4Action.PRECISION_MOD to KeyChord(0, KeyEvent.KEYCODE_BUTTON_L2),
            Dk4Action.CYCLE_SPEED to KeyChord(0, KeyEvent.KEYCODE_BUTTON_R2),
            Dk4Action.MENU_SYSTEM to KeyChord(0, KeyEvent.KEYCODE_BUTTON_START),
            Dk4Action.TOGGLE_STICK_MODE to KeyChord(0, KeyEvent.KEYCODE_BUTTON_SELECT),
            // Built-in 2-button combo chords
            Dk4Action.OCEAN_SAIL_TOGGLE to KeyChord(KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_R1),
            Dk4Action.OCEAN_SEARCH to KeyChord(KeyEvent.KEYCODE_BUTTON_R1, KeyEvent.KEYCODE_BUTTON_A),
            Dk4Action.OCEAN_ANCHOR to KeyChord(KeyEvent.KEYCODE_BUTTON_R1, KeyEvent.KEYCODE_BUTTON_B),
            Dk4Action.OCEAN_BATTLE to KeyChord(KeyEvent.KEYCODE_BUTTON_R1, KeyEvent.KEYCODE_BUTTON_X),
            Dk4Action.MENU_INFO to KeyChord(KeyEvent.KEYCODE_BUTTON_L2, KeyEvent.KEYCODE_BUTTON_A),
            Dk4Action.MENU_CREW to KeyChord(KeyEvent.KEYCODE_BUTTON_L2, KeyEvent.KEYCODE_BUTTON_B),
            Dk4Action.QUICK_SAVE to KeyChord(KeyEvent.KEYCODE_BUTTON_L2, KeyEvent.KEYCODE_BUTTON_START),
            Dk4Action.QUICK_LOAD to KeyChord(KeyEvent.KEYCODE_BUTTON_L2, KeyEvent.KEYCODE_BUTTON_SELECT)
        )
    }

    private val bindings = LinkedHashMap<Dk4Action, KeyChord>()
    private val heldButtons = LinkedHashSet<Int>()
    private val activeHoldActions = HashMap<Dk4Action, KeyChord>()

    init {
        load()
    }

    fun getBinding(action: Dk4Action): KeyChord = bindings[action] ?: KeyChord.UNBOUND

    fun setBinding(action: Dk4Action, chord: KeyChord) {
        if (chord.mainKey == 0) {
            bindings[action] = KeyChord.UNBOUND
        } else {
            // Clear any conflicting identical chord on another action
            for ((act, existing) in bindings) {
                if (act != action && existing.mainKey != 0 && chordsEqual(existing, chord)) {
                    bindings[act] = KeyChord.UNBOUND
                }
            }
            bindings[action] = chord
        }
        save()
    }

    fun resetDefaults() {
        bindings.clear()
        val defs = defaultBindings()
        for (a in Dk4Action.values()) {
            bindings[a] = defs[a] ?: KeyChord.UNBOUND
        }
        save()
    }

    private fun chordsEqual(a: KeyChord, b: KeyChord): Boolean {
        if (a.modKey == 0 && b.modKey == 0) return a.mainKey == b.mainKey
        if (a.modKey == 0 || b.modKey == 0) return false
        return (a.modKey == b.modKey && a.mainKey == b.mainKey) ||
            (a.modKey == b.mainKey && a.mainKey == b.modKey)
    }

    private fun load() {
        bindings.clear()
        val defs = defaultBindings()
        val prefs = context.getSharedPreferences("dk4_prefs", Context.MODE_PRIVATE)
        val raw = prefs.getString(PREF_KEY, null)
        if (raw.isNullOrEmpty()) {
            for (a in Dk4Action.values()) bindings[a] = defs[a] ?: KeyChord.UNBOUND
            return
        }
        try {
            val obj = JSONObject(raw)
            for (a in Dk4Action.values()) {
                val s = obj.optString(a.name, "")
                bindings[a] = if (s.isNotEmpty()) KeyChord.fromPrefValue(s) else (defs[a] ?: KeyChord.UNBOUND)
            }
        } catch (_: Exception) {
            for (a in Dk4Action.values()) bindings[a] = defs[a] ?: KeyChord.UNBOUND
        }
    }

    private fun save() {
        val obj = JSONObject()
        for ((a, c) in bindings) {
            obj.put(a.name, c.toPrefValue())
        }
        context.getSharedPreferences("dk4_prefs", Context.MODE_PRIVATE)
            .edit().putString(PREF_KEY, obj.toString()).apply()
    }

    fun releaseAll(dispatch: (Dk4Action, Boolean) -> Unit) {
        val toRelease = activeHoldActions.keys.toList()
        activeHoldActions.clear()
        heldButtons.clear()
        for (act in toRelease) {
            dispatch(act, false)
        }
    }

    /**
     * Handles a gamepad button press/release (including virtual L2/R2 trigger edges).
     * Returns true if the button is a managed gamepad button.
     */
    fun onButtonEvent(
        keyCode: Int,
        down: Boolean,
        isRepeat: Boolean,
        dispatch: (Dk4Action, Boolean) -> Unit
    ): Boolean {
        if (keyCode !in SUPPORTED_BUTTONS) return false
        if (isRepeat) return true

        if (down) {
            // 1) Check if any 2-button combo chord matches (existing held button + newly pressed keyCode)
            var matchedChordAction: Dk4Action? = null
            var matchedChord: KeyChord? = null
            var matchedModKey = 0

            for (other in heldButtons) {
                if (other == keyCode) continue
                for ((act, chord) in bindings) {
                    if (chord.modKey != 0 &&
                        ((chord.modKey == other && chord.mainKey == keyCode) ||
                            (chord.modKey == keyCode && chord.mainKey == other))
                    ) {
                        matchedChordAction = act
                        matchedChord = chord
                        matchedModKey = other
                        break
                    }
                }
                if (matchedChordAction != null) break
            }

            heldButtons.add(keyCode)

            if (matchedChordAction != null && matchedChord != null) {
                // Cancel any single-button hold action owned by the modifier key so it doesn't interfere
                val modSingle = activeHoldActions.entries.firstOrNull {
                    it.value.modKey == 0 && it.value.mainKey == matchedModKey
                }?.key
                if (modSingle != null) {
                    activeHoldActions.remove(modSingle)
                    dispatch(modSingle, false)
                }
                if (matchedChordAction.holdable) {
                    activeHoldActions[matchedChordAction] = matchedChord
                }
                dispatch(matchedChordAction, true)
                return true
            }

            // 2) Otherwise check single-button binding
            val singleEntry = bindings.entries.firstOrNull {
                it.value.modKey == 0 && it.value.mainKey == keyCode
            }
            if (singleEntry != null) {
                if (singleEntry.key.holdable) {
                    activeHoldActions[singleEntry.key] = singleEntry.value
                }
                dispatch(singleEntry.key, true)
            }
            return true
        } else {
            heldButtons.remove(keyCode)
            // Release any active holdable actions involving keyCode
            val releasing = activeHoldActions.entries
                .filter { it.value.mainKey == keyCode || it.value.modKey == keyCode }
                .map { it.key }
            for (act in releasing) {
                activeHoldActions.remove(act)
                dispatch(act, false)
            }
            return true
        }
    }

    /**
     * Shows the interactive Gamepad Key Mapping configuration dialog styled in Dk4Theme.
     */
    fun showMappingDialog(activity: Activity, onDismiss: () -> Unit) {
        fun dp(v: Int) = Dk4Theme.dp(activity, v)
        val btnViews = HashMap<Dk4Action, TextView>()
        var reopen = false

        fun refreshLabels() {
            for ((act, btn) in btnViews) {
                btn.text = getBinding(act).format()
            }
        }

        Dk4Theme.showDialog(
            activity = activity,
            title = "🎮 컨트롤러 키 매핑 설정",
            subtitle = "단일 키 및 2버튼 조합키(예: R1+A, L2+B, L1+R1) 지원",
            useMaxHeight = true,
            footerButtons = listOf(
                Dk4Theme.DialogFooterBtn("기본값 복원", Dk4Theme.BtnStyle.SECONDARY, dismissAfter = true) {
                    resetDefaults()
                    Toast.makeText(activity, "기본 키 매핑으로 복원되었습니다", Toast.LENGTH_SHORT).show()
                    reopen = true
                    showMappingDialog(activity, onDismiss)
                },
                Dk4Theme.DialogFooterBtn("닫기", Dk4Theme.BtnStyle.GOLD, dismissAfter = true)
            ),
            onDismiss = { if (!reopen) onDismiss() }
        ) { body, _, _, _ ->
            for (action in Dk4Action.values()) {
                val card = Dk4Theme.makeCard(activity, Dk4Theme.BG_CARD, Dk4Theme.BORDER_BRASS_DIM, 11, 7)
                val row = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                row.addView(
                    Dk4Theme.makeBodyText(activity, action.label, Dk4Theme.TEXT_PRIMARY, 12.5f),
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) }
                )
                val bindBtn = Dk4Theme.makeButton(activity, getBinding(action).format(), Dk4Theme.BtnStyle.PRIMARY, 11f, 11, 6) {
                    showCaptureDialog(activity, action) { refreshLabels() }
                }
                btnViews[action] = bindBtn
                row.addView(bindBtn)
                card.addView(row)
                body.addView(card, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(5) })
            }
        }
    }

    private fun showCaptureDialog(activity: Activity, action: Dk4Action, onCaptured: () -> Unit) {
        var firstKey = 0
        var l2Down = false
        var r2Down = false
        var captured = false
        var msgView: TextView? = null

        val handle = Dk4Theme.showDialog(
            activity = activity,
            title = "🎮 버튼 입력 대기 중...",
            subtitle = action.label,
            useMaxHeight = false,
            footerButtons = listOf(
                Dk4Theme.DialogFooterBtn("매핑 해제", Dk4Theme.BtnStyle.DANGER, dismissAfter = true) {
                    setBinding(action, KeyChord.UNBOUND)
                    onCaptured()
                },
                Dk4Theme.DialogFooterBtn("취소", Dk4Theme.BtnStyle.SECONDARY, dismissAfter = true)
            )
        ) { body, _, _, _ ->
            val card = Dk4Theme.makeCard(activity, Dk4Theme.BG_CARD_NAVY, Dk4Theme.BORDER_NAVY, 13, 12)
            val tv = Dk4Theme.makeBodyText(
                activity,
                "지정할 컨트롤러 버튼을 누르세요.\n• 단일 키: 버튼 1개를 눌렀다 떼기\n• 조합 키: 첫 버튼을 누른 채 두 번째 버튼 누르기\n  (예: R1 누른 채 A, L1 누른 채 R1)",
                Dk4Theme.TEXT_PRIMARY,
                12.5f
            )
            msgView = tv
            card.addView(tv)
            body.addView(card)
        }

        val dialog = handle.dialog

        fun handleCaptureButton(code: Int, down: Boolean): Boolean {
            if (captured || code !in SUPPORTED_BUTTONS) return false
            if (down) {
                if (firstKey == 0) {
                    firstKey = code
                    msgView?.text = "감지됨: ${buttonName(firstKey)}\n\n그대로 떼면 단일 키, 다른 버튼을 함께 누르면 조합키로 등록됩니다!"
                } else if (code != firstKey) {
                    captured = true
                    val chord = KeyChord(firstKey, code)
                    setBinding(action, chord)
                    Toast.makeText(activity, "${action.label} → ${chord.format()}", Toast.LENGTH_SHORT).show()
                    dialog.dismiss()
                    onCaptured()
                }
            } else {
                if (firstKey != 0 && code == firstKey) {
                    captured = true
                    val chord = KeyChord(0, firstKey)
                    setBinding(action, chord)
                    Toast.makeText(activity, "${action.label} → ${chord.format()}", Toast.LENGTH_SHORT).show()
                    dialog.dismiss()
                    onCaptured()
                }
            }
            return true
        }

        dialog.setOnKeyListener { _, keyCode, event ->
            if (event.repeatCount > 0) return@setOnKeyListener keyCode in SUPPORTED_BUTTONS
            when (event.action) {
                KeyEvent.ACTION_DOWN -> handleCaptureButton(keyCode, true)
                KeyEvent.ACTION_UP -> handleCaptureButton(keyCode, false)
                else -> false
            }
        }

        dialog.window?.decorView?.setOnGenericMotionListener { _, ev ->
            val isJoy = (ev.source and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK ||
                (ev.source and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
            if (isJoy && ev.action == MotionEvent.ACTION_MOVE) {
                val l2 = maxOf(ev.getAxisValue(MotionEvent.AXIS_LTRIGGER), ev.getAxisValue(MotionEvent.AXIS_BRAKE)) > 0.5f
                val r2 = maxOf(ev.getAxisValue(MotionEvent.AXIS_RTRIGGER), ev.getAxisValue(MotionEvent.AXIS_GAS)) > 0.5f
                if (l2 != l2Down) {
                    l2Down = l2
                    handleCaptureButton(KeyEvent.KEYCODE_BUTTON_L2, l2)
                }
                if (r2 != r2Down) {
                    r2Down = r2
                    handleCaptureButton(KeyEvent.KEYCODE_BUTTON_R2, r2)
                }
                true
            } else {
                false
            }
        }
    }
}
