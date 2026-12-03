package top.carlinkkit.root

import android.content.Context
import java.io.File

/**
 * 宿主偏好文件读写（/data/data/com.hihonor.auto/shared_prefs/app_pref.xml）。
 *
 * 逆向结论（z4.a + PrefType）：宿主的全局偏好在 shared_prefs，默认音乐播放器存在
 * app_pref 的 CARLIFE_DEFAULT_MEDIA_APP_ITEM（实测值 com.hihonor.cloudmusic），
 * 默认地图在 CARLIFE_DEFAULT_MAP_APP。读写都走 root：拉副本 → 改 → 覆盖回去。
 */
object HostPrefs {

    private const val HOST_PKG = "com.hihonor.auto"
    private const val DIR = "/data/data/com.hihonor.auto/shared_prefs"
    private const val APP_PREF = "app_pref.xml"
    private const val MIRROR = "host_app_pref.xml"

    /** PrefType.PREF_CARLIFE_DEFAULT_MEDIA_APP_ITEM */
    const val KEY_DEFAULT_MEDIA = "CARLIFE_DEFAULT_MEDIA_APP_ITEM"

    /** PrefType.PREF_CARLIFE_DEFAULT_MAP_APP */
    const val KEY_DEFAULT_MAP = "CARLIFE_DEFAULT_MAP_APP"

    fun read(context: Context, key: String): String {
        val file = RootShell.pull(context, DIR + "/" + APP_PREF, MIRROR) ?: return ""
        return runCatching { parse(file)[key] ?: "" }.getOrDefault("")
    }

    fun write(context: Context, key: String, value: String): Boolean {
        val file = RootShell.pull(context, DIR + "/" + APP_PREF, MIRROR) ?: return false
        val changed = runCatching {
            val xml = file.readText()
            val updated = replaceString(xml, key, value)
            if (updated == xml) return@runCatching false
            file.writeText(updated)
            true
        }.getOrDefault(false)
        if (!changed) return false
        // 先备份再覆盖：宿主解析失败会丢掉整份偏好
        RootShell.root("cp " + DIR + "/" + APP_PREF + " " + DIR + "/" + APP_PREF + ".honorhook.bak")
        return RootShell.push(context, file.absolutePath, DIR + "/" + APP_PREF, HOST_PKG)
    }

    /**
     * 用正则解析 <string name="k">v</string>，不用 XmlPullParser。
     *
     * 原因：prefs 里有 <set><string>…</string></set> 这类无 name 属性的嵌套 string，
     * 用 pull parser 记录"上一个 START_TAG 的 name"会把这些值错挂到别的键上，
     * 实测导致 CARLIFE_DEFAULT_MEDIA_APP_ITEM 读成空串（界面显示"跟随系统"）。
     * 本模块只关心字符串键，正则既准确又不会误伤其它类型。
     */
    private fun parse(file: File): Map<String, String> {
        val text = runCatching { file.readText() }.getOrElse { return emptyMap() }
        val out = HashMap<String, String>()
        STRING_ENTRY.findAll(text).forEach { m ->
            val key = m.groupValues[1]
            val value = m.groupValues[2]
                .replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")
            out[key] = value
        }
        return out
    }

    private val STRING_ENTRY = Regex("""<string name="([^"]+)">([^<]*)</string>""")

    /**
     * 只做字符串级替换：宿主 prefs 有上百个键（long/boolean/set 混杂），
     * 整体重写容易写错类型，定点替换风险最小。
     */
    private fun replaceString(xml: String, key: String, value: String): String {
        val esc = value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        val pattern = Regex("<string name=\"" + java.util.regex.Pattern.quote(key) + "\">.*?</string>", RegexOption.DOT_MATCHES_ALL)
        val replacement = "<string name=\"" + key + "\">" + esc + "</string>"
        return if (pattern.containsMatchIn(xml)) pattern.replace(xml, replacement)
        else xml.replaceFirst("</map>", "    " + replacement + "\n</map>")
    }
}
