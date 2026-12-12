package com.remoteby.app.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

/** 手动取色主题：关闭动态配色或系统不支持时，按用户选的主色生成一套协调的 M3 配色。 */
object ManualThemes {
    const val PURPLE = "purple"
    const val BLUE = "blue"
    const val TEAL = "teal"
    const val GREEN = "green"
    const val ORANGE = "orange"
    const val PINK = "pink"
    const val RED = "red"
    const val INDIGO = "indigo"

    val ids = listOf(PURPLE, BLUE, TEAL, GREEN, ORANGE, PINK, RED, INDIGO)

    fun seedOf(id: String): Color = when (id) {
        BLUE -> Color(0xFF3B82F6)
        TEAL -> Color(0xFF00897B)
        GREEN -> Color(0xFF2E7D32)
        ORANGE -> Color(0xFFEF6C00)
        PINK -> Color(0xFFD81B60)
        RED -> Color(0xFFC62828)
        INDIGO -> Color(0xFF3F51B5)
        else -> Color(0xFF6750A4)
    }

    fun scheme(id: String, dark: Boolean): ColorScheme {
        val seed = seedOf(id)
        return if (dark) darkColorScheme(
            primary = seed.lighten(0.28f),
            onPrimary = Color.Black,
            primaryContainer = seed.darken(0.62f),
            onPrimaryContainer = seed.lighten(0.78f),
            secondary = seed.lighten(0.12f),
            onSecondary = Color.Black,
            secondaryContainer = seed.darken(0.72f),
            onSecondaryContainer = seed.lighten(0.70f),
            tertiary = seed.shiftHue(24f).lighten(0.20f),
            tertiaryContainer = seed.shiftHue(24f).darken(0.70f),
        ) else lightColorScheme(
            primary = seed,
            onPrimary = Color.White,
            primaryContainer = seed.lighten(0.88f),
            onPrimaryContainer = seed.darken(0.55f),
            secondary = seed.darken(0.12f),
            onSecondary = Color.White,
            secondaryContainer = seed.lighten(0.90f),
            onSecondaryContainer = seed.darken(0.60f),
            tertiary = seed.shiftHue(24f),
            tertiaryContainer = seed.shiftHue(24f).lighten(0.88f),
        )
    }

    private fun Color.mix(target: Color, amount: Float): Color = Color(
        red = red + (target.red - red) * amount,
        green = green + (target.green - green) * amount,
        blue = blue + (target.blue - blue) * amount,
        alpha = alpha
    )

    private fun Color.lighten(amount: Float): Color = mix(Color.White, amount)
    private fun Color.darken(amount: Float): Color = mix(Color.Black, amount)

    /** 在 RGB 上作简单色相偏移，用于派生 tertiary。 */
    private fun Color.shiftHue(degrees: Float): Color {
        val r = red; val g = green; val b = blue
        val max = maxOf(r, g, b); val min = minOf(r, g, b)
        val delta = max - min
        if (delta == 0f) return this
        val h = when (max) {
            r -> ((g - b) / delta) % 6f
            g -> (b - r) / delta + 2f
            b -> (r - g) / delta + 4f
            else -> 0f
        } * 60f
        val newH = ((h + degrees) % 360f + 360f) % 360f
        val s = if (max == 0f) 0f else delta / max
        val v = max
        return Color.hsv(newH, s, v, alpha)
    }
}

// Material Design 3 基准色（紫罗兰）
val Purple40 = Color(0xFF6750A4)
val Purple80 = Color(0xFFD0BCFF)
val PurpleGrey40 = Color(0xFF625B71)
val PurpleGrey80 = Color(0xFFCCC2DC)
val Pink40 = Color(0xFF7D5260)
val Pink80 = Color(0xFFEFB8C8)

// 业务强调色：VNC 偏蓝，SSH 偏青
val VncBlue = Color(0xFF00639B)
val VncBlueDark = Color(0xFF82CAFF)
val SshTeal = Color(0xFF006A6A)
val SshTealDark = Color(0xFF6EE7E7)
