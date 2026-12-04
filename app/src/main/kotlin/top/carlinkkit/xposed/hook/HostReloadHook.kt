package top.carlinkkit.xposed.hook

import android.content.Context
import android.util.Log
import top.carlinkkit.xposed.ConfigBridge
import top.carlinkkit.xposed.HookContext
import top.carlinkkit.xposed.HostHook

/**
 * 模块改完 DB 后，让**宿主自己重新加载内存列表**，避免投屏断开。
 *
 * ## 断开的真实原因
 *
 * 宿主 `AppDataManager` 在内存里缓存着应用列表，DB 文件只是它的持久化副本。
 * 模块从外部改 DB 文件后：
 *
 * - **文件变了，内存没变** → 宿主用旧列表继续渲染/上报；
 * - 一旦它某次操作发现"内存和文件对不上"，就会走异常分支，断开投屏连接。
 *
 * 之前试过 `cp` 覆写（半截数据）→ 改用 `mv` 原子替换（仍有概率断），
 * 都没解决根本问题：**内存与文件不一致**。
 *
 * ## 解法
 *
 * 改完文件后通知宿主重载。宿主有现成的方法：
 *
 * ```java
 * // k3/p0.java:1465  CarLifeSupportAppMgr
 * public void z1(Context context) {
 *     Q();  D1();  B1();  C1(context, pm);
 *     this.f21893b.addAll(this.f21895d);
 *     W1();  P1();  V1(this.f21896e);
 *     ...
 * }
 * ```
 *
 * 它是"清空内存列表 → 从 DB/配置重新读 → 重建索引"的全量刷新入口。
 *
 * ## 通信方式
 *
 * 模块写一个触发文件，hook 在宿主进程里轮询它：
 *
 * - `/data/local/tmp/carlinkkit_reload` 内容为时间戳
 * - hook 发现时间戳变化 → 调 `p0.r0().z1(context)`
 * - 回写 ack 到 `carlinkkit_reload.ack`
 *
 * 轮询间隔 1.2 秒，一次 stat，开销可忽略。
 */
class HostReloadHook : HostHook {

    override val name = "HostReloadHook"

    @Volatile private var started = false

    override fun install(ctx: HookContext): Boolean {
        val p0Cls = ctx.findClass("k3.p0") ?: run {
            ctx.log(Log.WARN, "k3.p0 not ready")
            return false
        }

        // p0.r0() —— 单例
        val instanceFn = runCatching {
            p0Cls.getDeclaredMethod("r0")
        }.getOrNull()
        if (instanceFn == null) {
            ctx.log(Log.WARN, "p0.r0 not found")
            return false
        }

        // z1(Context) —— 全量重载
        val reloadFn = runCatching {
            p0Cls.declaredMethods.first { m ->
                m.name == "z1" && m.parameterTypes.size == 1 &&
                    m.parameterTypes[0] == Context::class.java
            }
        }.getOrNull()
        if (reloadFn == null) {
            ctx.log(Log.WARN, "p0.z1 not found")
            return false
        }

        if (started) return true
        started = true

        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        var last = ""

        val task = object : Runnable {
            override fun run() {
                runCatching {
                    val stamp = ConfigBridge.readFile(TRIGGER)?.trim()
                    if (!stamp.isNullOrBlank() && stamp != last) {
                        last = stamp
                        val app = currentContext()
                        if (app != null) {
                            val mgr = instanceFn.invoke(null)
                            reloadFn.invoke(mgr, app)
                            ConfigBridge.writeFile(ACK, stamp)
                            ctx.log(Log.INFO, "host reloaded list, stamp=$stamp")
                        } else {
                            ctx.log(Log.WARN, "no app context for reload")
                        }
                    }
                }.onFailure { ctx.log(Log.WARN, "reload failed", it) }
                handler.postDelayed(this, POLL_MS)
            }
        }
        handler.postDelayed(task, POLL_MS)

        ctx.log(Log.INFO, "HostReloadHook polling " + TRIGGER)
        return true
    }

    /** 宿主进程的 Application context。 */
    private fun currentContext(): Context? = runCatching {
        Class.forName("android.app.ActivityThread")
            .getMethod("currentApplication")
            .invoke(null) as? Context
    }.getOrNull()

    private companion object {
        const val POLL_MS = 1200L
        const val TRIGGER = "/data/local/tmp/carlinkkit_reload"
        const val ACK = "/data/local/tmp/carlinkkit_reload.ack"
    }
}
