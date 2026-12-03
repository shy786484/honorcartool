package top.carlinkkit.xposed

import android.content.Context
import android.util.Log
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface

/**
 * 车联增强 —— 宿主进程内的 hook 入口。
 *
 * ## 为什么要 hook 默认播放器
 *
 * 逆向 \`DockAppManager.k()\`（destroy）→ \`j0(当前媒体 app)\`：
 *
 * \`\`\`java
 * if (appItem != null && j2.f().h(appItem.z()) != UNKNOWN)
 *     z4.a.z(ctx, PREF_CARLIFE_DEFAULT_MEDIA_APP_ITEM, appItem.z());
 * else
 *     z4.a.z(ctx, PREF_CARLIFE_DEFAULT_MEDIA_APP_ITEM, j2.f().d());  // = com.hihonor.cloudmusic
 * \`\`\`
 *
 * j2.h(pkg) 只认 5 个硬编码包（f7140b：网易云 / 荣耀云音乐 / 咪咕 / 喜马拉雅 / QQ 音乐），
 * 抖音、Salt Player 等都不在其中 ⇒ 断开投屏时走 else 分支，把默认播放器改回网易云定制品。
 *
 * ## 实现要点（照 HonorHook 的可用结构）
 *
 * - 不做 \`isFirstPackage\` 过滤：宿主可能有多个进程，过滤掉会漏挂；
 * - 全程 \`runCatching\`：hook 挂载失败绝不能炸宿主进程；
 * - 用 [log]（XposedModule 自带，写进 LSPosed 日志）而不是 android.util.Log，
 *   后者只进 logcat，排查时看不到。
 */
class HookEntry : XposedModule() {

    override fun onPackageLoaded(param: XposedModuleInterface.PackageLoadedParam) {
        runCatching {
            // 一行可见：模块是否真的进了这个进程（logcat + LSPosed 日志都能看到）
            log(Log.INFO, TAG, "carlinkkit entry pkg=" + param.packageName)
            // 注入远端 prefs（一次 Binder 读取；读失败 → 空串 → 不干预宿主）
            RemoteConfig.attach(this)

            // **必须延迟挂载。**
            // onPackageLoaded 触发时宿主的 Application 还没建完，dex 也是懒加载的：
            // 实测此刻 Class.forName("z4.a") 在任何 loader 上都返回 null，
            // 但该类确实在 classes3.dex 里（strings 搜到 Lz4/a;）。
            // 所以推迟到宿主主线程跑完启动流程后再挂。
            scheduleHook(param)
        }.onFailure { error ->
            log(Log.ERROR, TAG, "install failed for " + param.packageName, error)
        }
    }

    /**
     * 延迟挂载：用一个 Handler 把 hook 推到宿主主线程队列尾部，并带重试。
     *
     * 宿主启动时主线程很忙，直接 post 可能仍在 dex 未就绪的窗口内，
     * 所以失败后按 500ms 递增重试，最多 [MAX_RETRY] 次。
     */
    private fun scheduleHook(param: XposedModuleInterface.PackageLoadedParam) {
        val main = runCatching {
            android.os.Looper.getMainLooper()
        }.getOrNull() ?: return
        val handler = android.os.Handler(main)
        var attempt = 0
        val task = object : Runnable {
            override fun run() {
                attempt++
                val ok = runCatching { hookDefaultMediaWriter(param) }.getOrDefault(false)
                if (!ok && attempt < MAX_RETRY) {
                    handler.postDelayed(this, 500L * attempt)
                }
            }
        }
        handler.postDelayed(task, 1500L)
    }

    /**
     * Hook \`com.hihonor.auto.z4.a.z(Context, PrefType, String)\`（z4/a.java:336）。
     *
     * 这是宿主写字符串偏好的唯一入口（默认播放器 / 默认地图 / 默认首页应用都走它），
     * 所以在 proceed 前判断：只有键为 CARLIFE_DEFAULT_MEDIA_APP_ITEM 时才替换值。
     */
    private fun hookDefaultMediaWriter(param: XposedModuleInterface.PackageLoadedParam): Boolean {
        // 宿主有 10 个 dex，且 onPackageLoaded 时 Application 可能还没建完。
        // defaultClassLoader 未必能解析所有类，所以按优先级多试几个 loader。
        val loaders = buildList {
            add(param.defaultClassLoader)
            add(Thread.currentThread().contextClassLoader)
            add(HookEntry::class.java.classLoader)
        }.filterNotNull().distinct()

        fun findClass(name: String): Class<*>? {
            for (ld in loaders) {
                val c = runCatching { Class.forName(name, false, ld) }.getOrNull()
                if (c != null) return c
            }
            return null
        }

        val prefTypeClass = findClass("com.hihonor.auto.pref.PrefType") ?: run {
            log(Log.WARN, TAG, "PrefType not ready in " + param.packageName)
            return false
        }

        // **类名是 "z4.a"，不是 "com.hihonor.auto.z4.a"。**
        // jadx 按源码树还原成 com/hihonor/auto/z4/a.java，但 dex 里的真实描述符是 Lz4/a;
        // （在 classes3.dex 里用正则提取确认过）。之前按 jadx 路径写导致 Class.forName 一直返回 null。
        val prefManagerClass = findClass("z4.a") ?: run {
            log(Log.WARN, TAG, "PrefManager not ready in " + param.packageName)
            return false
        }

        val method = runCatching {
            prefManagerClass.getDeclaredMethod(
                "z",
                Context::class.java,
                prefTypeClass,
                String::class.java,
            )
        }.getOrElse {
            log(Log.WARN, TAG, "PrefManager.z not found", it)
            return false
        }

        hook(method).intercept { chain ->
            runCatching {
                val args = chain.args
                val key = callPrefKey(args.getOrNull(1))
                if (key == KEY_DEFAULT_MEDIA) {
                    val wanted = RemoteConfig.wanted()
                    val original = args.getOrNull(2) as? String
                    log(Log.INFO, TAG, "media pref write: original=" + original + " wanted=" + wanted)
                    if (wanted.isNotBlank() && wanted != original) {
                        log(Log.INFO, TAG, "override media pref: " + original + " -> " + wanted)
                        val patched = args.toMutableList().also { it[2] = wanted }.toTypedArray()
                        return@intercept chain.proceed(patched)
                    }
                }
            }.onFailure { log(Log.WARN, TAG, "intercept error", it) }
            chain.proceed()
        }
        log(Log.INFO, TAG, "hooked PrefManager.z() in " + param.packageName)
        // 自检：立刻读一次目标值，确认共享文件通道可用（日志里能直接看到读到什么）
        log(Log.INFO, TAG, "self-check wanted=" + runCatching { RemoteConfig.wanted() }.getOrDefault("<err>"))
        return true
    }

    /** 读 PrefType.getPrefKey()，不依赖混淆后的枚举常量名。 */
    private fun callPrefKey(prefType: Any?): String? {
        if (prefType == null) return null
        return runCatching {
            prefType.javaClass.getMethod("getPrefKey").invoke(prefType) as? String
        }.getOrNull()
    }

    private companion object {
        const val TAG = "CarlinkKit"

        /** PrefType.PREF_CARLIFE_DEFAULT_MEDIA_APP_ITEM 的键字符串。 */
        const val KEY_DEFAULT_MEDIA = "CARLIFE_DEFAULT_MEDIA_APP_ITEM"

        /** 延迟挂载的最大重试次数（每次间隔 500ms 递增）。 */
        const val MAX_RETRY = 8
    }
}
