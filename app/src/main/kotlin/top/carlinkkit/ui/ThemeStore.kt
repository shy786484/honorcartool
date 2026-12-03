package top.carlinkkit.ui

import android.content.Context

/**
 * 主题模式（三态）。
 *
 * - [FOLLOW_SYSTEM]：跟随系统深浅色（默认）
 * - [LIGHT]：强制日间
 * - [DARK]：强制夜间
 *
 * 存本应用私有 prefs，改完立即重组，不需要重启。
 */
object ThemeStore {

    const val FOLLOW_SYSTEM = 0
    const val LIGHT = 1
    const val DARK = 2

    private const val PREFS = "carlinkkit_theme"
    private const val KEY_MODE = "theme_mode"

    private var ctx: Context? = null

    fun init(context: Context) { ctx = context.applicationContext }

    fun mode(): Int = runCatching {
        ctx?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            ?.getInt(KEY_MODE, FOLLOW_SYSTEM) ?: FOLLOW_SYSTEM
    }.getOrDefault(FOLLOW_SYSTEM)

    fun setMode(mode: Int) {
        runCatching {
            ctx?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                ?.edit()?.putInt(KEY_MODE, mode)?.apply()
        }
    }

    /** 循环切换：跟随系统 → 日间 → 夜间 → 跟随系统。 */
    fun next(current: Int): Int = when (current) {
        FOLLOW_SYSTEM -> LIGHT
        LIGHT -> DARK
        else -> FOLLOW_SYSTEM
    }

    fun label(mode: Int): String = when (mode) {
        LIGHT -> "日间"
        DARK -> "夜间"
        else -> "跟随系统"
    }
}
