package top.carlinkkit.root

import android.content.Context
import io.github.libxposed.service.XposedService

/**
 * 默认音乐播放器偏好（模块侧）。
 *
 * 真正改写发生在宿主进程：hook 了 `z4.a.z(Context, PrefType, String)`，
 * 见 [top.carlinkkit.xposed.HookEntry]。宿主每次写 CARLIFE_DEFAULT_MEDIA_APP_ITEM，
 * hook 都会用这里写下的「目标值」替换掉它的写入值。
 *
 * ## 为什么要三条通道
 *
 * 目标是让宿主进程里的 hook 能读到用户选的应用。试过的路：
 *
 * 1. **RemotePreferences**（XposedService）：最正规，但实测这台设备
 *    `pm list packages | grep lsposed` 为空 —— LSPosed 是 zygisk 内置形态，
 *    不会回调 `onServiceBind`，所以远端 prefs 永远写不进去。
 * 2. **直写 modules_config.db**：需要设备上有 `sqlite3` 命令，实测没有（toybox 也没有）。
 * 3. **共享文件**：UI 用 root 写到 `/data/local/tmp/carlinkkit_media.txt`，
 *    hook 在宿主进程里用 `su -c cat` 读。两个进程都能访问，最可靠 —— **主通道**。
 *
 * 所以 [HostBridge.setDefaultMusic] 三条同时写，任意一条成功 hook 就能读到。
 */
object MediaPrefs {

    private const val LOCAL = "carlinkkit_guard"
    private const val KEY_WANTED = "wanted_default_media"
    private const val KEY_PENDING = "pending_sync"
    private const val REMOTE_GROUP = "carlinkkit_config"

    /** 与 hook 约定的共享文件（UI 用 root 写，hook 用 su 读）。 */
    const val SHARED_FILE = "/data/local/tmp/carlinkkit_media.txt"

    @Volatile
    private var service: XposedService? = null

    /** 由 Application 注册。 */
    fun attach(s: XposedService?) {
        service = s
        if (s != null) flushPending()
    }

    /** 用户选择的目标包名（空 = 不干预宿主）。 */
    fun wanted(context: Context): String = runCatching {
        prefs(context).getString(KEY_WANTED, "") ?: ""
    }.getOrDefault("")

    /**
     * 记录目标并尝试同步。
     *
     * 本地 prefs 永远先写成功（用户意图的唯一可信副本）；
     * 远端同步失败时记 pending，attach 或 verifyRemote 时补。
     */
    fun persist(context: Context, pkg: String): Boolean {
        runCatching {
            prefs(context).edit().putString(KEY_WANTED, pkg).apply()
        }
        val svc = service ?: run {
            runCatching { prefs(context).edit().putBoolean(KEY_PENDING, true).apply() }
            return false
        }
        val ok = writeRemote(svc, pkg)
        runCatching { prefs(context).edit().putBoolean(KEY_PENDING, !ok).apply() }
        return ok
    }

    // ── 共享文件通道（主通道）─────────────────────────────────────

    /** 写共享文件（root）。 */
    fun writeShared(context: Context, pkg: String): Boolean {
        val tmp = java.io.File(context.filesDir, "media.txt")
        runCatching { tmp.writeText(pkg) }
        if (!tmp.exists()) return false
        val r = RootShell.root(
            "cp " + tmp.absolutePath + " " + SHARED_FILE + " && chmod 644 " + SHARED_FILE
        )
        return r.ok
    }

    /** 读共享文件（供排查用）。 */
    fun readShared(): String {
        val r = RootShell.root("cat " + SHARED_FILE)
        return if (r.ok) r.out.trim() else ""
    }

    /** 读通用配置文件（root）。 */
    fun readConfigFile(): String {
        val r = RootShell.root("cat /data/local/tmp/carlinkkit.conf")
        return if (r.ok) r.out else ""
    }

    /**
     * 同步通用配置文件 /data/local/tmp/carlinkkit.conf。
     *
     * hook 侧（ConfigBridge.get）按 mtime 缓存读取，为后续功能预留扩展点：
     * 加新开关时往这里加一行，不用改 hook 的文件读取逻辑。
     */
    fun writeConfig(context: Context, kv: Map<String, String>): Boolean {
        val text = kv.entries.joinToString("\n") { it.key + "=" + it.value }
        val tmp = java.io.File(context.filesDir, "carlinkkit.conf")
        runCatching { tmp.writeText(text) }
        if (!tmp.exists()) return false
        val r = RootShell.root(
            "cp " + tmp.absolutePath + " /data/local/tmp/carlinkkit.conf" +
                " && chmod 644 /data/local/tmp/carlinkkit.conf"
        )
        return r.ok
    }

    // ── RemotePreferences 通道 ────────────────────────────────────

    /** 服务绑定后补写。不信任 pending：重装 APK 会让 LSPosed 清远端配置。 */
    fun flushPending() {
        val svc = service ?: return
        val ctx = AppContextHolder.context ?: return
        val ok = writeRemote(svc, wanted(ctx))
        runCatching { prefs(ctx).edit().putBoolean(KEY_PENDING, !ok).apply() }
    }

    /** 校验远端与本地一致，不一致就重写。 */
    fun verifyRemote(context: Context): Boolean {
        val svc = service ?: return false
        val want = wanted(context)
        val remote = runCatching {
            svc.getRemotePreferences(REMOTE_GROUP).getString(KEY_WANTED, "") ?: ""
        }.getOrDefault("")
        if (remote == want) {
            runCatching { prefs(context).edit().putBoolean(KEY_PENDING, false).apply() }
            return true
        }
        val ok = writeRemote(svc, want)
        runCatching { prefs(context).edit().putBoolean(KEY_PENDING, !ok).apply() }
        return ok
    }

    /** 手动重试同步。 */
    fun forceSync(context: Context): Boolean {
        val svc = service ?: return false
        val ok = writeRemote(svc, wanted(context))
        runCatching { prefs(context).edit().putBoolean(KEY_PENDING, !ok).apply() }
        return ok
    }

    /** 远端是否已同步（实际查询远端）。 */
    fun isSynced(context: Context): Boolean {
        val svc = service ?: return false
        val want = wanted(context)
        return runCatching {
            (svc.getRemotePreferences(REMOTE_GROUP).getString(KEY_WANTED, "") ?: "") == want
        }.getOrDefault(false)
    }

    private fun writeRemote(svc: XposedService, pkg: String): Boolean = runCatching {
        svc.getRemotePreferences(REMOTE_GROUP).edit()
            .putString(KEY_WANTED, pkg).commit()
    }.getOrDefault(false)

    private fun prefs(context: Context) =
        context.getSharedPreferences(LOCAL, Context.MODE_PRIVATE)
}

/** 保存 Application context，供无参的 flushPending 使用。 */
object AppContextHolder {
    @Volatile
    var context: Context? = null
}
