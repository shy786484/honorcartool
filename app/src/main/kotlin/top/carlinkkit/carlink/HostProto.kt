package top.carlinkkit.carlink

/** 纯常量（去掉远端 prefs 与 Xposed 相关的协议层）。 */
object HostProto {
    /** 与宿主 AppItem.q() 同编码的应用类型。 */
    fun labelOf(type: Int): String = when (type) {
        1 -> "联系人"
        2 -> "导航"
        3, 4, 5, 6 -> "音乐"
        else -> "其他"
    }
}
