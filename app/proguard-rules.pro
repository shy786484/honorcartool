# CarlinkKit ProGuard/R8
-keep class top.carlinkkit.root.** { *; }
# Xposed 入口必须具名（LSPosed 按 java_init.list 里的名字反射加载）
-keep class top.carlinkkit.xposed.HookEntry { *; }
# 跨进程常量：宿主侧 hook 只允许引用纯常量类（不可带 androidx.compose.* 依赖）
-keep class top.carlinkkit.carlink.HostProto { *; }
-keep class top.carlinkkit.xposed.**
