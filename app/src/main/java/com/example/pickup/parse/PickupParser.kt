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
        """(取件码|取货码|取件密码|取件码为|取货密码|取件编号|提取码|自提码|取件号|提货码)\s*(?:分别为)?\s*[：:]?\s*[『【\[(（#]?\s*([A-Za-z0-9][A-Za-z0-9\-–—]{1,19})"""
    )

    /**
     * 「凭…取」结构。
     * 后置助词覆盖：到 / 至 / 来取 / 来领 / 来提（来字可选，兼容"来取"与裸"取"）。
     *
     * 命中示例：`请凭4-5-4-4131来取`、`凭7890到菜鸟驿站领`
     */
    private val PING_REGEX = Regex(
        """凭\s*([A-Za-z0-9][A-Za-z0-9\-–—]{1,19})\s*(?:到|至|来?取|来?领|来?提)"""
    )

    /** 括号 / ## 包裹的纯数字码（无标签时也抓，随后与运单互斥）。命中示例：【1234】、##5678## */
    private val BRACKET_CODE_REGEX = Regex("""(?:[『【](\d{4,8})[』】]|##(\d{4,8})##)""")

    /** 编号标签：弱信号短码（2~5 位），需位置线索才接受。命中示例：`快件编号：0831` */
    private val BIANHAO_REGEX = Regex("""(?:快件编号|包裹编号|编号)\s*[：:]?\s*(\d{2,5})""")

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
        """(?:运单尾号|尾号|尾数|单号后\s*\d+\s*位)\s*(?:为|是)?\s*[：:『』【】\[(（\s]*([A-Za-z0-9]{3,6})"""
    )

    /** 完整运单号（8~13 位字母数字混合）。命中示例：`运单号 SF1234567890` */
    private val TRACKING_FULL_REGEX = Regex(
        """(?:运单号|快递单号|运单|邮件|快递)\s*[：:]?\s*([A-Za-z0-9]{8,13})"""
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
    private val DATE_CODE_REGEX = Regex("""^\d{4}-\d{1,2}-\d{1,2}$""")     // 日期串 — 不是取件码

    /** 取件码位置线索（超市/驿站/代收/丰巢/店/柜…），用于短码（2~5 位）歧义消除 */
    private val LOCATION_HINT =
        Regex("超市|驿站|代收|菜鸟|丰巢|速递易|云柜|便利店|小卖部|门卫|店|柜|自提|熊猫|代收点")

    /** 强催取/超时提醒 — 取件码可信度降级为中置信（0.74 封顶） */
    private val REMINDER_STRONG = Regex("昨日|已超时|即将超过|已产生滞留|到期")
    /** 弱提醒标记（只记录 isReminder，不降级置信度） */
    private val REMINDER_LIGHT = Regex("重发提醒|若已取请忽略")

    // —————————— 内部数据结构 ——————————

    /** 候选取件码及其来源信息，用于最终打分排序 */
    private data class Candidate(
        val code: String,
        val start: Int,        // 文本中的起始位置，用于排序
        val labeled: Boolean,  // 是否由显式标签（取件码/提货码/…）命中
        val base: Float,       // 该来源路径的基础置信度（0.62 ~ 0.90）
        val ruleId: String?,   // 命中的规则 ID（内置规则 R02/R03/R04/R05/B01 或自定义 rule.id）
        val ping: Boolean = false  // 是否由 PING_REGEX（凭…取）命中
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
        val s = normalize(t.merged)
        if (s.isBlank()) return emptyList()
        // 双保险：验证码 / 支付类文本不解析
        if (s.contains("验证码") || s.contains("动态密码") || s.contains("支付")) return emptyList()
        if (fraudReason(s) != null) return emptyList()

        val trackingVals = extractTracking(s)
        val candidates = extractCandidates(s, userRules, trackingVals)
        if (candidates.isEmpty()) return emptyList()

        // 通知标题常是模板摘要（如「你的包裹已放至自提柜/代收点」），正文才是详情。
        // 明细字段优先从正文提取，避免标题模板语参与驿站/截止时间识别；
        // 正文缺失或提不出结果时再回退到合并文本。
        val bodyText = normalize(t.body)
        val hasBody = bodyText.isNotBlank()
        val detail = if (hasBody) bodyText else s

        // 截止时间：先尝试用户规则 hint，失败再用正文兜底，最后回退合并文本
        val ruleDeadline = extractDeadlineFromRules(s, userRules)
        val deadline = ruleDeadline?.let { DeadlineParser.parseHint(it, t.postTime, zone) }
            ?: DeadlineParser.parse(detail, t.postTime, zone)
            ?: if (hasBody) DeadlineParser.parse(s, t.postTime, zone) else null

        val stationFromText = findStation(detail) ?: if (hasBody) findStation(s) else null
        val station: String = stationFromText ?: UNKNOWN_STATION
        val tail = extractTail(detail) ?: if (hasBody) extractTail(s) else null
        val cabinet = listOf(CABINET_REGEX, CABINET_AREA_REGEX)
            .firstNotNullOfOrNull { it.find(detail)?.groupValues?.getOrNull(1)?.trim() }
            ?.takeIf { it != station }
        val strongReminder = REMINDER_STRONG.containsMatchIn(s)
        val reminder = strongReminder || REMINDER_LIGHT.containsMatchIn(s)

        return candidates.map { c ->
            val courier = extractCourier(s, c.start)
            var score = c.base
            if (station != UNKNOWN_STATION) score += 0.05f
            if (tail != null) score += 0.05f
            if (courier != null) score += 0.05f
            if (c.code.length in 6..20) score += 0.05f
            score = when {
                c.code.all { it == '0' } -> 0.65f                       // 全零码：中置信
                c.code.matches(Regex("^20\\d{6}$")) -> 0.7f             // 日期型 8 位：中置信
                c.code in trackingVals -> minOf(score, 0.7f)            // 码与运单同号：中置信
                else -> score
            }
            if (strongReminder) score = minOf(score, 0.74f)              // 催取/超时：中置信
            if (station == UNKNOWN_STATION) score = minOf(score, 0.79f)
            ParseResult(
                code = c.code,
                station = station,
                cabinet = cabinet?.takeIf { it != c.code },
                trackingTail = tail,
                courier = courier,
                confidence = score.coerceIn(0f, 1f),
                ruleId = c.ruleId,
                deadline = deadline?.first,
                deadlineMillis = deadline?.third,
                overdue = deadline?.second == true,
                isReminder = reminder
            )
        }
    }

    /**
     * 诈骗 / 仿冒识别：命中则整条短信不建待办。
     * 公开以便上层告警与单测断言。
     * 当前覆盖两种场景：仿冒丰巢签名、诱导回拨（缴费+取消+致电+掩码号）。
     */
    fun fraudReason(raw: String): String? {
        val s = normalize(raw)
        // 仿冒签名：「丰巣」（巣 U+5DFC 非 巢 U+5DE2）
        if (s.contains("丰巣")) return "仿冒丰巢签名"
        // 诱导回拨：缴费/自动缴费 + 取消 + 致电/拨打 + 电话/掩码号
        if (s.contains("缴费") && s.contains("取消") &&
            (s.contains("致电") || s.contains("拨打")) &&
            Regex("1[3-9][\\dx]{5,}|\\d{3,4}x{2,}", RegexOption.IGNORE_CASE).containsMatchIn(s)
        ) return "诱导回拨"
        return null
    }

    // —————————— 归一化 ——————————

    /**
     * 文本归一化：HTML 换行 → 空格；全角 ASCII (U+FF01~FF5E) → 半角；
     * 全角空格 U+3000 → 半角；连续换行 → 单空格；连续空格折叠 + trim。
     */
    private fun normalize(raw: String): String {
        var s = raw.replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), " ")
        s = s.map { c ->
            when (c.code) {
                in 0xFF01..0xFF5E -> (c.code - 0xFEE0).toChar()  // 全角 ASCII → 半角
                0x3000 -> ' '
                else -> c
            }
        }.joinToString("")
        return s.replace(Regex("[\\r\\n]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    // —————————— 候选取码 ——————————

    /** 从用户自定义规则中提取截止时间 hint；找不到返回 null，由 DeadlineParser 对整条短信兜底 */
    private fun extractDeadlineFromRules(s: String, userRules: List<UserRule>): String? {
        for (rule in userRules) {
            // 1. 独立 deadlineRegex 优先
            rule.deadlineRegexOrNull()?.find(s)?.groupValues?.getOrNull(1)
                ?.takeIf { it.isNotBlank() }?.let { return it.trim() }
            // 2. 主 pattern 里的 deadlineGroup
            rule.deadlineGroup?.let { g ->
                val regex = rule.compileOrNull() ?: return@let null
                regex.find(s)?.groupValues?.getOrNull(g)
                    ?.takeIf { it.isNotBlank() }?.let { return it.trim() }
            }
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
            if (!isValidCode(c.code, c.labeled, c.ping, trackingVals, s)) return
            if (c.code in out) return
            out[c.code] = c
        }

        // 用户自定义规则优先
        for (rule in userRules) {
            val regex = rule.compileOrNull() ?: continue
            val m = regex.find(s) ?: continue
            val code = normalizeCode(m.groupValues.getOrNull(rule.codeGroup).orEmpty())
            add(Candidate(code, m.range.first, labeled = true, base = 0.9f, ruleId = rule.id))
        }

        CODE_LABEL_REGEX.findAll(s).forEach {
            add(Candidate(it.groupValues[2], it.range.first, labeled = true, base = 0.85f, ruleId = "R02"))
        }
        PING_REGEX.findAll(s).forEach {
            add(Candidate(it.groupValues[1], it.range.first, labeled = true, base = 0.85f, ruleId = "R04", ping = true))
        }
        BRACKET_CODE_REGEX.findAll(s).forEach {
            val code = it.groupValues.getOrNull(1)?.takeIf { v -> v.isNotEmpty() } ?: it.groupValues[2]
            add(Candidate(code, it.range.first, labeled = false, base = 0.8f, ruleId = "R03"))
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
        trackingVals: Set<String>,
        s: String
    ): Boolean {
        if (code.length < 2) return false
        if (!code.any { it.isDigit() }) return false          // 纯字母码无效（CX-12）
        if (PHONE_REGEX.matches(code)) return false           // 疑似手机号（BC-03）
        if (PHONE_DASH_REGEX.matches(code)) return false      // 400/800 客服电话（CX-02）
        if (DATE_CODE_REGEX.matches(code)) return false       // 日期串不作为码
        if (!CODE_PATTERN.matches(code)) return false
        if (code in trackingVals && !labeled) return false    // 裸命中运单号则排除
        if (code.all { it.isDigit() }) {
            // 短码（2~5 位）需强上下文，否则视为截断/噪声（BC-02）：
            //  - 显式标签命中（labeled=true，如"取件码57962"）：**无条件接受**
            //  - 凭…取（PING_REGEX）或 显式编号标签 + 位置线索：接受
            //  - 裸数字（无标签）且有位置线索：也接受（菜鸟驿站常在正文只裸写"请凭1234取"）
            val hint = hasLocationHint(s)
            val bi = labeledByBianhao(s, code)
            return when (code.length) {
                in 6..20 -> true
                in 2..5 -> labeled || (hint && (ping || bi))
                else -> false
            }
        }
        return true
    }

    /** 检查文本是否含位置线索词（用于短码歧义消除） */
    private fun hasLocationHint(s: String): Boolean = LOCATION_HINT.containsMatchIn(s)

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
        val hit = STRONG_STATION.mapNotNull { kw ->
            val i = raw.lastIndexOf(kw); if (i >= 0) i + kw.length to kw else null
        }.maxByOrNull { it.first }
        if (hit == null) return raw.substringBefore('，').substringBefore(',')
        val end = hit.first

        // —— 场景 1：关键词被括号包裹 ——
        // 例：严店派出所对面(菜鸟驿站旭日东升店) → 向前找最近的起始括号
        val openIdx = listOf(
            raw.lastIndexOf('(', end),
            raw.lastIndexOf('（', end)
        ).filter { it >= 0 && (end - it) <= 25 }  // 起始括号到关键词起点不超过 25 字符
         .minOrNull()                               // 选最早（最靠前）的那个
        if (openIdx != null) {
            val openChar = raw[openIdx]
            val closeChar = if (openChar == '(') ')' else '）'
            val closeIdx = raw.indexOf(closeChar, end)
            if (closeIdx in openIdx..(openIdx + 40)) {
                // 完整保留括号配对内容；括号前的方位词（严店派出所对面）也一并保留，
                // 因为它提供了定位信息，cleanStation 会做最终的括号均衡检查
                return raw.substring(0, closeIdx + 1)
            }
        }

        // —— 场景 2：关键词后跟括号补充门店（原逻辑）——
        if (end < raw.length && (raw[end] == '(' || raw[end] == '（')) {
            val close = if (raw[end] == '(') ')' else '）'
            val j = raw.indexOf(close, end)
            if (j in (end + 1)..(end + 16)) return raw.substring(0, j + 1)
        }

        // —— 场景 3：无括号 ——
        return raw.substring(0, end)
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
     *   2. COURIER_KEYWORD_REGEX（快递公司+快递/包裹/尾数）— 次强
     *   3. 窗口内最近匹配：取件码起始位置前 8 字符范围内，取离码最近（lastIndexOf 最大）的快递公司；
     *      多条时优先 PARCEL_COURIERS；都没有则全局扫描一次
     */
    private fun extractCourier(s: String, start: Int): String? {
        TAKE_COURIER_REGEX.findAll(s).firstOrNull { validCarrierName(it.groupValues[1]) }?.let {
            val name = it.groupValues[1]
            val kw = it.groupValues[2]
            return if (name in COURIERS) name else name + kw   // 邮政→邮政；D速→D速快递
        }
        COURIER_KEYWORD_REGEX.find(s)?.let { return it.groupValues[1] }
        val before = s.substring(0, minOf(s.length, start + 8))
        // 窗口内可能含多家快递，取离码最近（最后出现）的那家（CX-01 圆通/韵达）
        val near = PARCEL_COURIERS.filter { before.contains(it) }.maxByOrNull { before.lastIndexOf(it) }
        return near ?: PARCEL_COURIERS.firstOrNull { s.contains(it) }
    }

    /** TAKE_COURIER_REGEX 提取的承运名有效性检查：长度 2~8、无数字、非噪声词 */
    private val COURIER_NOISE = setOf("尾号", "取件", "取货", "取件码", "快递", "包裹", "快件", "邮件", "运单")
    private fun validCarrierName(name: String): Boolean =
        name.length in 2..8 && name.none { it.isDigit() } && name !in COURIER_NOISE

    /**
     * 剥离 S02 正则命中里的前置动词（已到/到/至/往/位于/在）。
     * 只有剥离后残串仍含驿站关键词（STATION_HINTS）才生效，否则保留原文。
     */
    private fun stripLeadingVerb(raw: String): String {
        val m = Regex("""^[\u4e00-\u9fa5A-Za-z0-9]{0,10}?(?:已到|到|至|往|去|入|放在|放至|位于|在)""").find(raw)
            ?: return raw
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
        if (value.matches(Regex("""[\d\-–\s]+"""))) return false
        return STATION_HINTS.any { value.contains(it) }
    }

    /** 取件码最终 trim：清理两端可能残留的标点和括号 */
    private fun normalizeCode(raw: String): String =
        raw.trim().trim('.', ',', '，', '。', '：', ':', '；', ';', '】', '』', '）', ')')
}
