package com.example.pickup.parse

import com.example.pickup.capture.NotificationText
import java.time.ZoneId

/**
 * 取件码通知解析器。
 *
 * 解析入口：[parseAll] / [parse]，接收一条通知（标题 + 正文）+ 可选用户自定义规则，
 * 输出零或多个 [ParseResult]。支持同一条短信中含多个不同取件码的场景。
 *
 * 核心流程：
 *   1. 归一化文本（全角→半角、换行/多余空格折叠）
 *   2. 过滤验证码/支付类 + 诈骗文本
 *   3. 提取运单/尾号候选集（后续用于短码歧义消除）
 *   4. 多正则并行抓候选 → [isValidCode] 过滤（手机号/日期串/裸运单号等）
 *   5. 从正文（优先）/合并文本（兜底）分别提取 驿站、尾号、柜号、截止时间
 *   6. 置信度打分（code 基础分 + 各字段加分 - 特殊降级）
 *
 * 分隔符统一覆盖三种横线：普通连字符 - (U+002D)、EN DASH – (U+2013)、EM DASH — (U+2014)。
 * Kotlin raw string 正则内必须用**实际 Unicode 字符**，不要写 \uXXXX 转义 —— Kotlin/Java Regex
 * 引擎在 raw string 里对 \uXXXX 的处理与 JS regex literal 不一致（会被当作普通字符而非转义）。
 */
object PickupParser {

    /** 无法识别驿站时的占位值，用于置信度降级 */
    const val UNKNOWN_STATION = "未知驿站"

    // —————————— 关键字词列表 ——————————

    /**
     * 驿站强关键词：命中则认为位置信息足够完整。
     * 用于 [anchorEnd] 截断 S01 捕获、[looksLikeStation] 过滤噪声、[richStation] 排序加分。
     */
    private val STRONG_STATION = listOf(
        "驿站", "菜鸟驿站", "妈妈驿站", "代收点", "自提点", "快递柜", "熊猫柜",
        "号柜", "超市", "便利店", "小卖部", "门卫室", "丰巢", "速递易", "云柜",
        "支局", "邮局", "兔喜",
        // 邮政/EMS 官方表述
        "快递点", "服务点", "服务站", "社区点", "取件点", "邮政点", "邮政局"
    )

    /**
     * 弱驿站暗示：比 [STRONG_STATION] 更宽的候选词集合。
     * 用于 [looksLikeStation] 兜底校验、[stripLeadingVerb] 前置动词剥离后的残串判断。
     * 最后三项「点/铺/站」是弱暗示，会误命中，只在前置剥离后的残串里才参考。
     */
    private val STATION_HINTS = STRONG_STATION + listOf(
        "代收", "自提", "柜", "小区", "门", "店", "站", "中心",
        "园", "苑", "城", "广场", "大厦", "便利", "仓", "楼", "货架", "支局", "邮局", "兔喜",
        // 弱驿站暗示（比强关键词更宽，用于 S01/ADDR 兜底校验）
        "点", "铺", "站"
    )

    /** 快递公司列表，由 RuleSet 统一维护 */
    private val COURIERS = RuleSet.COURIERS

    // —————————— 正则：取件码候选提取 ——————————

    /**
     * 显式标签路径（最强信号）。
     * 覆盖标签词：取件码 / 取货码 / 取件密码 / 取件码为 / 取货密码 / 取件编号
     *             / 提取码 / 自提码 / 取件号 / 提货码
     *
     * 结构：`标签词 + 可选「分别为」 + 可选冒号 + 可选括号包裹 + 码值`
     * 码值约束：`[A-Za-z0-9][A-Za-z0-9\-–—]{1,19}`，首字符必须字母或数字，后续允许三种横线
     *           连字符。长度 2~20。
     *
     * 命中示例：`取件码 1-2-3456`、`提取码: 465358`、`提货码3469—5217`
     */
    private val CODE_LABEL_REGEX = Regex(
        """(?:取件码|取货码|取件密码|取货密码|取件编号|提取码|自提码|取件号|提货码|取货号)\s*(?:分别为|分别|为|是)?\s*[：:]?\s*[『【\[(（#]?[\-–—]?\s*([A-Za-z0-9][A-Za-z0-9\-–—]{1,19})"""
    )

    /**
     * 「凭…取」结构。
     * 后置助词覆盖：到 / 至 / 来取 / 来领 / 来提（来字可选，兼容"来取"与裸"取"）。
     * 码与动词之间允许 up to 8 字副词修饰（免费取、及时取、尽快领取），用 lazy 匹配保证先命中动词。
     *
     * 命中示例：`请凭4-5-4-4131来取`、`凭7890到菜鸟驿站领`、`凭5-4-3-5746免费取`
     */
    private val PING_REGEX = Regex(
        """凭\s*([A-Za-z0-9][A-Za-z0-9\-–—]{1,19})\s*(?:.{0,8}?(?:到|至|来?取|来?领|来?提))"""
    )

    /** 括号 / ## 包裹的纯数字码（无标签时也抓，随后与运单互斥）。命中示例：【1234】、##5678## */
    private val BRACKET_CODE_REGEX = Regex("""(?:[『【](\d{4,8})[』】]|##(\d{4,8})##)""")

    /** 编号标签：弱信号短码（2~5 位），需位置线索才接受。命中示例：`快件编号：0831` */
    private val BIANHAO_REGEX = Regex("""(?:快件编号|包裹编号|编号)\s*[：:]?\s*(\d{2,5})(?!\d)""")

    /**
     * 裸段码（无标签无"凭"字时兜底）。
     * 结构：`[可选字母] + 3-4 段数字 + 三种横线分隔`，两段式或三段式。
     * 前后负环视 `(?<![\w\-–—]) / (?![\w\-–—])` 排除被粘连截断的可能。
     *
     * 命中示例：`4-5-4-4131`、`A1-23-456`
     */
    private val SEGMENT_REGEX = Regex(
        """(?<![\w\-–—])([A-Za-z]?\d{1,3}[\-–—]\d{1,3}[\-–—]\d{1,3}[\-–—]\d{1,6}|[A-Za-z]?\d{1,3}[\-–—]\d{1,3}[\-–—]\d{1,6})(?![\w\-–—])"""
    )

    // —————————— 正则：运单 / 尾号 ——————————

    /** 显式尾号标签（含"为/是"分隔符）。命中示例：`运单尾号为14734`、`尾号是0831` */
    private val TAIL_REGEX = Regex(
        """(?:运单尾号|尾号|尾数|单号后\s*\d+\s*位)\s*(?:为|是)?\s*[：:『』【】\[(（\s]*([A-Za-z0-9]{3,6})(?!\d)"""
    )

    /** 完整运单号（8~13 位字母数字混合）。命中示例：`运单号 SF1234567890` */
    private val TRACKING_FULL_REGEX = Regex(
        """(?:运单号|快递单号|运单|邮件|快递)\s*[：:]?\s*([A-Za-z0-9]{8,13})(?!\d)"""
    )

    /**
     * 正向裸尾号：承运词（快递/包裹/快件/邮件/速递）+ 3~5 位数字 + 位置/取件动词。
     * 位置动词带可选前缀「已」（已暂存/已到达），用于跟取件码里的纯数字（如"取件码1234"）区分。
     *
     * 命中示例：`您的快递8501已暂存`、`包裹1234到达`
     */
    private val TRACKING_SHORT_REGEX = Regex(
        """(?:快递|包裹|快件|邮件|速递)\s*(\d{3,5})\s*(?=(?:已?(?:暂存|存放|放置|存放在|到达|到|至|在)|取件|取|领|提|凭))"""
    )

    /**
     * 数字前置反向结构：`您的2097包裹已存放` 这类。
     * 承运词在数字之后，后面跟位置动词确认上下文。
     */
    private val TRACKING_SHORT_PRE_REGEX = Regex(
        """您\s*的?\s*(\d{3,5})\s*(?:包裹|快件|快递|邮件|速递)\s*(?=(?:已?(?:暂存|存放|放置|存放在|到达|到|至|在)|取件|取|领|提|凭))"""
    )

    // —————————— 正则：驿站 / 位置 ——————————

    /**
     * 位置动词路径（S01）：`到/至/暂存/存放/放置/到达/包裹在` + 非"凭"起始的 2~40 字符 + 取件动词边界。
     *
     * 「包裹在」用 lookbehind 限定前置词，避免把任意"在"当作位置动词。
     * captured group 1 后续经 [anchorEnd] → [cleanStation] → [stripArrivalPrefix] → [looksLikeStation] 四条管线清洗。
     */
    private val S01_REGEX = Regex(
        """(?:到达|到|至|暂存|存放|放置|(?<=包裹|快件|物品|快递)在)\s*((?!凭)[^。；;\n]{2,40}?)\s*(?:取件|取|领|提|凭|$)"""
    )

    /** 驿站强关键词所在的片段（S02）。不含位置动词线索，只靠关键词兜底 */
    private val S02_REGEX = Regex(
        """([\u4e00-\u9fa5A-Za-z0-9（）()]{0,24}?(?:驿站|代收点|自提点|快递柜|熊猫柜|号柜|超市|便利店|小卖部|门卫室|支局|邮局|速递易|云柜|兔喜|快递点|服务点|服务站|社区点|取件点|邮政点|邮政局))"""
    )

    /** 显式地址标签。命中示例：`地址：中关村南大街1号`、`柜址 丰巢大厦` */
    private val ADDR_REGEX = Regex("""(?:位于|柜址|地址|位置|门店)[：:\s]*([^，。,；;]{2,30})""")

    /** 柜号/货架号。命中示例：`A123号柜`、`2号柜` */
    private val CABINET_REGEX = Regex("""([A-Za-z]?\d{1,4}\s*号柜)""")

    /** 柜区/货架号。命中示例：`2号架`、`A区`、`架1` */
    private val CABINET_AREA_REGEX = Regex("""(\d{1,2}\s*[区架]|[区架]\d{1,2})(?!\d)""")

    // —————————— 正则：校验守门员 ——————————

    /**
     * 取件码格式最终守门员。
     * 所有候选必须通过：首字符字母或数字，后续允许三种横线分隔符，总长度 2~20。
     */
    private val CODE_PATTERN = Regex("""^[A-Za-z0-9][A-Za-z0-9\-–—]{1,19}$""")

    private val PHONE_REGEX = Regex("""^1[3-9]\d{9}$""")               // 大陆手机号 — 不是取件码
    private val PHONE_DASH_REGEX = Regex("""^(?:400|800)-\d{3}-\d{4}$""") // 400/800 客服电话 — 不是取件码
    private val MOBILE_DASH_REGEX = Regex("""^1[3-9]\d[-–—]\d{3,4}[-–—]\d{4}$""") // 带横线手机号 — 不是取件码
    private val DASH_SPLIT_REGEX = Regex("""[-–—]""")
    private val DATE_CODE_REGEX = Regex("""^\d{4}-\d{1,2}-\d{1,2}$""")     // 日期串 — 不是取件码

    /** 取件码位置线索（驿站/柜机等明确地点词），用于无标签短码（2~5 位）歧义消除 */
    private val LOCATION_HINT =
        Regex("超市|驿站|代收|菜鸟|丰巢|速递易|云柜|便利店|小卖部|门卫|快递柜|自提|熊猫|快递点|服务点|服务站|取件点")

    /** 取件语境（凭码 / 取件动作 / 包裹词等）：显式短码只需满足其一即可放行 */
    private val PICKUP_CONTEXT = Regex(
        """凭|来取|领取|取件(?!码)|取货|自提|代收|包裹|快件|快递|驿站|代收点|超市|便利店|小卖部|门卫|快递柜|丰巢|速递易|云柜|熊猫|门|店|柜"""
    )

    /** 强催取/超时提醒 — 取件码可信度降级为中置信（0.74 封顶） */
    private val REMINDER_STRONG = Regex("已超时|即将超过|即将超时|即将过期|已产生滞留|已到期|已逾期|逾期未取|到期未取|提醒\\s*[:：]")
    /** 弱提醒标记（只记录 isReminder，不降级置信度） */
    private val REMINDER_LIGHT = Regex("重发提醒|若已取请忽略")

    // —————————— 静态复用正则（避免每条通知重复编译） ——————————
    private val BR_TAG_REGEX = Regex("<br\\s*/?>", RegexOption.IGNORE_CASE)
    private val HTML_NBSP_REGEX = Regex("&(nbsp|#xa0|#160);", RegexOption.IGNORE_CASE)
    private val HTML_ZW_REGEX = Regex("&(zwj|zwnj);", RegexOption.IGNORE_CASE)
    private val NEWLINE_REGEX = Regex("[\\r\\n]+")
    private val WHITESPACE_REGEX = Regex("\\s+")
    private val DATE_LIKE_CODE_REGEX = Regex("^20\\d{6}$")
    private val STRIP_VERB_REGEX =
        Regex("""^[\u4e00-\u9fa5A-Za-z0-9]{0,10}?(?:已到|到|至|往|去|入|放在|放至|位于|在)""")
    private val DIGITS_DASH_REGEX = Regex("""[\d\-–\s]+""")
    private val PHONE_CUE_REGEX = Regex(
        """400[\-–—]\d{3}[\-–—]\d{4}|1[3-9][\dx]{3,9}|1[3-9]\d{9}|\d{3,4}[\-–—]\d{3,4}""",
        RegexOption.IGNORE_CASE
    )
    private val FAKE_REFUND_WORDS_REGEX = Regex("""银行卡|身份证|验证码|卡号""")
    private val TRANSFER_REGEX = Regex("""转账|扫码.*付款|付费领取|领取.*付费""")

    // —————————— 内部数据结构 ——————————

    /** 候选取件码及其来源信息，用于最终打分排序 */
    private data class Candidate(
        val code: String,
        val start: Int,        // 文本中的起始位置，用于排序
        val labeled: Boolean,  // 是否由显式标签（取件码/提货码/…）命中
        val base: Float,       // 该来源路径的基础置信度（0.62 ~ 0.90）
        val ruleId: String?,   // 命中的规则 ID（内置规则 R02/R03/R04/R05/B01 或自定义 rule.id）
        val ping: Boolean = false,  // 是否由 PING_REGEX（凭…取）命中
        /** 是否由用户自定义规则命中（用户显式配置的规则直接信任短数字码） */
        val fromUserRule: Boolean = false,
        /** 用户规则「驿站捕获组」提取出的驿站名，优先于全局 findStation 结果 */
        val stationOverride: String? = null
    )

    // —————————— 公共 API ——————————

    /** 同 [parseAll]，返回第一个命中或 null */
    fun parse(
        t: NotificationText,
        userRules: List<UserRule> = emptyList(),
        zone: ZoneId = ZoneId.systemDefault()
    ): ParseResult? = parseAll(t, userRules, zone).firstOrNull()

    /**
     * 主解析入口。从一条通知提取所有取件码待办候选。
     *
     * 流程：
     *   1. 归一化 → 过滤验证码/支付/诈骗
     *   2. 提取运单/尾号候选集
     *   3. 多正则抓取件码候选 → isValidCode 过滤
     *   4. 从正文（优先）/合并文本（兜底）提取驿站、尾号、柜号、截止时间
     *   5. 每个候选独立打分 → 返回
     */
    fun parseAll(
        t: NotificationText,
        userRules: List<UserRule> = emptyList(),
        zone: ZoneId = ZoneId.systemDefault()
    ): List<ParseResult> {
        // 标题/正文分别归一化后再拼接，正文偏移直接由长度推出（不再用 indexOf 反查，
        // 避免归一化边界差异或标题含相同片段导致偏移错位）
        val titleText = normalize(t.title)
        val bodyText = normalize(t.body)
        val hasBody = bodyText.isNotBlank()
        val s = when {
            hasBody && titleText.isNotBlank() -> "$titleText $bodyText"
            hasBody -> bodyText
            else -> titleText
        }
        if (s.isBlank()) return emptyList()
        // 双保险：验证码类文本不解析；"支付" 过宽（保管费/超时费均出现），改为只拦明显诈骗场景
        if (s.contains("验证码") || s.contains("动态密码")) return emptyList()
        if (fraudReason(s) != null) return emptyList()

        // 候选码优先从正文提取（避免标题模板伪码），正文无候选再回退到合并文本
        val candidateSource = if (hasBody) bodyText else s

        val trackingVals = extractTracking(s)
        val candidates = extractCandidates(candidateSource, userRules, trackingVals)
        val usedMergedForCodes = candidates.isEmpty()
        val effectiveCandidates = if (usedMergedForCodes) extractCandidates(s, userRules, trackingVals) else candidates
        if (effectiveCandidates.isEmpty()) return emptyList()

        // 候选码位置修正：候选来自 bodyText 时，c.start 是正文内偏移；
        // 合并文本 s 以 bodyText 结尾，整体后移 (s.length - bodyText.length) 即正文起始偏移。
        val codeStartShift = if (hasBody && !usedMergedForCodes) s.length - bodyText.length else 0

        // 明细字段优先从正文提取，避免标题模板语参与驿站/截止时间识别；
        // 正文缺失或提不出结果时再回退到合并文本。
        val detail = if (hasBody) bodyText else s

        // 时间：先尝试用户规则 hint，失败再用正文兜底，最后回退合并文本
        // 每个码独立从其所在窗口里优先提取自己的时间（支持多码场景下每个码有不同截止）
        val globalRuleHit = extractDeadlineFromRules(s, userRules)?.let {
            DeadlineParser.parseHint(it, t.postTime, zone)
        }?.let { DeadlineHit(DeadlineKind.HARD, it.first, it.third, it.second) }
        val globalHit = globalRuleHit
            ?: DeadlineParser.analyze(detail, t.postTime, zone)
            ?: if (hasBody) DeadlineParser.analyze(s, t.postTime, zone) else null

        val stationFromText = findStation(detail) ?: if (hasBody) findStation(s) else null
        val station: String = stationFromText ?: UNKNOWN_STATION
        val cabinetFromDetail = listOf(CABINET_REGEX, CABINET_AREA_REGEX)
            .firstNotNullOfOrNull { it.find(detail)?.groupValues?.getOrNull(1)?.trim() }
        val cabinet = cabinetFromDetail
            ?: if (hasBody) {
                listOf(CABINET_REGEX, CABINET_AREA_REGEX)
                    .firstNotNullOfOrNull { it.find(s)?.groupValues?.getOrNull(1)?.trim() }
                    ?.takeIf { it != station }
            } else null
        val strongReminder = REMINDER_STRONG.containsMatchIn(s)
        val reminder = strongReminder || REMINDER_LIGHT.containsMatchIn(s)
        val multiCode = effectiveCandidates.size > 1

        return effectiveCandidates.mapIndexed { idx, c ->
            // **多码场景独立字段**：deadline / tail / courier 从码位置窗口优先提取，避免多个码共享第一个值
            val codeStart = c.start + codeStartShift
            val windowBefore = maxOf(0, codeStart - 200)
            val windowAfter = minOf(s.length, codeStart + 400)
            val codeWindow = s.substring(windowBefore, windowAfter)

            // 时间：码附近窗口优先（多码时按相邻码切段，优先取本码之后的表述，减少跨码串值）
            val segmentAfter: String
            val segmentBefore: String
            if (multiCode) {
                val nextStart = if (idx + 1 < effectiveCandidates.size) {
                    effectiveCandidates[idx + 1].start + codeStartShift
                } else s.length
                val afterTo = maxOf(codeStart, minOf(s.length, nextStart, codeStart + 400))
                segmentAfter = s.substring(codeStart, afterTo)
                val prevEnd = if (idx > 0) {
                    effectiveCandidates[idx - 1].start + codeStartShift + effectiveCandidates[idx - 1].code.length
                } else 0
                val beforeFrom = if (idx == 0) {
                    maxOf(0, codeStart - 200)
                } else {
                    maxOf(0, minOf(codeStart, maxOf(prevEnd, codeStart - 60)))
                }
                segmentBefore = s.substring(beforeFrom, codeStart)
            } else {
                segmentAfter = codeWindow
                segmentBefore = ""
            }
            val ruleHint = c.ruleId?.let { id ->
                extractDeadlineFromRules(codeWindow, userRules, onlyRuleId = id)
            }
            val ruleHit = ruleHint?.let {
                DeadlineParser.parseHint(it, t.postTime, zone)
            }?.let { DeadlineHit(DeadlineKind.HARD, it.first, it.third, it.second) }
            val perCodeHit = ruleHit
                ?: DeadlineParser.analyze(segmentAfter, t.postTime, zone)
                ?: if (multiCode) DeadlineParser.analyze(segmentBefore, t.postTime, zone) else null
            val effectiveHit = perCodeHit ?: globalHit

            // tail：从码前 200 字里找，取最近出现的
            val beforeTailWindow = s.substring(windowBefore, maxOf(windowBefore, codeStart))
            val tail = extractTail(beforeTailWindow) ?: extractTail(detail)
                ?: if (hasBody) extractTail(s) else null

            // courier：码前后 200 字窗口内按离码距离取最近（TAKE_COURIER / keyword / 品牌统一排序）
            val courier = extractCourier(s, codeStart)

            // station：用户规则「驿站捕获组」优先；多码场景下码窗口内独立提取，失败回退全局
            val windowStation = if (multiCode) {
                findStation(codeWindow)?.takeIf { it != UNKNOWN_STATION }
            } else null
            val codeStation = c.stationOverride?.takeIf { it.isNotBlank() } ?: windowStation ?: station

            // cabinet：多码场景下码窗口内独立提取，单码保持原有全局结果
            val codeCabinet = (if (multiCode) cabinetOf(codeWindow) ?: cabinet else cabinet)
                ?.takeIf { it != codeStation && it != c.code }

            var score = c.base
            if (codeStation != UNKNOWN_STATION) score += 0.05f
            if (tail != null) score += 0.05f
            if (courier != null) score += 0.05f
            if (c.code.length in 6..20) score += 0.05f
            score = when {
                c.code.all { it == '0' } -> 0.65f                       // 全零码：中置信
                DATE_LIKE_CODE_REGEX.matches(c.code) -> 0.7f            // 日期型 8 位：中置信
                c.code in trackingVals -> minOf(score, 0.7f)            // 码与运单同号：中置信
                else -> score
            }
            if (strongReminder) score = minOf(score, 0.74f)              // 催取/超时：中置信
            if (codeStation == UNKNOWN_STATION) score = minOf(score, 0.79f)
            ParseResult(
                code = c.code,
                station = codeStation,
                cabinet = codeCabinet,
                trackingTail = tail,
                courier = courier,
                confidence = score.coerceIn(0f, 1f),
                ruleId = c.ruleId,
                deadline = effectiveHit?.takeIf { it.kind == DeadlineKind.HARD }?.text,
                deadlineMillis = effectiveHit?.takeIf { it.kind == DeadlineKind.HARD }?.millis,
                overdue = effectiveHit?.let { it.kind == DeadlineKind.HARD && it.overdue } == true,
                pickupHint = effectiveHit?.takeIf { it.kind == DeadlineKind.SOFT }?.text,
                pickupHintMillis = effectiveHit?.takeIf { it.kind == DeadlineKind.SOFT }?.millis,
                isReminder = reminder
            )
        }
    }

    /** 从指定文本提取柜号/货架号（优先柜号正则，其次区/架号正则） */
    private fun cabinetOf(text: String): String? =
        listOf(CABINET_REGEX, CABINET_AREA_REGEX)
            .firstNotNullOfOrNull { it.find(text)?.groupValues?.getOrNull(1)?.trim() }

    /**
     * 诈骗 / 仿冒识别：命中则整条短信不建待办。
     * 公开以便上层告警与单测断言。
     *
     * 覆盖场景：
     *   1. 仿冒丰巢签名：异体字「丰巣」（巣 U+5DFC 非 巢 U+5DE2）
     *   2. 诱导回拨：缴费/手续费/取消 + 致电/拨打 + 掩码号（含 400、400-xxxx-xxxx、手机号、xxx-xxxx）
     *   3. 假冒退款/索要账号：退款 + 银行卡/身份证/验证码
     *   4. 伪造柜机名 + 索要信息/扫码转账
     */
    fun fraudReason(raw: String): String? {
        val s = normalize(raw)
        // 仿冒签名：「丰巣」（异体字）
        if (s.contains("丰巣")) return "仿冒丰巢签名"
        // 诱导回拨：（缴/付）费/自动缴费/手续费 + 致电/拨打 + 电话/掩码号
        val feeWords = listOf("缴费", "手续费", "自动缴费")
        val callWords = listOf("致电", "拨打", "电话")
        val hasFee = feeWords.any { s.contains(it) }
        val hasCall = callWords.any { s.contains(it) }
        // 掩码号同时覆盖完整手机号 / 400 号 / 带 x 的短掩码号（189xxxx、184xxxxx 等）
        val hasMaskedPhone = PHONE_CUE_REGEX.containsMatchIn(s)
        if (hasFee && hasCall && hasMaskedPhone) return "诱导回拨索要费用"
        // 假冒退款/索要账号：退款 + 银行卡/身份证/验证码
        if (s.contains("退款") && FAKE_REFUND_WORDS_REGEX.containsMatchIn(s)) {
            return "假冒退款索要账号"
        }
        // 伪造"丰巢"品牌 + 索要转账/扫码
        if ((s.contains("丰巢") || s.contains("丰巣")) && TRANSFER_REGEX.containsMatchIn(s)) {
            return "伪造柜机索要转账"
        }
        return null
    }

    // —————————— 归一化 ——————————

    /**
     * 文本归一化：HTML 换行 → 空格；全角 ASCII (U+FF01~FF5E) → 半角；
     * 全角数字 (U+FF10~FF19) → 半角；全角空格 U+3000 → 半角；
     * NBSP (U+00A0) / BOM (U+FEFF) / 零宽空格 (U+200B..U+200D, U+2060) → 半角空格；
     * HTML 实体 &nbsp; &zwj; &zwnj; → 半角空格；
     * Surrogate pair (非 BMP 字符，即 emoji / 表情符号) 移除；Variation Selector 移除；
     * 连续换行 → 单空格；连续空格折叠 + trim。
     */
    private fun normalize(raw: String): String {
        // 先处理 HTML 标签与实体
        var s = raw
            .replace(BR_TAG_REGEX, " ")
            .replace(HTML_NBSP_REGEX, " ")
            .replace(HTML_ZW_REGEX, " ")
        // 逐 code point 归一化（需要处理 surrogate pair）
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val high = s[i]
            if (Character.isHighSurrogate(high) && i + 1 < s.length && Character.isLowSurrogate(s[i + 1])) {
                // 非 BMP 字符：保留 CJK 扩展区生僻汉字，移除 emoji 等符号
                val cp = Character.toCodePoint(high, s[i + 1])
                val isCjkExt = cp in 0x20000..0x3FFFF || cp in 0x2F800..0x2FA1F
                if (isCjkExt) {
                    sb.append(high).append(s[i + 1])
                }
                i += 2
                continue
            }
            when (high.code) {
                in 0xFF01..0xFF5E -> sb.append((high.code - 0xFEE0).toChar())  // 全角 ASCII → 半角（含全角数字）
                0x3000 -> sb.append(' ')                                         // 全角空格
                0x00A0 -> sb.append(' ')                                         // NBSP
                0xFEFF -> sb.append(' ')                                         // BOM / 零宽空格
                in 0x200B..0x200D, 0x2060 -> sb.append(' ')                      // ZWSP / ZWNJ / ZWJ / WORD JOINER
                in 0x2000..0x200A -> sb.append(' ')                              // 各种排版空格
                0x00AD -> sb.append(' ')                                         // 软连字符
                in 0xFE00..0xFE0F -> { /* Variation Selector，跳过 */ }
                else -> sb.append(high)
            }
            i++
        }
        return sb.toString()
            .replace(NEWLINE_REGEX, " ")
            .replace(WHITESPACE_REGEX, " ")
            .trim()
    }

    // —————————— 候选取码 ——————————

    /** 从用户自定义规则中提取截止时间 hint；onlyRuleId 非空时只取命中该码的规则 */
    private fun extractDeadlineFromRules(
        s: String,
        userRules: List<UserRule>,
        onlyRuleId: String? = null
    ): String? {
        if (userRules.isEmpty() || s.length > UserRuleCompiler.MAX_RULE_TEXT_LENGTH) return null
        val candidates = if (onlyRuleId != null) userRules.filter { it.id == onlyRuleId } else userRules
        for (rule in candidates) {
            val compiled = UserRuleCompiler.compile(rule) ?: continue
            // 1. 独立 deadlineRegex 优先
            compiled.deadlineRegex?.find(s)?.groupValues?.getOrNull(1)
                ?.takeIf { it.isNotBlank() }?.let { return it.trim() }
            // 2. 主 pattern 里的 deadlineGroup（组号越界静默跳过）
            val g = rule.deadlineGroup ?: continue
            if (g !in 1..compiled.groupCount) continue
            compiled.regex.find(s)?.groupValues?.getOrNull(g)
                ?.takeIf { it.isNotBlank() }?.let { return it.trim() }
        }
        return null
    }

    /**
     * 多正则并行抓取件码候选，经 [isValidCode] 过滤后按文本起始位置排序返回。
     * 优先级：用户自定义规则（base=0.90）→ CODE_LABEL（0.85）→ PING（0.85）
     *        → BRACKET（0.80）→ SEGMENT（0.80）→ BIANHAO（0.62）。
     * 内置 LinkedHashMap 去重：相同 code 只保留先到达的（优先级更高）来源。
     */
    private fun extractCandidates(
        s: String,
        userRules: List<UserRule>,
        trackingVals: Set<String>
    ): List<Candidate> {
        val out = LinkedHashMap<String, Candidate>()

        // add 是内联闭包，复用 trackingVals 上下文做 isValidCode 判断
        fun add(c: Candidate) {
            // 统一入口：所有候选码都过 normalizeCode
            val code = normalizeCode(c.code)
            val normalized = c.copy(code = code)
            if (!isValidCode(normalized.code, normalized.labeled, normalized.ping, normalized.fromUserRule, trackingVals, s)) return
            if (normalized.code in out) return
            out[normalized.code] = normalized
        }

        // 用户自定义规则优先（预编译缓存 + 文本长度限制）；用户显式配置的规则视为 labeled 且信任短数字码
        if (userRules.isNotEmpty() && s.length <= UserRuleCompiler.MAX_RULE_TEXT_LENGTH) {
            for (rule in userRules) {
                val compiled = UserRuleCompiler.compile(rule) ?: continue
                // 捕获组越界 → 跳过（UI 保存时已校验，这里兜底防御）
                if (rule.codeGroup !in 1..compiled.groupCount) continue
                compiled.regex.findAll(s).forEach { m ->
                    val rawCode = m.groupValues.getOrNull(rule.codeGroup).orEmpty()
                    if (rawCode.isBlank()) return@forEach
                    val stationOverride = rule.stationGroup
                        ?.takeIf { it in 1..compiled.groupCount }
                        ?.let { g -> m.groupValues.getOrNull(g)?.trim()?.takeIf { it.isNotEmpty() } }
                    add(
                        Candidate(
                            rawCode, m.range.first, labeled = true, base = 0.9f, ruleId = rule.id,
                            fromUserRule = true, stationOverride = stationOverride
                        )
                    )
                }
            }
        }

        CODE_LABEL_REGEX.findAll(s).forEach {
            add(Candidate(it.groupValues[1], it.range.first, labeled = true, base = 0.85f, ruleId = "R02"))
        }
        PING_REGEX.findAll(s).forEach {
            add(Candidate(it.groupValues[1], it.range.first, labeled = true, base = 0.85f, ruleId = "R04", ping = true))
        }
        BRACKET_CODE_REGEX.findAll(s).forEach {
            val code = it.groupValues.getOrNull(1)?.takeIf { v -> v.isNotEmpty() } ?: it.groupValues[2]
            // 括号/## 包裹视为显式短码信号（配合取件语境可放行 4~5 位码）
            add(Candidate(code, it.range.first, labeled = true, base = 0.8f, ruleId = "R03"))
        }
        BIANHAO_REGEX.findAll(s).forEach {
            add(Candidate(it.groupValues[1], it.range.first, labeled = false, base = 0.62f, ruleId = "B01"))
        }
        SEGMENT_REGEX.findAll(s).forEach {
            add(Candidate(it.groupValues[1], it.range.first, labeled = false, base = 0.8f, ruleId = "R05"))
        }
        return out.values.sortedBy { it.start }
    }

    /**
     * 取件码有效性最终守门员（在 [extractCandidates.add] 中调用）。
     *
     * 前置拦截（任何命中立即返回 false）：
     *   - 长度 < 2
     *   - 无任何数字（纯字母码）
     *   - 大陆手机号格式（1[3-9]\d{9}）
     *   - 400/800 客服电话
     *   - yyyy-M-d 日期串
     *   - CODE_PATTERN 总格式不通过
     *   - 裸命中运单号 trackingVals（无显式标签则排除，避免尾号冒充取件码）
     *
     * 全数字码特殊处理（短码歧义消除）：
     *   - 6~20 位：直接接受
     *   - 2~5 位：显式标签命中（labeled=true）无条件接受；
     *             否则需「位置线索 + (凭…取 或 显式编号标签)」才接受；
     *             菜鸟驿站常在正文裸写"请凭1234取"，此时 ping=true 且 location hint 存在，也能通过。
     *
     * 非全数字码（含字母或横线）：前置拦截通过则直接接受。
     */
    private fun isValidCode(
        code: String,
        labeled: Boolean,
        ping: Boolean,
        fromUserRule: Boolean,
        trackingVals: Set<String>,
        s: String
    ): Boolean {
        if (code.length < 2) return false
        if (!code.any { it.isDigit() }) return false          // 纯字母码无效（CX-12）
        if (PHONE_REGEX.matches(code)) return false           // 疑似手机号（BC-03）
        if (PHONE_DASH_REGEX.matches(code)) return false      // 400/800 客服电话（CX-02）
        if (MOBILE_DASH_REGEX.matches(code)) return false     // 带横线手机号
        if (looksLikeIp(code)) return false                   // 192-168-1-1 这类 IP 形态
        if (DATE_CODE_REGEX.matches(code)) return false       // 日期串不作为码
        if (!CODE_PATTERN.matches(code)) return false
        // 运单尾号/裸命中运单号排除（如「运单尾号【5636】」即使带括号也不能当取件码）
        if (code in trackingVals && (!labeled || isTailMention(s, code))) return false
        if (code.all { it.isDigit() }) {
            // 短码（2~5 位）需上下文，否则视为截断/噪声（BC-02）：
            //  - 用户自定义规则显式命中：直接信任
            //  - 显式标签命中（取件码/括号包裹等 labeled=true）：有取件语境（凭/取/包裹/驿站/柜/店等）即可放行
            //  - 凭…取（PING_REGEX）或 显式编号标签 + 位置线索：接受
            //  - 裸数字（无标签）需位置线索：接受（如正文只裸写"请凭1234取"）
            if (fromUserRule) return true
            val hint = hasLocationHint(s)
            val context = hasPickupContext(s)
            val bi = labeledByBianhao(s, code)
            return when (code.length) {
                in 6..20 -> true
                in 2..5 -> (labeled && (hint || context || bi)) || (hint && (ping || bi))
                else -> false
            }
        }
        return true
    }

    /** 该码是否被「尾号/尾数/运单」等运单语境直接标注（避免把括号运单尾号当取件码） */
    private fun isTailMention(s: String, code: String): Boolean {
        val escaped = Regex.escape(code)
        return Regex(
            """(?:尾号|尾数|运单尾号|单号后\s*\d+\s*位)\s*(?:为|是)?\s*[『【\[(（#]?\s*$escaped"""
        ).containsMatchIn(s)
    }

    /** 检查文本是否含位置线索词（用于无标签短码歧义消除） */
    private fun hasLocationHint(s: String): Boolean = LOCATION_HINT.containsMatchIn(s)

    /** 检查文本是否含取件语境（显式标签短码放行条件） */
    private fun hasPickupContext(s: String): Boolean = PICKUP_CONTEXT.containsMatchIn(s)

    /** 形如 a-b-c-d 且每段都是 0..255 的数字 → 视为 IP 形态噪声 */
    private fun looksLikeIp(code: String): Boolean {
        val parts = code.split(DASH_SPLIT_REGEX)
        if (parts.size != 4) return false
        if (parts.any { it.isEmpty() || it.length > 3 || !it.all { c -> c.isDigit() } }) return false
        return parts.all { (it.toIntOrNull() ?: 256) in 0..255 }
    }

    /** 检查文本是否存在「编号:code」显式标签 — 替代 regex.escape 硬编码到 BIANHAO_REGEX 的方案 */
    private fun labeledByBianhao(s: String, code: String): Boolean =
        Regex("""(?:快件编号|包裹编号|编号)\s*[：:]?\s*${Regex.escape(code)}""").containsMatchIn(s)

    // —————————— 运单 / 尾号 ——————————

    /** 从所有尾号/运单正则中提取候选值集合，用于 [isValidCode] 的"裸运单号 → 短码"歧义消除 */
    private fun extractTracking(s: String): Set<String> {
        val set = LinkedHashSet<String>()
        TAIL_REGEX.findAll(s).forEach { set.add(it.groupValues[1]) }
        TRACKING_FULL_REGEX.findAll(s).forEach { set.add(it.groupValues[1]) }
        TRACKING_SHORT_REGEX.findAll(s).forEach { set.add(it.groupValues[1]) }
        TRACKING_SHORT_PRE_REGEX.findAll(s).forEach { set.add(it.groupValues[1]) }
        return set
    }

    /**
     * 尾号提取（用于 UI 展示 + 置信度加分）。
     * 优先级：显式尾号标签 → 完整运单号 → 正向裸尾号 → 数字前置反向结构。
     */
    private fun extractTail(s: String): String? =
        TAIL_REGEX.find(s)?.groupValues?.get(1)
            ?: TRACKING_FULL_REGEX.find(s)?.groupValues?.get(1)
            ?: TRACKING_SHORT_REGEX.find(s)?.groupValues?.get(1)
            ?: TRACKING_SHORT_PRE_REGEX.find(s)?.groupValues?.get(1)

    // —————————— 驿站 / 位置 ——————————

    /**
     * 驿站名称提取主函数。四条来源独立清洗后按优先级融合：
     *
     * 来源：
     *   - s01：位置动词 + 取件动词之间的片段 → anchorEnd → cleanStation → stripArrivalPrefix → looksLikeStation
     *          多条 S01 命中时按「含强驿站关键词优先，其次长度长优先」选最优
     *   - s02：强驿站关键词所在片段 → stripLeadingVerb → cleanStation → looksLikeStation → 取最后一条
     *   - addr：显式地址标签清洗后，长度 2~30 之间才接受
     *   - brand：丰巢/速递易/云柜/菜鸟/妈妈 品牌柜兜底
     *
     * 融合优先级：s01 > addr > s02 > brand。
     * 融合后再做两种互补拼接：
     *   1. s01（方位）与 s02（点名）互补：强关键词在 s02 里但 s01 不含时拼上
     *      （richStation 决定拼接顺序：点名在前、地址在后更符合阅读习惯）
     *   2. 主名较短（≤ 8 字，多为品牌柜）时补上完整地址
     *      （例：`丰巢柜 + 中关村南大街1号` → `丰巢柜中关村南大街1号`）
     *   3. 裸柜号补品牌前缀（例：`A123号柜` + 品牌"丰巢" → `丰巢A123号柜`）
     */
    private fun findStation(s: String): String? {
        // S01：到/至…取/领/提/凭 —— 取全部命中，选最优（「到达」按整体动词处理，避免噪声「达」）
        val s01 = S01_REGEX.findAll(s)
            .mapNotNull { it.groupValues.getOrNull(1) }
            .map(::anchorEnd)
            .map(::cleanStation)
            .map(::stripArrivalPrefix)
            .filter(::looksLikeStation)
            .maxWithOrNull(compareBy({ if (richStation(it)) 1 else 0 }, { it.length }))
        val s02 = S02_REGEX.findAll(s)
            .map { it.groupValues[1] }
            .map(::stripLeadingVerb)
            .map(::cleanStation)
            .filter(::looksLikeStation)
            .lastOrNull()
        val addr = ADDR_REGEX.find(s)?.groupValues?.getOrNull(1)?.let(::cleanStation)
            ?.takeIf { it.length in 2..30 }
        val brand = brandStation(s)

        // 优先级：到…取的精确落点 > 显式地址 > 驿站关键词 > 品牌兜底
        val primary = s01 ?: addr ?: s02 ?: brand ?: return null
        var result = primary

        // 方位(s01) 与 点名(s02) 互补：s01 不含点名时拼上；点名在前、地址在后更符合阅读习惯
        if (primary === s01 && s02 != null && !s01.contains(s02) && !s02.contains(s01) &&
            s01.length + s02.length <= 40
        ) {
            result = if (!richStation(s01) && richStation(s02)) s02 + s01 else s01 + s02
        }
        // 主名较短（多为品牌柜）时补上地址细节
        if (addr != null && !result.contains(addr) && result.length <= 8 &&
            result.length + addr.length <= 40
        ) {
            result = result + addr
        }
        // 裸柜号（如 A123号柜）补品牌前缀：丰巢A123号柜
        brand?.let { b ->
            val core = b.removeSuffix("柜")
            if (core.isNotEmpty() && !result.contains(core) && result.contains("号柜")) {
                result = core + result
            }
        }
        return result.takeIf { it.length in 2..40 }
    }

    /**
     * 把 S01 捕获截到强驿站关键词处，同时正确处理三种括号场景：
     *
     * 场景 1 — 括号包裹关键词（最常见的门店名完整描述）：
     *          `严店派出所对面(菜鸟驿站旭日东升店)` → 完整保留到配对括号结束
     *          判定方式：关键词位置向前找最近起始括号，约束「起始括号到关键词起点 ≤ 25 字符」
     *
     * 场景 2 — 关键词后跟括号补充门店：
     *          `驿收发驿站(中联公寓店)` → 保留到括号结束
     *          判定方式：关键词末尾字符就是 ( 或 （
     *
     * 场景 3 — 无括号：
     *          `XX路123号菜鸟驿站` → 截到关键词末尾
     *
     * 无强驿站关键词时按最近逗号截断。
     */
    private fun anchorEnd(raw: String): String {
        val scoped = selectStationClauses(raw)
        val hit = STRONG_STATION.mapNotNull { kw ->
            val i = scoped.lastIndexOf(kw); if (i >= 0) i + kw.length to kw else null
        }.maxByOrNull { it.first }
        if (hit == null) return scoped.substringBefore('，').substringBefore(',')
        val end = hit.first

        // —— 场景 1：关键词被括号包裹 ——
        // 例：严店派出所对面(菜鸟驿站旭日东升店) → 向前找最近的起始括号
        val openIdx = listOf(
            scoped.lastIndexOf('(', end),
            scoped.lastIndexOf('（', end)
        ).filter { it >= 0 && (end - it) <= 25 }  // 起始括号到关键词起点不超过 25 字符
         .minOrNull()                               // 选最早（最靠前）的那个
        if (openIdx != null) {
            val openChar = scoped[openIdx]
            val closeChar = if (openChar == '(') ')' else '）'
            val closeIdx = scoped.indexOf(closeChar, end)
            if (closeIdx in openIdx..(openIdx + 40)) {
                // 完整保留括号配对内容；括号前的方位词（严店派出所对面）也一并保留，
                // 因为它提供了定位信息，cleanStation 会做最终的括号均衡检查
                return scoped.substring(0, closeIdx + 1)
            }
        }

        // —— 场景 2：关键词后跟括号补充门店（原逻辑）——
        if (end < scoped.length && (scoped[end] == '(' || scoped[end] == '（')) {
            val close = if (scoped[end] == '(') ')' else '）'
            val j = scoped.indexOf(close, end)
            if (j in (end + 1)..(end + 16)) return scoped.substring(0, j + 1)
        }

        // —— 场景 3：无括号 ——
        return scoped.substring(0, end)
    }

    private val CLAUSE_SEPARATOR = Regex("""[，,。；;]""")
    private val INSTRUCTION_CLAUSE =
        Regex("""^(请|可|到|至|去|前往|来|凭|速|及时|尽快|直接|烦请|记得)""")

    /**
     * 按标点分句，只保留驿站描述部分，避免把后续操作指令并入驿站名：
     * - 第 1 句始终纳入；
     * - 从第 2 句起，遇到祈使/取件动作分句（请/可/到/凭/尽快…开头）立即停止；
     * - 纳入的分句含强驿站关键词时，保留后停止（后续多为取件指令）；
     * - 例：「东门菜鸟驿站,请到驿站」→「东门菜鸟驿站」；「幸福路,东门菜鸟驿站」原样保留。
     */
    private fun selectStationClauses(raw: String): String {
        if (!CLAUSE_SEPARATOR.containsMatchIn(raw)) return raw
        val clauses = CLAUSE_SEPARATOR.split(raw).map { it.trim() }
        if (clauses.isEmpty()) return raw
        val kept = ArrayList<String>()
        kept += clauses[0]
        var hasKeyword = STRONG_STATION.any { clauses[0].contains(it) }
        for (i in 1 until clauses.size) {
            if (hasKeyword) break
            val clause = clauses[i]
            if (clause.isEmpty()) continue
            if (INSTRUCTION_CLAUSE.containsMatchIn(clause)) break
            kept += clause
            if (STRONG_STATION.any { clause.contains(it) }) hasKeyword = true
        }
        return kept.joinToString(",")
    }

    /**
     * 清理 S02 正则可能把「站:圆通取件码…」里的「站」当作驿站名的问题。
     * 去掉前缀"站"及其紧随的分隔符后再判断，避免把"圆通"等快递公司当成驿站。
     */
    private fun stripArrivalPrefix(value: String): String {
        if (value.length < 2 || value[0] != '站') return value
        val separators = ":：,，、;； "
        return if (value[1] in separators) {
            value.substring(1).trimStart(*separators.toCharArray()).trim()
        } else {
            value
        }
    }

    /** 文本是否含强驿站关键词（用于 s01 候选排序、方位/点名互补时判断拼接顺序） */
    private fun richStation(v: String): Boolean = STRONG_STATION.any { v.contains(it) }

    /**
     * 品牌柜兜底：当 s01/s02/addr 全落空时，从合并文本里找品牌柜名作为驿站。
     * 优先精确匹配（含"驿站"两字），其次品牌关键字（"菜鸟"→"菜鸟驿站"兜底）。
     */
    private fun brandStation(s: String): String? = when {
        s.contains("丰巢") -> "丰巢柜"
        s.contains("速递易") -> "速递易柜"
        s.contains("云柜") -> "云柜"
        s.contains("菜鸟驿站") || (s.contains("菜鸟") && s.contains("驿站")) -> "菜鸟驿站"
        s.contains("妈妈驿站") -> "妈妈驿站"
        s.contains("菜鸟") -> "菜鸟驿站"
        else -> null
    }

    /** 取 X(快递|包裹|…) —— 最强的实际承运信号（FC-01 取邮政包裹、FC-02 取D速快递） */
    private val TAKE_COURIER_REGEX = Regex(
        """取\s*([\u4e00-\u9fa5A-Za-z]{2,10}?)\s*(?:的)?(快递|包裹|快件|邮件|速递)"""
    )
    /** 柜机品牌不是实际承运商，快递识别时排除（避免丰巢抢走顺丰：PT-05） */
    private val CABINET_BRANDS = setOf("丰巢", "速递易", "云柜")
    /** 已知快递公司 + 承运后缀（邮政尾数 / 中通快递包裹 / 圆通快递） */
    private val PARCEL_COURIERS = COURIERS.filter { it !in CABINET_BRANDS }
    private val COURIER_KEYWORD_REGEX = Regex(
        """(${PARCEL_COURIERS.joinToString("|")})\s*(?:快递|包裹|快件|邮件|速递|尾数|尾号)"""
    )

    /**
     * 快递公司识别。三条路径优先级：
     *   1. TAKE_COURIER_REGEX（取X快递）— 最强实际承运信号，需 validCarrierName 校验
     *      命中"邮政"→"邮政"（已在 COURIERS）；命中"D速"→"D速快递"（补后缀，不在 COURIERS）
     *   2. COURIER_KEYWORD_REGEX（快递公司+快递/包裹/尾数）— 次强标签
     *   3. 窗口内最近匹配：码前后各 200 字窗口内，按"离码绝对距离"取最近的快递公司。
     *      覆盖 FC-05 这种信息在码后（"邮政尾数"）和 ST-03 这种信息在码前（"圆通快递包裹"）。
     *      同时通过"按离码距离"排序避免 CX-01 的跨码污染。
     */
    private fun extractCourier(s: String, start: Int): String? {
        // 码前后各 200 字窗口：TAKE_COURIER / COURIER_KEYWORD / PARCEL_COURIERS 三类候选
        // 统一按离码绝对距离取最近，避免多码短信里第一个"取X快递"污染所有码（CX-01）。
        val winStart = maxOf(0, start - 200)
        val winEnd = minOf(s.length, start + 200)
        val window = s.substring(winStart, winEnd)
        val absStart = start - winStart

        fun takeCourierName(m: MatchResult): String {
            val name = m.groupValues[1]
            val kw = m.groupValues[2]
            return if (name in COURIERS) name else name + kw
        }

        val takePositions = TAKE_COURIER_REGEX.findAll(window)
            .filter { validCarrierName(it.groupValues[1]) }
            .map { m -> takeCourierName(m) to Math.abs(m.range.first - absStart) }
            .toList()

        val keywordPositions = COURIER_KEYWORD_REGEX.findAll(window).map { m ->
            m.groupValues[1] to Math.abs(m.range.first - absStart)
        }.toList()

        val parcelPositions = PARCEL_COURIERS.flatMap { courier ->
            generateSequence(window.indexOf(courier)) { idx -> window.indexOf(courier, idx + 1) }
                .takeWhile { it >= 0 }
                .map { idx -> courier to Math.abs(idx - absStart) }
        }

        // 合并三个来源，按距离取最近（同距离时 TAKE_COURIER 优先，因为列表在前且 minBy 取先出现者）
        val allCandidates = takePositions + keywordPositions + parcelPositions
        allCandidates.minByOrNull { it.second }?.let { return it.first }

        // 窗口内无实际承运商时再全文兜底 TAKE_COURIER（长文本且码离公司名超过 200 字的场景）
        TAKE_COURIER_REGEX.findAll(s).firstOrNull { validCarrierName(it.groupValues[1]) }?.let {
            return takeCourierName(it)
        }
        // 兜底：正文未点名任何实际承运商，但明确来自柜机品牌（丰巢/速递易/云柜）时，
        // 用柜机品牌作为「快递公司」来源展示。仅在真实承运商完全缺失时启用，
        // 避免「丰巢」抢占「顺丰」等真实快递公司（PT-05）。
        return CABINET_BRANDS.firstOrNull { s.contains(it) }
    }

    /** TAKE_COURIER_REGEX 提取的承运名有效性检查：已知承运商白名单优先，其余排除代词/填充词 */
    private val COURIER_NOISE = setOf("尾号", "取件", "取货", "取件码", "快递", "包裹", "快件", "邮件", "运单")
    private val COURIER_FILLER_PREFIX =
        Regex("""^(一下|下|会儿?|一会儿?|个|一个|这|那|您|你|我|他|她|它|自己|本人|大家|快递员|东西|物品)""")
    private fun validCarrierName(name: String): Boolean {
        if (name in COURIERS) return true
        if (name.length !in 2..8) return false
        if (name.any { it.isDigit() }) return false
        if (name in COURIER_NOISE) return false
        if (name.endsWith("自己") || name.endsWith("一下")) return false
        return !COURIER_FILLER_PREFIX.containsMatchIn(name)
    }

    /**
     * 剥离 S02 正则命中里的前置动词（已到/到/至/往/位于/在）。
     * 只有剥离后残串仍含驿站关键词（STATION_HINTS）才生效，否则保留原文。
     */
    private fun stripLeadingVerb(raw: String): String {
        val m = STRIP_VERB_REGEX.find(raw) ?: return raw
        val after = raw.substring(m.range.last + 1)
        return if (after.isNotEmpty() && STATION_HINTS.any { after.contains(it) }) after else raw
    }

    /**
     * 驿站名称最终清洗：trim 掉边缘标点 + 清理不成对的括号后缀。
     * 成对括号保留门店名后缀（如"驿收发驿站(中联公寓店)"），不成对的（如半截截断"(菜鸟驿站"）则剥掉。
     */
    private fun cleanStation(raw: String): String {
        val v = raw.trim().trim('，', '。', ',', '.', '；', ';', '：', ':', ' ', '】', '』')
        val balanced = (v.endsWith(')') && v.count { it == '(' } == v.count { it == ')' }) ||
            (v.endsWith('）') && v.count { it == '（' } == v.count { it == '）' })
        return if (balanced) v else v.trimEnd('）', ')')
    }

    /** 驿站名称形状检查：长度 2~40、不以"凭"开头、不全是数字/横线、必须含至少一个驿站暗示词 */
    private fun looksLikeStation(value: String): Boolean {
        if (value.length !in 2..40) return false
        if (value.startsWith("凭")) return false
        if (DIGITS_DASH_REGEX.matches(value)) return false
        return STATION_HINTS.any { value.contains(it) }
    }

    /** 取件码最终 trim：清理两端可能残留的标点、括号、分隔横线 */
    private fun normalizeCode(raw: String): String {
        var v = raw.trim().trim('.', ',', '，', '。', '：', ':', '；', ';', '】', '』', '）', ')')
        // 清理末尾可能残留的分隔横线（取件码正则允许字符集中包含横线，可能吞进末尾）
        v = v.trimEnd('-', '–', '—')
        // 清理开头多余横线（罕见，但 PING_REGEX 可能产生）
        v = v.trimStart('-', '–', '—')
        return v
    }
}
