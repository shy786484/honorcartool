package top.carlinkkit.xposed

import io.github.libxposed.api.XposedModule
import java.io.File

/**
 * hook 侧的配置读取。
 *
 * ## 为什么不用 RemotePreferences
 *
 * 这台设备的 LSPosed 是 zygisk 内置形态（`pm list packages | grep lsposed` 为空），
 * `XposedService` 永不回调 `onServiceBind`，所以 `getRemotePreferences()` 拿不到
 * 模块 UI 写入的值 —— 实测读出来永远是空串。
 *
 * ## 为什么也不该用 su
 *
 * 早先用 `Runtime.exec("su -c cat ...")` 读配置，能用但代价大：
 * 每次 hook 触发都要 fork 一个 su 进程，宿主主线程上做这事有卡顿风险。
 *
 * 实测 `/data/local/tmp` 是 `drwxrwx--x`（其他用户可进入）、
 * 文件是 `-rw-r--r--`（所有人可读），**普通应用权限就能直接读**。
 * 所以主路径改成直接读文件，su 只作为兜底。
 */
object ConfigBridge {

    /** 与模块 UI 约定的共享文件。 */
    const val SHARED_FILE = "/data/local/tmp/carlinkkit_media.txt"

    /** 更通用的配置文件：每行 `key=value`，为后续功能预留。 */
    const val CONFIG_FILE = "/data/local/tmp/carlinkkit.conf"

    private const val KEY_WANTED_MEDIA = "wanted_default_media"

    /** 缓存文件 mtime，避免每次 hook 都读盘。 */
    @Volatile private var mediaCache: String? = null
    @Volatile private var mediaMtime: Long = -1L

    @Volatile private var kvCache: Map<String, String> = emptyMap()
    @Volatile private var kvMtime: Long = -1L

    /**
     * 用户选择的默认音乐播放器；空串表示不干预宿主。
     *
     * 按 mtime 缓存：模块 UI 每次写入都会更新文件，mtime 变了才重读。
     */
    fun wantedMedia(): String {
        val f = File(SHARED_FILE)
        val mtime = runCatching { f.lastModified() }.getOrDefault(-1L)
        if (mtime == mediaMtime) return mediaCache ?: ""
        mediaMtime = mtime
        val v = runCatching { f.readText().trim() }.getOrNull()
            ?: readViaSu(SHARED_FILE)
        mediaCache = v
        return v
    }

    /**
     * 读通用配置键值（为后续功能预留）。
     *
     * 例：`force_magic_window=true`、`hide_beta=true`
     */
    fun get(key: String): String? {
        val f = File(CONFIG_FILE)
        val mtime = runCatching { f.lastModified() }.getOrDefault(-1L)
        if (mtime != kvMtime) {
            kvMtime = mtime
            kvCache = runCatching {
                f.readLines()
                    .mapNotNull { line ->
                        val i = line.indexOf('=')
                        if (i <= 0) null
                        else line.substring(0, i).trim() to line.substring(i + 1).trim()
                    }
                    .toMap()
            }.getOrDefault(emptyMap())
        }
        return kvCache[key] ?: kvCache[KEY_WANTED_MEDIA]
    }

    /**
     * 布尔开关。
     *
     * 约定：值为 "1" / "true" / "on" 视为开启；文件里没有该键时用 [default]。
     */
    fun isEnabled(key: String, default: Boolean = false): Boolean {
        val v = get(key) ?: return default
        return v == "1" || v.equals("true", ignoreCase = true) || v.equals("on", ignoreCase = true)
    }

    /**
     * 读任意共享文件（供触发信号用）。
     *
     * 每次都读盘、不缓存 —— 触发文件需要实时感知变化。
     */
    fun readFile(path: String): String? = runCatching {
        val f = File(path)
        if (!f.isFile) null else f.readText().trim()
    }.getOrNull()

    /** 写共享文件（hook 侧回写 ack）。 */
    fun writeFile(path: String, content: String): Boolean = runCatching {
        File(path).writeText(content)
        true
    }.getOrDefault(false)

    /** su 兜底：直接读文件失败时（SELinux 或权限变更）才走这里。 */
    private fun readViaSu(path: String): String = runCatching {
        val p = Runtime.getRuntime().exec(arrayOf("su", "-c", "cat $path"))
        val out = p.inputStream.bufferedReader().readText().trim()
        p.waitFor()
        out
    }.getOrDefault("")
}
