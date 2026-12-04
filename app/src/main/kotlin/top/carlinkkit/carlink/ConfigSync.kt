package top.carlinkkit.carlink

import android.content.Context
import top.carlinkkit.FeatureCatalog
import top.carlinkkit.ui.FeatureStore

/**
 * 把本地开关同步成 hook 能读的配置文件。
 *
 * ## 为什么需要这一步
 *
 * hook 跑在宿主进程（com.hihonor.auto），读不到模块的私有 prefs，
 * 所以两边靠 `/data/local/tmp/carlinkkit.conf` 通信：
 *
 * ```
 * # 模块 UI（root 写）              # hook（普通权限读）
 * FeatureStore.isEnabled(key)  →   ConfigBridge.isEnabled(key)
 * ```
 *
 * 每次切换开关、每次冷启动都要调一次 [sync]，否则 hook 看到的还是旧值。
 *
 * ## 文件格式
 *
 * ```
 * hide_app_folder=1
 * fix_app_icon=1
 * wanted_default_media=com.salt.music
 * ```
 *
 * hook 侧 [top.carlinkkit.xposed.ConfigBridge] 按 mtime 缓存，文件一改立刻生效，
 * 不需要重启宿主。
 */
object ConfigSync {

    /**
     * 把当前所有开关写进配置文件。
     *
     * @return true 表示写成功
     */
    fun sync(context: Context): Boolean = runCatching {
        val kv = HashMap<String, String>()

        // 1) 各功能开关（FeatureCatalog 里声明过的）
        FeatureCatalog.HOST_KEYS.forEach { (localKey, hostKey) ->
            kv[hostKey] = if (FeatureStore.isEnabled(localKey)) "1" else "0"
        }

        // 2) 默认播放器目标（hook 的 j2.h / z4.a.z 都要读）
        val wanted = runCatching {
            top.carlinkkit.root.MediaPrefs.wanted(context)
        }.getOrDefault("")
        if (wanted.isNotBlank()) kv["wanted_default_media"] = wanted

        top.carlinkkit.root.MediaPrefs.writeConfig(context, kv)
    }.getOrDefault(false)

    /**
     * 只同步某一个开关（切换时调用，比全量同步更轻）。
     */
    fun syncFlag(context: Context, localKey: String): Boolean {
        val hostKey = FeatureCatalog.HOST_KEYS[localKey] ?: return false
        return runCatching {
            // 保留文件里其他键，只更新这一个
            val existing = readExisting()
            existing[hostKey] = if (FeatureStore.isEnabled(localKey)) "1" else "0"
            top.carlinkkit.root.MediaPrefs.writeConfig(context, existing)
        }.getOrDefault(false)
    }

    /** 读当前文件内容，避免覆盖掉别的键。 */
    private fun readExisting(): MutableMap<String, String> {
        val out = HashMap<String, String>()
        runCatching {
            val text = top.carlinkkit.root.MediaPrefs.readConfigFile()
            text.lines().forEach { line ->
                val i = line.indexOf('=')
                if (i > 0) out[line.substring(0, i).trim()] = line.substring(i + 1).trim()
            }
        }
        return out
    }
}
