package com.remoteby.app.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration

/**
 * 横屏 / 平板自适应判定。
 *
 * 采用 Android 通用的 dp 断点（与 material3 WindowSizeClass 一致）：
 * - 宽度 >= 600dp：平板 / 折叠展开 / 大屏横屏，用侧边导航 + 多列布局；
 * - 高度 >= 500dp 且宽度 > 高度：手机横屏，界面更矮，控制栏需紧凑。
 *
 * 用 LocalConfiguration 读取，旋转时 configChanges 会让 Compose 重组并拿到新值，
 * 无需引入额外依赖（window-size-class）。
 */
object Responsive {
    /** 平板 / 大屏断点：宽度 >= 600dp */
    const val WIDE_DP = 600

    @Composable
    fun isWideScreen(): Boolean =
        LocalConfiguration.current.screenWidthDp >= WIDE_DP

    @Composable
    fun isLandscape(): Boolean {
        val c = LocalConfiguration.current
        return c.screenWidthDp > c.screenHeightDp
    }

    /** 大屏横屏：既宽又横，连接列表可排多列且侧边导航常驻 */
    @Composable
    fun isWideLandscape(): Boolean = isWideScreen() && isLandscape()
}
