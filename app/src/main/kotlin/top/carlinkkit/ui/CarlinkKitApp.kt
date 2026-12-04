package top.carlinkkit.ui

import android.app.Application
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import top.carlinkkit.root.AppContextHolder
import top.carlinkkit.root.MediaGuardService
import top.carlinkkit.root.MediaPrefs

/**
 * 应用入口。
 *
 * 默认音乐播放器走 root 直写宿主 prefs + 前台服务定时纠正
 * （[MediaGuardService]），不依赖 LSPosed hook。
 */
class CarlinkKitApp : Application(), XposedServiceHelper.OnServiceListener {

    override fun onCreate() {
        super.onCreate()
        AppContextHolder.context = applicationContext
        FeatureStore.init(this)
        ThemeStore.init(this)
        runCatching { MediaGuardService.start(this) }
        // 冷启动同步一次：把 UI 开关写进 hook 能读的配置文件，
        // 避免用户上次改过开关、但文件被清理后 hook 读到旧值
        runCatching { top.carlinkkit.carlink.ConfigSync.sync(this) }
        runCatching { XposedServiceHelper.registerListener(this) }
    }

    override fun onServiceBind(service: XposedService) {
        MediaPrefs.attach(service)
    }

    override fun onServiceDied(service: XposedService) {
        MediaPrefs.attach(null)
    }
}
