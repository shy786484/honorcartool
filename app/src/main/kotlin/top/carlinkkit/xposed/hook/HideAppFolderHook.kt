package top.carlinkkit.xposed.hook

import android.util.Log
import top.carlinkkit.xposed.ConfigBridge
import top.carlinkkit.xposed.HookContext
import top.carlinkkit.xposed.HostHook

/**
 * 隐藏车机桌面上的「更多应用管理」入口。
 *
 * ## 逆向依据
 *
 * `com.hihonor.auto.app_folder` 这个虚拟入口在**两条协议链路上分别构建**：
 *
 * **CarLife（用户当前用的）** —— `x1/d0.java:317`：
 *
 * ```java
 * private List<AppItem> D() {
 *     ...
 *     S1.add(0, z0.o.z().K("BackToCarPackage"));
 *     S1.add(1, z0.o.z().K("StartCarSettingPackage"));
 *     AppItem K = z0.o.z().K("com.hihonor.auto.app_folder");   // ← 这里
 *     if (S1.size() >= 3) S1.add(3, K); else S1.add(K);
 *     return S1;
 * }
 * ```
 *
 * **ICCE** —— `g8/e.java:711`（`i(List)` 里 `new h()` 后 add）。
 *
 * 实测该包名既不在 `hn_auto_app_db`（37 行）、也不在 `support_app.json`（160 条），
 * 是纯代码生成的虚拟入口 ⇒ 没有 root 可改的存储位置，只能 hook。
 *
 * ## 为什么不用 p0.I0() 作拦截点
 *
 * `p0.r0().I0(str)` 是所有虚拟入口的统一构造点，但它**找不到时返回 `new AppItem()`**
 * （空对象）而不是 null。拦截后返回 null 会让调用方 `S1.add(null)`，可能触发 NPE。
 * 所以在**各协议自己的构建方法**上过滤更安全。
 */
class HideAppFolderHook : HostHook {

    override val name = "HideAppFolderHook"

    override fun install(ctx: HookContext): Boolean {
        var installed = false


        // ── CarLife 链路：x1.d0.D() -> List<AppItem> ──────────────
        val carlifeCls = ctx.findClass("x1.d0")
        if (carlifeCls != null) {
            val m = runCatching {
                carlifeCls.declaredMethods.first { it.name == "D" && it.parameterTypes.isEmpty() }
            }.getOrNull()
            if (m != null) {
                installFilter(ctx, m, "x1.d0.D()")
                installed = true
            } else {
                ctx.log(Log.WARN, "x1.d0.D not found")
            }
        } else {
            ctx.log(Log.WARN, "x1.d0 not ready")
        }

        // ── ICCE 链路：g8.e.i(List) -> List ───────────────────────
        val icceCls = ctx.findClass("g8.e")
        if (icceCls != null) {
            val m = runCatching {
                icceCls.declaredMethods.first { met ->
                    met.name == "i" &&
                        met.parameterTypes.size == 1 &&
                        java.util.List::class.java.isAssignableFrom(met.returnType)
                }
            }.getOrNull()
            if (m != null) {
                installFilter(ctx, m, "g8.e.i(List)")
                installed = true
            } else {
                ctx.log(Log.WARN, "g8.e.i not found")
            }
        } else {
            ctx.log(Log.WARN, "g8.e not ready")
        }

        return installed
    }

    /** 给一个返回 List 的方法装上过滤逻辑。 */
    private fun installFilter(ctx: HookContext, method: java.lang.reflect.Method, label: String) {
        ctx.module.hook(method).intercept { chain ->
            val result = chain.proceed()
            runCatching {
                if (ConfigBridge.isEnabled(KEY_ENABLED, false)) {
                    val filtered = removeFolder(result)
                    if (filtered != null) {
                        ctx.log(Log.INFO, "$label removed app_folder entry")
                        return@intercept filtered
                    }
                }
            }.onFailure { ctx.log(Log.WARN, "$label intercept error", it) }
            result
        }
        ctx.log(Log.INFO, "hooked $label to hide app_folder")
    }

    /**
     * 从列表里剔除 app_folder 项。
     *
     * @return 过滤后的列表；无需过滤时返回 null（让调用方走原路径）
     */
    private fun removeFolder(result: Any?): Any? {
        val list = result as? List<*> ?: return null
        val kept = list.filterNotNull().filterNot { item -> isFolderItem(item) }
        if (kept.size == list.size) return null
        return kept
    }

    /**
     * 判断某一项是不是「更多应用管理」入口。
     *
     * 不依赖混淆后的 getter 名：遍历所有无参 String getter 比对包名。
     */
    private fun isFolderItem(item: Any): Boolean = runCatching {
        item.javaClass.declaredMethods.any { m ->
            m.parameterTypes.isEmpty() &&
                m.returnType == String::class.java &&
                runCatching { (m.invoke(item) as? String) == FOLDER_PKG }.getOrDefault(false)
        }
    }.getOrDefault(false)

    private companion object {
        const val KEY_ENABLED = "hide_app_folder"

        /** 车机桌面「更多应用管理」的虚拟包名。 */
        const val FOLDER_PKG = "com.hihonor.auto.app_folder"
    }
}
