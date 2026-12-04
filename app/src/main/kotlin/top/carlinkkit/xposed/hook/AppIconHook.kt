package top.carlinkkit.xposed.hook

import android.content.Context
import android.graphics.drawable.Drawable
import android.util.Log
import android.widget.ImageView
import top.carlinkkit.xposed.ConfigBridge
import top.carlinkkit.xposed.HookContext
import top.carlinkkit.xposed.HostHook

/**
 * 修复「更多应用管理」里用户自加应用**图标空白**。
 *
 * ## 根因（逆向 + 真机日志确认）
 *
 * `AddMoreAppsAdapter.onBindViewHolder` 第 284 行：
 *
 * ```java
 * j1.e(this.L, appItem.s(), R$drawable.default_app_icon, aVar.f6152g, null);
 * ```
 *
 * `j1.e` 内部是 Glide 异步加载：
 *
 * ```java
 * Glide.t(context).load(str).placeholder(i10).l(hwImageView);   // 异步
 * ```
 *
 * `appItem.s()` 被 `k3/p0:912` 拼成 `contentBaseUrl + "appicon/" + defaultAppIcon`。
 * 用户自加的应用没有 `defaultAppIcon`，字段是字符串 `"null"`，
 * URL 变成 `.../appicon/null` ⇒ Glide 必然 404。
 *
 * ## 为什么"先显示一瞬间再消失"（录屏确认的现象）
 *
 * 如果在 onBindViewHolder **之后**设图标，Glide 的失败回调随后会触发，
 * 用 placeholder 把我们的图标**盖回去** —— 这正是录屏里"闪一下就没"的原因。
 *
 * ## 正确做法
 *
 * **拦截 `j1.e()` 本身**：URL 无效时直接不调用 Glide，改用本地图标同步设置。
 * 这样完全没有异步竞态 —— Glide 从未启动，也就没有回调来覆盖。
 *
 * 顺带把 onBindViewHolder 的事后兜底也保留（应对其他调用点）。
 */
class AppIconHook : HostHook {

    override val name = "AppIconHook"

    private companion object {
        const val KEY_ENABLED = "fix_app_icon"

        /** 车机桌面「更多应用管理」的虚拟包名。 */
        const val FOLDER_PKG = "com.hihonor.auto.app_folder"
    }

    override fun install(ctx: HookContext): Boolean {
        var ok = false

        // ── 主路径：拦截 j1.e(Context, String, int, HwImageView, CustomTarget) ──
        val utilCls = ctx.findClass("com.hihonor.auto.utils.j1")
        if (utilCls != null) {
            val method = runCatching {
                utilCls.declaredMethods.first { m ->
                    m.name == "e" && m.parameterTypes.size == 5 &&
                        m.parameterTypes[0] == Context::class.java &&
                        m.parameterTypes[1] == String::class.java
                }
            }.getOrNull()

            if (method != null) {
                ctx.module.hook(method).intercept { chain ->
                    runCatching {
                        if (!ConfigBridge.isEnabled(KEY_ENABLED, true)) return@runCatching
                        val args = chain.args
                        val url = args.getOrNull(1) as? String
                        // URL 无效（含 "null"）时阻止 Glide 启动，避免回调覆盖
                        if (isInvalidIconUrl(url)) {
                            ctx.log(Log.INFO, "blocked Glide for invalid url: " + url)
                            return@intercept null
                        }
                    }.onFailure { ctx.log(Log.WARN, "j1.e intercept error", it) }
                    chain.proceed()
                }
                ctx.log(Log.INFO, "hooked j1.e() to block invalid icon URLs")
                ok = true
            } else {
                ctx.log(Log.WARN, "j1.e not found")
            }
        } else {
            ctx.log(Log.WARN, "j1 not ready")
        }

        // ── 兜底：onBindViewHolder 之后补图标 ──────────────────────
        val adapterCls = ctx.findClass(
            "com.hihonor.auto.carlifeplus.carui.moreapps.AddMoreAppsAdapter"
        )
        if (adapterCls != null) {
            val bind = runCatching {
                adapterCls.declaredMethods.first { m ->
                    m.name == "onBindViewHolder" && m.parameterTypes.size == 2 &&
                        m.parameterTypes[1] == Integer.TYPE
                }
            }.getOrNull()

            val dataField = runCatching {
                adapterCls.declaredFields.first { f ->
                    java.util.List::class.java.isAssignableFrom(f.type)
                }
            }.getOrNull()?.also { it.isAccessible = true }

            if (bind != null && dataField != null) {
                ctx.module.hook(bind).intercept { chain ->
                    val result = chain.proceed()
                    runCatching {
                        if (!ConfigBridge.isEnabled(KEY_ENABLED, true)) return@runCatching
                        val pos = chain.args.getOrNull(1) as? Int ?: return@runCatching
                        val adapterCtx = getAdapterContext(chain.thisObject) ?: return@runCatching
                        val list = dataField.get(chain.thisObject) as? List<*> ?: return@runCatching
                        val item = list.getOrNull(pos) ?: return@runCatching
                        val pkg = pkgOf(item) ?: return@runCatching
                        if (hasRealIcon(iconOf(item))) return@runCatching

                        val iv = findImageView(chain.args.getOrNull(0)) ?: return@runCatching
                        val drawable = loadAppIcon(adapterCtx, pkg) ?: return@runCatching
                        iv.setImageDrawable(drawable)
                        ctx.log(Log.INFO, "icon filled for $pkg")
                    }.onFailure { ctx.log(Log.WARN, "icon fill error", it) }
                    result
                }
                ctx.log(Log.INFO, "hooked onBindViewHolder for icon fallback")
                ok = true
            } else {
                ctx.log(Log.WARN, "adapter bind/dataField not found")
            }
        }

        return ok
    }

    /**
     * URL 是否指向不存在的图标。
     *
     * 重点是识别宿主拼出来的 `.../appicon/null` —— 那不是空值，
     * 而是字符串 "null"。这种 URL 去请求必然 404，Glide 会触发失败回调。
     */
    private fun isInvalidIconUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return true
        val last = url.trimEnd('/').substringAfterLast('/')
        if (last.isEmpty()) return true
        if (last.equals("null", ignoreCase = true)) return true
        return !last.contains('.')
    }

    /** adapter 的 Context 字段（public Context L）。 */
    private fun getAdapterContext(adapter: Any?): Context? {
        if (adapter == null) return null
        return runCatching {
            adapter.javaClass.declaredFields
                .firstOrNull { Context::class.java.isAssignableFrom(it.type) }
                ?.also { it.isAccessible = true }
                ?.get(adapter) as? Context
        }.getOrNull()
    }

    private fun pkgOf(item: Any): String? = runCatching {
        item.javaClass.getMethod("z").invoke(item) as? String
    }.getOrNull()

    private fun iconOf(item: Any): String? = runCatching {
        item.javaClass.getMethod("s").invoke(item) as? String
    }.getOrNull()

    private fun hasRealIcon(url: String?): Boolean = !isInvalidIconUrl(url)

    /**
     * 读 ViewHolder 的图标 ImageView。
     *
     * 不按 findViewById(R.id.app_icon) 找 —— 宿主 id 是编译期常量，
     * getIdentifier 依赖包名，实测返回 0。
     *
     * AddMoreAppsAdapter.a 里多个 HwImageView 字段：
     *   f6152g = app_icon（要的）
     *   f6156k = app_icon_beta（角标）
     *   f6154i = app_download_badge（角标）
     *
     * 取混淆名最短的（g），退化时取尺寸最大的。
     */
    private fun findImageView(holder: Any?): ImageView? {
        if (holder == null) return null
        return runCatching {
            val fields = holder.javaClass.declaredFields
                .filter { ImageView::class.java.isAssignableFrom(it.type) }
                .onEach { it.isAccessible = true }
            if (fields.isEmpty()) return null
            val shortest = fields.minByOrNull { it.name.length }
            (shortest?.get(holder) as? ImageView)
                ?: fields.mapNotNull { it.get(holder) as? ImageView }
                    .maxByOrNull { it.width * it.height }
        }.getOrNull()
    }

    private fun loadAppIcon(context: Context, pkg: String): Drawable? = runCatching {
        context.packageManager.getApplicationIcon(pkg)
    }.getOrNull()
}
