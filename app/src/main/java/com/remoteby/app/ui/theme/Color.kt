package com.remoteby.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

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

/**
 * 界面风格。三种风格共用 M3 组件，但配色与形状不同：
 * - MD3：系统动态取色 / 手动配色的标准 Material 3（圆角柔和）；
 * - 流畅(fluid)：高对比、紧凑小圆角，减少圆角与层次带来的合成开销，视觉更利落；
 * - 经典安卓(classic)：低版本 Android 风格（Holo 蓝 + 近直角），怀旧且界面更"实"。
 */
object ThemeStyles {
    const val MD3 = "md3"
    const val FLUID = "fluid"
    const val CLASSIC = "classic"
    val ids = listOf(MD3, FLUID, CLASSIC)

    val md3Shapes = Shapes() // M3 默认圆角

    // 流畅主题：统一收小圆角，减少大圆角裁剪带来的过度绘制
    val fluidShapes = Shapes(
        extraSmall = RoundedCornerShape(2.dp),
        small = RoundedCornerShape(4.dp),
        medium = RoundedCornerShape(8.dp),
        large = RoundedCornerShape(12.dp),
        extraLarge = RoundedCornerShape(16.dp)
    )

    // 经典主题：近直角的低版本观感
    val classicShapes = Shapes(
        extraSmall = RoundedCornerShape(0.dp),
        small = RoundedCornerShape(2.dp),
        medium = RoundedCornerShape(2.dp),
        large = RoundedCornerShape(4.dp),
        extraLarge = RoundedCornerShape(4.dp)
    )

    fun shapesOf(style: String): Shapes = when (style) {
        FLUID -> fluidShapes
        CLASSIC -> classicShapes
        else -> md3Shapes
    }

    /**
     * 经典安卓(Holo)风格的固定配色，不参与动态取色。
     * 注意：必须把 surfaceContainer 系列与 secondary/tertiaryContainer 一并显式定义。
     * 否则 M3 组件（NavigationRail 左栏、FilledTonalButton 发现/搜索按钮等）会回退到
     * 基于默认 primary 派生的容器色（紫系），与本主题主色不符，出现"部分 UI 没跟上主题"。
     */
    fun classicScheme(dark: Boolean): ColorScheme = if (dark) darkColorScheme(
        primary = Color(0xFF33B5E5),
        onPrimary = Color.Black,
        primaryContainer = Color(0xFF005780),
        onPrimaryContainer = Color(0xFFB3E5FC),
        secondary = Color(0xFF9CCC65),
        onSecondary = Color.Black,
        secondaryContainer = Color(0xFF33691E),
        onSecondaryContainer = Color(0xFFDCEDC8),
        tertiary = Color(0xFFFFBB33),
        onTertiary = Color.Black,
        tertiaryContainer = Color(0xFF7A5C00),
        onTertiaryContainer = Color(0xFFFFE082),
        error = Color(0xFFFF8A80),
        onError = Color(0xFF370B0B),
        errorContainer = Color(0xFF8B0000),
        onErrorContainer = Color(0xFFFFD4D4),
        background = Color(0xFF1A1A1A),
        onBackground = Color(0xFFE0E0E0),
        surface = Color(0xFF242424),
        onSurface = Color(0xFFE0E0E0),
        surfaceVariant = Color(0xFF303030),
        onSurfaceVariant = Color(0xFFBDBDBD),
        surfaceTint = Color(0xFF33B5E5),
        surfaceContainerLowest = Color(0xFF121212),
        surfaceContainerLow = Color(0xFF1E1E1E),
        surfaceContainer = Color(0xFF242424),
        surfaceContainerHigh = Color(0xFF2C2C2C),
        surfaceContainerHighest = Color(0xFF353535),
        inverseSurface = Color(0xFFE0E0E0),
        inverseOnSurface = Color(0xFF303030),
        inversePrimary = Color(0xFF005780),
        outline = Color(0xFF616161),
        outlineVariant = Color(0xFF424242),
        scrim = Color.Black
    ) else lightColorScheme(
        primary = Color(0xFF0099CC),
        onPrimary = Color.White,
        primaryContainer = Color(0xFFB3E5FC),
        onPrimaryContainer = Color(0xFF003C57),
        secondary = Color(0xFF689F38),
        onSecondary = Color.White,
        secondaryContainer = Color(0xFFDCEDC8),
        onSecondaryContainer = Color(0xFF1B5E20),
        tertiary = Color(0xFFFF8800),
        onTertiary = Color.White,
        tertiaryContainer = Color(0xFFFFE0B2),
        onTertiaryContainer = Color(0xFF7A4F01),
        error = Color(0xFFB3261E),
        onError = Color.White,
        errorContainer = Color(0xFFFFDAD4),
        onErrorContainer = Color(0xFF410E0B),
        background = Color(0xFFF5F5F5),
        onBackground = Color(0xFF212121),
        surface = Color(0xFFFFFFFF),
        onSurface = Color(0xFF212121),
        surfaceVariant = Color(0xFFECEFF1),
        onSurfaceVariant = Color(0xFF546E7A),
        surfaceTint = Color(0xFF0099CC),
        surfaceContainerLowest = Color(0xFFFFFFFF),
        surfaceContainerLow = Color(0xFFF7F7F7),
        surfaceContainer = Color(0xFFF0F0F0),
        surfaceContainerHigh = Color(0xFFE8E8E8),
        surfaceContainerHighest = Color(0xFFE0E0E0),
        inverseSurface = Color(0xFF303030),
        inverseOnSurface = Color(0xFFF5F5F5),
        inversePrimary = Color(0xFFB3E5FC),
        outline = Color(0xFF90A4AE),
        outlineVariant = Color(0xFFCFD8DC),
        scrim = Color.Black
    )

    /** 流畅主题：高对比冷色调，层次更扁平。容器色槽同样必须显式定义，理由见 classicScheme。 */
    fun fluidScheme(dark: Boolean): ColorScheme = if (dark) darkColorScheme(
        primary = Color(0xFF4DD0E1),
        onPrimary = Color.Black,
        primaryContainer = Color(0xFF00838F),
        onPrimaryContainer = Color.White,
        secondary = Color(0xFF81C784),
        onSecondary = Color.Black,
        secondaryContainer = Color(0xFF1B5E20),
        onSecondaryContainer = Color(0xFFB9F6CA),
        tertiary = Color(0xFFFFB74D),
        onTertiary = Color.Black,
        tertiaryContainer = Color(0xFF7A4F01),
        onTertiaryContainer = Color(0xFFFFE082),
        error = Color(0xFFFF8A80),
        onError = Color(0xFF370B0B),
        errorContainer = Color(0xFF8B0000),
        onErrorContainer = Color(0xFFFFD4D4),
        background = Color(0xFF0F1419),
        onBackground = Color(0xFFF5F7FA),
        surface = Color(0xFF161C22),
        onSurface = Color(0xFFF5F7FA),
        surfaceVariant = Color(0xFF212A33),
        onSurfaceVariant = Color(0xFFB0BEC5),
        surfaceTint = Color(0xFF4DD0E1),
        surfaceContainerLowest = Color(0xFF0B0F13),
        surfaceContainerLow = Color(0xFF12181E),
        surfaceContainer = Color(0xFF1A222A),
        surfaceContainerHigh = Color(0xFF212B34),
        surfaceContainerHighest = Color(0xFF29343E),
        inverseSurface = Color(0xFFE0E6EB),
        inverseOnSurface = Color(0xFF1A222A),
        inversePrimary = Color(0xFF00838F),
        outline = Color(0xFF546E7A),
        outlineVariant = Color(0xFF37474F),
        scrim = Color.Black
    ) else lightColorScheme(
        primary = Color(0xFF00838F),
        onPrimary = Color.White,
        primaryContainer = Color(0xFFB2EBF2),
        onPrimaryContainer = Color(0xFF00363D),
        secondary = Color(0xFF2E7D32),
        onSecondary = Color.White,
        secondaryContainer = Color(0xFFC8E6C9),
        onSecondaryContainer = Color(0xFF1B5E20),
        tertiary = Color(0xFFE65100),
        onTertiary = Color.White,
        tertiaryContainer = Color(0xFFFFE0B2),
        onTertiaryContainer = Color(0xFF7A4F01),
        error = Color(0xFFB3261E),
        onError = Color.White,
        errorContainer = Color(0xFFFFDAD4),
        onErrorContainer = Color(0xFF410E0B),
        background = Color(0xFFFFFFFF),
        onBackground = Color(0xFF102027),
        surface = Color(0xFFF7FAFC),
        onSurface = Color(0xFF102027),
        surfaceVariant = Color(0xFFECEFF1),
        onSurfaceVariant = Color(0xFF37474F),
        surfaceTint = Color(0xFF00838F),
        surfaceContainerLowest = Color(0xFFFFFFFF),
        surfaceContainerLow = Color(0xFFF5F8FA),
        surfaceContainer = Color(0xFFEFF3F6),
        surfaceContainerHigh = Color(0xFFE8EDF1),
        surfaceContainerHighest = Color(0xFFE1E7EC),
        inverseSurface = Color(0xFF263238),
        inverseOnSurface = Color(0xFFF7FAFC),
        inversePrimary = Color(0xFFB2EBF2),
        outline = Color(0xFF78909C),
        outlineVariant = Color(0xFFCFD8DC),
        scrim = Color.Black
    )
}
