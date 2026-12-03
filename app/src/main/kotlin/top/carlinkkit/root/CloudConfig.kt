package top.carlinkkit.root

import android.content.Context
import java.io.File
import org.json.JSONObject

/**
 * 宿主云控配置读写（/storage/emulated/0/Android/data/com.hihonor.auto/cache/configuration/）。
 *
 * 逆向结论（v6.b + f8.a + k.e）：
 * - support_app.json 的 support_app_list 是云控下发的支持应用表（实测 147 条），
 *   每条含 packageName / appName / applicationType / isNotBetaApp / isAdaptedForCar / supportCarType；
 * - applicationType 就是车机用的应用类型（1 联系人、2 地图、3~5 媒体、7/8/9 普通）；
 * - isNotBetaApp 决定是否显示「体验版」角标：f8.a.u() → AppItem.C0() → AppItem.X()；
 *   X() 为 true 时 g(Drawable) 直接返回原图，不合成 beta/park 角标。
 *   实测 147 条里只有 14 条是 true，其余 133 条都带角标。
 *
 * 宿主读文件时与 assets 内置同名文件比 configVersion 取大者（k.e 判定），
 * 所以改这里的文件即生效，比 hook 干净。
 */
object CloudConfig {

    private const val BASE = "/storage/emulated/0/Android/data/com.hihonor.auto/cache/configuration"
    private const val SUPPORT_APP = "support_app.json"
    private const val MIRROR = "host_support_app.json"
    private const val HOST_PKG = "com.hihonor.auto"

    /** 抬高后的 configVersion（必须 > assets 内置版本，实测内置为 1）。 */
    private const val CACHE_VERSION = 999

    /** CarLife 投屏可见性的位（supportCarType & 1）。 */
    const val CARLIFE_BIT = 1

    /**
     * 一条云控记录。
     *
     * supportCarType 是**位掩码**，宿主用 (supportCarType & mask) == mask 判断某协议下是否显示：
     * CarLife 用 mask=1、ICCE 用 mask=8（见 k3.p0.U1 与 T0）。所以它决定「官方已添加列表」的成员，
     * 不只是分类字段。
     */
    data class App(
        val pkg: String,
        val name: String,
        val type: Int,
        val notBeta: Boolean,
        val supportCarType: Int,
        /** 是否支持应用分屏（车机端的「智慧分屏」/ MagicWindow）。 */
        val magicWindow: Boolean,
    )

    fun mirror(context: Context): File? = RootShell.pull(context, BASE + "/" + SUPPORT_APP, MIRROR)

    fun read(context: Context): List<App> {
        val file = mirror(context) ?: return emptyList()
        return runCatching {
            val root = JSONObject(file.readText())
            val arr = root.optJSONArray("support_app_list") ?: return emptyList()
            val out = ArrayList<App>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val pkg = o.optString("packageName")
                if (pkg.isNotBlank()) {
                    out.add(
                        App(
                            pkg = pkg,
                            name = o.optString("appName", pkg),
                            type = o.optInt("applicationType", 9),
                            notBeta = o.optBoolean("isNotBetaApp", false),
                            supportCarType = o.optInt("supportCarType", 0),
                            magicWindow = o.optBoolean("isSupportMagicWindow", false),
                        )
                    )
                }
            }
            out
        }.getOrDefault(emptyList())
    }

    /**
     * 把所有记录的 isNotBetaApp 改成 true（去掉体验版角标）。
     *
     * 改字段而不是替换图片：宿主用 isNotBetaApp 决定要不要合成角标，
     * 改字段等于让它自己跳过合成，图标始终是应用原图。
     * 返回改动的条数，-1 表示失败。
     */
    fun stripBeta(context: Context): Int {
        val file = mirror(context) ?: return -1
        var changed = 0
        val text = runCatching {
            val json = JSONObject(file.readText())
            val arr = json.optJSONArray("support_app_list") ?: return -1
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                if (!o.optBoolean("isNotBetaApp", false)) {
                    o.put("isNotBetaApp", true)
                    changed++
                }
            }
            // **必须同时抬高 configVersion**：宿主加载时拿缓存文件和 APK 内 assets 的同名文件
            // 比 configVersion，只有缓存更大才用缓存（ck.q.g 的判定）。两边实测都是 1，
            // 相等时宿主回退到内置 assets——所以只改 isNotBetaApp 永远不生效（2026-12-02 实证）。
            // 抬高到 999 后缓存必然是"更新版本"，宿主才会采用我们改过的数据。
            json.put("configVersion", CACHE_VERSION)
            json.toString()
        }.getOrElse { return -1 }
        if (changed == 0) return 0
        runCatching { file.writeText(text) }.onFailure { return -1 }
        RootShell.root("cp " + BASE + "/" + SUPPORT_APP + " " + BASE + "/" + SUPPORT_APP + ".honorhook.bak")
        val ok = RootShell.push(context, file.absolutePath, BASE + "/" + SUPPORT_APP, HOST_PKG, chmod = null)
        return if (ok) changed else -1
    }


    /**
     * 把条目加入/移出投屏列表（改 supportCarType 的 bit 1）。
     *
     * **这是投屏可见性的唯一开关。** 逆向 g8.e.F()：
     *   SUPPORT_CAST_APP_MAP.clear()
     *   List<f8.a> b10 = mAppConfigManager.h()   // h() = support_app_list 中 (supportCarType & 1) == 1
     *   for (f8.a aVar : b10) SUPPORT_CAST_APP_MAP.put(aVar.i(), hVar)
     *   initPhoneAppList()                        // 再用 isSupportedApp(pkgMap.contains) 过滤
     * 车机桌面只认这张表，**完全读不 hn_auto_app_db**。
     * 所以只改 DB 时模块内列表会变、投屏列表不变（用户实测反馈的根因）。
     *
     * 表里没有的包先补一条最小记录再置位，否则无论怎么改都不可能出现。
     */
    fun setCastEnabled(context: Context, pkg: String, enabled: Boolean, appName: String, activity: String): Boolean {
        val file = mirror(context) ?: return false
        val text = runCatching {
            val json = JSONObject(file.readText())
            val arr = json.optJSONArray("support_app_list") ?: return false
            var found = false
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                if (o.optString("packageName") == pkg) {
                    val cur = o.optInt("supportCarType", 0)
                    o.put("supportCarType", if (enabled) cur or CARLIFE_BIT else cur and CARLIFE_BIT.inv())
                    found = true
                }
            }
            if (!found) {
                if (!enabled) return true
                // 云控表里没有：补一条，其余字段取安全默认值
                val o = JSONObject()
                o.put("packageName", pkg)
                o.put("appName", appName)
                o.put("activityName", activity)
                o.put("applicationType", 9)
                o.put("supportCarType", CARLIFE_BIT)
                o.put("isAdaptedForCar", false)
                o.put("isNotBetaApp", true)
                o.put("isUnRemovable", false)
                o.put("hasDeclareHonorAction", false)
                o.put("isSupportVoiceControl", false)
                o.put("isSupportMagicWindow", false)
                o.put("isParkingApp", false)
                arr.put(o)
            }
            json.put("configVersion", CACHE_VERSION)
            json.toString()
        }.getOrElse { return false }
        runCatching { file.writeText(text) }.onFailure { return false }
        RootShell.root("cp " + BASE + "/" + SUPPORT_APP + " " + BASE + "/" + SUPPORT_APP + ".honorhook.bak")
        return RootShell.push(context, file.absolutePath, BASE + "/" + SUPPORT_APP, HOST_PKG, chmod = null)
    }

    /** 批量改类型：把符合 filter 的记录 applicationType 设为 type。 */
    fun setTypes(context: Context, pkgs: Collection<String>, type: Int): Int {
        if (pkgs.isEmpty()) return 0
        val file = mirror(context) ?: return -1
        val wanted = pkgs.toHashSet()
        var changed = 0
        val text = runCatching {
            val json = JSONObject(file.readText())
            val arr = json.optJSONArray("support_app_list") ?: return -1
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                if (o.optString("packageName") in wanted && o.optInt("applicationType", 9) != type) {
                    o.put("applicationType", type)
                    changed++
                }
            }
            json.toString()
        }.getOrElse { return -1 }
        if (changed == 0) return 0
        runCatching { file.writeText(text) }.onFailure { return -1 }
        val ok = RootShell.push(context, file.absolutePath, BASE + "/" + SUPPORT_APP, HOST_PKG, chmod = null)
        return if (ok) changed else -1
    }

    /**
     * 批量设置应用分屏（isSupportMagicWindow）。
     *
     * 逆向依据：云控表 147 条里 isSupportMagicWindow 只有 23 条为 true，
     * 其余 123 条 false —— 车机端的「智慧分屏」按钮是否可用就读这个字段。
     * 没有显式字段的条目按 false 处理（optBoolean 默认值）。
     *
     * @return 实际改动的条数，-1 表示失败
     */
    fun setMagicWindow(context: Context, pkgs: Collection<String>, enabled: Boolean): Int {
        if (pkgs.isEmpty()) return 0
        val file = mirror(context) ?: return -1
        val wanted = pkgs.toHashSet()
        var changed = 0
        val text = runCatching {
            val json = JSONObject(file.readText())
            val arr = json.optJSONArray("support_app_list") ?: return -1
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                if (o.optString("packageName") in wanted &&
                    o.optBoolean("isSupportMagicWindow", false) != enabled
                ) {
                    o.put("isSupportMagicWindow", enabled)
                    changed++
                }
            }
            json.put("configVersion", CACHE_VERSION)
            json.toString()
        }.getOrElse { return -1 }
        if (changed == 0) return 0
        runCatching { file.writeText(text) }.onFailure { return -1 }
        RootShell.root("cp " + BASE + "/" + SUPPORT_APP + " " + BASE + "/" + SUPPORT_APP + ".honorhook.bak")
        val ok = RootShell.push(context, file.absolutePath, BASE + "/" + SUPPORT_APP, HOST_PKG, chmod = null)
        return if (ok) changed else -1
    }
}
