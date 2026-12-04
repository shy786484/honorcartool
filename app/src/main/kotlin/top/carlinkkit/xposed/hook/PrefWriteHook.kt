package top.carlinkkit.xposed.hook

import android.content.Context
import android.util.Log
import top.carlinkkit.xposed.ConfigBridge
import top.carlinkkit.xposed.HookContext
import top.carlinkkit.xposed.HostHook

/**
 * 默认音乐播放器 —— 兜底拦截实际写入。
 *
 * Hook `z4.a.z(Context, PrefType, String)`，这是宿主写字符串偏好的**唯一入口**
 * （默认播放器 / 默认地图 / 默认首页应用都走它）。只替换键为
 * `CARLIFE_DEFAULT_MEDIA_APP_ITEM` 的写入值，其他键原样放行。
 *
 * ## 类名注意
 *
 * jadx 把 `z4/a.java` 还原到 `com/hihonor/auto/z4/a.java`，
 * 但 dex 里的真实描述符是 **`Lz4/a;`**（默认包）。
 * 早先按 jadx 路径写 `Class.forName("com.hihonor.auto.z4.a")` 一直返回 null。
 */
class PrefWriteHook : HostHook {

    override val name = "PrefWriteHook"

    override fun install(ctx: HookContext): Boolean {
        val prefTypeClass = ctx.findClass("com.hihonor.auto.pref.PrefType") ?: run {
            ctx.log(Log.WARN, "PrefType not ready")
            return false
        }

        // 真实描述符是 Lz4/a; —— 不是 com.hihonor.auto.z4.a
        val prefManagerClass = ctx.findClass("z4.a") ?: run {
            ctx.log(Log.WARN, "PrefManager (z4.a) not ready")
            return false
        }

        val method = runCatching {
            prefManagerClass.getDeclaredMethod(
                "z",
                Context::class.java,
                prefTypeClass,
                String::class.java,
            )
        }.getOrElse {
            ctx.log(Log.WARN, "z4.a.z not found", it)
            return false
        }

        ctx.module.hook(method).intercept { chain ->
            runCatching {
                val args = chain.args
                val key = prefKey(args.getOrNull(1))
                if (key == KEY_DEFAULT_MEDIA) {
                    val wanted = ConfigBridge.wantedMedia()
                    val original = args.getOrNull(2) as? String
                    if (wanted.isNotBlank() && wanted != original) {
                        ctx.log(Log.INFO, "override media pref: $original -> $wanted")
                        val patched = args.toMutableList().also { it[2] = wanted }.toTypedArray()
                        return@intercept chain.proceed(patched)
                    }
                }
            }.onFailure { ctx.log(Log.WARN, "z4.a.z intercept error", it) }
            chain.proceed()
        }

        ctx.log(Log.INFO, "hooked z4.a.z() for default media guard")
        return true
    }

    /** 读 PrefType.getPrefKey()，不依赖混淆后的枚举常量名。 */
    private fun prefKey(prefType: Any?): String? {
        if (prefType == null) return null
        return runCatching {
            prefType.javaClass.getMethod("getPrefKey").invoke(prefType) as? String
        }.getOrNull()
    }

    private companion object {
        /** PrefType.PREF_CARLIFE_DEFAULT_MEDIA_APP_ITEM 的键字符串。 */
        const val KEY_DEFAULT_MEDIA = "CARLIFE_DEFAULT_MEDIA_APP_ITEM"
    }
}
