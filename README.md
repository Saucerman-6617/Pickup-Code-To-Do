# 取件码待办（Pickup Code To-Do）

一款专注的 Android 取件码管理工具。监听手机通知自动识别快递取件码，统一收纳入口，并支持桌面小组件一键标记已取。

> v1.1.0 · minSdk 26 · targetSdk 36 · Kotlin 2.2 · Jetpack Compose Material3 · Room · WorkManager

[![Release](https://img.shields.io/github/v/release/Saucerman-6617/Pickup-Code-To-Do?display_name=tag)](https://github.com/Saucerman-6617/Pickup-Code-To-Do/releases)
[![License](https://img.shields.io/github/license/Saucerman-6617/Pickup-Code-To-Do)](./LICENSE)

📦 下载：[GitHub Releases](https://github.com/Saucerman-6617/Pickup-Code-To-Do/releases) 提供已签名的 APK（当前 v1.1.0）。

---

## 🖼️ 界面预览

| 主页 · 待取列表 | 桌面小组件 |
|:---:|:---:|
| ![主页](docs/screenshots/home.jpg) | ![桌面小组件](docs/screenshots/widget.jpg) |
| 待取 / 已取 / 归档三栏切换，取件码大字突出，右侧一键「已取」 | 4×2 小组件常驻桌面，展示待取列表与快递来源，右上角手动刷新 |

| 设置 | 解析规则管理 | 运行状态自检 |
|:---:|:---:|:---:|
| ![设置](docs/screenshots/settings.jpg) | ![解析规则管理](docs/screenshots/rules.jpg) | ![运行状态自检](docs/screenshots/self-check.jpg) |
| 外观、数据管理、小组件、工具与关于，全部本地生效 | 内置规则只读锁定，支持添加自定义正则规则 | 通知使用权、监听绑定、电池策略、自启动逐项检测 |

---

## ✨ 功能亮点

- **自动监听识别** — 通过 `NotificationListenerService` 监听通知，经「负面词 → 正面词 → 取件码信号」三重过滤后解析，提取取件码、驿站名、柜号 / 区号、运单尾号与快递公司
- **离线单机** — 无任何网络请求，解析结果仅保存在本地 Room 数据库
- **通知原文不落库** — 通知文本规范化后仅保留 SHA-256 哈希，数据库只存结构化字段
- **主界面三栏** — 待取 / 已取 / 归档分区展示；驿站未知的解析结果进入「疑似待确认」，避免误入库
- **卡片即操作** — 一键标记已取，支持恢复、归档、编辑与删除
- **桌面小组件** — 4×2 可调整尺寸，一键标记已取，深浅色跟随系统，可配置是否显示已取 / 疑似条目
- **多格式规则** — 内置 5 条取件码规则、3 条驿站规则，并支持用户自定义正则规则
- **自动流转** — 已取 7 天后自动归档，归档数据默认 30 天后自动清理
- **权限自检** — 内置「运行状态自检」，逐项检查通知使用权、监听绑定、电池策略与自启动权限
- **隐私友好** — 不申请 INTERNET / 短信 / 位置 / 联系人权限，关闭系统备份

---

## 🚀 使用流程

1. 首次打开进入引导页，开启「通知使用权」（系统设置 → 通知使用权）
2. 菜鸟、丰巢、驿站等 App 推送取件通知后，自动识别并写入「待取」
3. 取件后点击卡片右侧「已取」；也可通过「+」手动添加，或用系统分享 `text/plain` 快捷录入
4. 在桌面添加「取件码待办」小组件，无需打开 App 即可查看与标记
5. 已取包裹 7 天后自动归档，归档数据按设置天数自动清理

---

## 📱 界面说明

### 主页

- 顶部标题栏提供「手动添加」与「设置」入口
- 三个分区：**待取**、**已取**、**归档**，各自显示数量
- 取件码以蓝色大字展示，下方为驿站名、快递公司与相对时间
- 待取卡片支持标记已取、编辑、归档、删除；已取 / 归档条目支持恢复与删除

### 设置

| 分组 | 选项 |
|------|------|
| 外观 | 主题风格：跟随系统 / 浅色 / 深色 |
| 数据管理 | 自动归档已取包裹（7 天）、自动清理归档数据（默认 30 天，可关闭）、清空全部本地数据 |
| 小组件 | 创建桌面小组件、显示疑似待确认、显示已取包裹 |
| 工具 | 权限运行自检、解析规则管理 |
| 关于 | 版本号、隐私政策、源代码、开源许可证 |

### 解析规则管理

- **内置规则**：`Y01` 驿小哥格式、`R01` 菜鸟驿站经典格式、`R02` 显式取件码格式、`R03` 丰巢柜机格式、`R04` 凭码取件格式、`R05` 区-排-序号格式、`R06` 运单尾号、`R07` 运单号排除、`R08` 快递公司识别，均为只读
- **我的规则**：可添加自定义规则，填写规则名称、匹配正则、取件码捕获组（默认第 1 组）与可选驿站捕获组，保存时校验正则与捕获组有效性；自定义规则优先于内置规则匹配

### 运行状态自检

逐项展示并可直接跳转设置：

- 通知使用权：是否已开启
- 监听绑定：最近连接时间
- 电池策略：是否「无限制」
- 自启动权限：无法自动检测时提示手动确认
- 最近采集：最近一次成功解析通知的时间

---

## 🏗️ 技术栈

| 模块 | 说明 |
|------|------|
| 语言 / 构建 | Kotlin 2.2.10、AGP 9.1.1、KSP 2.2.10-2.0.2、Gradle 9.9.3 |
| UI | Jetpack Compose（BOM 2025.10.01）+ Material3，Compose Material Icons |
| 数据层 | Room 2.7.2（`@Entity` + `@Dao` + `@Database`），SharedPreferences 存设置，DataStore 存自定义规则 |
| 通知监听 | `NotificationListenerService` + `SourceFilter` 三重过滤 |
| 解析器 | 纯 Kotlin 正则规则链（`RuleSet` + `PickupParser` + `UserRule`） |
| 桌面组件 | `AppWidgetProvider` + `RemoteViewsService` / `RemoteViewsFactory` |
| 后台任务 | WorkManager 2.10.5，每 24 小时执行归档与清理 |
| 去重 | `dedupeKey = SHA-256(code + station + trackingTail + yyyyMMdd)` + Room 唯一索引 |

---

## 📁 项目结构

```
app/src/main/java/com/example/pickup/
├── App.kt                     # Application 入口，初始化设置与清理任务
├── capture/                   # 通知监听模块
│   ├── PickupNotificationListener.kt
│   ├── SourceFilter.kt        # 负面词 / 正面词 / 取件码信号三重过滤
│   ├── NotificationText.kt    # 通知文本合并与规范化
│   ├── ListenerHealth.kt      # 监听健康状态检测
│   └── BootReceiver.kt        # 开机 / 应用更新后自检
├── data/                      # 数据层
│   ├── PickupItem.kt          # Room Entity（状态 0待取 / 1已取 / 2归档 / 3疑似）
│   ├── PickupDao.kt
│   ├── PickupDatabase.kt
│   ├── PickupRepository.kt    # 归档 / 清理 / 去重入库
│   ├── AppSettings.kt         # 主题、自动归档、清理天数、组件显示等设置
│   └── WidgetConfig.kt
├── parse/                     # 解析器
│   ├── PickupParser.kt        # 主解析流程与置信度计算
│   ├── RuleSet.kt             # 内置规则集（Y01、R01–R07、S01–S03、C01–C02）
│   ├── ParseResult.kt
│   ├── UserRule.kt            # 自定义规则模型与校验
│   └── UserRuleStore.kt
├── ui/                        # Compose UI
│   ├── MainActivity.kt        # 三栏列表与卡片操作
│   ├── PermissionGuideActivity.kt
│   ├── RuleManageActivity.kt
│   ├── SettingsActivity.kt
│   ├── ManualAddActivity.kt   # 手动添加 / 分享入口
│   ├── Kit.kt                 # 自定义颜色与组件
│   └── theme/Theme.kt
├── widget/                    # 桌面小组件
│   ├── PickupWidgetProvider.kt
│   ├── PickupWidgetService.kt
│   ├── WidgetRefresher.kt
│   └── WidgetConfigActivity.kt
├── work/
│   └── CleanupWorker.kt       # 每 24h 归档 + 清理
└── util/
    ├── Hash.kt                # SHA-256
    ├── Redact.kt              # 文本脱敏
    ├── TimeText.kt
    └── DisplayText.kt

app/src/test/java/com/example/pickup/
└── PickupParserTest.kt        # 21 条解析规则用例
```

---

## 🔍 解析与识别机制

1. **来源过滤**：通知文本超过 800 字直接丢弃；命中验证码 / 支付 / 营销等负面词丢弃；未命中取件关键词或取件码信号丢弃
2. **取件码匹配**：按规则顺序尝试，自定义规则优先；命中运单号时排除同值结果
3. **驿站识别**：优先使用规则捕获组，其次按「到 XX 取」、驿站 / 代收点、丰巢柜名顺序匹配
4. **补充字段**：识别柜号 / 区号、运单尾号，并从 11 家常见快递公司名称中匹配来源
5. **置信度**：基础 0.5，命中「取件码 / 凭」、有效驿站、运单尾号、快递公司、合理码长分别加分；驿站未知时置信度封顶 0.79，进入「疑似待确认」
6. **去重入库**：同一天、同一取件码 + 同一驿站 + 同一运单尾号视为同一条记录

---

## 🔄 状态流转与清理

```
通知解析 ──► 待取(0) ──标记已取──► 已取(1) ──7 天后自动──► 归档(2) ──30 天后自动──► 删除
                │
                └──驿站未知──► 疑似待确认(3) ──确认后──► 待取(0)
```

- 自动归档开关默认开启；关闭后已取条目保持原状
- 自动清理天数默认 30 天，设为 0 表示永不清理
- 清理任务由 WorkManager 每 24 小时执行，无网络与充电约束

---

## 🔐 隐私与安全

- **通知原文不持久化**：规范化后仅存 SHA-256 哈希，用于排查，不保存原文
- **无网络权限**：`AndroidManifest` 中无 `INTERNET`，同时移除 `ACCESS_NETWORK_STATE` / `FOREGROUND_SERVICE` / `WAKE_LOCK`
- **最小权限**：仅声明开机广播 `RECEIVE_BOOT_COMPLETED` 与桌面组件相关权限，不申请短信、位置、联系人
- **自动备份关闭**：`android:allowBackup="false"`、`fullBackupContent="false"`，并提供 `data_extraction_rules`
- **去重安全**：唯一索引 `dedupeKey` 防止重复入库

---

## 🛠️ 构建

已验证环境：JDK 17 / Android SDK Platform 36.1 / Gradle 9.9.3（本地 `D:\gradle\gradle-9.9.3`）。依赖仓库已配置阿里云镜像，Gradle 分发改用腾讯云镜像。

```powershell
# Debug 包
& "D:\gradle\gradle-9.9.3\bin\gradle.bat" --no-daemon :app:assembleDebug :app:lintDebug

# Release 签名包
& "D:\gradle\gradle-9.9.3\bin\gradle.bat" --no-daemon :app:assembleRelease

# 单元测试（需 ASCII 路径）
& "D:\gradle\gradle-9.9.3\bin\gradle.bat" --no-daemon :app:testDebugUnitTest
```

APK 产物：

| 类型 | 路径 |
|------|------|
| Debug | `app/build/outputs/apk/debug/app-debug.apk` |
| Release | `app/build/outputs/apk/release/app-release.apk`（已 zipalign + 签名） |

### 签名配置

Release 签名信息从根目录 `keystore.properties` 读取，该文件与 `*.keystore` 已在 `.gitignore` 中忽略，不会入库：

```properties
storeFile=release.keystore
storePassword=******
keyAlias=pickup
keyPassword=******
```

`storeFile` 按仓库根目录解析。若缺少 `keystore.properties`，`assembleRelease` 仍可构建，但产物为未签名 APK。签名密钥请自行备份，升级安装必须使用同一密钥。

---

## 🧪 测试

`app/src/test/java/com/example/pickup/PickupParserTest.kt` 覆盖 21 条解析用例，包括：

- 驿小哥、菜鸟驿站、显式取件码、丰巢柜机、凭码取件、区-排-序号等格式
- 运单尾号与运单号排除
- 验证码 / 支付类文本拒识
- 驿站未知时的降级与置信度上限

```powershell
& "D:\gradle\gradle-9.9.3\bin\gradle.bat" --no-daemon :app:testDebugUnitTest
```

---

## ❓ 常见问题

**已开启通知使用权，但自检显示「监听未绑定」？**
在系统设置中关闭「通知使用权」再重新开启一次，或将 App 切到后台等待系统重新绑定。

**国产 ROM 收不到通知或后台被清理？**
在权限自检中按提示允许自启动、将电池策略设为「无限制」，并关闭系统的省电优化。

**小组件空白或没有更新？**
确认 App 内已有待取数据、设置中「显示已取包裹 / 显示疑似待确认」开关符合预期，然后点击组件右上角刷新，或重新添加组件。

**某类取件通知没有被识别？**
在「解析规则管理」中查看内置规则覆盖情况；如格式特殊，可添加自定义规则（匹配正则 + 取件码捕获组）。自检面板的「最近采集」可帮助判断通知是否被监听到。

---

## 📜 License

[Apache License 2.0](./LICENSE)
