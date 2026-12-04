package top.carlinkkit

/** 功能开关目录（纯本地 prefs，不再跨进程下发）。 */
object FeatureCatalog {

    /** 去除「体验版」角标（写 host support_app.json 的 isNotBetaApp）。 */
    const val KEY_HIDE_BETA = "carlink.hide_beta"

    /** 隐藏车机桌面的「更多应用管理」入口（hook g8.e.i）。 */
    const val KEY_HIDE_APP_FOLDER = "carlink.hide_app_folder"

    /** 修复「更多应用管理」里用户自加应用的图标空白（hook onBindViewHolder）。 */
    const val KEY_FIX_APP_ICON = "carlink.fix_app_icon"

    val defaults: Map<String, Boolean> = mapOf(
        KEY_HIDE_BETA to false,
        KEY_HIDE_APP_FOLDER to false,
        KEY_FIX_APP_ICON to true,   // 图标修复默认开：只补空白，不覆盖已有图标
    )

    /**
     * 需要下发给 host 进程的开关 —— 键名与 [ConfigBridge] 里读的命名一致。
     *
     * 只有列在这里的开关会被写进 /data/local/tmp/carlinkkit.conf。
     */
    val HOST_KEYS: Map<String, String> = mapOf(
        KEY_HIDE_APP_FOLDER to "hide_app_folder",
        KEY_FIX_APP_ICON to "fix_app_icon",
    )

    fun defaultOf(key: String): Boolean = defaults[key] ?: false
}
