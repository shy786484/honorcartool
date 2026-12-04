package top.carlinkkit.root

import android.content.Context
import java.io.File

/**
 * root 命令执行（KernelSU / Magisk）。
 *
 * **关键：必须走 nsenter。** 应用进程里的 su 继承了应用自己的 mount namespace，
 * 那里 /data/data/com.hihonor.auto 是 No such file or directory（别的包目录不可见）；
 * nsenter -t 1 -m -- 切到 init（PID 1）的 mount namespace 才是整机真实视图。
 * 2026-12-02 实测：不加 nsenter 则 cp 报 No such file，加上即成功。
 */
object RootShell {

    data class Result(val ok: Boolean, val out: String)

    /**
     * root 探测必须走 [root]（su + nsenter），不能走 [run]。
     * run("id") 拿到的是应用自己的 uid，永远不含 uid=0 —— 这会误报「无 root」（2026-12-02 实测踩过）。
     */
    fun hasRoot(): Boolean = root("id").let { it.ok && it.out.contains("uid=0") }

    fun run(cmd: String): Result = exec(arrayOf("sh", "-c", cmd))

    fun root(cmd: String): Result = exec(arrayOf("su", "-c", "nsenter -t 1 -m -- " + cmd))

    /**
     * 把宿主私有文件复制到本应用 filesDir。
     *
     * 先由本应用创建目标文件，再由 root cp 覆盖——cp 写入已存在文件会保留 inode 与属主，
     * 所以副本仍属本应用，可直接用系统 API 读。
     */
    fun pull(context: Context, src: String, name: String): File? {
        val dst = File(context.filesDir, name)
        runCatching { if (!dst.exists()) dst.createNewFile() }
        val r = root("cp " + src + " " + dst.absolutePath)
        return if (r.ok && dst.length() > 0L) dst else null
    }

    /**
     * 写回宿主文件。
     *
     * ### 投屏中不能停宿主
     *
     * 早先无条件 am force-stop，导致改任何设置都断投屏（用户实测：
     * 改默认播放器、去体验版、设应用类型全都断）。
     *
     * ### 不用 cp，用 mv
     *
     * cp 是“清空目标 + 逐块写入”，宿主中途读到就是半截文件。
     * 改用“写临时文件 + rename”，原子替换。
     */
    fun push(context: Context, src: String, dst: String, pkg: String, chmod: String? = "660"): Boolean {
        if (isCastConnected()) {
            return atomicReplace(src, dst, chmod)
        }
        if (pkg.isNotBlank()) root("am force-stop " + pkg)
        val r = root("cp " + src + " " + dst)
        if (r.ok && chmod != null) root("chmod " + chmod + " " + dst)
        return r.ok
    }

    /**
     * 原子替换：写到同目录临时文件 → rename。
     *
     * rename 在同分区是原子的，宿主不会读到半截文件。
     */
    private fun atomicReplace(src: String, dst: String, chmod: String?): Boolean {
        val tmp = dst + ".carlinkkit.new"
        if (!root("cp " + src + " " + tmp).ok) return false
        if (chmod != null) root("chmod " + chmod + " " + tmp)
        val owner = root("stat -c %u:%g " + dst)
        if (owner.ok && owner.out.isNotBlank()) {
            root("chown " + owner.out.trim() + " " + tmp)
        }
        val ok = root("mv -f " + tmp + " " + dst).ok
        if (!ok) root("rm -f " + tmp)
        return ok
    }

    /**
     * 是否正在投屏。
     *
     * 读宿主自己的 auto_device.xml 里的连接状态：
     * last_time_connect_info_prefs = {"p2p_state":true,"wifi_connect":true}
     */
    fun isCastConnected(): Boolean = runCatching {
        val r = root("cat /data/data/com.hihonor.auto/shared_prefs/auto_device.xml 2>/dev/null")
        if (!r.ok) return false
        val line = r.out.lines().firstOrNull {
            it.contains("last_time_connect_info_prefs")
        } ?: return false
        line.contains("p2p_state&quot;:true") ||
            line.contains("wifi_connect&quot;:true")
    }.getOrDefault(false)

    private fun exec(cmd: Array<String>): Result = runCatching {
        val p = Runtime.getRuntime().exec(cmd)
        val out = p.inputStream.bufferedReader().readText()
        val err = p.errorStream.bufferedReader().readText()
        val code = p.waitFor()
        if (code == 0) Result(true, out) else {
            android.util.Log.w("CarlinkKit", "exec code=" + code + " err=" + err.trim())
            Result(false, err)
        }
    }.getOrElse { Result(false, it.message ?: "") }
}
