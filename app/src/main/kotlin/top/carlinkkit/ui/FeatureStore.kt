package top.carlinkkit.ui

import android.content.Context
import top.carlinkkit.FeatureCatalog

/** 本地开关（纯本地 prefs；不需要跨进程下发）。 */
object FeatureStore {

    private const val PREFS = "carlinkkit_flags"
    private var appContext: Context? = null

    fun init(context: Context) { appContext = context.applicationContext }

    fun isEnabled(key: String): Boolean {
        val ctx = appContext ?: return FeatureCatalog.defaultOf(key)
        return runCatching {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(key, FeatureCatalog.defaultOf(key))
        }.getOrDefault(FeatureCatalog.defaultOf(key))
    }

    fun setEnabled(key: String, enabled: Boolean) {
        val ctx = appContext ?: return
        runCatching {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(key, enabled).apply()
        }
    }
}
