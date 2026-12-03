package top.carlinkkit.carlink

/**
 * 荣耀车联增强的**纯逻辑**（无 Android 依赖，JVM 单测钉住契约）。
 *
 * 为什么单独抽出来：体验版角标匹配 / 文本清洗 / 排序位次三件事在 hook 回调里执行，
 * 真机出问题时只能靠 `installed N/M` 判断挂没挂上，判断不了「挂上了但逻辑错」。
 * 抽成纯函数后由 `CarlinkLogicTest` 覆盖边界（空串、长正文、分隔符、未配置应用）。
 *
 * 调用方：[top.carlinkkit.xposed.target.carlink.CarlinkHook]。
 */
object CarlinkLogic {

    /** 角标 token（宿主 UI 里的固定字样）。 */
    const val BETA_TOKEN = "体验版"

    /**
     * 是否属于「体验版」角标文本。
     *
     * 只认**短标签**：角标是独立 TextView，长度很短；正文/描述里出现「体验版」的长文本
     * 不能动（会把说明文案清空）。阈值 8 = 「网易云音乐体验版」这类「应用名+角标」的长度上限。
     */
    fun isBetaLabel(text: CharSequence): Boolean {
        if (text.isEmpty() || text.length > 8) return false
        return text.contains(BETA_TOKEN)
    }

    /**
     * 清掉「体验版」字样与两侧装饰分隔符。
     *
     * 宿主常见写法：「体验版」「体验版·」「·体验版」「网易云音乐体验版」。
     * 清空后用单个空格占位：空串会触发一次空文本测量，占位符让角标容器保持原宽度，不挤动相邻元素。
     */
    fun scrubBeta(text: CharSequence): String {
        val cleaned = text.toString()
            .replace(BETA_TOKEN, "")
            .trim { it == '·' || it == '|' || it == '/' || it == '-' || it == ' ' || it == '　' }
        return cleaned.ifBlank { " " }
    }

    /**
     * 排序位次：配置表里的包按表序，未配置的返回 [Int.MAX_VALUE]（保持宿主原有相对顺序，
     * sortedBy 是稳定排序）。
     */
    fun orderIndex(pkg: String?, order: List<String>): Int {
        if (pkg == null || order.isEmpty()) return Int.MAX_VALUE
        val i = order.indexOf(pkg)
        return if (i < 0) Int.MAX_VALUE else i
    }

    /** 需要追加的包：过滤掉列表里已有的（重复项会让宿主画出两张同 app 卡片）。 */
    fun missingPackages(present: Collection<String>, extras: List<String>): List<String> {
        if (extras.isEmpty()) return emptyList()
        val seen = present.toHashSet()
        // LinkedHashSet：保序 + 去重（配置表里重复写同一个包时不能注入两次）
        val out = LinkedHashSet<String>()
        for (pkg in extras) {
            if (pkg.isNotBlank() && pkg !in seen) out.add(pkg)
        }
        return out.toList()
    }
}
