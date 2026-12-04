package top.carlinkkit.xposed.hook

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.util.Log
import android.widget.ImageView
import top.carlinkkit.xposed.ConfigBridge
import top.carlinkkit.xposed.HookContext
import top.carlinkkit.xposed.HostHook

/**
 * 修复「更多应用管理」里用户自加应用**图标空白**。
 *
 * ## 根因（已逆向确认）
 *
 * `AddMoreAppsAdapter.onBindViewHolder` 第 284 行：
 *
 * ```java
 * final AppItem appItem = this.M.get(i10);
 * j1.e(this.L, appItem.s(), R$drawable.default_app_icon, aVar.f6152g, null);
 * ```
 *
 * `appItem.s()` = `defaultAppIcon`，被 `k3/p0.java:912` 拼成完整 URL：
 *
 * ```java
 * H1.v0(f21889t + "appicon/" + H1.s());
 * ```
 *
 * - 官方应用：云控里有 `defaultAppIcon = "icon_contacts.png"`，
 *   车机从 `contentBaseUrl/appicon/icon_contacts.png` 下到图标 ✅
 * - 用户自加应用：云控里**没有该条目**，`defaultAppIcon` 为空，
 *   URL 退化成 `contentBaseUrl/appicon/`（目录地址）⇒ Glide 加载失败 ⇒ 空白 ❌
 *
 * 实测云控 160 条里 147 条有 `defaultAppIcon`，13 条（全是用户自加的）为空。
 *
 * ## 修复
 *
 * 拦截 `onBindViewHolder`，在原逻辑执行完后用**手机本地图标**覆盖 ImageView：
 *
 * 1. 从 adapter 的 `M` 字段（List<AppItem>）按 position 取 AppItem；
 * 2. 读其包名（`z()`）；
 * 3. 用 PackageManager 取手机上的图标，setImageDrawable。
 *
 * 手机图标在**宿主进程**里能直接拿到（宿主装着 PackageManager），
 * 不需要把 PNG 传到车机。
 *
 * ## 为什么不用 root 路径
 *
 * `contentBaseUrl` 是**服务器下发的远程地址**，车机去远程拉图标，
 * 不看手机本地目录 —— 把 PNG 写进宿主目录车机也拿不到。
 * 实测全盘搜不到 `icon_contacts.png`，也印证图标不在手机本地。
 */
class AppIconHook : HostHook {

    override val name = "AppIconHook"

    private companion object {
        /** 与 FeatureCatalog.KEY_FIX_APP_ICON 对应的 host 键名。 */
        const val KEY_ENABLED = "fix_app_icon"
    }

    override fun install(ctx: HookContext): Boolean {
        val adapterCls = ctx.findClass(
            "com.hihonor.auto.carlifeplus.carui.moreapps.AddMoreAppsAdapter"
        ) ?: run {
            ctx.log(Log.WARN, "AddMoreAppsAdapter not ready")
            return false
        }

        // onBindViewHolder(RecyclerView.ViewHolder, int)
        val bind = runCatching {
            adapterCls.declaredMethods.first { m ->
                m.name == "onBindViewHolder" && m.parameterTypes.size == 2 &&
                    m.parameterTypes[1] == Integer.TYPE
            }
        }.getOrElse {
            ctx.log(Log.WARN, "onBindViewHolder not found", it)
            return false
        }

        // adapter 里存数据的字段 M（List<AppItem>）
        val dataField = runCatching {
            adapterCls.declaredFields.first { f ->
                java.util.List::class.java.isAssignableFrom(f.type)
            }
        }.getOrNull()
        if (dataField == null) {
            ctx.log(Log.WARN, "adapter data field not found")
            return false
        }
        dataField.isAccessible = true

        ctx.module.hook(bind).intercept { chain ->
            val result = chain.proceed()
            // 开关关闭时不做任何事后处理
            if (!ConfigBridge.isEnabled(KEY_ENABLED, true)) return@intercept result
            runCatching {
                val ctxArg = getAdapterContext(chain.thisObject) ?: return@runCatching
                val list = dataField.get(chain.thisObject) as? List<*> ?: return@runCatching
                val pos = chain.args[1] as? Int ?: return@runCatching
                val item = list.getOrNull(pos) ?: return@runCatching
                val pkg = pkgOf(item) ?: return@runCatching

                // 该应用在云控里有 defaultAppIcon 的话，宿主自己就能加载，不用管
                val iconUrl = iconOf(item)
                if (hasRealIcon(iconUrl)) return@runCatching

                val holder = chain.args[0]
                val imageView = findImageView(holder) ?: return@runCatching
                val drawable = loadAppIcon(ctxArg, pkg) ?: return@runCatching
                imageView.setImageDrawable(drawable)
                ctx.log(Log.INFO, "icon filled for $pkg (pos=$pos)")
            }.onFailure { ctx.log(Log.WARN, "icon fill error", it) }
            result
        }

        ctx.log(Log.INFO, "hooked AddMoreAppsAdapter.onBindViewHolder for icon fallback")
        return true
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

    /** AppItem 的包名（z()）。 */
    private fun pkgOf(item: Any): String? = runCatching {
        item.javaClass.getMethod("z").invoke(item) as? String
    }.getOrNull()

    /** AppItem 的图标路径（s()）。 */
    private fun iconOf(item: Any): String? = runCatching {
        item.javaClass.getMethod("s").invoke(item) as? String
    }.getOrNull()

    /** URL 是否含真实文件名（有 .png 等扩展名）。 */
    private fun hasRealIcon(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val last = url.trimEnd('/').substringAfterLast('/')
        return last.contains('.')
    }

    /** 从 ViewHolder 里找图标 ImageView（app_icon）。 */
    private fun findImageView(holder: Any?): ImageView? {
        if (holder == null) return null
        return runCatching {
            val itemView = holder.javaClass.getMethod("getItemView").invoke(holder) as? android.view.View
                ?: holder.javaClass.getField("itemView").let { it.isAccessible = true; it.get(holder) as? android.view.View }
                ?: return null
            // R$id.app_icon 的值不硬编码，按 id 名反查
            val id = itemView.resources.getIdentifier("app_icon", "id", itemView.context.packageName)
            if (id == 0) return null
            itemView.findViewById<ImageView>(id)
        }.getOrNull()
    }

    /** 取手机上的应用图标。 */
    private fun loadAppIcon(context: Context, pkg: String): Drawable? = runCatching {
        context.packageManager.getApplicationIcon(pkg)
    }.getOrNull()
}
