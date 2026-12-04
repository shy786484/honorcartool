package top.carlinkkit.xposed.hook

import android.util.Log
import top.carlinkkit.xposed.ConfigBridge
import top.carlinkkit.xposed.HookContext
import top.carlinkkit.xposed.HostHook

/**
 * 默认音乐播放器 —— 从**源头**阻止宿主回退。
 *
 * ## 逆向依据
 *
 * `DockAppManager.k()`（destroy）→ `j0(appItem)`：
 *
 * ```java
 * // DockAppManager.java:616
 * public final void j0(AppItem appItem) {
 *     if (appItem == null) return;
 *     else if (j2.f().h(appItem.z()) != UNKNOWN)
 *         z4.a.z(ctx, PREF_CARLIFE_DEFAULT_MEDIA_APP_ITEM, appItem.z());
 *     else
 *         z4.a.z(ctx, PREF_CARLIFE_DEFAULT_MEDIA_APP_ITEM, j2.f().d());  // cloudmusic
 * }
 * ```
 *
 * `j2.h(pkg)`（MediaSupportAppManager.java:105）只认 5 个硬编码包：
 *
 * ```java
 * public MediaProtocol h(String str) {
 *     return TextUtils.isEmpty(str) ? UNKNOWN
 *          : f7140b.contains(str) ? ICC          // 网易云/荣耀音乐/咪咕/喜马拉雅
 *          : f7142d.contains(str) ? UCAR         // 酷狗
 *          : f7141c.contains(str) ? HCC          // 凤凰FM
 *          : TextUtils.equals(str, QQ_MUSIC) ? QQ_MUSIC
 *          : UNKNOWN;
 * }
 * ```
 *
 * 抖音、Salt Player 等不在其中 ⇒ 断开投屏时走 else 分支，被改回网易云定制品。
 *
 * ## 两种拦截策略（同时生效，互为备份）
 *
 * 1. **本 hook**：让 `j2.h(用户选的包)` 返回非 UNKNOWN，宿主走 if 分支，
 *    主动写入用户选的应用 —— 从源头解决，不产生"先改错再改对"的窗口。
 * 2. **[PrefWriteHook]**：兜底拦截 `z4.a.z()` 的实际写入，任何路径改错都能纠正。
 *
 * 两者独立：任一失效，另一个仍能保证结果正确。
 */
class MediaSupportHook : HostHook {

    override val name = "MediaSupportHook"

    override fun install(ctx: HookContext): Boolean {
        // 类名是 "com.hihonor.auto.j2"（MediaSupportAppManager），
        // 从 classes.dex 里确认过真实描述符 Lcom/hihonor/auto/j2;
        val cls = ctx.findClass("com.hihonor.auto.j2") ?: run {
            ctx.log(Log.WARN, "j2 not ready")
            return false
        }

        // MediaProtocol 是内部枚举，用返回类型的名字动态拿，不硬编码混淆名
        val hMethod = runCatching {
            cls.getDeclaredMethod("h", String::class.java)
        }.getOrElse {
            ctx.log(Log.WARN, "j2.h not found", it)
            return false
        }

        val protocolClass = hMethod.returnType

        // 取一个非 UNKNOWN 的枚举常量作为"支持"的返回值。
        // 优先 ICC（网易云/荣耀音乐那条路径，宿主处理最成熟），
        // 拿不到就退而取任意一个非 UNKNOWN 常量。
        val iccConst = runCatching {
            protocolClass.getField("ICC").get(null)
        }.getOrNull()
        val anySupported = iccConst ?: runCatching {
            (protocolClass.enumConstants as? Array<*>)
                ?.firstOrNull { it?.toString() != "UNKNOWN" }
        }.getOrNull()

        if (anySupported == null) {
            ctx.log(Log.WARN, "no non-UNKNOWN MediaProtocol constant")
            return false
        }

        val unknownConst = runCatching { protocolClass.getField("UNKNOWN").get(null) }.getOrNull()

        ctx.module.hook(hMethod).intercept { chain ->
            runCatching {
                val pkg = chain.args.getOrNull(0) as? String
                val wanted = ConfigBridge.wantedMedia()
                // 只接管"用户指定的那个包"，其他包保持宿主原判定
                if (!wanted.isNullOrBlank() && pkg == wanted) {
                    val orig = chain.proceed()
                    // 宿主本来判定为 UNKNOWN 才需要覆盖；已是已知协议就不动
                    if (orig == unknownConst || orig == null) {
                        ctx.log(Log.INFO, "j2.h($pkg) $orig -> $anySupported")
                        return@intercept anySupported
                    }
                }
            }.onFailure { ctx.log(Log.WARN, "j2.h intercept error", it) }
            chain.proceed()
        }

        ctx.log(Log.INFO, "hooked j2.h() -> ICC for user-selected media app")
        return true
    }
}
