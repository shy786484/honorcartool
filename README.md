# 车联增强 · HonorCar Tool

面向 **荣耀车联**（`com.hihonor.auto`）的增强工具，基于 root 直接读写宿主的数据库与云控配置。

> 需要 root（KernelSU / Magisk）。修改宿主数据后需重开荣耀车联生效。

---

## 功能

### 应用管理

- **自定义投屏应用**：添加、删除、拖动排序
- **批量操作**：全选、批量设类型、批量删除、批量开关分屏
- **官方 9 类应用类型**，与车机端一致：

  | 类型 | 说明 |
  |---|---|
  | 电话 | 联系人 |
  | 导航 | 地图类 |
  | 音乐 | 荣耀音乐、QQ 音乐、酷狗、网易云 |
  | 音乐/电台 | 咪咕、喜马拉雅、番茄畅听 |
  | 有声 | 播客、听书 |
  | 有声/音频 | 汽水音乐、蜻蜓 FM |
  | 视频 | 抖音、哔哩哔哩、腾讯视频 |
  | 游戏 | 消消乐、王者荣耀 |
  | 其他 | 日历、备忘录、文件管理 |

### 车联配置

- **去除「体验版」标识**：改写云控表 `isNotBetaApp`
- **锁定默认音乐播放器**：宿主在投屏断开时会把默认播放器改回网易云定制品（`DockAppManager.j0()` 的硬编码兜底），本模块用 root 直写 + 前台服务定时纠正，防止被改回

### 界面

- Material 3，支持浅色 / 深色 / 跟随系统三态切换
- 拖动排序带实时预览

---

## 工作原理

荣耀车联的数据分布在两处，本模块都通过 `su` + `nsenter` 读写：

| 路径 | 内容 |
|---|---|
| `/data/data/com.hihonor.auto/databases/hn_auto_app_db` | 已添加应用列表（顺序、显示名、启动 Activity） |
| `/data/data/com.hihonor.auto/shared_prefs/app_pref.xml` | 默认音乐播放器等偏好 |
| `/storage/emulated/0/Android/data/com.hihonor.auto/cache/configuration/support_app.json` | 云控配置：应用类型、投屏可见性、体验版标识、分屏支持 |

**关键点**：应用进程里的 `su` 继承了应用自己的 mount namespace，看不到别的包目录。必须用 `nsenter -t 1 -m --` 切到 init 的 namespace。

投屏列表来自云控表的 `supportCarType & 1`（CarLife 协议位掩码），**不是** `hn_auto_app_db`。两者需同时维护。

---

## 构建

```bash
./gradlew :app:assembleRelease
# 产物：app/build/outputs/apk/release/app-release.apk
```

环境：JDK 21、Android SDK 37、AGP 9.2.1、Kotlin 2.3.21。

签名：在项目根目录放 `signing.properties`（已被 `.gitignore` 排除）：

```properties
KeystoreFile=/path/to/keystore.jks
StorePassword=***
KeyAlias=***
KeyPassword=***
```

不提供时回退到 debug 签名。

---

## 兼容性

- Android 12+（minSdk 26）
- 已在 Honor AAP-AN00 / MagicOS 11 / Android 17 上验证
- 依赖荣耀车联的类名与字段（`z4.a`、`DockAppManager`、`support_app.json`），**车联大版本更新后可能需要适配**

---

## 仓库

- 源码：https://github.com/shy786484/honorcar-tool
- 下载：https://github.com/shy786484/honorcar-tool/releases

## 免责声明

本项目通过 root 修改系统应用数据，**使用风险自负**。

- 修改前请自行备份重要数据
- 作者不对设备损坏、数据丢失、保修失效负责
- 仅供个人学习研究，请勿用于商业用途

---

## 许可证

[GPL-3.0](LICENSE)

## 开发者

[shy786484](https://github.com/shy786484)
