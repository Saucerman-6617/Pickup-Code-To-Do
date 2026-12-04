# 取件码待办（Pickup Code To-Do）

一款专注的 Android 取件码管理工具：自动监听快递通知识别取件码，也支持手动填写与剪贴板导入，统一收纳到「待取 / 已取 / 归档」列表，并可通过桌面小组件一键标记已取。全程离线，解析结果只保存在本机。

> v1.1.9（versionCode 10）· minSdk 26 · targetSdk 36 · Kotlin 2.4.10 · Jetpack Compose Material3 · Room · WorkManager

[![Release](https://img.shields.io/github/v/release/Saucerman-6617/Pickup-Code-To-Do?display_name=tag)](https://github.com/Saucerman-6617/Pickup-Code-To-Do/releases)
[![License](https://img.shields.io/github/license/Saucerman-6617/Pickup-Code-To-Do)](./LICENSE)

📦 下载：[GitHub Releases](https://github.com/Saucerman-6617/Pickup-Code-To-Do/releases) 提供已签名的 APK（当前 v1.1.9）。安装包为通用 APK，支持 Android 8.0（API 26）及以上。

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

## 📋 更新日志

### v1.1.9（2026-12-04）

**本次为 bug 修复 + 测试覆盖批次（累计修复 30+ 个确定 bug），所有修复均有对应的回归用例，单元测试从 34 条扩展到 48 条，全部通过。**

🔧 **解析器修复**
- 取件码统一过 `normalizeCode`：之前只在"用户自定义规则"路径调用，CODE_LABEL/PING/BRACKET/SEGMENT 四条路径的码**前后破折号（`-` `–` `—`）** 不会被清理 → 现在所有候选码在 `add()` 入口统一 normalize
- CODE_LABEL 正则在标签和码之间容忍横线（em/en dash），避免 `取件码—3-4-5201` 这类短信提取失败
- Courier 按**离码绝对距离**挑最近的：之前 COURIER_KEYWORD_REGEX 先命中就直接返回，不给 PARCEL_COURIERS 兜底机会，导致 "圆通取件码...韵达取件码..." 场景可能互相污染；现在两个来源合并后统一按距离排
- Courier 窗口**跨越码前后**（之前只看码前 200 字），修复 FC-05 "邮政尾数" 信息在码后识别不到
- DEADLINE_CUE 里的 `请.{0,6}?前` 扩展到 `.{0,25}`，修复 ST-01 "请41-4-2012在19:00前尽早取" 距离超 6 字匹配不到
- DEADLINE_CUE 去掉字面量带引号的 `『日内』『天内』`（永远不会匹配实际的 `日内`）
- `isFeeRelated` 检查费率时：1）`after` 改为从 match **末尾**开始而非 idx+20；2）改用 `FEE_MARKER` 正则只匹配货币上下文的"元"（`\d*\.?\d+元|元[/／每]|¥|￥`），修复把"单元楼"里的"元"误判成费率导致免费保管时长被过滤（FC-10/CX-10）
- 无 DEADLINE_CUE 的裸绝对时间戳（如 "已到达2026-11-29 10:30"）不再被当成截止
- fraudReason 的 `phoneCue` 从 `[\dx]{9,}` 改为 `[\dx]{3,9}`，短掩码号 `189xxxx` / `184xxxxxx` 不再被漏掉
- SourceFilter.CODE_SIGNAL 加入 en dash / em dash + "提货码/提取码"，并移除过宽的负面词 `支付/登录/优惠`
- SHORT_CODE（2~5 位）安全收紧：显式标签**必须同时有位置线索**（驿站/代收点关键词），否则视为模板伪码；反向场景（短码 + 明确驿站线索）仍接受
- normalize() 处理 NBSP(0xA0)、ZWSP(0x200B)、VS16(0xFE0F) 等不可见 Unicode

🧪 **Repository 合并逻辑修复**
- `mergeFieldsIfRicher` 完全重写：
  - station 比较：引入 `GENERIC_STATION_WORDS` + `ADDRESS_WORDS`（路/街/号/号楼/小区等），只有新值比旧值"更具体"才覆盖；旧值 generic + 新值非 generic → 覆盖
  - courier 评分：引入 `GENERIC_COURIERS = {丰巢, 菜鸟, 速递易, 云柜}`，generic 得 1 分、specific 得 2 分；旧值 generic + 新值 specific → 覆盖，反之拒绝
  - cabinet：旧值 generic + 新值没提供 → 清为 null（"干净 SMS 没有柜号 → 清掉脏的推送柜号"）
  - deadline：新值为 null → **清掉旧值**（干净后到通知没提截止 = 旧值可能是模板误解析）；新值非 null 时取较晚的
  - 总体信息量对比 `infoContentOf`：新值信息量 < 旧值 → 拒绝合并（t21：App 推送信息比 SMS 少，不应覆盖 SMS）
- 合并时保留原 `id` 和 `status`（ARCHIVED 状态不被后续 PENDING 通知改回）
- `dedupeKey` 对 code 做 `Locale.ROOT` 小写归一化

🛡️ **其他**
- PickupNotificationListener：`alreadySeen` 标记推迟到解析成功后；单条异常不中止整批；try/catch around onNotificationPosted
- UserRuleStore：自定义规则持久化补齐 `deadlineRegex` + `deadlineGroup` 字段；转义 U+001F/U+001E/反引号
- PickupDatabase 升级到 v4，显式 `MIGRATION_3_4` ADD COLUMN `takenAt` / `archivedAt`
- `Hash` 工具 `%02x` 格式化加 `Locale.ROOT` 避免某些地区大写
- RuleSet.kt 所有正则加入 en dash / em dash `\u2013/\u2014` 覆盖

### v1.1.8 及更早

详见 [GitHub Releases](https://github.com/Saucerman-6617/Pickup-Code-To-Do/releases)。

---

## ✨ 功能亮点

### 识别与解析

- **自动监听识别** — 通过 `NotificationListenerService` 监听通知，经「诈骗 / 负面词 → 正面词 → 取件码信号」过滤后解析，提取取件码、驿站名、柜号 / 区号、运单尾号、快递公司与取件截止时间
- **正文优先解析** — 驿站 / 截止时间 / 柜号 / 运单尾号优先从通知**正文**提取，避免 App 推送标题模板语（如「你的包裹已放至自提柜/代收点」）污染解析结果；标题仅在正文为空或正文提不出结果时兜底
- **一条消息多个取件码** — 短信或通知包含多个取件码时逐条生成待办，同一个通知内的重复码自动合并
- **截止时间识别** — 支持绝对时间（`2026-12-05 18:00`）、相对时间（`今日22:00前`、`明晚8点`、`48小时内`、`3日内`）折算；未识别到截止时间的条目不显示日期；**已逾期的取件码在首页和桌面小组件中「已逾期」三个字会用红色加粗高亮**，与未到期的灰色「截止」标签形成显著区分
- **驿站名清洗** — 过滤「已到达」「已到站」「已暂存」「已存放」等动词噪声，支持「包裹在 + 地址」句式并与平台点名合并；保留三种括号场景完整门店名（关键词后跟括号、括号包裹关键词、无括号截断到强驿站关键词）；强驿站关键词覆盖菜鸟驿站/代收点/快递柜/丰巢/速递易/云柜/兔喜，以及邮政系的快递点/服务点/服务站/社区点/取件点/邮政点/邮政局
- **取件码识别** — 显式标签覆盖取件码/取货码/取件密码/提取码/自提码/取件号/提货码；分隔符同时兼容普通连字符 `-` (U+002D)、EN DASH `–` (U+2013)、EM DASH `—` (U+2014)（CODE_LABEL/PING/SEGMENT/CODE_PATTERN 四组正则同步覆盖，前三者是捕获路径，CODE_PATTERN 是最终守门员）；2~5 位短码在显式标签命中时无条件接受（「取件码57962」这类不会再被截断校验拦掉）
- **运单尾号** — 正向结构（「快递8501已暂存」）和反向结构（「您的2097包裹已存放」）都能识别；位置动词带可选「已」前缀（已暂存/已到达），避免动词拆分
- **合并去噪** — 同取件码重复到达时，合并逻辑只在新通知更可信时覆盖；容易被模板语误识别的字段（柜号 / 截止时间）只取新解析值，不再兜底旧记录，防止脏数据赖着不走
- **疑似待确认** — 驿站未知或置信度较低的解析结果进入「疑似」区，人工确认后才转为待取，避免误入库

### 录入与编辑

- **手动新增** — 首页「+」手动填写取件码、驿站、柜号、运单尾号、快递公司与截止时间
- **剪贴板导入** — 手动页「从剪贴板粘贴」一次性解析整段短信，多码时进入逐条核对模式
- **逐条核对** — 多码导入时以卡片左右滑动逐条核对，可逐张修改；页面顶部展示导入的原始信息
- **保存结果反馈** — 批量保存后提示「成功 X 条，Y 条已存在，Z 条保存失败」；单条重复保存会说明原因
- **截止时间选择器** — 日期 + 时间两步选择，支持一键清除，避免手输格式错误

### 管理与流转

- **三栏列表** — 待取 / 已取 / 归档分区展示，各自显示数量
- **卡片即操作** — 一键标记已取，支持恢复待取、编辑、归档与删除
- **自动流转** — 已取 7 天后自动归档；归档数据默认 30 天后自动清理（可关闭）
- **桌面小组件** — 4×2 可调整尺寸，一键标记已取，深浅色跟随系统，可配置是否显示已取 / 疑似条目

### 隐私与可靠性

- **离线单机** — 无任何网络请求，解析结果仅保存在本地 Room 数据库
- **通知原文不落库** — 通知文本规范化后仅保留 SHA-256 哈希，数据库只存结构化字段
- **权限自检** — 内置「运行状态自检」，逐项检查通知使用权、监听绑定、电池策略与自启动权限
- **自定义规则** — 内置规则只读锁定，可添加自定义正则规则并校验捕获组

---

## 🚀 使用流程

1. 首次打开进入引导页；可开启「通知使用权」（系统设置 → 通知使用权），也可以「先手动用着」
2. 菜鸟、丰巢、驿站等 App 推送取件通知后，自动识别并写入「待取」
3. 取件后点击卡片右侧「已取」；也可以通过「+」手动添加，或从剪贴板粘贴整段短信导入
4. 在桌面添加「取件码待办」小组件，无需打开 App 即可查看与标记
5. 已取包裹 7 天后自动归档，归档数据按设置天数自动清理

---

## 📱 界面说明

### 主页

- 顶部标题栏提供「手动添加」与「设置」入口
- 三个分区：**待取**、**已取**、**归档**，各自显示数量；驿站未知的条目集中展示在待取区的「疑似」提示中
- 取件码以大字展示，下方为驿站名与「快递公司 · 截止时间 · 获取时间」单行详情
- 待取卡片支持标记已取、编辑、归档、删除；已取 / 归档条目支持恢复与删除
- 疑似条目提供「修改」与「确认有效」操作，确认后才进入正常待取

### 新增 / 导入

| 模式 | 说明 |
|------|------|
| 手动新增 | 表单填写取件码、驿站名称、柜号 / 货架号、运单尾号、快递公司与截止时间（选填） |
| 剪贴板导入 | 手动页点击「从剪贴板粘贴」，解析整段文本中的全部取件码 |
| 核对模式 | 顶部展示识别条数与原始信息卡片；多码时左右滑动卡片逐条核对，可逐张修改后「确认保存(N)」 |

### 设置

| 分组 | 选项 |
|------|------|
| 外观 | 主题风格：跟随系统 / 浅色 / 深色 |
| 数据管理 | 自动归档已取包裹（7 天）、自动清理归档数据（默认 30 天，可关闭）、清空全部本地数据 |
| 小组件 | 创建桌面小组件、显示疑似待确认、显示已取包裹 |
| 工具 | 权限运行自检、解析规则管理 |
| 关于 | 版本号、隐私政策、源代码、开源许可证 |

### 解析规则管理

- **内置规则（只读）**：`Y01` 驿小哥格式、`R01` 菜鸟驿站经典格式、`R02` 显式取件码格式、`R03` 丰巢柜机格式、`R04` 凭码取件格式、`R05` 区-排-序号格式、`R06` 运单尾号、`R07` 运单号排除、`R08` 快递公司识别
- 解析器内部还包含 `S01` 到站取件、`S02` 驿站 / 代收点、`S03` 丰巢柜名、`C01` 货架 / 区号、`C02` 柜号等位置与柜号规则，随 APK 发布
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
| 语言 / 构建 | Kotlin 2.4.10、AGP 9.5.1、KSP 2.3.14、Gradle 9.9.3（Wrapper 走腾讯云镜像） |
| UI | Jetpack Compose（BOM 2025.10.01）+ Material3，Compose Material Icons |
| 数据层 | Room 2.7.2（`@Entity` + `@Dao` + `@Database` + 显式 `Migration`），SharedPreferences 存设置，DataStore 1.1.7 存自定义规则；**每次 schema 升级都提供显式 Migration，不再静默 destructive 清空数据** |
| 通知监听 | `NotificationListenerService` + `SourceFilter` 三重过滤 |
| 解析器 | 纯 Kotlin 正则规则链（`RuleSet` + `PickupParser` + `DeadlineParser` + `UserRule`） |
| 桌面组件 | `AppWidgetProvider` + `RemoteViewsService` / `RemoteViewsFactory` |
| 后台任务 | WorkManager 2.10.5，每 24h（6h 弹性窗口）执行归档与清理，无网络/充电约束 |
| 去重 | `dedupeKey = SHA-256(code + station + trackingTail + yyyyMMdd)` + Room 唯一索引 + `@Transaction upsertIfCodeWithin` 原子操作，彻底消除"先查后插"竞态 |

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
│   ├── PickupRepository.kt    # 归档 / 清理 / 去重入库 / 手动新增
│   ├── AppSettings.kt         # 主题、自动归档、清理天数、组件显示等设置
│   └── WidgetConfig.kt
├── parse/                     # 解析器
│   ├── PickupParser.kt        # 主解析流程、多码提取、驿站清洗与置信度计算
│   ├── DeadlineParser.kt      # 截止时间 / 逾期折算
│   ├── RuleSet.kt             # 内置规则集（Y01、R01–R08、S01–S03、C01–C02）
│   ├── ParseResult.kt
│   ├── UserRule.kt            # 自定义规则模型与校验
│   └── UserRuleStore.kt
├── ui/                        # Compose UI
│   ├── MainActivity.kt        # 三栏列表、疑似确认与卡片操作
│   ├── PermissionGuideActivity.kt
│   ├── RuleManageActivity.kt
│   ├── SettingsActivity.kt
│   ├── ManualAddActivity.kt   # 手动新增 / 剪贴板导入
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
    └── DisplayText.kt         # 列表详情单行拼装

app/src/test/java/com/example/pickup/
└── PickupParserCasesTest.kt   # 56 条文档用例 + T01–T30 解析回归测试 + C-01～C-14 批次 C 边界回归（48 单测全绿）
```

---

## 🔍 解析与识别机制

1. **来源过滤**：通知文本超过 800 字直接丢弃；命中验证码 / 支付 / 营销 / 已签收等负面词丢弃；未命中取件关键词或取件码信号丢弃
2. **诈骗拦截**：命中典型诈骗特征（索要手续费、假冒官方退款等）时整条通知不生成待办
3. **多码提取**：优先按规则顺序匹配取件码，自定义规则优先；同一文本可提取多个取件码并逐条生成结果；全角数字统一归一化；命中运单号时排除同值结果
4. **驿站识别**：优先使用规则捕获组，其次按「到 XX 取」「包裹在 XX」「驿站 / 代收点 / 超市」等顺序匹配；会清洗「已到达」「已到站」前缀，并在方位地址与平台点名互补时合并为完整名称
5. **补充字段**：识别柜号 / 区号、运单尾号（支持「运单尾号为 14734」等写法），并从 11 家常见快递公司名称中匹配来源
6. **截止时间**：按绝对日期时间、今日 / 明晚 + 时刻、`N 小时 / 天` 相对时长依次折算为绝对时刻；无明确截止线索时不误抓普通时间；早于接收时间则标记逾期
7. **置信度**：基础 0.5，命中「取件码 / 凭」、有效驿站、运单尾号、快递公司、合理码长分别加分；驿站未知时置信度封顶 0.79，进入「疑似待确认」
8. **去重入库**：同一天、同一取件码 + 同一驿站 + 同一运单尾号视为同一条记录；同一码再次到达且信息更全时更新原记录（保留状态），信息不更全则忽略
9. **催取识别**：识别「超时」「提醒」等催取 / 重发通知，标记为提醒并以中置信处理，不抢占已有高置信待办

---

## 🔄 状态流转与清理

```
通知解析 ──► 待取(0) ──标记已取──► 已取(1) ──7 天后自动──► 归档(2) ──30 天后自动──► 删除
                │
                └──驿站未知 / 低置信度──► 疑似待确认(3) ──确认后──► 待取(0)
```

- 自动归档开关默认开启；关闭后已取条目保持原状
- 自动清理天数默认 30 天，设为 0 表示永不清理
- 清理任务由 WorkManager 每 24 小时执行，无网络与充电约束
- 取件截止时间仅用于展示与逾期提示，不参与自动删除

---

## 🔐 隐私与安全

- **通知原文不持久化**：规范化后仅存 SHA-256 哈希，用于排查，不保存原文
- **无网络权限**：`AndroidManifest` 中无 `INTERNET`，同时移除 `ACCESS_NETWORK_STATE` / `FOREGROUND_SERVICE` / `WAKE_LOCK`
- **最小权限**：仅声明开机广播 `RECEIVE_BOOT_COMPLETED` 与桌面组件相关权限，不申请短信、位置、联系人
- **自动备份关闭**：`android:allowBackup="false"`、`fullBackupContent="false"`，并提供 `data_extraction_rules`
- **去重安全**：唯一索引 `dedupeKey` 防止重复入库

---

## 🛠️ 构建

已验证环境：JDK 17 / Android SDK Platform 36.1 / Gradle 9.9.3（仓库自带 Wrapper，分发包走腾讯云镜像；依赖仓库已配置阿里云镜像）。

```powershell
# Debug 包 + Lint
.\gradlew.bat :app:assembleDebug :app:lintDebug

# Release 签名包
.\gradlew.bat :app:assembleRelease

# 单元测试
.\gradlew.bat :app:testDebugUnitTest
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

可用 `apksigner verify --print-certs app-release.apk` 校验签名指纹。

---

## 🧪 测试

`app/src/test/java/com/example/pickup/PickupParserCasesTest.kt` 覆盖 **48 个单测全部通过**：

- 《快递取件码解析_测试用例集_优化版》56 条文档用例（丰巢柜机、菜鸟 / 连锁驿站、社区代收点、自营网点、快递员个人号、复杂边界与诈骗样本）
- 批次 A/B 回归：多码提取、去重合并、来源过滤、驿站名清洗（「已到达」「已到站」「包裹在 + 地址」）、运单尾号、截止时间与置信度、Repository 合并逻辑（generic→specific 升级、deadline 清理、cabinet 清理、信息量对比）
- 批次 C 边界：normalizeCode 统一入口、CODE_LABEL em/en dash 容忍、courier 距离排序、fraud 短掩码号、SourceFilter en dash + 提货码、dedupeKey 大小写、merge 保留 ARCHIVED、"明晚20点"解析、短码安全收紧反向验证
- 统一模拟接收时间 `2026-11-30 15:00`（Asia/Shanghai），避免相对时间用例随运行日期漂移

```powershell
.\gradlew.bat :app:testDebugUnitTest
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

**手动保存时提示「已存在相同取件码」？**
同一天内同一取件码 + 驿站 + 运单尾号只保留一条记录，避免重复提醒；若新信息更全（如新增快递公司）会自动更新并保留原状态。

**截止时间识别不准？**
自动识别支持常见绝对 / 相对时间写法；识别错误时可在编辑或手动新增页用日期、时间选择器重新设置，或直接清除。

---

## 📜 License

[Apache License 2.0](./LICENSE)
