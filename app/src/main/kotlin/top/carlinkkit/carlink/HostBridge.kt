package top.carlinkkit.carlink

import android.content.Context

/**
 * 车联应用清单（**纯 root 实现，无 LSPosed 依赖**）。
 *
 * 数据源两层：
 * 1. `hn_auto_app_db`（宿主私有 SQLite）= 「已添加」列表 —— 车机桌面显示的就是它；
 * 2. `support_app.json`（外部缓存里的云控配置）= 应用类型 `applicationType` 与 `isNotBetaApp`。
 *
 * 两者都通过 [top.carlinkkit.root.RootShell] 用 su + nsenter 读副本、改副本、覆盖回去。
 * 应用类型直接取云控里的 applicationType——这是宿主真正使用的值，不再自己推断。
 */
object HostBridge {

    data class Item(
        val pkg: String,
        val name: String,
        val type: Int,
        val order: Int,
        val notBeta: Boolean,
        /** 车机端是否允许该应用分屏（isSupportMagicWindow）。 */
        val magicWindow: Boolean = false,
    ) {
        /** 界面分类（归并后的组，用于筛选）。 */
        val kind: String get() = AppTypes.group(type)

        /** 官方类型名（9 类）。 */
        val typeLabel: String get() = AppTypes.label(type)
    }

    /**
     * CarLife 协议的 supportCarType 位掩码。
     *
     * k3.p0.U1(protocol, sub) = (ICCE && sub==1) ? 8 : 1；官方「应用管理」页在 CarLife 下用 1。
     * 宿主判定：(item.supportCarType & mask) == mask 才把这个应用放进已添加列表。
     */
    private const val CARLIFE_MASK = 1

    /** 最近一次成功读到清单的时刻（0 = 从未）。 */
    var lastSyncAt: Long = 0
        private set

    fun hasRoot(): Boolean = runCatching { top.carlinkkit.root.RootShell.hasRoot() }.getOrDefault(false)

    /**
     * 读清单：以 DB 的顺序为准，每条附上云控里的类型与 notBeta 标记。
     * 云控表里没有的包（用户自己加的）类型按 COMMON 处理。
     */
    fun refresh(context: Context): List<Item> {
        val rows = runCatching { RootDb.sync(context) && true }.getOrDefault(false)
        if (!rows) return emptyList()
        val dbItems = RootDb.read(context)
        if (dbItems.isEmpty()) return emptyList()

        val cloud = runCatching { top.carlinkkit.root.CloudConfig.read(context) }.getOrDefault(emptyList())
            .associateBy { it.pkg }

        lastSyncAt = System.currentTimeMillis()
        // **宿主不是把 hn_auto_app_db 的行全显示出来。**
        // 逆向 k3.p0.e0() → T0(U1, item)：U1 在 CarLife 协议下为 1、ICCE(sub=1) 下为 8，
        // 判定条件就是 (supportCarType & U1) == U1 —— supportCarType 来自云控 support_app.json。
        // DB 里 41 行、云控表 147 条，按 mask=1 过滤后正好 15 行，与车联「应用管理」页实测条数一致。
        //
        // **但云控表里没有的包必须放行**：那是用户在本模块里手动添加的应用，
        // 宿主端也允许用户自己加（AppItem 的 supportCarType 为 0 时不受上面的掩码约束）。
        // 早先这里写成 `?: false` 一律滤掉，导致刚添加的应用立刻消失（2026-12-02 实测）。
        return dbItems
            .filter { row ->
                val c = cloud[row.pkg] ?: return@filter true
                (c.supportCarType and CARLIFE_MASK) == CARLIFE_MASK
            }
            .map { row ->
                val c = cloud[row.pkg]
                Item(
                    pkg = row.pkg,
                    name = row.name.ifBlank { c?.name ?: row.pkg },
                    type = c?.type ?: AppTypes.TYPE_COMMON,
                    order = row.order,
                    notBeta = c?.notBeta ?: true,
                    magicWindow = c?.magicWindow ?: false,
                )
            }
            // 兜底：宿主 DB 里可能有系统内部组件（如 com.hihonor.android.internal.app，
            // 显示名"完成操作"）。它没有 launcher 入口，不是用户能启动的应用，
            // 不该出现在列表里。清库会被宿主内存缓存回写，所以必须在读取时过滤。
            .filter { item -> isLaunchable(context, item.pkg) }
            // 用户删除过的应用记进黑名单：宿主会重新扫描并写回 DB
            // （如 com.hihonor.android.internal.app 是系统分享组件，已安装就会被扫进来），
            // 光删 DB 挡不住，必须在读取时排除。
            .filterNot { item -> isBlocked(context, item.pkg) }
    }

    // ── 删除黑名单 ────────────────────────────────────────────────
    //
    // 宿主在每次启动时会扫描已安装应用并把它们写回 hn_auto_app_db，
    // 所以"从 DB 删掉"只能维持到下次启动。要真正屏蔽某个应用，
    // 必须在本模块侧记一份黑名单，读取时过滤掉。

    private const val BLOCKED_PREFS = "carlinkkit_blocked"

    private fun blockedSet(context: Context): MutableSet<String> = runCatching {
        context.getSharedPreferences(BLOCKED_PREFS, Context.MODE_PRIVATE)
            .getStringSet("pkgs", emptySet())?.toMutableSet() ?: mutableSetOf()
    }.getOrDefault(mutableSetOf())

    /** 该包是否被用户删除过。 */
    fun isBlocked(context: Context, pkg: String): Boolean = pkg in blockedSet(context)

    /** 加入黑名单（用户点删除时调用）。 */
    fun block(context: Context, pkg: String) {
        val s = blockedSet(context)
        s.add(pkg)
        runCatching {
            context.getSharedPreferences(BLOCKED_PREFS, Context.MODE_PRIVATE)
                .edit().putStringSet("pkgs", s).apply()
        }
    }

    /** 移出黑名单（用户重新添加时调用）。 */
    fun unblock(context: Context, pkg: String) {
        val s = blockedSet(context)
        s.remove(pkg)
        runCatching {
            context.getSharedPreferences(BLOCKED_PREFS, Context.MODE_PRIVATE)
                .edit().putStringSet("pkgs", s).apply()
        }
    }

    /**
     * 该包是否有可启动的 launcher 入口。
     *
     * 只对"非车联内置包"做判断：CarLife+设置（com.baidu.carlife.honor）这类
     * 宿主自己插入的条目没有普通 launcher 图标，但必须保留。
     */
    private fun isLaunchable(context: Context, pkg: String): Boolean {
        if (pkg in HOST_BUILTIN) return true
        return runCatching {
            context.packageManager.getLaunchIntentForPackage(pkg) != null
        }.getOrDefault(false)
    }

    /** 宿主自己插入、不靠 launcher 入口的条目。 */
    private val HOST_BUILTIN = setOf(
        "com.baidu.carlife.honor",
    )

    /**
     * DB 原始全量行（不做掩码过滤）。
     *
     * **任何写库操作都必须基于它**：commit 是 delete + 全量重插，
     * 用 [refresh] 的过滤结果去写会把其余行直接删掉（早期版本的严重 bug）。
     */
    fun allRows(context: Context): List<RootDb.Item> {
        runCatching { RootDb.sync(context) }
        return RootDb.read(context)
    }

    /**
     * 加应用：先写云控表把它放上车机投屏列表，再同步写宿主 DB。
     *
     * **车机桌面只读 SUPPORT_CAST_APP_MAP**（由 support_app.json 的 supportCarType bit1
     * 构建，见 g8.e.F()），不读 hn_auto_app_db。所以必须先改云控表；
     * 只改 DB 时模块内看着加上了、投屏后车机列表毫无变化（用户实测反馈）。
     */
    fun add(context: Context, pkg: String, type: Int): Boolean {
        // 用户主动添加 → 解除黑名单
        runCatching { unblock(context, pkg) }
        val name = appLabel(context, pkg)
        val activity = appActivity(context, pkg)
        val castOk = runCatching {
            top.carlinkkit.root.CloudConfig.setCastEnabled(context, pkg, true, name, activity)
        }.getOrDefault(false)
        val rows = allRows(context).toMutableList()
        val dbOk = if (rows.any { it.pkg == pkg }) true else {
            rows.add(RootDb.Item(pkg, name, activity, rows.size, false))
            runCatching { RootDb.commit(context, rows, hotReload = isCastConnected()) }.getOrDefault(false)
        }
        if (castOk) runCatching {
            top.carlinkkit.root.CloudConfig.setTypes(context, listOf(pkg), type)
        }
        return castOk && dbOk
    }

    /** 删除：云控表移出投屏位 + 从宿主 DB 删行。 */
    fun remove(context: Context, pkg: String): Boolean {
        // 先记黑名单：宿主会把已安装应用重新扫描回来，只删 DB 挡不住
        runCatching { block(context, pkg) }
        val castOk = runCatching {
            top.carlinkkit.root.CloudConfig.setCastEnabled(context, pkg, false, "", "")
        }.getOrDefault(false)
        val dbOk = commitNow(context, allRows(context).filterNot { it.pkg == pkg })
        return castOk || dbOk
    }

    /**
     * 把 [pkg] 移到已添加列表的第 [targetIndex] 位。
     *
     * **不能用 from/to 索引。** 界面上的列表是 [refresh] 过滤后的结果
     * （supportCarType 掩码、类型筛选、搜索），而 DB 里是未过滤的 [allRows]，
     * 两者索引对不上 —— 早先传 (from, to) 导致拖动后顺序错乱（用户实测反馈）。
     *
     * 这里只重排"可见项占据的那些槽位"，其余行（不在已添加列表里的）完全不动，
     * 保证既满足界面预期，也不破坏 DB 里其它数据。
     */
    fun move(context: Context, pkg: String, targetIndex: Int): Boolean {
        val rows = allRows(context).toMutableList()
        if (rows.isEmpty()) return false

        val visible = refresh(context).map { it.pkg }
        val from = visible.indexOf(pkg)
        if (from < 0) return false
        if (targetIndex !in visible.indices) return false
        if (from == targetIndex) return true

        val order = visible.toMutableList()
        order.add(targetIndex, order.removeAt(from))

        // rows 中属于"可见项"的索引槽位，按新顺序回填
        val byPkg = rows.associateBy { it.pkg }
        val slots = rows.withIndex().filter { it.value.pkg in visible }.map { it.index }
        slots.forEachIndexed { i, slot ->
            byPkg[order[i]]?.let { rows[slot] = it }
        }
        // 拖动必须立即落盘：延迟写入会让随后的 reload 读到旧顺序
        val ok = commitNow(context, rows)
        if (!ok) return false

        // **落盘后回读校验**：commitNow 走镜像 + 复制，可能因权限/占用失败但返回 true。
        // 这里读一次真实顺序，确认目标确实到位；不对就报告失败让 UI 回滚。
        val after = runCatching { refresh(context).map { it.pkg } }.getOrDefault(emptyList())
        val want = order.filter { it in after }
        val actual = after.filter { it in want }
        return actual == want
    }

    /** 改单个应用类型（写云控表的 applicationType）。 */
    fun setType(context: Context, pkg: String, type: Int): Boolean =
        runCatching { top.carlinkkit.root.CloudConfig.setTypes(context, listOf(pkg), type) > 0 }.getOrDefault(false)

    /** 批量改类型。 */
    fun setTypes(context: Context, pkgs: Collection<String>, type: Int): Int =
        runCatching { top.carlinkkit.root.CloudConfig.setTypes(context, pkgs, type) }.getOrDefault(-1)

    /** 批量删除。 */
    fun removeAll(context: Context, pkgs: Collection<String>): Boolean {
        pkgs.forEach { runCatching { block(context, it) } }
        val drop = pkgs.toHashSet()
        return commitNow(context, allRows(context).filterNot { it.pkg in drop })
    }

    /** 一键去除所有体验版角标（写云控表 isNotBetaApp=true）。 */
    fun stripBeta(context: Context): Int =
        runCatching { top.carlinkkit.root.CloudConfig.stripBeta(context) }.getOrDefault(-1)

    /**
     * 设置默认音乐播放器。
     *
     * **走 root 直写宿主 prefs，不依赖 LSPosed。**
     *
     * 走过的弯路：曾改成写 RemotePreferences 让 hook 拦截宿主写入。但实测这台设备
     * LSPosed 是 zygisk 内置形态（pm list packages 里没有 lsposed 包），
     * XposedService 永不回调 onServiceBind，远端 prefs 写不进去；
     * 且每次重装 APK，LSPosed 库里 modules.apk_path 会指向已删除的旧路径，
     * hook 直接加载失败。整条 hook 链路在这个环境下不可靠。
     *
     * 所以回到最直接的方式：HostPrefs.write() 用 root 改 app_pref.xml。
     * 宿主仍会在投屏断开时改回去，靠 [MediaGuardWorker] 定时纠正。
     */
    fun setDefaultMusic(context: Context, pkg: String): Boolean {
        // 记录用户意图（定时纠正要用）
        runCatching { top.carlinkkit.root.MediaPrefs.persist(context, pkg) }
        runCatching { top.carlinkkit.root.MediaPrefs.writeShared(context, pkg) }
        return runCatching {
            top.carlinkkit.root.HostPrefs.write(context, top.carlinkkit.root.HostPrefs.KEY_DEFAULT_MEDIA, pkg)
        }.getOrDefault(false)
    }

    /** 当前默认音乐播放器（读宿主 prefs）。 */
    fun defaultMusic(context: Context): String =
        runCatching { top.carlinkkit.root.HostPrefs.read(context, top.carlinkkit.root.HostPrefs.KEY_DEFAULT_MEDIA) }
            .getOrDefault("")

    /**
     * 若宿主值被改掉，纠正回用户选择。
     *
     * @return true 表示执行过纠正
     */
    fun enforceDefaultMusic(context: Context): Boolean {
        val want = runCatching { top.carlinkkit.root.MediaPrefs.wanted(context) }.getOrDefault("")
        if (want.isBlank()) return false
        // 目标应用已卸载就不纠正，避免指向不存在的应用
        val installed = runCatching {
            context.packageManager.getApplicationInfo(want, 0); true
        }.getOrDefault(false)
        if (!installed) return false
        val now = defaultMusic(context)
        if (now == want) return false
        return runCatching {
            top.carlinkkit.root.HostPrefs.write(context, top.carlinkkit.root.HostPrefs.KEY_DEFAULT_MEDIA, want)
        }.getOrDefault(false)
    }

    /**
     * 重排 order_numer（0..n-1），其余字段原样保留。
     *
     * ## 为什么需要延迟写入
     *
     * 投屏中如果车机正停在「应用列表」页，覆盖 DB 会让车机那边读到不一致的数据，
     * 导致投屏断开（用户实测）。而车机停在别的页面时写没问题。
     *
     * 拿不到车机当前页面的可靠信号，所以改用**延迟 + 去抖**：
     * 把写操作攒 [WRITE_DEBOUNCE_MS]，期间用户若连续操作只写一次；
     * 用户切走后车机列表刷新时机也一并错开。
     *
     * 未投屏时不延迟，立即写入（用户体验优先）。
     */
    private fun commitDb(context: Context, rows: List<RootDb.Item>): Boolean {
        val ordered = rows.mapIndexed { idx, it -> it.copy(order = idx) }
        val connected = isCastConnected()

        // 未投屏：立即写
        if (!connected) {
            return runCatching { RootDb.commit(context, ordered, hotReload = false) }
                .getOrDefault(false)
        }

        // 投屏中：延迟合并写入
        scheduleDeferredWrite(context, ordered)
        return true
    }

    /** 待写入的数据（去抖后的最终值）。 */
    @Volatile private var pendingRows: List<RootDb.Item>? = null

    private val writeHandler = android.os.Handler(android.os.Looper.getMainLooper())

    private val writeTask = Runnable {
        val rows = pendingRows ?: return@Runnable
        pendingRows = null
        val ctx = top.carlinkkit.root.AppContextHolder.context ?: return@Runnable
        runCatching {
            // 写入前再判断一次：已经断开就安全停宿主，仍连着就用热更新
            RootDb.commit(ctx, rows, hotReload = isCastConnected())
        }
    }

    /**
     * 延迟写入：每次调用重置计时器，用户停止操作 [WRITE_DEBOUNCE_MS] 后才真正写。
     *
     * 这样连续拖动排序 / 批量操作只产生一次写库，
     * 大幅降低"车机正在读列表时被覆写"的概率。
     */
    private fun scheduleDeferredWrite(context: Context, rows: List<RootDb.Item>) {
        pendingRows = rows
        writeHandler.removeCallbacks(writeTask)
        writeHandler.postDelayed(writeTask, WRITE_DEBOUNCE_MS)
    }

    /** 立即冲刷待写入数据（用户离开应用管理页 / 应用退到后台时调用）。 */
    fun flushPendingWrite() {
        writeHandler.removeCallbacks(writeTask)
        writeTask.run()
    }

    /**
     * 立刻写入并等待完成（不走去抖）。
     *
     * 拖动排序这类"用户松手即想要结果"的操作必须用它：
     * 走后抖的话 UI 立刻 reload 会读到没写完的旧数据，
     * 表现为"拖了但顺序没变"（用户实测反馈）。
     *
     * @return true 表示写成功
     */
    fun commitNow(context: Context, rows: List<RootDb.Item>): Boolean {
        writeHandler.removeCallbacks(writeTask)
        pendingRows = null
        val ordered = rows.mapIndexed { idx, it -> it.copy(order = idx) }
        return runCatching {
            RootDb.commit(context, ordered, hotReload = isCastConnected())
        }.getOrDefault(false)
    }

    /** 延迟写入的去抖窗口。 */
    private const val WRITE_DEBOUNCE_MS = 2500L

    /**
     * 是否正在投屏 —— 统一委托给 RootShell，避免两套判断逻辑不一致。
     */
    fun isCastConnected(): Boolean = runCatching {
        top.carlinkkit.root.RootShell.isCastConnected()
    }.getOrDefault(false)

    private fun appLabel(context: Context, pkg: String): String = runCatching {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault(pkg)

    private fun appActivity(context: Context, pkg: String): String = runCatching {
        context.packageManager.getLaunchIntentForPackage(pkg)?.component?.className ?: ""
    }.getOrDefault("")


    /**
     * 批量设置应用分屏（车机端「智慧分屏」）。
     *
     * 车机读云控表的 isSupportMagicWindow；官方 147 条里只有 23 条为 true。
     * @return 改动条数，-1 失败
     */
    fun setMagicWindow(context: Context, pkgs: Collection<String>, enabled: Boolean): Int =
        runCatching {
            top.carlinkkit.root.CloudConfig.setMagicWindow(context, pkgs, enabled)
        }.getOrDefault(-1)
}
