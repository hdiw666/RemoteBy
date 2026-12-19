package com.remoteby.app.input

import android.view.KeyEvent
import com.limelight.nvstream.input.KeyboardPacket

/**
 * Android 物理按键 → Moonlight/evdev 扫描码映射。
 *
 * 串流走 Moonlight 的 sendKeyboardInput(keyMap, direction, modifier, 0)，
 * 其中 keyMap 是 Linux evdev 扫描码（与 GameKeyConfig 里的预设一致）。
 * 这里覆盖 USB/蓝牙键盘与手柄常用键，避免为每种设备硬编码 vendorId。
 */
object PhysicalKeyMap {

    /** 特殊键与常见按键的 evdev 扫描码。 */
    private val special = mapOf(
        KeyEvent.KEYCODE_ESCAPE to 1,
        KeyEvent.KEYCODE_1 to 2, KeyEvent.KEYCODE_2 to 3, KeyEvent.KEYCODE_3 to 4,
        KeyEvent.KEYCODE_4 to 5, KeyEvent.KEYCODE_5 to 6, KeyEvent.KEYCODE_6 to 7,
        KeyEvent.KEYCODE_7 to 8, KeyEvent.KEYCODE_8 to 9, KeyEvent.KEYCODE_9 to 10,
        KeyEvent.KEYCODE_0 to 11,
        KeyEvent.KEYCODE_MINUS to 12, KeyEvent.KEYCODE_EQUALS to 13,
        KeyEvent.KEYCODE_DEL to 14,          // Backspace
        KeyEvent.KEYCODE_TAB to 15,
        KeyEvent.KEYCODE_Q to 16, KeyEvent.KEYCODE_W to 17, KeyEvent.KEYCODE_E to 18,
        KeyEvent.KEYCODE_R to 19, KeyEvent.KEYCODE_T to 20, KeyEvent.KEYCODE_Y to 21,
        KeyEvent.KEYCODE_U to 22, KeyEvent.KEYCODE_I to 23, KeyEvent.KEYCODE_O to 24,
        KeyEvent.KEYCODE_P to 25,
        KeyEvent.KEYCODE_LEFT_BRACKET to 26, KeyEvent.KEYCODE_RIGHT_BRACKET to 27,
        KeyEvent.KEYCODE_ENTER to 28, KeyEvent.KEYCODE_NUMPAD_ENTER to 28,
        KeyEvent.KEYCODE_CTRL_LEFT to 29, KeyEvent.KEYCODE_CTRL_RIGHT to 29,
        KeyEvent.KEYCODE_A to 30, KeyEvent.KEYCODE_S to 31, KeyEvent.KEYCODE_D to 32,
        KeyEvent.KEYCODE_F to 33, KeyEvent.KEYCODE_G to 34, KeyEvent.KEYCODE_H to 35,
        KeyEvent.KEYCODE_J to 36, KeyEvent.KEYCODE_K to 37, KeyEvent.KEYCODE_L to 38,
        KeyEvent.KEYCODE_SEMICOLON to 39, KeyEvent.KEYCODE_APOSTROPHE to 40,
        KeyEvent.KEYCODE_GRAVE to 41,
        KeyEvent.KEYCODE_SHIFT_LEFT to 42, KeyEvent.KEYCODE_SHIFT_RIGHT to 42,
        KeyEvent.KEYCODE_BACKSLASH to 43,
        KeyEvent.KEYCODE_Z to 44, KeyEvent.KEYCODE_X to 45, KeyEvent.KEYCODE_C to 46,
        KeyEvent.KEYCODE_V to 47, KeyEvent.KEYCODE_B to 48, KeyEvent.KEYCODE_N to 49,
        KeyEvent.KEYCODE_M to 50, KeyEvent.KEYCODE_COMMA to 51, KeyEvent.KEYCODE_PERIOD to 52,
        KeyEvent.KEYCODE_SLASH to 53,
        KeyEvent.KEYCODE_ALT_LEFT to 56, KeyEvent.KEYCODE_ALT_RIGHT to 56,
        KeyEvent.KEYCODE_SPACE to 57,
        KeyEvent.KEYCODE_F1 to 59, KeyEvent.KEYCODE_F2 to 60, KeyEvent.KEYCODE_F3 to 61,
        KeyEvent.KEYCODE_F4 to 62, KeyEvent.KEYCODE_F5 to 63, KeyEvent.KEYCODE_F6 to 64,
        KeyEvent.KEYCODE_F7 to 65, KeyEvent.KEYCODE_F8 to 66, KeyEvent.KEYCODE_F9 to 67,
        KeyEvent.KEYCODE_F10 to 68, KeyEvent.KEYCODE_F11 to 87, KeyEvent.KEYCODE_F12 to 88,
        KeyEvent.KEYCODE_META_LEFT to 125, KeyEvent.KEYCODE_META_RIGHT to 125,
        KeyEvent.KEYCODE_DPAD_UP to 200, KeyEvent.KEYCODE_DPAD_DOWN to 208,
        KeyEvent.KEYCODE_DPAD_LEFT to 203, KeyEvent.KEYCODE_DPAD_RIGHT to 205,
        KeyEvent.KEYCODE_MOVE_HOME to 102, KeyEvent.KEYCODE_MOVE_END to 107,
        KeyEvent.KEYCODE_PAGE_UP to 104, KeyEvent.KEYCODE_PAGE_DOWN to 109,
        KeyEvent.KEYCODE_FORWARD_DEL to 111,
        KeyEvent.KEYCODE_INSERT to 110,
        KeyEvent.KEYCODE_NUM to 69, KeyEvent.KEYCODE_NUM_LOCK to 69,
        KeyEvent.KEYCODE_NUMPAD_0 to 82, KeyEvent.KEYCODE_NUMPAD_1 to 79,
        KeyEvent.KEYCODE_NUMPAD_2 to 80, KeyEvent.KEYCODE_NUMPAD_3 to 81,
        KeyEvent.KEYCODE_NUMPAD_4 to 75, KeyEvent.KEYCODE_NUMPAD_5 to 76,
        KeyEvent.KEYCODE_NUMPAD_6 to 77, KeyEvent.KEYCODE_NUMPAD_7 to 71,
        KeyEvent.KEYCODE_NUMPAD_8 to 72, KeyEvent.KEYCODE_NUMPAD_9 to 73,
        KeyEvent.KEYCODE_NUMPAD_MULTIPLY to 55, KeyEvent.KEYCODE_NUMPAD_ADD to 78,
        KeyEvent.KEYCODE_NUMPAD_SUBTRACT to 74, KeyEvent.KEYCODE_NUMPAD_DOT to 83,
        KeyEvent.KEYCODE_NUMPAD_DIVIDE to 98
    )

    /** Android keycode → evdev 扫描码；未映射返回 null。 */
    fun toEvdev(keyCode: Int): Short? = special[keyCode]?.toShort()

    /** 由 event.metaState + 已按下的修饰键计算 Moonlight modifier 位。 */
    fun toModifier(metaState: Int, heldShift: Boolean, heldCtrl: Boolean, heldAlt: Boolean, heldMeta: Boolean): Byte {
        var m = 0
        if (heldShift || (metaState and KeyEvent.META_SHIFT_MASK) != 0) m = m or KeyboardPacket.MODIFIER_SHIFT.toInt()
        if (heldCtrl || (metaState and KeyEvent.META_CTRL_MASK) != 0) m = m or KeyboardPacket.MODIFIER_CTRL.toInt()
        if (heldAlt || (metaState and KeyEvent.META_ALT_MASK) != 0) m = m or KeyboardPacket.MODIFIER_ALT.toInt()
        if (heldMeta || (metaState and KeyEvent.META_META_MASK) != 0) m = m or KeyboardPacket.MODIFIER_META.toInt()
        return m.toByte()
    }

    /** 是否修饰键（用于内部维护按下状态，不单独转发为普通键）。 */
    fun isModifier(keyCode: Int): Boolean = when (keyCode) {
        KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.KEYCODE_SHIFT_RIGHT,
        KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.KEYCODE_CTRL_RIGHT,
        KeyEvent.KEYCODE_ALT_LEFT, KeyEvent.KEYCODE_ALT_RIGHT,
        KeyEvent.KEYCODE_META_LEFT, KeyEvent.KEYCODE_META_RIGHT -> true
        else -> false
    }

    /** 键盘可读名称，用于自检回显。 */
    fun label(keyCode: Int): String = when (keyCode) {
        KeyEvent.KEYCODE_SPACE -> "Space"
        KeyEvent.KEYCODE_ENTER -> "Enter"
        KeyEvent.KEYCODE_DEL -> "Backspace"
        KeyEvent.KEYCODE_FORWARD_DEL -> "Delete"
        KeyEvent.KEYCODE_TAB -> "Tab"
        KeyEvent.KEYCODE_ESCAPE -> "Esc"
        KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.KEYCODE_SHIFT_RIGHT -> "Shift"
        KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.KEYCODE_CTRL_RIGHT -> "Ctrl"
        KeyEvent.KEYCODE_ALT_LEFT, KeyEvent.KEYCODE_ALT_RIGHT -> "Alt"
        KeyEvent.KEYCODE_META_LEFT, KeyEvent.KEYCODE_META_RIGHT -> "Meta"
        KeyEvent.KEYCODE_DPAD_UP -> "↑"
        KeyEvent.KEYCODE_DPAD_DOWN -> "↓"
        KeyEvent.KEYCODE_DPAD_LEFT -> "←"
        KeyEvent.KEYCODE_DPAD_RIGHT -> "→"
        else -> KeyEvent.keyCodeToString(keyCode).removePrefix("KEYCODE_")
    }
}
