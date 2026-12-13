package com.remoteby.app.data

import com.remoteby.app.util.L10n

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * 单个串流游戏按键：可映射到键盘按键或鼠标按键。
 * x/y 为画布归一化坐标（0..1）；小于 0 表示未设置，解析时补全为预设位置。
 * size 为尺寸倍率，shape 为圆/方，alpha 为透明度。
 */
@Serializable
data class GameKeyBinding(
    val id: String,
    val label: String,
    val keyCode: Short = 0,
    val modifier: Byte = 0,
    val mouseButton: Byte? = null,
    val x: Float = -1f,
    val y: Float = -1f,
    val size: Float = 1f,
    val shape: String = "round",
    val alpha: Float = 0.72f,
    /** 控件类型：key=按键 / stick=模拟摇杆（手柄轴） / stick_wasd=WASD 键盘摇杆。 */
    val kind: String = "key",
    /** 摇杆索引：0=左摇杆，1=右摇杆（仅摇杆类型有效）。 */
    val stickIndex: Int = 0
) {
    val isStick: Boolean get() = kind == "stick" || kind == "stick_wasd"
    /** PC 游戏预设用 WASD 按键数据驱动摇杆，而不是虚拟手柄轴。 */
    val isWasdStick: Boolean get() = kind == "stick_wasd"
}

/** 键位方案：可来自内置预设，也可为用户另存的自定义方案。 */
@Serializable
data class GameKeyConfig(
    val presetId: String = "xbox",
    val schemeName: String = "",
    val bindings: List<GameKeyBinding> = emptyList()
)

/** 内置预设与键位选项。 */
object GameKeyPresets {
    const val XBOX = "xbox"
    const val PS = "ps"
    const val NS = "ns"
    const val PC = "pc"

    /** 经典手柄布局的归一化坐标，供预设与旧存档补全位置。 */
    private val positions: Map<String, Pair<Float, Float>> = mapOf(
        "up" to (0.20f to 0.26f),
        "down" to (0.20f to 0.68f),
        "left" to (0.08f to 0.47f),
        "right" to (0.32f to 0.47f),
        "y" to (0.70f to 0.26f),
        "x" to (0.58f to 0.47f),
        "b" to (0.82f to 0.47f),
        "a" to (0.70f to 0.68f),
        "lt" to (0.14f to 0.07f),
        "lb" to (0.33f to 0.07f),
        "view" to (0.50f to 0.07f),
        "menu" to (0.63f to 0.07f),
        "rb" to (0.78f to 0.07f),
        "rt" to (0.94f to 0.07f),
        "lstick" to (0.16f to 0.60f),
        "rstick" to (0.72f to 0.80f)
    )

    val ids = listOf(XBOX, PS, NS, PC)

    fun label(id: String): String = when (id) {
        XBOX -> L10n.pick("Xbox 手柄", "Xbox Controller")
        PS -> L10n.pick("PS 手柄", "PS Controller")
        NS -> L10n.pick("NS 手柄", "NS Controller")
        PC -> L10n.pick("PC 游戏", "PC Games")
        CUSTOM -> L10n.pick("自定义", "Custom")
        else -> L10n.pick("自定义", "Custom")
    }

    const val CUSTOM = "custom"

    private fun binding(id: String, label: String, keyCode: Short, modifier: Byte = 0) =
        GameKeyBinding(id = id, label = label, keyCode = keyCode, modifier = modifier)

    private fun mouse(id: String, label: String, button: Byte) =
        GameKeyBinding(id = id, label = label, mouseButton = button)

    /** 生成预设；键位沿用 Moonlight 的键盘扫描码，鼠标按键单独标记。 */
    fun preset(id: String): GameKeyConfig {
        val base = when (id) {
            PS -> GameKeyConfig(PS, "", listOf(
                binding("a", "✕", 57), binding("b", "○", 1),
                binding("x", "□", 16), binding("y", "△", 18),
                binding("lb", "L1", 30), binding("rb", "R1", 32),
                binding("lt", "L2", 44), binding("rt", "R2", 46),
                binding("up", "↑", 200, 16), binding("down", "↓", 208, 16),
                binding("left", "←", 203, 16), binding("right", "→", 205, 16),
                binding("view", L10n.pick("分享", "Share"), 15), binding("menu", L10n.pick("选项", "Options"), 28)
            ))

            NS -> GameKeyConfig(NS, "", listOf(
                binding("a", "A", 57), binding("b", "B", 1),
                binding("x", "X", 16), binding("y", "Y", 18),
                binding("lb", "L", 30), binding("rb", "R", 32),
                binding("lt", "ZL", 44), binding("rt", "ZR", 46),
                binding("up", "↑", 200, 16), binding("down", "↓", 208, 16),
                binding("left", "←", 203, 16), binding("right", "→", 205, 16),
                binding("view", "-", 12), binding("menu", "+", 13)
            ))

            PC -> GameKeyConfig(PC, "", listOf(
                mouse("a", L10n.pick("左键", "Left click"), 1), mouse("b", L10n.pick("右键", "Right click"), 3),
                mouse("x", L10n.pick("中键", "Middle click"), 2), binding("y", L10n.pick("空格", "Space"), 57),
                binding("lb", "Q", 16), binding("rb", "E", 18),
                binding("lt", "Shift", 42), binding("rt", "Ctrl", 29),
                binding("up", "W", 17), binding("down", "S", 31),
                binding("left", "A", 30), binding("right", "D", 32),
                binding("view", "Tab", 15), binding("menu", "Esc", 1)
            ))

            else -> GameKeyConfig(XBOX, "", listOf(
                binding("a", "A", 57), binding("b", "B", 1),
                binding("x", "X", 16), binding("y", "Y", 18),
                binding("lb", "LB", 30), binding("rb", "RB", 32),
                binding("lt", "LT", 44), binding("rt", "RT", 46),
                binding("up", "↑", 200, 16), binding("down", "↓", 208, 16),
                binding("left", "←", 203, 16), binding("right", "→", 205, 16),
                binding("view", L10n.pick("视图", "View"), 15), binding("menu", L10n.pick("菜单", "Menu"), 28)
            ))
        }
        // 为每个预设补充左右模拟摇杆（参考 moonlight-qt 的手柄布局）。
        // PC 游戏场景没有手柄协议，摇杆改为发送 WASD 按键数据。
        val sticks = if (id == PC) listOf(
            GameKeyBinding(id = "lstick", label = L10n.pick("左摇杆", "Left stick"), kind = "stick_wasd", stickIndex = 0, size = 1.6f),
            GameKeyBinding(id = "rstick", label = L10n.pick("右摇杆", "Right stick"), kind = "stick_wasd", stickIndex = 1, size = 1.6f)
        ) else listOf(
            GameKeyBinding(id = "lstick", label = L10n.pick("左摇杆", "Left stick"), kind = "stick", stickIndex = 0, size = 1.6f),
            GameKeyBinding(id = "rstick", label = L10n.pick("右摇杆", "Right stick"), kind = "stick", stickIndex = 1, size = 1.6f)
        )
        val withSticks = base.copy(bindings = base.bindings + sticks)
        return withPositions(withSticks)
    }

    /** 为缺少坐标的绑定补全默认位置（兼容旧存档与新增键位）。 */
    fun withPositions(config: GameKeyConfig): GameKeyConfig = config.copy(
        bindings = config.bindings.map { b ->
            if (b.x >= 0f && b.y >= 0f) b
            else {
                val p = positions[b.id] ?: (0.5f to 0.5f)
                b.copy(x = p.first, y = p.second)
            }
        }
    )

    data class KeyOption(
        val label: String,
        val keyCode: Short = 0,
        val modifier: Byte = 0,
        val mouseButton: Byte? = null
    )

    /** 键位选择器提供的常用按键。 */
    fun keyOptions(): List<KeyOption> = listOf(
        KeyOption(L10n.pick("空格 Space", "Space"), 57), KeyOption("Esc", 1),
        KeyOption("Enter", 28), KeyOption("Tab", 15),
        KeyOption("Q", 16), KeyOption("W", 17), KeyOption("E", 18), KeyOption("R", 19),
        KeyOption("A", 30), KeyOption("S", 31), KeyOption("D", 32), KeyOption("F", 33),
        KeyOption("Z", 44), KeyOption("X", 45), KeyOption("C", 46), KeyOption("V", 47),
        KeyOption("Shift", 42), KeyOption("Ctrl", 29), KeyOption("Alt", 56),
        KeyOption("-", 12), KeyOption("=", 13),
        KeyOption("↑", 200, 16), KeyOption("↓", 208, 16),
        KeyOption("←", 203, 16), KeyOption("→", 205, 16),
        KeyOption(L10n.pick("鼠标左键", "Left mouse button"), mouseButton = 1), KeyOption(L10n.pick("鼠标中键", "Middle mouse button"), mouseButton = 2),
        KeyOption(L10n.pick("鼠标右键", "Right mouse button"), mouseButton = 3)
    )

    /** Android KeyEvent keycode → 键位选项，供“录制按键”把物理键盘按键映射为 Moonlight 键码。 */
    private val letterEvdev = mapOf(
        'A' to 30, 'B' to 48, 'C' to 46, 'D' to 32, 'E' to 18, 'F' to 33,
        'G' to 34, 'H' to 35, 'I' to 23, 'J' to 36, 'K' to 37, 'L' to 38,
        'M' to 50, 'N' to 49, 'O' to 24, 'P' to 25, 'Q' to 16, 'R' to 19,
        'S' to 31, 'T' to 20, 'U' to 22, 'V' to 47, 'W' to 17, 'X' to 45,
        'Y' to 21, 'Z' to 44
    )

    fun androidKeyToOption(keyCode: Int): KeyOption? = when (keyCode) {
        62 -> KeyOption(L10n.pick("空格 Space", "Space"), 57)
        111 -> KeyOption("Esc", 1)
        66 -> KeyOption("Enter", 28)
        61 -> KeyOption("Tab", 15)
        19 -> KeyOption("↑", 200, 16)
        20 -> KeyOption("↓", 208, 16)
        21 -> KeyOption("←", 203, 16)
        22 -> KeyOption("→", 205, 16)
        59, 60 -> KeyOption("Shift", 42)
        113, 114 -> KeyOption("Ctrl", 29)
        57, 58 -> KeyOption("Alt", 56)
        69 -> KeyOption("-", 12)
        70 -> KeyOption("=", 13)
        in 29..54 -> {
            val letter = ('A'.code + (keyCode - 29)).toChar()
            letterEvdev[letter]?.let { KeyOption(letter.toString(), it.toShort()) }
        }
        else -> null
    }

    private val json = Json { ignoreUnknownKeys = true }

    fun parse(raw: String?): GameKeyConfig {
        if (raw.isNullOrBlank()) return preset(XBOX)
        val parsed = runCatching { json.decodeFromString<GameKeyConfig>(raw) }
            .getOrNull()
            ?.takeIf { it.bindings.isNotEmpty() }
            ?: return preset(XBOX)
        return withPositions(parsed)
    }

    fun encode(config: GameKeyConfig): String = json.encodeToString(withPositions(config))

    fun describe(binding: GameKeyBinding): String {
        if (binding.isStick) {
            val side = if (binding.stickIndex == 1) L10n.pick("右摇杆", "Right stick") else L10n.pick("左摇杆", "Left stick")
            return if (binding.isWasdStick) "$side(WASD)" else "$side(${if (binding.stickIndex == 1) "RX/RY" else "LX/LY"})"
        }
        binding.mouseButton?.let { button ->
            return when (button) {
                1.toByte() -> L10n.pick("鼠标左键", "Left mouse button")
                2.toByte() -> L10n.pick("鼠标中键", "Middle mouse button")
                3.toByte() -> L10n.pick("鼠标右键", "Right mouse button")
                else -> L10n.pick("鼠标 $button", "Mouse $button")
            }
        }
        return keyOptions().firstOrNull { it.keyCode == binding.keyCode && it.modifier == binding.modifier }?.label
            ?: if (binding.keyCode.toInt() == 0) L10n.pick("未设置", "Unset") else L10n.pick("按键 ${binding.keyCode}", "Key ${binding.keyCode}")
    }
}
