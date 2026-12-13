package com.remoteby.app.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.remoteby.app.R

/**
 * 终端可选字体族。
 *
 * - 系统等宽：无内置字形，p10k / Nerd Font 图标会显示为方框或乱码；
 * - JetBrains Mono NF / Meslo NF：内置 Nerd Font，覆盖 p10k 的 powerline
 *   与图标码点（PUA 区 U+E000–U+F8FF），推荐用于 SSH 终端。
 */
val TerminalFontSystem: FontFamily = FontFamily.Monospace

val JetBrainsMonoNerd: FontFamily = FontFamily(
    Font(R.font.jetbrains_mono_nf_regular, FontWeight.Normal)
)

val MesloNerd: FontFamily = FontFamily(
    Font(R.font.meslo_nf_regular, FontWeight.Normal)
)

val NotoSansFont: FontFamily = FontFamily(
    Font(R.font.noto_sans, FontWeight.Normal)
)

val UbuntuMonoFont: FontFamily = FontFamily(
    Font(R.font.ubuntu_sans_mono, FontWeight.Normal)
)

/** 字体设置项标识（持久化到 DataStore 的字符串）。 */
object TerminalFonts {
    const val SYSTEM = "system"
    const val JETBRAINS = "jetbrains_nf"
    const val MESLO = "meslo_nf"
    const val NOTO = "noto_sans"
    const val UBUNTU = "ubuntu_mono"

    /** 设置页展示用：标识 -> 显示名。 */
    // 仅用于旧引用的兜底显示；实际设置页使用 stringResource 本地化，专有名词保留英文
    val options = listOf(
        SYSTEM to "System monospace",
        JETBRAINS to "JetBrains Mono Nerd Font",
        MESLO to "Meslo Nerd Font (p10k)",
        NOTO to "Noto Sans",
        UBUNTU to "Ubuntu Sans Mono"
    )

    fun familyOf(id: String): FontFamily = when (id) {
        JETBRAINS -> JetBrainsMonoNerd
        MESLO -> MesloNerd
        NOTO -> NotoSansFont
        UBUNTU -> UbuntuMonoFont
        else -> TerminalFontSystem
    }
}

/** 兼容旧引用；默认指向系统等宽（实际渲染由终端按设置选择字体族）。 */
val TerminalFont: FontFamily = TerminalFontSystem

val Typography = Typography(
    displaySmall = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Normal,
        fontSize = 36.sp,
        lineHeight = 44.sp,
        letterSpacing = 0.sp
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Normal,
        fontSize = 28.sp,
        lineHeight = 36.sp,
        letterSpacing = 0.sp
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Medium,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = 0.sp
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Medium,
        fontSize = 16.sp,
        lineHeight = 24.sp,
        letterSpacing = 0.15.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 24.sp,
        letterSpacing = 0.5.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.25.sp
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.1.sp
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.5.sp
    )
)
