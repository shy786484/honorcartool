package top.carlinkkit.xposed

import android.content.SharedPreferences
import io.github.libxposed.api.XposedModule

/**
 * 宿主进程内读取模块配置（只读）。
 *
 * hook 跑在 com.hihonor.auto 进程里，读不到 top.carlinkkit 的私有 prefs，
 * 所以用 libxposed 的 RemotePreferences：按 group 名跨进程共享，
 * 由模块 UI 侧（MediaPrefs.persist）写入。
 *
 * 任何读取失败都退化为空串 ⇒ 不改写宿主值（保持原行为），
 * 绝不因为配置读取问题影响宿主。
 */
/** 保存 module 实例，供 wanted() 在缓存未命中时重新取 RemotePreferences。 */
object ModuleRef {
    @Volatile
    var module: XposedModule? = null
}

object RemoteConfig {

    private const val GROUP = "carlinkkit_config"
    private const val KEY_WANTED = "wanted_default_media"

    /** 与模块 UI 约定的共享文件（UI 用 root 写，hook 用 su 读）。 */
    private const val SHARED_FILE = "/data/local/tmp/carlinkkit_media.txt"

    @Volatile
    private var prefs: SharedPreferences? = null

    /**
     * 由 HookEntry 在 onPackageLoaded 时注入 module 实例。
     *
     * 不用全局 holder：多个进程/多次加载时，谁先跑谁写会互相覆盖；
     * 每次挂载时用当前 module 取一次 prefs 最稳。
     */
    fun attach(module: XposedModule?) {
        ModuleRef.module = module
        if (prefs != null) return
        prefs = runCatching { module?.getRemotePreferences(GROUP) }.getOrNull()
    }

    /**
     * 用户选择的默认音乐播放器包名；空串表示不干预宿主。
     *
     * **每次调用都重新取 RemotePreferences 实例。**
     * 早先缓存 SharedPreferences 对象，但它的内存快照是在 attach 那一刻生成的：
     * 若模块 UI 在此之后才写入（XposedService 异步绑定，很常见），
     * hook 会一直读到旧值（空串），日志表现为 wanted= 而远端库里其实有值。
     */
    fun wanted(): String {
        // 1) 优先读共享文件 —— 主通道。
        //    XposedService 在这台设备绑不上（无 LSPosed 包），RemotePreferences 写不进去；
        //    设备也没 sqlite3 改 modules_config.db。共享文件是唯一可靠通道。
        readSharedFile()?.let { if (it.isNotBlank()) return it }

        // 2) 退回 RemotePreferences（若某天 Service 能绑上）
        val p = prefs
        val v = runCatching { p?.getString(KEY_WANTED, "") }.getOrNull()
        if (!v.isNullOrBlank()) return v
        val fresh = runCatching { ModuleRef.module?.getRemotePreferences(GROUP) }.getOrNull()
        if (fresh != null) {
            prefs = fresh
            return runCatching { fresh.getString(KEY_WANTED, "") ?: "" }.getOrDefault("")
        }
        return ""
    }

    /**
     * 读共享文件 /data/local/tmp/carlinkkit_media.txt。
     *
     * hook 跑在宿主进程（uid = 宿主的 u0_aXXX），没有权限直接读，
     * 但宿主的进程里能起 su —— 用 su 读。
     * 读失败返回 null（区别于"读到空串"）。
     */
    private fun readSharedFile(): String? = runCatching {
        val proc = Runtime.getRuntime().exec(arrayOf("su", "-c", "cat " + SHARED_FILE))
        val out = proc.inputStream.bufferedReader().readText().trim()
        proc.waitFor()
        if (out.isNotEmpty()) out else null
    }.getOrNull()
}
