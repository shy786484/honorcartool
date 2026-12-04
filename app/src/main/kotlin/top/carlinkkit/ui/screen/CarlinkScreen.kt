package top.carlinkkit.ui.screen

import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BrightnessAuto
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import android.widget.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.carlinkkit.FeatureCatalog
import top.carlinkkit.carlink.AppTypes
import top.carlinkkit.carlink.HostBridge
import top.carlinkkit.ui.FeatureStore
import kotlin.math.roundToInt

/** 一行的高度（拖动排序按它换算目标位置）。 */
private val ROW_HEIGHT = 58.dp

/** 筛选维度一：是否已添加。 */
private const val SCOPE_ALL = "all"
private const val SCOPE_ADDED = "added"
private const val SCOPE_UNADDED = "unadded"

/** 类型筛选条（按官方 9 类归并成 6 组，组内仍可选具体类型）。 */
private val FILTER_GROUPS = listOf(
    "music" to "音乐",
    "nav" to "导航",
    "audio" to "有声",
    "video" to "视频",
    "game" to "游戏",
    "other" to "其他",
)

/**
 * 车联增强主界面。
 *
 * 应用页采用**紧凑单行列表**（58dp/行，原先的大卡片约 100dp），
 * 同屏可显示约 12 行而不是 6 行；已添加与未添加用不同视觉：
 * - 已添加：浅底圆角块 + 拖动手柄 + 删除；
 * - 未添加：无底色、次级文字 + 右侧「添加」。
 *
 * 筛选分两个维度（可组合）：
 * - 范围：全部 / 已添加 / 未添加；
 * - 类型：全部 / 音乐 / 导航 / 其他。
 */
@Composable
fun CarlinkScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var page by remember { mutableStateOf(0) }

    // 离开应用管理页时立即冲刷延迟写入，避免用户以为没保存
    LaunchedEffect(page) {
        if (page != 0) {
            withContext(Dispatchers.IO) { HostBridge.flushPendingWrite() }
        }
    }
    var items by remember { mutableStateOf<List<HostBridge.Item>>(emptyList()) }
    var musicPkg by remember { mutableStateOf("") }
    // 三态：null = 尚未检测完；true = 有 root；false = 无 root
    var rooted by remember { mutableStateOf<Boolean?>(null) }
    var permissionDialog by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }

    fun reload() {
        scope.launch {
            busy = true
            val has = withContext(Dispatchers.IO) { HostBridge.hasRoot() }
            rooted = has
            if (!has) permissionDialog = true
            if (has) {
                items = withContext(Dispatchers.IO) { HostBridge.refresh(context) }
                musicPkg = withContext(Dispatchers.IO) { HostBridge.defaultMusic(context) }
                // 远端配置可能被 LSPosed 清掉（重装 APK 时），每次刷新都校验补写
                withContext(Dispatchers.IO) {
                    runCatching { top.carlinkkit.root.MediaPrefs.verifyRemote(context) }
                }
            }
            busy = false
        }
    }

    LaunchedEffect(Unit) { reload() }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(Modifier.weight(1f)) {
            Row(
                Modifier.fillMaxWidth()
                    // 状态栏高度 + 视觉留白；enableEdgeToEdge 下不加会被状态栏压住
                    .statusBarsPadding()
                    .padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (page == 0) "应用" else "设置",
                    fontSize = 26.sp, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                // 主题切换：跟随系统 → 日间 → 夜间 循环
                ThemeToggle()
                Spacer(Modifier.width(8.dp))
                if (busy) {
                    Text("读取中…", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    Pill("刷新", active = false) { reload() }
                }
            }

            when (page) {
                0 -> AppPage(
                    context = context,
                    items = items,
                    onReload = { reload() },
                    onMove = { pkg, to ->
                        // move() 内部是同步写入（commitNow），写完 reload 才能读到新顺序
                        scope.launch {
                            val ok = withContext(Dispatchers.IO) { HostBridge.move(context, pkg, to) }
                            if (!ok) toast(context, "排序保存失败")
                            reload()
                        }
                    },
                    onRemove = { pkg ->
                        scope.launch {
                            withContext(Dispatchers.IO) { HostBridge.remove(context, pkg) }
                            reload()
                        }
                    },
                    onSetType = { pkg, type ->
                        scope.launch {
                            val ok = withContext(Dispatchers.IO) { HostBridge.setType(context, pkg, type) }
                            toast(context, if (ok) "已改为" + typeLabel(type) else "类型写入失败")
                            reload()
                        }
                    },
                    onBatchType = { pkgs, type ->
                        scope.launch {
                            val n = withContext(Dispatchers.IO) { HostBridge.setTypes(context, pkgs, type) }
                            toast(context, if (n >= 0) "已把 " + n + " 个应用改为" + typeLabel(type) else "批量修改失败")
                            reload()
                        }
                    },
                    onBatchRemove = { pkgs ->
                        scope.launch {
                            withContext(Dispatchers.IO) { HostBridge.removeAll(context, pkgs) }
                            toast(context, "已删除 " + pkgs.size + " 个应用")
                            reload()
                        }
                    },
                    onAdd = { pkg, type ->
                        scope.launch {
                            val ok = withContext(Dispatchers.IO) { HostBridge.add(context, pkg, type) }
                            toast(context, if (ok) "已添加（重开车联生效）" else "添加失败")
                            reload()
                        }
                    },
                    onMagicWindow = { pkgs, enabled ->
                        scope.launch {
                            val n = withContext(Dispatchers.IO) {
                                HostBridge.setMagicWindow(context, pkgs, enabled)
                            }
                            toast(context, if (n >= 0)
                                (if (enabled) "已为 " else "已取消 ") + n + " 个应用的分屏"
                            else "分屏设置失败")
                            reload()
                        }
                    },
                )
                1 -> SettingsPage(
                    context = context,
                    musicPkg = musicPkg,
                    musicChoices = items.filter { it.kind == "music" },
                    onSetMusic = { pkg ->
                        scope.launch {
                            val ok = withContext(Dispatchers.IO) { HostBridge.setDefaultMusic(context, pkg) }
                            musicPkg = if (ok) pkg else musicPkg
                            toast(context, if (ok) "默认音乐播放器已设为 " + pkg
                            else "已保存，但 LSPosed 服务未就绪；请保持模块启用后重开本应用")
                        }
                    },
                    onForceSync = {
                        scope.launch {
                            val ok = withContext(Dispatchers.IO) {
                                top.carlinkkit.root.MediaPrefs.forceSync(context)
                            }
                            toast(context, if (ok) "已同步到 LSPosed" else "同步失败：LSPosed 服务未连接")
                        }
                    },
                    onStripBeta = {
                        scope.launch {
                            val n = withContext(Dispatchers.IO) { HostBridge.stripBeta(context) }
                            toast(context, when {
                                n > 0 -> "已去除 " + n + " 个应用的体验版标识"
                                n == 0 -> "所有应用都是正式版标识"
                                else -> "修改失败，请确认 root"
                            })
                        }
                    },
                )
            }
        }

        // 固定底栏：不浮在内容上，内容区靠 weight(1f) 让出高度
        BottomBar(page) { page = it }
    }

    // 权限检测未通过：提示开启后退出软件
    if (permissionDialog) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { /* 必须授权，不允许点外部关闭 */ },
            title = { Text("需要 root 权限", fontSize = 17.sp, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold) },
            text = {
                Column {
                    Text(
                        "「车联增强」通过 root 读写荣耀车联的数据（应用清单、默认播放器等），" +
                            "没有 root 权限无法工作。",
                        fontSize = 13.sp,
                    )
                    Spacer(Modifier.height(10.dp))
                    Text("请按以下步骤授权：", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(6.dp))
                    Text("1. 打开 KernelSU / Magisk", fontSize = 12.sp)
                    Text("2. 在「超级用户」里找到「车联增强」", fontSize = 12.sp)
                    Text("3. 打开授权开关", fontSize = 12.sp)
                    Text("4. 回到本应用重试", fontSize = 12.sp)
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "授权后点「重试」；若仍失败，请确认 root 管理器本身工作正常。",
                        fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                Text(
                    "重试",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clickable {
                            permissionDialog = false
                            reload()
                        }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                )
            },
            dismissButton = {
                Text(
                    "退出",
                    fontSize = 14.sp, color = MaterialTheme.colorScheme.error,
                    modifier = Modifier
                        .clickable {
                            permissionDialog = false
                            (context as? android.app.Activity)?.finishAffinity()
                                ?: android.os.Process.killProcess(android.os.Process.myPid())
                        }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                )
            },
        )
    }
}

/** 应用页：双维筛选 + 紧凑列表（已添加可拖动排序）。 */
@Composable
private fun AppPage(
    context: Context,
    items: List<HostBridge.Item>,
    onReload: () -> Unit,
    onMove: (String, Int) -> Unit,
    onRemove: (String) -> Unit,
    onSetType: (String, Int) -> Unit,
    onBatchType: (Collection<String>, Int) -> Unit,
    onBatchRemove: (Collection<String>) -> Unit,
    onAdd: (String, Int) -> Unit,
    onMagicWindow: (Collection<String>, Boolean) -> Unit,
) {
    var scopeFilter by remember { mutableStateOf(SCOPE_ALL) }
    var kindFilter by remember { mutableStateOf("all") }
    var query by remember { mutableStateOf("") }
    var batch by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    // 类型选择弹窗：点类型徽章时打开，列出官方 9 类
    var typePickerFor by remember { mutableStateOf<HostBridge.Item?>(null) }
    // 批量设类型：弹窗选 9 类中的一类
    var batchTypePicker by remember { mutableStateOf(false) }
    // 拖动排序：拖动中维护一份「预览顺序」，松手才写库 —— 这样拖动时就能看到实时换位效果
    var dragFrom by remember { mutableStateOf(-1) }
    var dragTo by remember { mutableStateOf(-1) }
    var previewOrder by remember { mutableStateOf<List<String>?>(null) }
    // onDrag 回调给的是**每帧增量**，必须自己累加，否则永远算不出跨行
    // 拖动起点在可见列表里的索引（固定不变）
    var dragOrigin by remember { mutableStateOf(-1) }
    // 手指相对起点的绝对位移（px），既用于浮层位移也用于算目标行
    var dragTotal by remember { mutableStateOf(0f) }
    val rowHeightPx = with(LocalDensity.current) { ROW_HEIGHT.toPx() }
    // 拖动换位的迟滞量：0.15 行，即超过 0.65 行才换位、退回 0.35 行以内不换回
    val HYSTERESIS = 0.15f
    // 筛选条件一变就回到顶部，否则会停在上一次的滚动位置（看起来像"已添加区没渲染"）
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    LaunchedEffect(scopeFilter, kindFilter, query) {
        runCatching { listState.scrollToItem(0) }
    }

    val added = remember(items) { items }
    val addedPkgs = remember(items) { items.map { it.pkg }.toSet() }
    val launchable = remember(context) { loadLaunchableApps(context) }

    fun matches(pkg: String, name: String): Boolean =
        query.isBlank() || name.contains(query, true) || pkg.contains(query, true)

    val baseAdded = added
        .filter { kindFilter == "all" || it.kind == kindFilter }
        .filter { matches(it.pkg, it.name) }

    // 拖动中按预览顺序重排，实现「实时看到拖动结果」
    val visibleAdded = remember(baseAdded, previewOrder) {
        val order = previewOrder ?: return@remember baseAdded
        val byPkg = baseAdded.associateBy { it.pkg }
        val reordered = order.mapNotNull { byPkg[it] }
        // 兜底：预览顺序里没覆盖到的（理论上不会有）接在后面
        reordered + baseAdded.filter { it.pkg !in order }
    }

    val unadded = if (scopeFilter == SCOPE_ADDED) emptyList() else launchable
        .filter { it.pkg !in addedPkgs }
        .filter { matches(it.pkg, it.label) }

    val showAddedSection = scopeFilter != SCOPE_UNADDED && visibleAdded.isNotEmpty()
    val showUnaddedSection = scopeFilter != SCOPE_ADDED && unadded.isNotEmpty()

    Column(Modifier.fillMaxSize()) {
        // 范围筛选
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Pill("全部", scopeFilter == SCOPE_ALL) { scopeFilter = SCOPE_ALL }
            Pill("已添加 " + added.size, scopeFilter == SCOPE_ADDED) { scopeFilter = SCOPE_ADDED }
            Pill("未添加 " + launchable.count { it.pkg !in addedPkgs }, scopeFilter == SCOPE_UNADDED) {
                scopeFilter = SCOPE_UNADDED
            }
        }

        // 类型筛选：分组（音乐/导航/有声/视频/游戏/其他），与官方 9 类对应
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SmallAction("全部类型", selected = kindFilter == "all") { kindFilter = "all" }
            FILTER_GROUPS.forEach { (key, label) ->
                val n = added.count { it.kind == key }
                SmallAction(label + " " + n, selected = kindFilter == key) { kindFilter = key }
            }
        }

        SearchBar(query) { query = it }

        if (batch) {
            // 批量工具条：两行布局。
            // 早先所有按钮挤在一行，「退出批量」被 Spacer 推到屏幕外看不见 ——
            // 现在退出按钮固定在第一行最左，永不被挤掉。
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SmallAction("✕ 退出批量", danger = true) {
                        batch = false
                        selected = emptySet()
                    }
                    Spacer(Modifier.weight(1f))
                    Text("已选 " + selected.size, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val pool = visibleAdded.map { it.pkg }
                    val allSel = pool.isNotEmpty() && selected.containsAll(pool)
                    SmallAction(if (allSel) "取消全选" else "全选", selected = allSel) {
                        selected = if (allSel) emptySet() else pool.toHashSet()
                    }
                }
                Spacer(Modifier.height(4.dp))
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SmallAction("设类型") { batchTypePicker = true }
                    SmallAction("开分屏") { onMagicWindow(selected, true) }
                    SmallAction("关分屏") { onMagicWindow(selected, false) }
                    SmallAction("删除", danger = true) {
                        onBatchRemove(selected)
                        selected = emptySet()
                    }
                }
            }
        } else {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Spacer(Modifier.weight(1f))
                SmallAction("批量") { batch = true }
            }
        }

        LazyColumn(
            Modifier.fillMaxSize(),
            state = listState,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
        ) {
            if (showAddedSection) {
                item {
                    SectionHeader("已添加 · 长按右侧手柄拖动排序", visibleAdded.size)
                }
                itemsIndexed(visibleAdded) { index, item ->
                    AddedRow(
                        context = context,
                        item = item,
                        index = index,
                        dragging = dragOrigin >= 0 && item.pkg == previewOrder?.getOrNull(dragTo),
                        // 被拖行已经在预览里移到 dragTo，视觉上再补上"未走完的那部分"位移
                        dragOffsetY = if (dragOrigin >= 0 && item.pkg == previewOrder?.getOrNull(dragTo)) {
                            dragTotal - (dragTo - dragOrigin) * rowHeightPx
                        } else 0f,
                        batch = batch,
                        checked = item.pkg in selected,
                        onCheck = {
                            selected = if (item.pkg in selected) selected - item.pkg else selected + item.pkg
                        },
                        onDragStart = {
                            dragOrigin = index
                            dragTo = index
                            dragTotal = 0f
                            previewOrder = visibleAdded.map { it.pkg }
                        },
                        onDrag = { dy ->
                            val order = previewOrder ?: return@AddedRow
                            dragTotal += dy
                            // **用绝对位移算目标行**，不要用增量累积：
                            //   目标 = 起点 + round(总位移 / 行高)
                            // 这样拖动过程中随时能回到任意位置，不会因增量舍入而漂移。
                            // **带迟滞的阈值**：单纯 roundToInt 在 0.5 行附近会反复抖动，
                            // 手指微抖就来回换位，松手时位置不确定。
                            // 改用 0.65 行作为换位阈值，并且一旦换位就要求反向超过 0.35 行才换回。
                            val rowsMoved = dragTotal / rowHeightPx
                            val rounded = if (rowsMoved >= 0) {
                                (rowsMoved + HYSTERESIS).toInt()
                            } else {
                                -((-rowsMoved + HYSTERESIS).toInt())
                            }
                            val target = (dragOrigin + rounded).coerceIn(0, order.lastIndex)
                            if (target != dragTo) {
                                // 从当前预览序列里把被拖的项挪到 target
                                val cur = order.indexOf(item.pkg)
                                if (cur >= 0 && cur != target) {
                                    val list = order.toMutableList()
                                    list.add(target, list.removeAt(cur))
                                    previewOrder = list
                                }
                                dragTo = target
                            }
                        },
                        onDragEnd = {
                            val order = previewOrder
                            val origin = dragOrigin
                            dragTo = -1
                            dragOrigin = -1
                            dragTotal = 0f
                            previewOrder = null

                            // **用预览序列里的最终位置作为目标**，不要用 dragTo。
                            //
                            // dragTo 是"手指算出来的目标行"，而预览序列是已经挪好的结果。
                            // 拖动中如果只有小幅移动（没跨过一整行），dragTo 可能等于 origin，
                            // 但预览序列里元素可能已经换了位置 —— 用 dragTo 判断会漏掉这次移动。
                            val finalIndex = order?.indexOf(item.pkg) ?: -1
                            if (order != null && origin >= 0 && finalIndex >= 0 && finalIndex != origin) {
                                // 目标位置以预览序列为准
                                onMove(item.pkg, finalIndex)
                            } else if (order != null && origin >= 0 && finalIndex == origin) {
                                // 位置没变也要提交一次：可能是"拖出去又拖回来"，
                                // 期间预览序列已被重排过，落盘能保证 DB 与界面一致
                                onMove(item.pkg, origin)
                            }
                        },
                        onCycleType = { onSetType(item.pkg, nextType(item.type)) },
                        onPickType = { typePickerFor = item },
                        onRemove = { onRemove(item.pkg) },
                    )
                }
            }

            if (showUnaddedSection) {
                item {
                    SectionHeader("未添加 · 点右侧添加", unadded.size)
                }
                itemsIndexed(unadded) { _, app ->
                    UnaddedRow(context, app) { onAdd(app.pkg, AppTypes.TYPE_COMMON) }
                }
            }

            if (!showAddedSection && !showUnaddedSection) {
                item {
                    Text(
                        when {
                            items.isEmpty() -> "没有读到已添加应用：确认 root 已授权，并至少打开过一次荣耀车联。"
                            else -> "没有匹配的应用"
                        },
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 24.dp),
                    )
                }
            }
        }
    }

    // 类型选择弹窗：列出官方 9 类，点一个就改
    typePickerFor?.let { target ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { typePickerFor = null },
            title = { Text("选择应用类型", fontSize = 16.sp) },
            text = {
                Column {
                    Text(target.name, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(8.dp))
                    AppTypes.ALL.forEach { t ->
                        Row(
                            Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    if (target.type == t) MaterialTheme.colorScheme.primaryContainer
                                    else Color.Transparent
                                )
                                .clickable {
                                    onSetType(target.pkg, t)
                                    typePickerFor = null
                                }
                                .padding(horizontal = 10.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(AppTypes.label(t), fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f))
                            if (target.type == t) {
                                Icon(Icons.Rounded.CheckCircle, null, tint = Color(0xFF2E7D32),
                                    modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Text("取消", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.clickable { typePickerFor = null }
                        .padding(horizontal = 12.dp, vertical = 8.dp))
            },
        )
    }

    // 批量设类型：一次改掉所有已选应用，覆盖官方全部 9 类
    if (batchTypePicker) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { batchTypePicker = false },
            title = { Text("批量设置类型", fontSize = 16.sp) },
            text = {
                Column {
                    Text("已选 " + selected.size + " 个应用", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(8.dp))
                    AppTypes.ALL.forEach { t ->
                        Row(
                            Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    onBatchType(selected, t)
                                    batchTypePicker = false
                                }
                                .padding(horizontal = 10.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(AppTypes.label(t), fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f))
                        }
                    }
                }
            },
            confirmButton = {
                Text("取消", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.clickable { batchTypePicker = false }
                        .padding(horizontal = 12.dp, vertical = 8.dp))
            },
        )
    }
}

/** 已添加行：浅底块 + 图标 + 名称/包名 + 类型徽章 + 拖动柄/删除。 */
@Composable
private fun AddedRow(
    context: Context,
    item: HostBridge.Item,
    index: Int,
    dragging: Boolean,
    dragOffsetY: Float,
    batch: Boolean,
    checked: Boolean,
    onCheck: () -> Unit,
    onDragStart: () -> Unit,
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit,
    onCycleType: () -> Unit,
    onPickType: () -> Unit,
    onRemove: () -> Unit,
) {
    val icon = remember(item.pkg) { loadIcon(context, item.pkg) }
    Row(
        Modifier
            .fillMaxWidth()
            .height(ROW_HEIGHT)
            .padding(vertical = 2.dp)
            // 被拖的行跟随手指上下移动、浮起（阴影+放大），其余行照常排布
            .graphicsLayer {
                if (dragging) {
                    translationY = dragOffsetY
                    scaleX = 1.02f
                    scaleY = 1.02f
                    shadowElevation = 12.dp.toPx()
                    shape = RoundedCornerShape(12.dp)
                    clip = true
                }
            }
            .clip(RoundedCornerShape(12.dp))
            .background(
                when {
                    dragging -> MaterialTheme.colorScheme.primaryContainer
                    checked -> MaterialTheme.colorScheme.primaryContainer
                    else -> MaterialTheme.colorScheme.surfaceVariant
                }
            )
            .then(if (batch) Modifier.clickable { onCheck() } else Modifier)
            .padding(start = 8.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (batch) {
            Icon(
                if (checked) Icons.Rounded.CheckCircle else Icons.Rounded.Add,
                null,
                tint = if (checked) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.outline,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(8.dp))
        }

        AppIcon(icon, item.name, 36.dp)

        Spacer(Modifier.width(10.dp))

        Column(Modifier.weight(1f)) {
            Text(
                item.name, fontSize = 14.sp, fontWeight = FontWeight.Medium,
                // 必须显式指定：Compose 的 Text 默认色在部分 Material3 版本下
                // 会回退成 Color.Unspecified（渲染为黑色），夜间模式就看不清了
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(
                item.pkg, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }

        // 点类型徽章即循环切换（音乐 → 导航 → 其他），比单独的「切换」按钮少一个控件
        TypeBadge(item.type, clickable = !batch, onClick = onPickType)

        if (!batch) {
            Spacer(Modifier.width(4.dp))
            Icon(
                Icons.Rounded.DragHandle, "拖动排序",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .pointerInput(index) {
                        detectDragGesturesAfterLongPress(
                            onDragStart = { onDragStart() },
                            onDragEnd = { onDragEnd() },
                            onDragCancel = { onDragEnd() },
                            onDrag = { change, amount -> change.consume(); onDrag(amount.y) },
                        )
                    },
            )
            Icon(
                Icons.Rounded.Delete, "删除",
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onRemove),
            )
        }
    }
}

/** 未添加行：无底色、次级配色，右侧只有「添加」——和已添加视觉明显不同。 */
@Composable
private fun UnaddedRow(context: Context, app: SimpleApp, onAdd: () -> Unit) {
    val icon = remember(app.pkg) { loadIcon(context, app.pkg) }
    Row(
        Modifier.fillMaxWidth().height(ROW_HEIGHT).padding(vertical = 2.dp)
            .padding(start = 8.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIcon(icon, app.label, 32.dp, dim = true)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                app.label, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(
                app.pkg, fontSize = 10.sp, color = MaterialTheme.colorScheme.outline,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        SmallAction("添加") { onAdd() }
    }
}

@Composable
private fun SectionHeader(text: String, count: Int) {
    Row(
        Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(6.dp))
        Text(count.toString(), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun AppIcon(
    icon: android.graphics.Bitmap?,
    name: String,
    size: androidx.compose.ui.unit.Dp,
    dim: Boolean = false,
) {
    Box(
        Modifier.size(size).clip(RoundedCornerShape(9.dp))
            .background(if (dim) Color.Transparent else MaterialTheme.colorScheme.surface),
        contentAlignment = Alignment.Center,
    ) {
        if (icon != null) {
            Image(
                icon.asImageBitmap(), null,
                modifier = Modifier.size(size - 2.dp).then(
                    if (dim) Modifier else Modifier
                ),
                alpha = if (dim) 0.75f else 1f,
            )
        } else {
            Text(name.take(1), fontSize = (size.value / 2.4f).sp, fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary)
        }
    }
}

/** 类型徽章：点一下循环切换 音乐 → 导航 → 其他。 */
@Composable
private fun TypeBadge(type: Int, clickable: Boolean, onClick: () -> Unit) {
    val label = AppTypes.label(type)
    val color = when (AppTypes.group(type)) {
        "contact" -> Color(0xFF7B1FA2)
        "nav" -> Color(0xFF2E7D32)
        "music" -> MaterialTheme.colorScheme.primary
        "audio" -> Color(0xFF00897B)
        "video" -> Color(0xFFD84315)
        "game" -> Color(0xFFF9A825)
        else -> Color(0xFF757575)
    }
    Text(
        label, fontSize = 10.sp, color = Color.White,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(color)
            .then(if (clickable) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

/**
 * 主题切换按钮：图标随当前模式变化，点击循环切换。
 *
 * 跟随系统 → 日间 → 夜间 → 跟随系统
 */
@Composable
private fun ThemeToggle() {
    val mode = top.carlinkkit.ui.ThemeModeHolder.mode
    val icon = when (mode) {
        top.carlinkkit.ui.ThemeStore.LIGHT -> Icons.Rounded.LightMode
        top.carlinkkit.ui.ThemeStore.DARK -> Icons.Rounded.DarkMode
        else -> Icons.Rounded.BrightnessAuto
    }
    Box(
        Modifier
            .size(36.dp)
            .clip(CircleShape)
            .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
            .clickable {
                val next = top.carlinkkit.ui.ThemeStore.next(mode)
                top.carlinkkit.ui.ThemeModeHolder.onChange?.invoke(next)
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            contentDescription = top.carlinkkit.ui.ThemeStore.label(mode),
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(19.dp),
        )
    }
}

@Composable
private fun Pill(text: String, active: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Text(
        text, fontSize = 12.sp, maxLines = 1, softWrap = false,
        color = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier
            .clip(shape)
            .then(if (active) Modifier else Modifier.border(1.dp, MaterialTheme.colorScheme.outline, shape))
            .background(if (active) MaterialTheme.colorScheme.primary else Color.Transparent, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp),
    )
}

@Composable
private fun SmallAction(
    text: String,
    selected: Boolean = false,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(50)
    Text(
        text, fontSize = 11.sp, maxLines = 1, softWrap = false,
        color = when {
            selected -> MaterialTheme.colorScheme.onPrimary
            danger -> MaterialTheme.colorScheme.error
            else -> MaterialTheme.colorScheme.onSurface
        },
        modifier = Modifier
            .clip(shape)
            .then(
                if (selected) Modifier
                else Modifier.border(1.dp, MaterialTheme.colorScheme.outline, shape)
            )
            .background(if (selected) MaterialTheme.colorScheme.primary else Color.Transparent, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 5.dp),
    )
}

@Composable
private fun SearchBar(value: String, onChange: (String) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(50))
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(50))
            .padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Search, null, tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) {
                Text("搜索应用", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            BasicTextField(
                value = value, onValueChange = onChange, singleLine = true,
                textStyle = TextStyle(fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** 设置页：去角标 + 默认音乐播放器。 */
@Composable
private fun SettingsPage(
    context: Context,
    musicPkg: String,
    musicChoices: List<HostBridge.Item>,
    onSetMusic: (String) -> Unit,
    onForceSync: () -> Unit,
    onStripBeta: () -> Unit,
) {
    var betaOn by remember { mutableStateOf(FeatureStore.isEnabled(FeatureCatalog.KEY_HIDE_BETA)) }
    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 16.dp),
    ) {
        item {
            SettingCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("去除「体验版」标识", fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Medium)
                        Text("改写宿主云控表 isNotBetaApp", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(if (betaOn) "已启用" else "已关闭", fontSize = 11.sp, color = if (betaOn) Color(0xFF2E7D32) else Color(0xFF9E9E9E),
                            fontWeight = FontWeight.Medium)
                    }
                    Switch(
                        checked = betaOn,
                        onCheckedChange = { next ->
                            betaOn = next
                            FeatureStore.setEnabled(FeatureCatalog.KEY_HIDE_BETA, next)
                            if (next) onStripBeta()
                        },
                        colors = SwitchDefaults.colors(
                            checkedTrackColor = Color(0xFF2E7D32),
                            uncheckedTrackColor = Color(0xFFBDBDBD),
                        ),
                    )
                }
            }
        }
        item {
            FeatureToggleCard(
                context = context,
                localKey = FeatureCatalog.KEY_HIDE_APP_FOLDER,
                title = "隐藏「更多应用管理」",
                subtitle = "投屏后车机桌面不再显示该入口",
                extra = "通过 hook 拦截 g8.e.i() 移除硬编码的 app_folder 项",
            )
        }
        item {
            FeatureToggleCard(
                context = context,
                localKey = FeatureCatalog.KEY_FIX_APP_ICON,
                title = "修复更多应用图标",
                subtitle = "为「更多应用管理」里图标空白的应用补上图标",
                extra = "用户自加的应用在云控里没有 defaultAppIcon，车机拉不到图",
            )
        }
        item {
            SettingCard {
                Text("默认音乐播放器", fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Medium)
                Text("当前：" + musicPkg.ifBlank { "跟随系统" }, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val want = remember(musicPkg) { top.carlinkkit.root.MediaPrefs.wanted(context) }
                val synced = remember(musicPkg) { top.carlinkkit.root.MediaPrefs.isSynced(context) }
                if (!synced) {
                    // 本地已存、远端未同步：hook 读不到值就不会拦宿主，这里必须明说
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("尚未同步到 LSPosed，hook 暂时读不到该设置",
                            fontSize = 11.sp, color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.weight(1f))
                        SmallAction("立即同步") { onForceSync() }
                    }
                } else if (want.isNotBlank() && want != musicPkg) {
                    Text(
                        "系统已改回默认（" + musicPkg.ifBlank { "空" } + "），点下方目标项可再次写回",
                        fontSize = 11.sp, color = MaterialTheme.colorScheme.error,
                    )
                }
                Spacer(Modifier.height(6.dp))
                PickerLine(context, null, "跟随系统", musicPkg.isBlank()) { onSetMusic("") }
                musicChoices.forEach {
                    PickerLine(context, it.pkg, it.name, musicPkg == it.pkg) { onSetMusic(it.pkg) }
                }
                if (musicPkg.isNotBlank() && musicChoices.none { it.pkg == musicPkg }) {
                    PickerLine(context, musicPkg, appLabelOrDefault(context, musicPkg) + "（当前）", true) {
                        onSetMusic(musicPkg)
                    }
                }
                if (musicChoices.isEmpty() && musicPkg.isBlank()) {
                    Text("没有音乐类应用，先到应用页添加。", fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                }
            }
        }

        // ── 关于 ──────────────────────────────────────────────
        item {
            SettingCard {
                Text("关于", fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(6.dp))

                AboutRow("模块名称", "车联增强")
                AboutRow("当前版本", versionName(context))
                AboutRow("开发者", "shy")
                AboutRow("包名", context.packageName)

                Spacer(Modifier.height(10.dp))
                Text("模块说明", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(4.dp))
                Text(
                    "面向荣耀车联（com.hihonor.auto）的增强工具，需要 root 权限。" +
                        "主要功能：",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(6.dp))
                AboutBullet("自定义投屏应用：添加 / 删除 / 拖动排序 / 批量管理")
                AboutBullet("应用类型对齐官方 9 类（电话 / 导航 / 音乐 / 有声 / 视频 / 游戏 / 其他）")
                AboutBullet("去除图标「体验版」标识")
                AboutBullet("锁定默认音乐播放器，防止被车联改回")
                AboutBullet("批量开启 / 关闭应用分屏（智慧分屏）")
                AboutBullet("隐藏车机桌面的「更多应用管理」入口")
                AboutBullet("修复「更多应用管理」里图标空白的应用")
                AboutBullet("投屏中改设置不断连（原子写回宿主文件）")
                AboutBullet("拖动排序带迟滞，松手即精确生效")

                Spacer(Modifier.height(10.dp))
                Text(
                    "数据来源：荣耀车联的 hn_auto_app_db 数据库与 support_app.json 云控配置，" +
                        "均通过 root 读写。修改后需重开车联生效。",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** 关于页的一行键值。 */
@Composable
private fun AboutRow(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(72.dp))
        Text(value, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f))
    }
}

/** 关于页的要点条目。 */
@Composable
private fun AboutBullet(text: String) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text("·", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.width(12.dp))
        Text(text, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f))
    }
}

/** 读版本名（versionName）。 */
private fun versionName(context: android.content.Context): String = runCatching {
    val pm = context.packageManager
    pm.getPackageInfo(context.packageName, 0).versionName ?: "1.0.0"
}.getOrDefault("1.0.0")

/**
 * 播放器选择行 —— 与应用页的 [AddedRow] 同一套视觉：
 * 58dp 行高、12dp 圆角、surfaceVariant 底、36dp 图标、单行名称 + 包名。
 * 选中时换成 primaryContainer 底色 + 右侧勾，而不是另画一套"大卡片"。
 */
@Composable
private fun PickerLine(
    context: Context,
    pkg: String?,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val icon = remember(pkg) { pkg?.let { loadIcon(context, it) } }
    Row(
        Modifier
            .fillMaxWidth()
            .height(ROW_HEIGHT)
            .padding(vertical = 2.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(
                if (selected) MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.surfaceVariant
            )
            .clickable(onClick = onClick)
            .padding(start = 8.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            AppIcon(icon, label, 36.dp)
        } else {
            Box(
                Modifier.size(36.dp).clip(RoundedCornerShape(9.dp))
                    .background(MaterialTheme.colorScheme.surface),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Settings, null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp))
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(label, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Medium,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (pkg != null) {
                Text(pkg, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (selected) {
            Icon(Icons.Rounded.CheckCircle, null, tint = Color(0xFF2E7D32),
                modifier = Modifier.size(20.dp))
        }
    }
}

/**
 * 通用开关卡片。
 *
 * 切换后立即：
 * 1. 存本地 prefs（[FeatureStore]）
 * 2. 下发到 /data/local/tmp/carlinkkit.conf（[ConfigSync]）
 *
 * hook 侧按文件 mtime 缓存，改完立即生效，不需要重启宿主。
 */
@Composable
private fun FeatureToggleCard(
    context: android.content.Context,
    localKey: String,
    title: String,
    subtitle: String,
    extra: String? = null,
) {
    var on by remember { mutableStateOf(FeatureStore.isEnabled(localKey)) }
    var syncing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    SettingCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Medium)
                Text(subtitle, fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (on) "已启用" else "已关闭",
                        fontSize = 11.sp,
                        color = if (on) Color(0xFF2E7D32) else Color(0xFF9E9E9E),
                        fontWeight = FontWeight.Medium,
                    )
                    if (syncing) {
                        Spacer(Modifier.width(6.dp))
                        Text("同步中…", fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Switch(
                checked = on,
                onCheckedChange = { next ->
                    on = next
                    FeatureStore.setEnabled(localKey, next)
                    scope.launch {
                        syncing = true
                        val ok = withContext(Dispatchers.IO) {
                            top.carlinkkit.carlink.ConfigSync.syncFlag(context, localKey)
                        }
                        syncing = false
                        if (!ok) {
                            toast(context, "下发失败：root 未授权？")
                        } else {
                            toast(context, if (next) "已开启，重启荣耀车联生效" else "已关闭，重启荣耀车联生效")
                        }
                    }
                },
                colors = SwitchDefaults.colors(
                    checkedTrackColor = Color(0xFF2E7D32),
                    uncheckedTrackColor = Color(0xFFBDBDBD),
                ),
            )
        }
        if (!extra.isNullOrBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(extra, fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
        }
    }
}

@Composable
private fun SettingCard(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
        content = content,
    )
}

/**
 * 固定底栏。
 *
 * 早先是浮在内容之上的圆角胶囊（Box + BottomCenter），会挡住列表最后一行；
 * 改成布局流里的固定条：内容区用 weight(1f) 让出高度，滚到底也不会被遮。
 */
@Composable
private fun BottomBar(current: Int, onSelect: (Int) -> Unit) {
    androidx.compose.material3.Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 3.dp,
    ) {
        Row(
            Modifier.fillMaxWidth()
                .navigationBarsPadding()
                .padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            NavItem("应用", Icons.Rounded.Apps, current == 0) { onSelect(0) }
            NavItem("设置", Icons.Rounded.Settings, current == 1) { onSelect(1) }
        }
    }
}

@Composable
private fun NavItem(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    active: Boolean,
    onClick: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 4.dp),
    ) {
        Icon(icon, label,
            tint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(22.dp))
        Text(label, fontSize = 10.sp, color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** 吐司提示：不占布局，操作结果一律走这里。 */
private fun toast(context: Context, text: String) {
    android.os.Handler(android.os.Looper.getMainLooper()).post {
        runCatching { Toast.makeText(context, text, Toast.LENGTH_SHORT).show() }
    }
}

private fun typeLabel(type: Int): String = AppTypes.label(type)

private fun nextType(type: Int): Int = when (type) {
    AppTypes.TYPE_MUSIC -> AppTypes.TYPE_MAP
    AppTypes.TYPE_MAP -> AppTypes.TYPE_COMMON
    else -> AppTypes.TYPE_MUSIC
}

private fun appLabelOrDefault(context: Context, pkg: String): String = runCatching {
    val pm = context.packageManager
    pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
}.getOrDefault(pkg)

private fun loadIcon(context: Context, pkg: String): android.graphics.Bitmap? = runCatching {
    context.packageManager.getApplicationIcon(pkg).toBitmap(72, 72)
}.getOrNull()

private data class SimpleApp(val pkg: String, val label: String)

/**
 * 可添加的应用列表。
 *
 * **必须只取有 launcher 入口的包。**
 * 早先这里只做了 queryIntentActivities + distinct，但宿主 DB 里出现过
 * com.hihonor.android.internal.app（显示名"完成操作"）这种没有 launcher 图标、
 * 也不是用户可启动应用的系统内部组件 —— 一旦被 add 进去就永远留在列表里。
 * 这里对每个包再确认一次 getLaunchIntentForPackage 非空，把系统组件挡在外面。
 */
private fun loadLaunchableApps(context: Context): List<SimpleApp> {
    val pm = context.packageManager
    val intent = android.content.Intent(android.content.Intent.ACTION_MAIN)
        .addCategory(android.content.Intent.CATEGORY_LAUNCHER)
    return runCatching {
        pm.queryIntentActivities(intent, 0)
            .mapNotNull { ri ->
                val ai = ri.activityInfo ?: return@mapNotNull null
                // 只要真正的"可启动应用"：有 launcher activity 且能解析出启动意图
                if (pm.getLaunchIntentForPackage(ai.packageName) == null) return@mapNotNull null
                ai.packageName
            }
            .distinct()
            .mapNotNull { pkg ->
                runCatching {
                    SimpleApp(pkg, pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString())
                }.getOrNull()
            }
            .filter { it.pkg != context.packageName }
            .sortedBy { it.label }
    }.getOrDefault(emptyList())
}
