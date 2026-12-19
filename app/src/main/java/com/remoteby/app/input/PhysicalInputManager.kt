package com.remoteby.app.input

import android.content.Context
import android.hardware.input.InputManager
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import com.limelight.nvstream.input.ControllerPacket
import com.limelight.nvstream.input.KeyboardPacket
import com.remoteby.app.util.AppLogger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 实体（OTG/蓝牙）手柄与键盘输入路由。
 *
 * 设计目标：
 * - 通用：只用 Android 标准 keycode / MotionEvent 轴，不针对具体 vendorId 硬编码，
 *   因此 Xbox / PS / Switch / 通用 HID 手柄与任意蓝牙键盘都能被识别。
 * - 无侵入：默认开关关闭；只有串流页在 STREAMING 阶段注册 sink 且开关打开时才转发，
 *   并且按键事件返回 false（不吞），保证系统输入法/导航不受影响。
 * - 可自检：维护设备列表与最近事件回显；即使没有设备，也可用 injectTest() 走一遍
 *   完整链路验证映射与 sink 是否打通。
 */
object PhysicalInputManager {

    private const val TAG = "PHYIN"

    /** 设备简要信息，供自检面板显示。 */
    data class DeviceInfo(
        val name: String,
        val gamepad: Boolean,
        val keyboard: Boolean,
        val axisCount: Int,
        val keyCount: Int
    )

    /** 单条事件回显。 */
    data class EventEcho(
        val source: String,   // KEY / PAD / SYS
        val name: String,
        val detail: String,
        val consumed: Boolean
    )

    /** 事件消费端：由串流页实现，把标准事件送入 StreamManager。 */
    interface Sink {
        fun onKey(keyCode: Int, down: Boolean, evdev: Short?, modifier: Byte): Boolean
        fun onPadButton(bit: Int, down: Boolean): Boolean
        fun onPadStick(stickIndex: Int, x: Float, y: Float): Boolean
        fun onPadTrigger(left: Float, right: Float): Boolean
    }

    // ===== 开关与 sink =====
    @Volatile
    var keyboardEnabled: Boolean = false
    @Volatile
    var gamepadEnabled: Boolean = false

    @Volatile
    private var sink: Sink? = null

    fun registerSink(newSink: Sink) {
        sink = newSink
        AppLogger.i(TAG, "输入 sink 已注册")
    }

    fun unregisterSink(who: Sink) {
        if (sink === who) {
            sink = null
            heldKeys.clear()
            heldMods.clear()
            AppLogger.i(TAG, "输入 sink 已注销")
        }
    }

    // ===== 自检数据 =====
    private val _devices = MutableStateFlow<List<DeviceInfo>>(emptyList())
    val devices: StateFlow<List<DeviceInfo>> = _devices.asStateFlow()

    private val _echoes = MutableStateFlow<List<EventEcho>>(emptyList())
    val echoes: StateFlow<List<EventEcho>> = _echoes.asStateFlow()

    private val heldKeys = mutableSetOf<Int>()
    private val heldMods = mutableSetOf<Int>()
    private val echoLock = Any()
    private val echoBuffer = ArrayDeque<EventEcho>()

    private fun echo(source: String, name: String, detail: String, consumed: Boolean) {
        synchronized(echoLock) {
            echoBuffer.addLast(EventEcho(source, name, detail, consumed))
            while (echoBuffer.size > 40) echoBuffer.removeFirst()
            _echoes.value = echoBuffer.toList()
        }
    }

    /** 刷新已连接输入设备列表；可在自检面板打开时调用。 */
    fun refreshDevices(context: Context) {
        try {
            val im = context.getSystemService(Context.INPUT_SERVICE) as? InputManager
            val ids: IntArray = im?.inputDeviceIds ?: intArrayOf()
            // IntArray 没有 mapNotNull 扩展，先转 Iterable
            val all = ids.asIterable().mapNotNull { id -> im?.getInputDevice(id) }
            val list = all.filter { it.id > 0 }
                .map { d ->
                    val gamepad = (d.sources and InputDevice.SOURCE_GAMEPAD) != 0 ||
                        (d.sources and InputDevice.SOURCE_JOYSTICK) != 0
                    val keyboard = (d.sources and InputDevice.SOURCE_KEYBOARD) != 0
                    DeviceInfo(
                        name = d.name ?: "Unknown",
                        gamepad = gamepad,
                        keyboard = keyboard,
                        axisCount = d.motionRanges.size,
                        keyCount = countGamepadKeys(d)
                    )
                }
                .sortedByDescending { it.gamepad }
            _devices.value = list
            val summary = list.joinToString { it.name }
            AppLogger.i(TAG, "刷新输入设备 ${list.size} 个: $summary")
        } catch (t: Throwable) {
            AppLogger.w(TAG, "刷新设备失败: ${t.message}")
        }
    }

    /** 统计手柄常见按键数量，用于自检展示（Android 无直接 API，逐键探测）。 */
    private fun countGamepadKeys(device: InputDevice): Int {
        val candidates = intArrayOf(
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BUTTON_X,
            KeyEvent.KEYCODE_BUTTON_Y, KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_R1,
            KeyEvent.KEYCODE_BUTTON_L2, KeyEvent.KEYCODE_BUTTON_R2,
            KeyEvent.KEYCODE_BUTTON_THUMBL, KeyEvent.KEYCODE_BUTTON_THUMBR,
            KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_BUTTON_SELECT,
            KeyEvent.KEYCODE_BUTTON_MODE, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT
        )
        return candidates.count { key -> runCatching { device.hasKeys(key)[0] }.getOrDefault(false) }
    }

    // ===== 键盘事件 =====
    /**
     * 由 Activity.dispatchKeyEvent 调用。返回 true 表示消费掉事件（不再传给 IME）；
     * 这里始终把控制权交回系统（返回 false），只有在串流注册了 sink 且 enabled 时才转发。
     */
    fun onKeyEvent(event: KeyEvent): Boolean {
        val kc = event.keyCode
        val down = event.action == KeyEvent.ACTION_DOWN
        val fromGamepad = isGamepadKey(kc) ||
            (event.source and InputDevice.SOURCE_GAMEPAD) != 0 ||
            (event.source and InputDevice.SOURCE_JOYSTICK) != 0

        // 修饰键状态维护（无论来源）
        if (PhysicalKeyMap.isModifier(kc)) {
            if (down) heldMods.add(kc) else heldMods.remove(kc)
        }

        var consumed = false
        val active = sink
        if (active != null) {
            if (fromGamepad && gamepadEnabled) {
                // L2/R2 关键事件走扳机（0/1），其余走按钮位
                if (kc == KeyEvent.KEYCODE_BUTTON_L2 || kc == KeyEvent.KEYCODE_BUTTON_R2) {
                    val left = if (kc == KeyEvent.KEYCODE_BUTTON_L2 && down) 1f else 0f
                    val right = if (kc == KeyEvent.KEYCODE_BUTTON_R2 && down) 1f else 0f
                    consumed = active.onPadTrigger(left, right)
                    echo("PAD", KeyEvent.keyCodeToString(kc).removePrefix("KEYCODE_"),
                        "扳机 ${if (down) "按下" else "抬起"}", consumed)
                } else {
                    val bit = gamepadKeyToFlag(kc)
                    if (bit != 0) {
                        consumed = active.onPadButton(bit, down)
                        echo("PAD", KeyEvent.keyCodeToString(kc).removePrefix("KEYCODE_"),
                            if (down) "按下" else "抬起", consumed)
                    }
                }
            } else if (!fromGamepad && keyboardEnabled) {
                // 普通键盘：按下/抬起都转发，长按由系统重复事件自然处理
                if (PhysicalKeyMap.isModifier(kc)) {
                    if (down) heldKeys.add(kc) else heldKeys.remove(kc)
                }
                val evdev = PhysicalKeyMap.toEvdev(kc)
                val modifier = PhysicalKeyMap.toModifier(event.metaState,
                    heldMods.any { it == KeyEvent.KEYCODE_SHIFT_LEFT || it == KeyEvent.KEYCODE_SHIFT_RIGHT },
                    heldMods.any { it == KeyEvent.KEYCODE_CTRL_LEFT || it == KeyEvent.KEYCODE_CTRL_RIGHT },
                    heldMods.any { it == KeyEvent.KEYCODE_ALT_LEFT || it == KeyEvent.KEYCODE_ALT_RIGHT },
                    heldMods.any { it == KeyEvent.KEYCODE_META_LEFT || it == KeyEvent.KEYCODE_META_RIGHT })
                consumed = active.onKey(kc, down, evdev, modifier)
                echo("KEY", PhysicalKeyMap.label(kc),
                    "evdev=${evdev ?: "--"} mod=$modifier ${if (down) "↓" else "↑"}", consumed)
            }
        }

        // 若在自检面板（无 sink）也想看事件，补一条只读回显
        if (active == null && down) {
            echo(if (fromGamepad) "PAD" else "KEY",
                KeyEvent.keyCodeToString(kc).removePrefix("KEYCODE_"),
                "仅检测（未连接串流）", false)
        }
        return consumed
    }

    // ===== 手柄轴事件 =====
    /** 由 Activity.dispatchGenericMotionEvent 调用。 */
    fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (event.action != MotionEvent.ACTION_MOVE) return false
        val src = event.source
        val isPad = (src and InputDevice.SOURCE_JOYSTICK) != 0 ||
            (src and InputDevice.SOURCE_GAMEPAD) != 0
        if (!isPad) return false

        val active = sink ?: run {
            echo("PAD", "轴事件", "仅检测（未连接串流）", false)
            return false
        }
        if (!gamepadEnabled) return false

        val deadzone = 0.12f
        val lx = applyDeadzone(event.getAxisValue(MotionEvent.AXIS_X), deadzone)
        val ly = applyDeadzone(event.getAxisValue(MotionEvent.AXIS_Y), deadzone)
        // 不同手柄右摇杆轴不同：优先 Z/RZ，缺失则 RX/RY
        val rxRaw = axisOr(event, MotionEvent.AXIS_Z, MotionEvent.AXIS_RX)
        val ryRaw = axisOr(event, MotionEvent.AXIS_RZ, MotionEvent.AXIS_RY)
        val rx = applyDeadzone(rxRaw, deadzone)
        val ry = applyDeadzone(ryRaw, deadzone)
        val lt = trigger(event, MotionEvent.AXIS_LTRIGGER, MotionEvent.AXIS_BRAKE)
        val rt = trigger(event, MotionEvent.AXIS_RTRIGGER, MotionEvent.AXIS_GAS)

        var consumed = false
        if (lx != 0f || ly != 0f || rx != 0f || ry != 0f) {
            // 左摇杆：屏幕坐标 y 向下为正 → 转成向上为正（与 sendStick 一致）
            consumed = active.onPadStick(0, lx, -ly) || consumed
            consumed = active.onPadStick(1, rx, -ry) || consumed
        }
        if (lt != 0f || rt != 0f) {
            consumed = active.onPadTrigger(lt, rt) || consumed
        }
        echo("PAD", "摇杆/扳机",
            "L=%.2f,%.2f R=%.2f,%.2f LT=%.2f RT=%.2f".format(lx, ly, rx, ry, lt, rt), consumed)
        return consumed
    }

    private fun axisOr(event: MotionEvent, primary: Int, fallback: Int): Float {
        val p = event.getAxisValue(primary)
        val hasPrimary = event.device?.getMotionRange(primary, event.source) != null
        return if (p != 0f || !hasPrimary) p else event.getAxisValue(fallback)
    }

    private fun trigger(event: MotionEvent, vararg axes: Int): Float {
        axes.forEach { axis ->
            val v = event.getAxisValue(axis)
            if (v > 0f) return v.coerceIn(0f, 1f)
        }
        return 0f
    }

    private fun applyDeadzone(v: Float, dz: Float): Float {
        if (kotlin.math.abs(v) < dz) return 0f
        return ((v - Math.signum(v) * dz) / (1f - dz)).coerceIn(-1f, 1f)
    }

    // ===== 映射 =====
    private fun isGamepadKey(kc: Int): Boolean = when (kc) {
        KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BUTTON_X,
        KeyEvent.KEYCODE_BUTTON_Y, KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_R1,
        KeyEvent.KEYCODE_BUTTON_L2, KeyEvent.KEYCODE_BUTTON_R2,
        KeyEvent.KEYCODE_BUTTON_THUMBL, KeyEvent.KEYCODE_BUTTON_THUMBR,
        KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_BUTTON_SELECT,
        KeyEvent.KEYCODE_BUTTON_MODE, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
        KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> true
        else -> false
    }

    private fun gamepadKeyToFlag(kc: Int): Int = when (kc) {
        KeyEvent.KEYCODE_BUTTON_A -> ControllerPacket.A_FLAG
        KeyEvent.KEYCODE_BUTTON_B -> ControllerPacket.B_FLAG
        KeyEvent.KEYCODE_BUTTON_X -> ControllerPacket.X_FLAG
        KeyEvent.KEYCODE_BUTTON_Y -> ControllerPacket.Y_FLAG
        KeyEvent.KEYCODE_BUTTON_L1 -> ControllerPacket.LB_FLAG
        KeyEvent.KEYCODE_BUTTON_R1 -> ControllerPacket.RB_FLAG
        KeyEvent.KEYCODE_BUTTON_THUMBL -> ControllerPacket.LS_CLK_FLAG
        KeyEvent.KEYCODE_BUTTON_THUMBR -> ControllerPacket.RS_CLK_FLAG
        KeyEvent.KEYCODE_BUTTON_START -> ControllerPacket.PLAY_FLAG
        KeyEvent.KEYCODE_BUTTON_SELECT -> ControllerPacket.BACK_FLAG
        KeyEvent.KEYCODE_BUTTON_MODE -> ControllerPacket.SPECIAL_BUTTON_FLAG
        KeyEvent.KEYCODE_DPAD_UP -> ControllerPacket.UP_FLAG
        KeyEvent.KEYCODE_DPAD_DOWN -> ControllerPacket.DOWN_FLAG
        KeyEvent.KEYCODE_DPAD_LEFT -> ControllerPacket.LEFT_FLAG
        KeyEvent.KEYCODE_DPAD_RIGHT -> ControllerPacket.RIGHT_FLAG
        else -> 0
    }

    /** 无设备时的自检：注入一次完整链路事件（键盘 A + 手柄 A + 左摇杆），验证映射是否打通。 */
    fun injectTest() {
        echo("SYS", "注入测试", "开始模拟：键盘 A / 手柄 A / 左摇杆右上", false)
        val s = sink
        if (s == null) {
            echo("SYS", "注入测试", "未连接串流，只能验证事件通道；进入串流后再试可验证下发", false)
            return
        }
        val evdev = PhysicalKeyMap.toEvdev(KeyEvent.KEYCODE_A)
        s.onKey(KeyEvent.KEYCODE_A, true, evdev, 0)
        s.onKey(KeyEvent.KEYCODE_A, false, evdev, 0)
        s.onPadButton(ControllerPacket.A_FLAG, true)
        s.onPadButton(ControllerPacket.A_FLAG, false)
        s.onPadStick(0, 0.7f, 0.4f)
        s.onPadTrigger(0.6f, 0.2f)
        echo("SYS", "注入测试", "已向 sink 下发 5 条测试事件，检查远端是否有反应", true)
    }
}
