package top.carlinkkit.xposed

import android.util.Log
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface
import top.carlinkkit.xposed.hook.AppIconHook
import top.carlinkkit.xposed.hook.HideAppFolderHook
import top.carlinkkit.xposed.hook.HostReloadHook
import top.carlinkkit.xposed.hook.MediaSupportHook
import top.carlinkkit.xposed.hook.PrefWriteHook

/**
 * 车联增强 —— 宿主进程内的 hook 入口。
 *
 * ## 设计
 *
 * 调度与功能分离：
 * - 本类只负责"在合适的时机、用合适的类加载器、带重试地"调用各个 [HostHook]；
 * - 每个功能实现为一个 HostHook，加功能只需往 [HOOKS] 里加一项。
 *
 * ## 为什么必须延迟挂载
 *
 * `onPackageLoaded` 触发时宿主的 Application 还没建完，dex 也是懒加载的：
 * 实测此刻 `Class.forName("z4.a")` 在任何 loader 上都返回 null，
 * 但该类确实在 classes3.dex 里（用正则搜到 `Lz4/a;`）。
 * 所以推到宿主主线程队列尾部再挂，并按 500ms 递增重试。
 *
 * ## 容错原则
 *
 * - 不做 `isFirstPackage` 过滤：宿主可能有多个进程，过滤掉会漏挂；
 * - 全程 `runCatching`：hook 挂载失败绝不能炸宿主进程；
 * - 用 [XposedModule.log] 而不是 `android.util.Log`，后者只进 logcat，排查时看不到。
 */
class HookEntry : XposedModule() {

    override fun onPackageLoaded(param: XposedModuleInterface.PackageLoadedParam) {
        runCatching {
            log(Log.INFO, TAG, "entry pkg=" + param.packageName)
            scheduleInstall(param)
        }.onFailure {
            log(Log.ERROR, TAG, "install failed for " + param.packageName, it)
        }
    }

    /**
     * 把安装推到宿主主线程队列尾部，并带递增重试。
     *
     * 每个 hook 独立记录成功状态：某个 hook 的依赖没就绪，不影响其他 hook。
     */
    private fun scheduleInstall(param: XposedModuleInterface.PackageLoadedParam) {
        val main = runCatching { android.os.Looper.getMainLooper() }.getOrNull() ?: return
        val handler = android.os.Handler(main)

        // 宿主有 10 个 dex，onPackageLoaded 时 Application 可能还没建完。
        // defaultClassLoader 未必能解析所有类，所以多准备几个 loader。
        val loaders = buildList {
            add(param.defaultClassLoader)
            add(Thread.currentThread().contextClassLoader)
            add(HookEntry::class.java.classLoader)
        }.filterNotNull().distinct()

        val ctx = HookContext(this, param.packageName, loaders)
        val done = HashSet<String>()

        var attempt = 0
        val task = object : Runnable {
            override fun run() {
                attempt++
                HOOKS.forEach { hook ->
                    if (hook.name in done) return@forEach
                    val ok = runCatching { hook.install(ctx) }.getOrDefault(false)
                    if (ok) {
                        done.add(hook.name)
                        ctx.log(Log.INFO, hook.name + " installed (attempt " + attempt + ")")
                    }
                }
                if (done.size < HOOKS.size && attempt < MAX_RETRY) {
                    handler.postDelayed(this, 500L * attempt)
                } else {
                    ctx.log(
                        Log.INFO,
                        "install done: " + done.size + "/" + HOOKS.size + " after " + attempt + " attempts",
                    )
                }
            }
        }
        handler.postDelayed(task, INITIAL_DELAY_MS)
    }

    private companion object {
        const val TAG = "CarlinkKit"

        /** 初始延迟：等宿主 Application 建完。 */
        const val INITIAL_DELAY_MS = 1500L

        /** 最大重试次数（间隔 500ms 递增）。 */
        const val MAX_RETRY = 8

        /**
         * 所有 hook。新增功能在这里加一项即可。
         *
         * 顺序有意义：先装"源头"hook（让宿主自己写对），
         * 再装"兜底"hook（万一还是写错，拦下来改掉）。
         */
        val HOOKS: List<HostHook> = listOf(
            MediaSupportHook(),
            PrefWriteHook(),
            HideAppFolderHook(),
            AppIconHook(),
            HostReloadHook(),
        )
    }
}
