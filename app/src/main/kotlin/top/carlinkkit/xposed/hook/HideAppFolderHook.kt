package top.carlinkkit.xposed.hook

import android.util.Log
import top.carlinkkit.xposed.HookContext
import top.carlinkkit.xposed.ConfigBridge
import top.carlinkkit.xposed.HostHook

/**
 * 隐藏车机桌面上的「更多应用管理」入口。
 *
 * ## 逆向依据
 *
 * `g8.e.i(List<h>)`（IcceDesktopService，第 689 行）在构建桌面列表时**硬编码**插入一项：
 *
 * ```java
 * // g8/e.java:711
 * h hVar2 = new h();
 * hVar2.t("com.hihonor.auto.app_folder");              // 包名
 * hVar2.o(1);
 * hVar2.n(resources.getString(R$string.more_app_manager));  // "更多应用管理"
 * byte[] a11 = f.a(s0.b(ResourcesCompat.getDrawable(
 *         resources, R$drawable.add_more_apps, null)));   // 图标
 * hVar2.m(a11);
 * hVar2.q(s(a11));
 * list.add(hVar2);
 * ```
 *
 * **这个包名不在 `hn_auto_app_db`、也不在 `support_app.json`**（实测两者都查不到），
 * 是纯代码生成的虚拟入口 ⇒ 没有 root 可改的存储位置，只能 hook。
 *
 * ## 实现
 *
 * 拦截 `i(List)`，从返回的列表里过滤掉包名为 `com.hihonor.auto.app_folder` 的项。
 * 该方法是 final 且返回新列表，直接替换返回值即可，不需修改原列表。
 *
 * ## 开关
 *
 * 通过 `/data/local/tmp/carlinkkit.conf` 的 `hide_app_folder=1` 控制，
 * 模块 UI 每次切换都会重写该文件，hook 按 mtime 缓存读取。
 */
class HideAppFolderHook : HostHook {

    override val name = "HideAppFolderHook"

    override fun install(ctx: HookContext): Boolean {
        // 类名是 g8.e（IcceDesktopService）
        val cls = ctx.findClass("g8.e") ?: run {
            ctx.log(Log.WARN, "g8.e not ready")
            return false
        }

        // 方法 i(List) -> List，参数类型是 java.util.List
        val method = runCatching {
            cls.declaredMethods.first { m ->
                m.name == "i" &&
                    m.parameterTypes.size == 1 &&
                    m.parameterTypes[0] == java.util.List::class.java &&
                    java.util.List::class.java.isAssignableFrom(m.returnType)
            }
        }.getOrElse {
            ctx.log(Log.WARN, "g8.e.i(List) not found", it)
            return false
        }

        ctx.module.hook(method).intercept { chain ->
            runCatching {
                // 开关关闭时原样返回，零开销
                if (ConfigBridge.isEnabled(KEY_ENABLED, false)) {
                    val result = chain.proceed()
                    val filtered = removeFolder(result)
                    if (filtered != null) {
                        ctx.log(Log.INFO, "removed app_folder entry from desktop list")
                        return@intercept filtered
                    }
                }
            }.onFailure { ctx.log(Log.WARN, "g8.e.i intercept error", it) }
            chain.proceed()
        }

        ctx.log(Log.INFO, "hooked g8.e.i() to hide app_folder")
        return true
    }

    /**
     * 从列表里剔除 app_folder 项。
     *
     * @return 过滤后的列表；无需过滤时返回 null（让调用方走原路径）
     */
    private fun removeFolder(result: Any?): Any? {
        val list = result as? List<*> ?: return null
        val kept = list.filterNot { item -> isFolderItem(item) }
        if (kept.size == list.size) return null
        return kept
    }

    /** 判断某一项是不是「更多应用管理」入口。 */
    private fun isFolderItem(item: Any?): Boolean {
        if (item == null) return false
        // h.t(String) 存包名；读它不需要混淆名，用 getter 探测
        return runCatching {
            val cls = item.javaClass
            // 遍历所有无参 String 返回的 getter，看有没有等于 app_folder 的
            cls.declaredMethods.any { m ->
                m.parameterTypes.isEmpty() &&
                    m.returnType == String::class.java &&
                    runCatching {
                        (m.invoke(item) as? String) == FOLDER_PKG
                    }.getOrDefault(false)
            }
        }.getOrDefault(false)
    }

    private companion object {
        const val KEY_ENABLED = "hide_app_folder"

        /** 车机桌面「更多应用管理」的虚拟包名（g8/e.java:712 硬编码）。 */
        const val FOLDER_PKG = "com.hihonor.auto.app_folder"
    }
}
