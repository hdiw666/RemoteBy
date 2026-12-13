package com.remoteby.app.util

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.os.Build
import java.util.Locale

/**
 * 应用内语言管理（仅中文/英文）。
 *
 * 使用 SharedPreferences 同步存取语言偏好，因为 Activity.attachBaseContext()
 * 是同步调用的，无法在此读取异步的 DataStore Flow。
 */
object LocaleManager {
    private const val PREF_NAME = "remoteby_locale"
    private const val KEY_LANGUAGE = "language"

    const val SYSTEM = "system"
    const val ZH = "zh"
    const val EN = "en"

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    /** 当前语言偏好：system / zh / en */
    fun getLanguage(context: Context): String =
        prefs(context).getString(KEY_LANGUAGE, SYSTEM) ?: SYSTEM

    fun saveLanguage(context: Context, language: String) {
        prefs(context).edit().putString(KEY_LANGUAGE, language).apply()
    }

    /** 计算实际生效的 Locale。system 时跟随系统，但仅在中英文间选择。 */
    private fun resolveLocale(context: Context): Locale {
        val lang = getLanguage(context)
        if (lang == SYSTEM) {
            val locales = context.resources.configuration.locales
            val sys = if (locales.isEmpty) Locale.getDefault() else locales[0]
            // 系统为非中英文时，默认回退到中文
            return if (sys.language.startsWith("zh")) Locale.SIMPLIFIED_CHINESE else Locale.ENGLISH
        }
        return if (lang == ZH) Locale.SIMPLIFIED_CHINESE else Locale.ENGLISH
    }

    /**
     * 用目标语言包装 Context，供 Activity.attachBaseContext() 使用。
     * 通过 createConfigurationContext 生成带新 Locale 的 Resources，
     * 使 Compose 的 stringResource() 读取到正确语言的字符串。
     */
    fun wrap(context: Context): Context {
        val locale = resolveLocale(context)
        Locale.setDefault(locale)
        val config = Configuration(context.resources.configuration)
        config.setLocale(locale)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            context.createConfigurationContext(config)
        } else {
            @Suppress("DEPRECATION")
            context.createConfigurationContext(config)
        }
    }

    /** 设置页展示用：语言标识 -> 显示名（本地化标签） */
    fun displayName(lang: String): String = when (lang) {
        ZH -> "简体中文" // 语言名显示自身，无需翻译
        EN -> "English"
        else -> L10n.pick("跟随系统", "Follow system")
    }
}
