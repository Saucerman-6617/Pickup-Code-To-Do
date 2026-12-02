package com.example.pickup.parse

import com.example.pickup.capture.NotificationText
import java.time.ZoneId

object PickupParser {

    const val UNKNOWN_STATION = "未知驿站"

    /** 驿站强关键词：命中则认为位置信息足够完整 */
    private val STRONG_STATION = listOf(
        "驿站", "菜鸟驿站", "妈妈驿站", "代收点", "自提点", "快递柜", "熊猫柜",
        "号柜", "超市", "便利店", "小卖部", "门卫室", "丰巢", "速递易", "云柜",
        "支局", "邮局", "兔喜",
        // 邮政/EMS 官方表述
        "快递点", "服务点", "服务站", "社区点", "取件点", "邮政点", "邮政局"
    )

    private val STATION_HINTS = STRONG_STATION + listOf(
        "代收", "自提", "柜", "小区", "门", "店", "站", "中心",
        "园", "苑", "城", "广场", "大厦", "便利", "仓", "楼", "货架", "支局", "邮局", "兔喜",
        // 弱驿站暗示（比强关键词更宽，用于 S01/ADDR 兜底校验）
        "点", "铺", "站"
    )

    private val COURIERS = RuleSet.COURIERS

    // —— 取件码候选提取 ——
    /** 显式标签：取件码/取货码/提取码/提货码/自提码/取件号…，允许标签与码之间出现「分别为」及括号包裹。
     *  分隔符同时兼容普通连字符 - (U+002D)、EN DASH – (U+2013)、EM DASH — (U+2014)。 */
    private val CODE_LABEL_REGEX = Regex(
        """(取件码|取货码|取件密码|取件码为|取货密码|取件编号|提取码|自提码|取件号|提货码)\s*(?:分别为)?\s*[：:]?\s*[『【\[(（#]?\s*([A-Za-z0-9][A-Za-z0-9\-\u2013\u2014]{1,19})"""
    )

    /** 凭 X 到/取/领/提 —— 同样兼容三种横线分隔符 */
    private val PING_REGEX = Regex(
        """凭\s*([A-Za-z0-9][A-Za-z0-9\-\u2013\u2014]{1,19})\s*(?:到|至|取|领|提)"""
    )

    /** 括号 / ## 包裹的纯数字码（无标签时也抓，随后与运单互斥） */
    private val BRACKET_CODE_REGEX = Regex("""(?:[『【](\d{4,8})[』】]|##(\d{4,8})##)""")

    /** 编号标签：弱信号短码（2~5 位），需位置线索才接受 */
    private val BIANHAO_REGEX = Regex("""(?:快件编号|包裹编号|编号)\s*[：:]?\s*(\d{2,5})""")

    /** 裸段码：区-架-层-序号 / 区-架-序号，兼容三种横线；排除被前后数字/字母/连字符粘连的截断 */
    private val SEGMENT_REGEX = Regex(
        """(?<![\w\-\u2013\u2014])([A-Za-z]?\d{1,3}[\-\u2013\u2014]\d{1,3}[\-\u2013\u2014]\d{1,3}[\-\u2013\u2014]\d{1,6}|[A-Za-z]?\d{1,3}[\-\u2013\u2014]\d{1,3}[\-\u2013\u2014]\d{1,6})(?![\w\-\u2013\u2014])"""
    )

    // —— 运单 / 尾号 ——
    /** 允许标签与号码之间出现「为/是」，如「运单尾号为14734」 */
    private val TAIL_REGEX = Regex(
        """(?:运单尾号|尾号|尾数|单号后\s*\d+\s*位)\s*(?:为|是)?\s*[：:『』【】\[(（\s]*([A-Za-z0-9]{3,6})"""
    )
    private val TRACKING_FULL_REGEX = Regex(
        """(?:运单号|快递单号|运单|邮件|快递)\s*[：:]?\s*([A-Za-z0-9]{8,13})"""
    )
    /**
     * 承运标签词紧跟 3~5 位短数字，后跟位置/取件动词。
     * 覆盖邮政官方「您的快递8501已暂存」这类裸尾号写法。
     * 位置动词前带可选前缀「已」（已暂存/已存放/已到达），不带前缀的裸动词（暂存/到达）同样匹配。
     * 后面的位置动词用于跟取件码里的纯数字（如取件码1234）区分。
     */
    private val TRACKING_SHORT_REGEX = Regex(
        """(?:快递|包裹|快件|邮件|速递)\s*(\d{3,5})\s*(?=(?:已?(?:暂存|存放|放置|存放在|到达|到|至|在)|取件|取|领|提|凭))"""
    )

    /**
     * 数字前置反向结构：「您的2097包裹已存放」这类。
     * 承运词在数字之后，后面跟位置动词确认上下文。
     */
    private val TRACKING_SHORT_PRE_REGEX = Regex(
        """您\s*的?\s*(\d{3,5})\s*(?:包裹|快件|快递|邮件|速递)\s*(?=(?:已?(?:暂存|存放|放置|存放在|到达|到|至|在)|取件|取|领|提|凭))"""
    )

    // —— 驿站 / 位置 ——
    /**
     * 位置动词：
     *  「到达/到/至/暂存/存放/放置/存放在」，以及「包裹在…」中紧跟在包裹类名词后的「在」；
     * 限定前置词，避免把任意「在」当作位置动词。
     *
     * 覆盖邮政/EMS 官方最常用的「已暂存 XXX」表述，以及丰巢/驿站的「已到达 XXX」。
     */
    private val S01_REGEX = Regex(
        """(?:到达|到|至|暂存|存放|放置|(?<=包裹|快件|物品|快递)在)\s*((?!凭)[^。；;\n]{2,40}?)\s*(?:取件|取|领|提|凭|$)"""
    )
    private val S02_REGEX = Regex(
        """([\u4e00-\u9fa5A-Za-z0-9（）()]{0,24}?(?:驿站|代收点|自提点|快递柜|熊猫柜|号柜|超市|便利店|小卖部|门卫室|支局|邮局|速递易|云柜|兔喜|快递点|服务点|服务站|社区点|取件点|邮政点|邮政局))"""
    )
    private val ADDR_REGEX = Regex("""(?:位于|柜址|地址|位置|门店)[：:\s]*([^，。,；;]{2,30})""")
    private val CABINET_REGEX = Regex("""([A-Za-z]?\d{1,4}\s*号柜)""")
    private val CABINET_AREA_REGEX = Regex("""(\d{1,2}\s*[区架]|[区架]\d{1,2})(?!\d)""")

    // —— 校验 ——
    private val CODE_PATTERN = Regex("""^[A-Za-z0-9][A-Za-z0-9\-\u2013\u2014]{1,19}$""")
    private val PHONE_REGEX = Regex("""^1[3-9]\d{9}$""")
    private val PHONE_DASH_REGEX = Regex("""^(?:400|800)-\d{3}-\d{4}$""")
    private val DATE_CODE_REGEX = Regex("""^\d{4}-\d{1,2}-\d{1,2}$""")
    private val LOCATION_HINT =
        Regex("超市|驿站|代收|菜鸟|丰巢|速递易|云柜|便利店|小卖部|门卫|店|柜|自提|熊猫|代收点")
    private val REMINDER_STRONG = Regex("昨日|已超时|即将超过|已产生滞留|到期")
    private val REMINDER_LIGHT = Regex("重发提醒|若已取请忽略")

    private data class Candidate(
        val code: String,
        val start: Int,
        val labeled: Boolean,
        val base: Float,
        val ruleId: String?,
        val ping: Boolean = false
    )

    // —————————— 公共 API ——————————

    fun parse(
        t: NotificationText,
        userRules: List<UserRule> = emptyList(),
        zone: ZoneId = ZoneId.systemDefault()
    ): ParseResult? = parseAll(t, userRules, zone).firstOrNull()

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

    /** 诈骗 / 仿冒识别：命中则不建待办。公开以便上层告警与单测断言。 */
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

    private fun extractCandidates(
        s: String,
        userRules: List<UserRule>,
        trackingVals: Set<String>
    ): List<Candidate> {
        val out = LinkedHashMap<String, Candidate>()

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
            return when (code.length) {
                in 6..20 -> true
                in 2..5 -> labeled || (hasLocationHint(s) && (ping || labeledByBianhao(s, code)))
                else -> false
            }
        }
        return true
    }

    private fun hasLocationHint(s: String): Boolean = LOCATION_HINT.containsMatchIn(s)

    private fun labeledByBianhao(s: String, code: String): Boolean =
        Regex("""(?:快件编号|包裹编号|编号)\s*[：:]?\s*${Regex.escape(code)}""").containsMatchIn(s)

    // —————————— 运单 / 尾号 ——————————

    private fun extractTracking(s: String): Set<String> {
        val set = LinkedHashSet<String>()
        TAIL_REGEX.findAll(s).forEach { set.add(it.groupValues[1]) }
        TRACKING_FULL_REGEX.findAll(s).forEach { set.add(it.groupValues[1]) }
        TRACKING_SHORT_REGEX.findAll(s).forEach { set.add(it.groupValues[1]) }
        TRACKING_SHORT_PRE_REGEX.findAll(s).forEach { set.add(it.groupValues[1]) }
        return set
    }

    /** 显式标签优先，其次完整运单号，最后兜底裸短尾号（承运词+3~5位+位置/取件动词；含数字前置反向结构） */
    private fun extractTail(s: String): String? =
        TAIL_REGEX.find(s)?.groupValues?.get(1)
            ?: TRACKING_FULL_REGEX.find(s)?.groupValues?.get(1)
            ?: TRACKING_SHORT_REGEX.find(s)?.groupValues?.get(1)
            ?: TRACKING_SHORT_PRE_REGEX.find(s)?.groupValues?.get(1)

    // —————————— 驿站 / 位置 ——————————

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
     *  场景 1 — 括号包裹关键词（最常见的门店名完整描述）：
     *           严店派出所对面(菜鸟驿站旭日东升店) → 完整保留到配对括号结束
     *  场景 2 — 关键词后跟括号补充门店：
     *           驿收发驿站(中联公寓店) → 保留到括号结束
     *  场景 3 — 无括号：
     *           XX路123号菜鸟驿站 → 截到关键词末尾
     *
     * 无关键词时按最近逗号截断。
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
     * 「已到站:圆通取件码…」中的「站」属于「到站」动词短语，不是驿站名。
     * 去掉「站」及紧随的分隔符后再判断，避免把「圆通」等快递公司当成驿站。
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

    private fun richStation(v: String): Boolean = STRONG_STATION.any { v.contains(it) }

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
    private val PARCEL_COURIERS = COURIERS.filter { it !in CABINET_BRANDS }
    /** 已知快递公司 + 承运后缀（邮政尾数 / 中通快递包裹 / 圆通快递） */
    private val COURIER_KEYWORD_REGEX = Regex(
        """(${PARCEL_COURIERS.joinToString("|")})\s*(?:快递|包裹|快件|邮件|速递|尾数|尾号)"""
    )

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

    private val COURIER_NOISE = setOf("尾号", "取件", "取货", "取件码", "快递", "包裹", "快件", "邮件", "运单")
    private fun validCarrierName(name: String): Boolean =
        name.length in 2..8 && name.none { it.isDigit() } && name !in COURIER_NOISE

    private fun stripLeadingVerb(raw: String): String {
        val m = Regex("""^[\u4e00-\u9fa5A-Za-z0-9]{0,10}?(?:已到|到|至|往|去|入|放在|放至|位于|在)""").find(raw)
            ?: return raw
        val after = raw.substring(m.range.last + 1)
        return if (after.isNotEmpty() && STATION_HINTS.any { after.contains(it) }) after else raw
    }

    private fun cleanStation(raw: String): String {
        val v = raw.trim().trim('，', '。', ',', '.', '；', ';', '：', ':', ' ', '】', '』')
        // 保留成对括号的门店名后缀，如「驿收发驿站(中联公寓店)」
        val balanced = (v.endsWith(')') && v.count { it == '(' } == v.count { it == ')' }) ||
            (v.endsWith('）') && v.count { it == '（' } == v.count { it == '）' })
        return if (balanced) v else v.trimEnd('）', ')')
    }

    private fun looksLikeStation(value: String): Boolean {
        if (value.length !in 2..40) return false
        if (value.startsWith("凭")) return false
        if (value.matches(Regex("""[\d\-–\s]+"""))) return false
        return STATION_HINTS.any { value.contains(it) }
    }

    private fun normalizeCode(raw: String): String =
        raw.trim().trim('.', ',', '，', '。', '：', ':', '；', ';', '】', '』', '）', ')')
}
