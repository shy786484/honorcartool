package top.carlinkkit.carlink

/**
 * 宿主的 applicationType 编码（与官方 support_app.json 完全一致）。
 *
 * 来源：云控表 support_app.json 里 147 条记录的 applicationType 分布
 * （1:1 / 2:2 / 3:18 / 4:19 / 5:7 / 6:7 / 7:22 / 8:7 / 9:64），
 * 结合每类的实际应用名归纳：
 *
 *   1 = 电话（com.hihonor.contacts）
 *   2 = 导航（百度地图、高德地图）
 *   3 = 音乐（荣耀音乐、QQ音乐、酷狗、酷我、网易云HD）
 *   4 = 音乐/电台（咪咕、喜马拉雅、番茄畅听、百度网盘）
 *   5 = 有声/播客（钱儿频道、樊登读书、懒人听书）
 *   6 = 有声/音频（汽水音乐、酷我畅听、蜻蜓FM）
 *   7 = 视频（抖音、哔哩哔哩、腾讯视频）
 *   8 = 游戏（开心消消乐、斗地主、王者荣耀）
 *   9 = 其他（日历、备忘录、文件管理、CarLife+设置）
 *
 * 官方就是这 9 类，不做归并——之前压成「音乐/导航/其他」会丢信息。
 */
object AppTypes {
    const val TYPE_CONTACT = 1
    const val TYPE_MAP = 2
    const val TYPE_MUSIC = 3
    const val TYPE_MUSIC_2 = 4
    const val TYPE_AUDIO = 5
    const val TYPE_AUDIO_2 = 6
    const val TYPE_VIDEO = 7
    const val TYPE_GAME = 8
    const val TYPE_COMMON = 9

    /** 全部合法类型，按官方顺序。 */
    val ALL = listOf(
        TYPE_CONTACT, TYPE_MAP, TYPE_MUSIC, TYPE_MUSIC_2,
        TYPE_AUDIO, TYPE_AUDIO_2, TYPE_VIDEO, TYPE_GAME, TYPE_COMMON,
    )

    /** 类型 → 显示名（与官方车机端一致）。 */
    fun label(type: Int): String = when (type) {
        TYPE_CONTACT -> "电话"
        TYPE_MAP -> "导航"
        TYPE_MUSIC, TYPE_MUSIC_2 -> "音乐"
        TYPE_AUDIO, TYPE_AUDIO_2 -> "有声"
        TYPE_VIDEO -> "视频"
        TYPE_GAME -> "游戏"
        else -> "其他"
    }

    /** 归并后的界面分组（用于筛选条，仍保留 9 类可选）。 */
    fun group(type: Int): String = when (type) {
        TYPE_CONTACT -> "contact"
        TYPE_MAP -> "nav"
        TYPE_MUSIC, TYPE_MUSIC_2 -> "music"
        TYPE_AUDIO, TYPE_AUDIO_2 -> "audio"
        TYPE_VIDEO -> "video"
        TYPE_GAME -> "game"
        else -> "other"
    }
}
