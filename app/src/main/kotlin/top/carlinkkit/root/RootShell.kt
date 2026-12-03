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

    /** 写回宿主：先停宿主（否则它用内存缓存覆盖回去）→ 覆盖 → 修权限。 */
    fun push(context: Context, src: String, dst: String, pkg: String, chmod: String? = "660"): Boolean {
        if (pkg.isNotBlank()) root("am force-stop " + pkg)
        val r = root("cp " + src + " " + dst)
        if (r.ok && chmod != null) root("chmod " + chmod + " " + dst)
        return r.ok
    }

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
