package top.carlinkkit.xposed

import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface

/**
 * hook 注册表。
 *
 * 每个功能实现为一个 [HostHook]，由 [HookEntry] 在宿主进程里统一调度。
 * 新增功能只需写一个 HostHook 并加进 [HookEntry.HOOKS]，不用改调度逻辑。
 */
interface HostHook {

    /** 日志里显示的名字。 */
    val name: String

    /**
     * 尝试安装。
     *
     * @param ctx 宿主进程上下文（类加载器、模块实例、日志）
     * @return true = 安装成功；false = 依赖的类还没就绪，稍后重试
     */
    fun install(ctx: HookContext): Boolean
}

/**
 * hook 安装上下文。
 *
 * 封装了"在哪个进程里、用哪个类加载器找类、往哪写日志"这些共性，
 * 让每个 HostHook 只关心自己的目标类和方法。
 */
class HookContext(
    val module: XposedModule,
    val packageName: String,
    private val loaders: List<ClassLoader>,
) {

    /** 按优先级在多个类加载器里找类；找不到返回 null（不抛异常）。 */
    fun findClass(name: String): Class<*>? {
        for (ld in loaders) {
            val c = runCatching { Class.forName(name, false, ld) }.getOrNull()
            if (c != null) return c
        }
        return null
    }

    /** 写 LSPosed 日志（不是 logcat —— 后者排查时看不到）。 */
    fun log(level: Int, msg: String, t: Throwable? = null) {
        runCatching {
            if (t == null) module.log(level, TAG, "[$packageName] $msg")
            else module.log(level, TAG, "[$packageName] $msg", t)
        }
    }

    companion object {
        const val TAG = "CarlinkKit"
    }
}
