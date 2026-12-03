package top.carlinkkit.root

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log

/**
 * 默认音乐播放器守护服务。
 *
 * ## 为什么需要它
 *
 * 宿主的 `DockAppManager.j0()` 会在投屏断开时把 `CARLIFE_DEFAULT_MEDIA_APP_ITEM`
 * 改回 `com.hihonor.cloudmusic`（j2.f().d() 的硬编码兜底，因为抖音等不在
 * j2 的 5 个白名单包里）。
 *
 * 试过用 Xposed hook `z4.a.z()` 拦截，但这台设备的 LSPosed 是 zygisk 内置形态：
 *   - `pm list packages` 里没有 lsposed 包，XposedService 永不绑定；
 *   - 每次重装 APK，库里 modules.apk_path 会指向已删除的旧路径，hook 加载失败。
 *
 * 所以改用最稳的方式：前台服务常驻，每 [INTERVAL_MS] 检查一次宿主值，
 * 被改了就 root 写回。一次检查 = 一次 su + 读一个 20KB 文件，开销可忽略。
 */
class MediaGuardService : Service() {

    private val handler = Handler(Looper.getMainLooper())

    private val tick = object : Runnable {
        override fun run() {
            runCatching {
                val ok = top.carlinkkit.carlink.HostBridge.enforceDefaultMusic(applicationContext)
                if (ok) Log.i(TAG, "default media restored")
            }.onFailure { Log.w(TAG, "enforce failed", it) }
            handler.postDelayed(this, INTERVAL_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        startAsForeground()
        handler.postDelayed(tick, 3000L)
        Log.i(TAG, "MediaGuardService started")
    }

    private fun startAsForeground() {
        val notif = buildNotification()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun buildNotification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "默认播放器守护", NotificationManager.IMPORTANCE_MIN)
            )
        }
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL)
        else @Suppress("DEPRECATION") Notification.Builder(this)
        return b.setContentTitle("车联增强")
            .setContentText("守护默认音乐播放器设置")
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val TAG = "CarlinkKit"
        private const val CHANNEL = "carlinkkit_guard"
        private const val NOTIF_ID = 0x0C1A

        /** 15 秒一轮：一次 su + 读一个文件。 */
        private const val INTERVAL_MS = 15_000L

        fun start(context: Context) {
            runCatching {
                val i = Intent(context, MediaGuardService::class.java)
                if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(i)
                else context.startService(i)
            }
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, MediaGuardService::class.java)) }
        }
    }
}
