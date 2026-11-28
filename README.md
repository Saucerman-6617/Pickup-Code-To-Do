# 取件码待办（Pickup Code To-Do）

一款专注的 Android 取件码管理工具。监听手机通知自动识别快递取件码，统一收纳入口，并支持桌面小组件一键标记已取。

> v1.1.0 · minSdk 26 · targetSdk 36 · Kotlin 2.2 · Jetpack Compose Material3 · Room · DataStore · WorkManager

---

## ✨ 功能亮点

- **自动监听识别** — 通过 `NotificationListenerService` 监听快递类 App 的推送通知（菜鸟、丰巢、驿站等），正则匹配提取取件码、驿站名、柜号、运单尾号
- **离线单机** — 无网络请求、不上传任何通知原文，解析结果仅本地 Room 持久化
- **全文不落库** — 通知原文经 SHA-256 哈希后丢弃，数据库只存结构化字段和哈希值
- **桌面小组件** — 一键标记已取、支持深色/浅色跟随系统、自动刷新
- **多格式规则** — 内置 6 种取件码规则、3 种驿站规则、柜号/区号识别、运单尾号识别；支持用户自定义正则规则
- **状态流转** — 待取 → 已取 → 7 天后自动归档 → 按配置天数后自动清理
- **隐私友好** — 仅声明开机广播权限，不申请短信 / INTERNET / 位置 / 联系人

---

## 📸 使用场景

1. 首次打开，引导开启「通知使用权」（系统设置页）
2. 从支持的 App 来快递取件通知，自动入库为一条待取记录
3. 桌面小组件实时展示，点按即可标记已取
4. 也可以手动通过 App 内「手动添加」或系统分享 `text/plain` 入口补录

---

## 🏗️ 技术栈

| 模块 | 说明 |
|------|------|
| UI | Jetpack Compose Material3 + `Activity` |
| 数据层 | Room (`@Entity` + `@Dao` + `@Database`)，DataStore 存设置 |
| 通知监听 | `NotificationListenerService` 配合 `SourceFilter` 做来源过滤 |
| 解析器 | 纯 Kotlin 正则规则链（`RuleSet` + `PickupParser`），内置规则可覆盖国内主流驿站格式 |
| 桌面组件 | `AppWidgetProvider` + `RemoteViewsService` / `RemoteViewsFactory` |
| 后台任务 | `WorkManager` 定时清理归档 |
| 去重 | `dedupeKey = SHA-256(code.trim() \| station.trim() \| trackingTail \| yyyyMMdd)` + Room `unique index` |

## 📁 项目结构

```
app/src/main/java/com/example/pickup/
├── App.kt                     # Application 入口，初始化设置
├── capture/                   # 通知监听模块
│   ├── PickupNotificationListener.kt
│   ├── SourceFilter.kt        # 快递来源过滤
│   ├── NotificationText.kt    # 通知文本规范化
│   ├── ListenerHealth.kt      # 监听健康状态检测
│   └── BootReceiver.kt        # 开机广播，自启检测
├── data/                      # 数据层
│   ├── PickupItem.kt          # Room Entity
│   ├── PickupDao.kt
│   ├── PickupDatabase.kt
│   ├── PickupRepository.kt
│   ├── AppSettings.kt         # DataStore 设置
│   └── WidgetConfig.kt
├── parse/                     # 解析器
│   ├── PickupParser.kt        # 主解析流程
│   ├── RuleSet.kt             # 内置规则集
│   ├── ParseResult.kt
│   ├── UserRule.kt
│   └── UserRuleStore.kt
├── ui/                        # Compose UI
│   ├── MainActivity.kt
│   ├── PermissionGuideActivity.kt
│   ├── RuleManageActivity.kt
│   ├── SettingsActivity.kt
│   ├── ManualAddActivity.kt   # 支持 SEND text/plain 分享入口
│   ├── Kit.kt                 # 主题色 / 自定义颜色
│   └── theme/Theme.kt
├── widget/                    # 桌面组件
│   ├── PickupWidgetProvider.kt
│   ├── PickupWidgetService.kt
│   ├── WidgetRefresher.kt
│   └── WidgetConfigActivity.kt
├── work/                      # WorkManager
│   └── CleanupWorker.kt
└── util/                      # 工具
    ├── Hash.kt                # SHA-256
    ├── Redact.kt              # 文本脱敏
    ├── TimeText.kt
    └── DisplayText.kt
```

---

## 🔐 隐私与安全

- **通知原文不持久化**：解析完成即丢弃，仅存 SHA-256 哈希值用于排查
- **无网络**：`AndroidManifest` 中无 `INTERNET` 权限，仅声明开机广播
- **自动备份关闭**：`android:allowBackup="false"`、`fullBackupContent="false"`
- **去重安全**：同一天、同一取件码 + 同一驿站视为同一条记录

---

## 🛠️ 构建

本机使用 JDK 21 / Android SDK 36 / Gradle 9.4.0：

```powershell
# Debug 包
& "D:\GRADLE\gradle-9.4.0\bin\gradle.bat" --no-daemon :app:assembleDebug :app:lintDebug

# 单测（需 ASCII 路径）
& "D:\GRADLE\gradle-9.4.0\bin\gradle.bat" --no-daemon :app:testDebugUnitTest
```

APK 产物：`app/build/outputs/apk/debug/app-debug.apk`

---

## 📜 License

[Apache License 2.0](./LICENSE)
