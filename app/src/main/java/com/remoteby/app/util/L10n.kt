package com.remoteby.app.util

import java.util.Locale

/**
 * 运行时字符串本地化工具。
 *
 * 连接状态 / 错误提示等 message 由 ViewModel / Engine 层生成，无法调用 Compose 的
 * stringResource()。LocaleManager.wrap() 在 Activity 附着时已调用 Locale.setDefault(locale)，
 * 因此这里用全局 Locale 判断当前应用语言（中文 / 英文），对这类 message 做即时中英切换。
 *
 * 用法：L10n.pick("中文", "English") 或 L10n.zh("中文", "English")。
 */
object L10n {
    /** 当前是否为中文环境（跟随系统时非中英文也回退到中文，与 LocaleManager.resolveLocale 一致）。 */
    fun isChinese(): Boolean = Locale.getDefault().language.lowercase().startsWith("zh")

    /** 按当前语言在中文与英文间选择。 */
    fun pick(zh: String, en: String): String = if (isChinese()) zh else en
}
