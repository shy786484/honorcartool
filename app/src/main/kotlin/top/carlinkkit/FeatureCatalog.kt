package top.carlinkkit

/** 功能开关目录（纯本地 prefs，不再跨进程下发）。 */
object FeatureCatalog {

    /** 去除「体验版」角标（写 host support_app.json 的 isNotBetaApp）。 */
    const val KEY_HIDE_BETA = "carlink.hide_beta"

    val defaults: Map<String, Boolean> = mapOf(
        KEY_HIDE_BETA to false,
    )

    fun defaultOf(key: String): Boolean = defaults[key] ?: false
}
