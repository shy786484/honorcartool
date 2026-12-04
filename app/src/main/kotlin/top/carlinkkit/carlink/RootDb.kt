package top.carlinkkit.carlink

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.File

/**
 * 直接读写宿主「已添加」列表数据库（需要 root）。
 *
 * 逆向结论（docs/reverse/carlink.md §七·3）：
 * 车机桌面的应用清单存在宿主私有库
 *   /data/data/com.hihonor.auto/databases/hn_auto_app_db
 * 表结构（b1.b 建表）：
 *   hn_auto_app_db(_id INTEGER PRIMARY KEY AUTOINCREMENT, package_name TEXT UNIQUE,
 *     display_name TEXT, activity_name TEXT, is_fixed TEXT, order_numer INTEGER)
 * 列语义（b1.a.e/f 映射）：package_name=包名、display_name=显示名、
 * activity_name=启动 Activity、order_numer=顺序、is_fixed=是否固定项。
 *
 * 通道：模块进程读不到该路径（不同 UID），所以用 root 把库镜像到本应用私有目录
 * （先由本应用创建目标文件，再用 cp 覆盖写入会保留原 inode 与属主 ⇒ 本进程可正常读取），
 * 再用系统 SQLiteDatabase 解析。写回同理：改镜像 → 停宿主 → cp 回 → 用户重开宿主。
 */
object RootDb {

    private const val HOST_DB = "/data/data/com.hihonor.auto/databases/hn_auto_app_db"
    private const val HOST_PKG = "com.hihonor.auto"
    private const val TAG = "CarlinkKit"

    /** 一条已添加应用。 */
    data class Item(
        val pkg: String,
        val name: String,
        val activity: String,
        val order: Int,
        val fixed: Boolean,
    )

    private fun mirror(context: Context): File = File(context.filesDir, "host_apps.db")

    /** root 是否可用（su -c id 输出含 uid=0）。 */
    fun hasRoot(): Boolean = runCatching { exec(arrayOf("su", "-c", "id"))?.contains("uid=0") == true }
        .getOrDefault(false)

    /** 把宿主库拉到镜像文件。 */
    fun sync(context: Context): Boolean {
        val dst = mirror(context)
        runCatching { if (!dst.exists()) dst.createNewFile() }
        val path = dst.absolutePath
        val ok = exec(root("cp " + HOST_DB + " " + path)) != null
        android.util.Log.i(TAG, "sync ok=" + ok + " size=" + dst.length())
        return ok
    }

    /** 读镜像里的清单（按 order_numer 升序）。 */
    fun read(context: Context): List<Item> {
        val file = mirror(context)
        if (!file.exists() || file.length() == 0L) return emptyList()
        return runCatching {
            SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                db.rawQuery(
                    "select package_name, display_name, activity_name, order_numer, is_fixed " +
                        "from hn_auto_app_db order by order_numer",
                    null,
                ).use { c ->
                    val out = ArrayList<Item>()
                    while (c.moveToNext()) {
                        val pkg = c.getString(0) ?: continue
                        out.add(
                            Item(
                                pkg = pkg,
                                name = c.getString(1) ?: pkg,
                                activity = c.getString(2) ?: "",
                                order = c.getInt(3),
                                fixed = (c.getString(4) ?: "false").equals("true", true),
                            ),
                        )
                    }
                    out
                }
            }
        }.getOrElse {
            android.util.Log.e(TAG, "read failed", it)
            emptyList()
        }
    }

    /**
     * 写回宿主库。
     *
     * 两种模式：
     *
     * **投屏中（hotReload=true）**：不停宿主，直接覆盖 DB 文件，随后通知宿主重载。
     * 实测宿主没有保持 DB 文件句柄（/proc/pid/fd 里搜不到 hn_auto_app_db），
     * 且数据库用 journal 而非 WAL 模式，连接按需开闭 —— 直接覆盖是安全的。
     *
     * **未投屏（hotReload=false）**：保持原 force-stop 流程，最稳妥。
     *
     * 早先无条件 force-stop，导致投屏中改一下应用列表就断开投屏（用户实测）。
     */
    fun commit(context: Context, items: List<Item>, hotReload: Boolean = false): Boolean {
        val file = mirror(context)
        val local = runCatching {
            SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                db.beginTransaction()
                try {
                    db.execSQL("delete from hn_auto_app_db")
                    items.forEachIndexed { idx, item ->
                        db.execSQL(
                            "insert into hn_auto_app_db" +
                                "(package_name, display_name, activity_name, order_numer, is_fixed) " +
                                "values(?,?,?,?,?)",
                            arrayOf<Any>(
                                item.pkg, item.name, item.activity, idx,
                                if (item.fixed) "true" else "false",
                            ),
                        )
                    }
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
            }
            true
        }.getOrElse {
            android.util.Log.e(TAG, "commit local failed", it)
            false
        }
        if (!local) return false

        if (hotReload) {
            // 投屏中：不停宿主。
            //
            // 关键：不用 cp —— cp 是"清空目标 + 逐块写入"，
            // 宿主在写入过程中读到文件就是半截的，可能直接断开投屏（用户实测）。
            //
            // 改用 mv（同分区 rename，原子操作）：
            // 宿主要么看到旧文件、要么看到新文件，不存在中间态。
            val tmp = HOST_DB + ".new"
            exec(root("cp " + file.absolutePath + " " + tmp))
            exec(root("chmod 660 " + tmp))
            // 属主不硬编码（重装后 uid 会变）：先读原文件的 uid:gid 再套用。
            // 注意 toybox 的 chown 不支持 --reference，必须用 stat 取数值。
            val owner = exec(root("stat -c %u:%g " + HOST_DB))
            if (!owner.isNullOrBlank()) {
                exec(root("chown " + owner.trim() + " " + tmp))
            }
            val ok = exec(root("mv -f " + tmp + " " + HOST_DB)) != null
            if (ok) {
                // **关键**：文件换掉后，宿主内存里还是旧列表。
                // 不通知它重载的话，它某次操作发现内存与文件不一致就会断投屏。
                triggerHostReload()
            }
            android.util.Log.i(TAG, "commit hot ok=" + ok + " items=" + items.size)
            return ok
        }

        // 未投屏：停宿主后整文件覆盖，最稳妥
        exec(root("am force-stop " + HOST_PKG))
        val ok = exec(root("cp " + file.absolutePath + " " + HOST_DB)) != null
        if (ok) {
            exec(root("chmod 660 " + HOST_DB))
            android.util.Log.i(TAG, "commit ok items=" + items.size)
        }
        return ok
    }

    /**
     * 通知宿主重新加载应用列表。
     *
     * 写一个时间戳到 /data/local/tmp/carlinkkit_reload，
     * 宿主进程里的 HostReloadHook 轮询到变化后会调 p0.z1(context) 全量刷新。
     *
     * 为什么必须做：DB 文件换了，但宿主内存里还是旧列表；
     * 它某次操作发现两者对不上，就会走异常分支断开投屏。
     */
    private fun triggerHostReload() {
        val stamp = System.currentTimeMillis().toString()
        val tmp = "/data/local/tmp/carlinkkit_reload"
        runCatching {
            val local = java.io.File.createTempFile("reload", ".txt")
            local.writeText(stamp)
            exec(root("cp " + local.absolutePath + " " + tmp))
            exec(root("chmod 644 " + tmp))
            local.delete()
        }
    }

    /**
     * 关键：应用进程里的 su 继承了**应用自己的 mount namespace**，
     * 在那里 /data/data/com.hihonor.auto 是 No such file or directory（App 沙箱视图下别的包目录不可见）。
     * `nsenter -t 1 -m --` 切到 init 的 mount namespace（即整机真实视图）后才能正常访问宿主数据。
     * 2026-12-02 实测：不加 nsenter ⇒ cp 报 "No such file or directory"；加上即成功。
     */
    private fun root(cmd: String): Array<String> = arrayOf("su", "-c", "nsenter -t 1 -m -- " + cmd)

    private fun exec(cmd: Array<String>): String? = runCatching {
        val p = Runtime.getRuntime().exec(cmd)
        val out = p.inputStream.bufferedReader().readText()
        val err = p.errorStream.bufferedReader().readText()
        val code = p.waitFor()
        if (code == 0) out else {
            android.util.Log.w(TAG, "exec code=" + code + " err=" + err.trim())
            null
        }
    }.getOrNull()
}
