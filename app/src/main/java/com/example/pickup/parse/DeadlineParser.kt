package com.example.pickup.parse

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/** 截止时间级别：HARD=有真实后果的保管截止（超时收费/逾期退回等）；SOFT=门店营业/建议取件时间 */
enum class DeadlineKind { HARD, SOFT }

/** 截止时间解析结果 */
data class DeadlineHit(
    val kind: DeadlineKind,
    /** 归一化后的时间，格式 yyyy-MM-dd HH:mm */
    val text: String,
    val millis: Long,
    /** 仅 HARD 有意义：时间早于接收时间 */
    val overdue: Boolean
)

/**
 * 取件时间解析：把短信中的相对/绝对时间折算为基于接收时间的绝对时刻，并区分：
 * - HARD：明确后果（超时/收费/计费/到期/逾期/退回/清理/保管期等），驱动截止徽章、逾期卡片与小组件红字；
 * - SOFT：门店营业时间、泛泛「请 X 前取」（无任何后果表述），仅作卡片信息条中的中性提示，不参与逾期判定。
 *
 * 典型规则：
 * - 营业时间范围（如 9:00-21:00）整体识别，开门时间不再被误当截止，关门时间作为 SOFT 兜底；
 * - 时间线索可出现在时间之前或之后（支持「21:00 到期」「12月25日截止」）；
 * - 支持 M月d日（无年份跨年推断）、可选分钟、裸「X点」、上午/下午/晚上/凌晨、中文数字、24点/今晚12点；
 * - 裸时钟落在过去超过 12 小时且无明确逾期表述时顺延一天；
 * - 时长（N小时/天）必须邻近截止线索才生效，剔除「N小时内送达」等预计送达表述与费率时长。
 */
object DeadlineParser {

    private val OUT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

    // —————————— 时间格式正则 ——————————
    private val ABS_DATETIME = Regex(
        """(?<!\d)(\d{4})[-/.年](\d{1,2})[-/.月](\d{1,2})[日号]?\s*(?:[，,]?\s*)?(\d{1,2})[点:：](?:(\d{1,2})(?!\d))?"""
    )
    private val ABS_DATE = Regex(
        """(?<!\d)(\d{4})[-/.年](\d{1,2})[-/.月](\d{1,2})[日号]?"""
    )
    private val MONTH_DAY_DATETIME = Regex(
        """(?<!\d)(\d{1,2})月(\d{1,2})[日号]?\s*([^0-9。；;，,\n]{0,5}?)?\s*(\d{1,2})[点:：](?:(\d{1,2})(?!\d))?"""
    )
    private val MONTH_DAY = Regex("""(?<!\d)(\d{1,2})月(\d{1,2})[日号]""")
    private val REL_DAY_NUM = Regex(
        """(明晚|明日|明天|明早|次日|后天|今晚|今日|今天|今早|当日)\s*([^0-9。；;，,\n]{0,6}?)?\s*(\d{1,2})[点时:：](?:(\d{1,2})(?!\d))?"""
    )
    private val REL_DAY_CN = Regex(
        """(明晚|明日|明天|明早|次日|后天|今晚|今日|今天|今早|当日)\s*([^0-9。；;，,\n]{0,6}?)?\s*([零一二两三四五六七八九十]{1,3})[点时](?:([零一二两三四五六七八九十]{1,2})分?)?"""
    )
    private val CLOCK_COLON = Regex("""(?<![\d:])(\d{1,2})[:：](\d{2})(?!\d)""")
    private val POINT_NUM = Regex("""(?<![\d月])(\d{1,2})[点时](?:(\d{1,2})分?)?""")
    private val POINT_CN = Regex("""([零一二两三四五六七八九十]{1,3})[点时](?:([零一二两三四五六七八九十]{1,2})分?)?""")

    /** 营业时间范围（9:00-21:00 / 9点至21点），整体识别，避免把开门时间当截止 */
    private val RANGE_COLON = Regex(
        """(?<!\d)(\d{1,2})[:：](\d{2})\s*(?:[-–—~～]|至|到)\s*(\d{1,2})[:：](\d{2})(?!\d)"""
    )
    private val RANGE_POINT = Regex(
        """(?<!\d)(\d{1,2})[点时](?:(\d{1,2})分?)?\s*(?:[-–—~～]|至|到)\s*(\d{1,2})[点时](?:(\d{1,2})分?)?(?!\d)"""
    )

    // 前面紧邻数字/月/年时不视为时长，避免把「12月30日」中的「30日」拆成 30 天时长
    private val DURATION = Regex("""(?<![\d月年])(\d+)\s*(小时|钟头|天|日|分钟)""")

    // —————————— 线索正则 ——————————
    /** 硬截止线索：出现明确后果/费用字样才算 HARD */
    private val HARD_CUE = Regex(
        """到期|截止|过期|逾期|超时|滞留|退回|退件|清理|销毁|清运|回收|作废|有效期|保管期|免费保管|保管至|保管到|领取至|领取到|最后取件|最终取件|取件截止|超时费|滞留费|逾期费|保管费|收费|计费|扣费|费用"""
    )

    /** 软线索：营业时间/建议尽快/泛泛「请…前」等，无后果表述时只作为 SOFT 提示 */
    private val SOFT_CUE = Regex(
        """请于|请在|请[^。；;\n]{0,25}?前|营业时间|营业至|营业到|结束营业|关门|下班|建议|尽快|尽早|及时|之前|[日号]\s*前|点前|[:：]\d{2}\s*前|(?:小时|钟头|天|日|分钟)内|免费"""
    )

    /** 到达/送达类表述：紧邻时间候选时说明是到达时间，不是截止时间 */
    private val ARRIVAL_HINT = Regex("""到达|送达|已到|入库|寄出|发出|揽收|派送|已签收|签收""")

    /** 明确逾期状态表述：存在时即使裸时钟已过也不顺延 */
    private val EXPLICIT_OVERDUE = Regex("""已逾期|已超时|已过期|已到期|已产生滞留|逾期未取|已于[^。；;]{0,8}超时""")

    /** 费率上下文 */
    private val FEE_BEFORE = Regex("""\d*\.?\d+\s*元\s*[/／每]""")
    private val FEE_AFTER = Regex("""^\s*(计费|收费|费用)""")
    private val FEE_EACH_BEFORE = Regex("""每\s*$""")

    /** 预计送达/发货等时长语境：不是取件时限 */
    private val DELIVERY_CONTEXT = Regex("""预计|送达|到达|发货|揽收|派送|寄出|发出|配送|到货|运输|寄达""")

    private data class Cue(val start: Int, val end: Int, val hard: Boolean)

    /** 时间候选类型：3=绝对日期时间，2=相对日（今日/明日），1=裸时钟/时刻，0=绝对日期(23:59) */
    private data class TimeHit(
        val ldt: LocalDateTime,
        val start: Int,
        val end: Int,
        val kind: Int,
        /** 无日期修饰的裸时钟：允许跨日顺延 */
        val bareDay: Boolean = false
    )

    private data class RangeSpan(val start: Int, val end: Int, val close: LocalDateTime)

    private data class Picked(val ldt: LocalDateTime, val kind: DeadlineKind, val start: Int, val score: Int)

    // —————————— 公共 API ——————————

    /** 解析出 HARD 或 SOFT 中更优先的一个命中；都没有返回 null */
    fun analyze(text: String, postTime: Long, zone: ZoneId): DeadlineHit? {
        val base = Instant.ofEpochMilli(postTime).atZone(zone)
        return compute(text, base, strict = false)
    }

    /**
     * 兼容旧口径：只返回 HARD 截止时间 (归一化文本, 是否已逾期, 毫秒)；
     * 仅解析到 SOFT 时间或没有时间时返回 null。
     */
    fun parse(text: String, postTime: Long, zone: ZoneId): Triple<String, Boolean, Long>? {
        val hit = analyze(text, postTime, zone) ?: return null
        if (hit.kind != DeadlineKind.HARD) return null
        return Triple(hit.text, hit.overdue, hit.millis)
    }

    /** 用户规则 / 上游提示提取的时间子串：显式配置视为 HARD，忽略线索要求 */
    fun parseHint(hint: String, postTime: Long, zone: ZoneId): Triple<String, Boolean, Long>? {
        val base = Instant.ofEpochMilli(postTime).atZone(zone)
        val hit = compute(hint, base, strict = true) ?: return null
        return Triple(hit.text, hit.overdue, hit.millis)
    }

    // —————————— 核心计算 ——————————

    private fun compute(s: String, base: ZonedDateTime, strict: Boolean): DeadlineHit? {
        val ranges = if (strict) emptyList() else extractRanges(s, base)
        val cues = if (strict) emptyList() else collectCues(s)
        val hits = collectTimeHits(s, base, ranges)

        val picked = pickBestTime(s, base, hits, cues, strict)
            ?: pickDuration(s, base, cues, strict)
        if (picked != null) return buildHit(picked, base)

        // 仅识别到营业时间范围：取关门时间作为 SOFT 提示（绝不取开门时间）
        if (!strict && ranges.isNotEmpty()) {
            val close = ranges.first().close
            val epoch = ZonedDateTime.of(close, base.zone).toInstant().toEpochMilli()
            return DeadlineHit(DeadlineKind.SOFT, OUT.format(close), epoch, false)
        }
        return null
    }

    private fun buildHit(picked: Picked, base: ZonedDateTime): DeadlineHit {
        val postTime = base.toInstant().toEpochMilli()
        val epoch = ZonedDateTime.of(picked.ldt, base.zone).toInstant().toEpochMilli()
        val overdue = picked.kind == DeadlineKind.HARD && epoch < postTime
        return DeadlineHit(picked.kind, OUT.format(picked.ldt), epoch, overdue)
    }

    // —————————— 线索收集与距离 ——————————

    private fun collectCues(s: String): List<Cue> = buildList {
        HARD_CUE.findAll(s).forEach { add(Cue(it.range.first, it.range.last + 1, true)) }
        SOFT_CUE.findAll(s).forEach { add(Cue(it.range.first, it.range.last + 1, false)) }
    }

    private fun cueDist(cue: Cue, start: Int, end: Int): Int = when {
        cue.end <= start -> start - cue.end
        cue.start >= end -> cue.start - end
        else -> 0
    }

    private fun nearestDist(cues: List<Cue>, hard: Boolean, start: Int, end: Int): Int? =
        cues.asSequence().filter { it.hard == hard }.map { cueDist(it, start, end) }.minOrNull()

    /**
     * 判定候选时间级别：距离任一线索超过 25 字直接丢弃；否则若存在硬线索（≤40 字，
     * 因 25 字内已保证命中）判 HARD，否则 SOFT。
     */
    private fun kindOf(hardDist: Int?, softDist: Int?): DeadlineKind? {
        val min = listOfNotNull(hardDist, softDist).minOrNull() ?: return null
        if (min > 25) return null
        return if (hardDist != null && hardDist <= 40) DeadlineKind.HARD else DeadlineKind.SOFT
    }

    // —————————— 时间候选收集 ——————————

    private fun collectTimeHits(s: String, base: ZonedDateTime, ranges: List<RangeSpan>): List<TimeHit> {
        val hits = ArrayList<TimeHit>()
        fun blocked(start: Int, end: Int): Boolean = ranges.any { start < it.end && end > it.start }
        fun covered(start: Int, end: Int): Boolean = hits.any { start < it.end && end > it.start }
        fun add(ldt: LocalDateTime?, start: Int, end: Int, kind: Int, bareDay: Boolean = false) {
            if (ldt == null || blocked(start, end) || covered(start, end)) return
            hits += TimeHit(ldt, start, end, kind, bareDay)
        }

        // 1. 绝对日期时间（分钟可选），如 2026-12-05 18:00 / 2026年12月25日18点
        ABS_DATETIME.findAll(s).forEach { m ->
            val ldt = safeLocalDateTime(
                m.groupValues[1].toIntOrNull() ?: return@forEach,
                m.groupValues[2].toIntOrNull() ?: return@forEach,
                m.groupValues[3].toIntOrNull() ?: return@forEach,
                m.groupValues[4].toIntOrNull() ?: return@forEach,
                m.groupValues[5].takeIf { it.isNotEmpty() }?.toIntOrNull() ?: 0
            )
            add(ldt, m.range.first, m.range.last + 1, 3)
        }

        // 2. 无年份月日 + 时间，如 12月25日18点 / 1月3日下午6点（跨年自动推断）
        MONTH_DAY_DATETIME.findAll(s).forEach { m ->
            val mo = m.groupValues[1].toIntOrNull() ?: return@forEach
            val d = m.groupValues[2].toIntOrNull() ?: return@forEach
            val mod = m.groupValues[3].orEmpty()
            val h = m.groupValues[4].toIntOrNull() ?: return@forEach
            val mi = m.groupValues[5].takeIf { it.isNotEmpty() }?.toIntOrNull() ?: 0
            val date = inferMonthDay(base.toLocalDate(), mo, d) ?: return@forEach
            add(resolveDateTime(date, h, mi, mod, null), m.range.first, m.range.last + 1, 3)
        }

        // 3. 相对日 + 时间（阿拉伯数字）
        REL_DAY_NUM.findAll(s).forEach { m ->
            val word = m.groupValues[1]
            val mod = m.groupValues[2].orEmpty()
            val h = m.groupValues[3].toIntOrNull() ?: return@forEach
            val mi = m.groupValues[4].takeIf { it.isNotEmpty() }?.toIntOrNull() ?: 0
            val date = base.toLocalDate().plusDays(dayOffset(word))
            add(resolveDateTime(date, h, mi, mod, word), m.range.first, m.range.last + 1, 2)
        }

        // 4. 相对日 + 时间（中文数字，如 今晚八点）
        REL_DAY_CN.findAll(s).forEach { m ->
            val word = m.groupValues[1]
            val mod = m.groupValues[2].orEmpty()
            val h = cnToInt(m.groupValues[3]) ?: return@forEach
            val mi = m.groupValues[4].takeIf { it.isNotEmpty() }?.let { cnToInt(it) } ?: 0
            val date = base.toLocalDate().plusDays(dayOffset(word))
            add(resolveDateTime(date, h, mi, mod, word), m.range.first, m.range.last + 1, 2)
        }

        // 5. 绝对日期（无时间 → 当日 23:59）
        ABS_DATE.findAll(s).forEach { m ->
            val ldt = safeLocalDateTime(
                m.groupValues[1].toIntOrNull() ?: return@forEach,
                m.groupValues[2].toIntOrNull() ?: return@forEach,
                m.groupValues[3].toIntOrNull() ?: return@forEach,
                23, 59
            )
            add(ldt, m.range.first, m.range.last + 1, 0)
        }

        // 6. 无年份月日（无时间 → 当日 23:59）
        MONTH_DAY.findAll(s).forEach { m ->
            val mo = m.groupValues[1].toIntOrNull() ?: return@forEach
            val d = m.groupValues[2].toIntOrNull() ?: return@forEach
            val date = inferMonthDay(base.toLocalDate(), mo, d) ?: return@forEach
            add(date.atTime(23, 59), m.range.first, m.range.last + 1, 0)
        }

        // 7. 裸时刻 HH:mm
        CLOCK_COLON.findAll(s).forEach { m ->
            val h = m.groupValues[1].toIntOrNull() ?: return@forEach
            val mi = m.groupValues[2].toIntOrNull() ?: return@forEach
            val mod = periodBefore(s, m.range.first)
            val ldt = resolveDateTime(base.toLocalDate(), h, mi, mod, null)
            add(ldt, m.range.first, m.range.last + 1, 1, bareDay = true)
        }

        // 8. 裸「X点」（阿拉伯数字）
        POINT_NUM.findAll(s).forEach { m ->
            val h = m.groupValues[1].toIntOrNull() ?: return@forEach
            val mi = m.groupValues[2].takeIf { it.isNotEmpty() }?.toIntOrNull() ?: 0
            val mod = periodBefore(s, m.range.first)
            val ldt = resolveDateTime(base.toLocalDate(), h, mi, mod, null)
            add(ldt, m.range.first, m.range.last + 1, 1, bareDay = true)
        }

        // 9. 裸「X点」（中文数字），规避「提前一点」「早一点」等程度副词
        POINT_CN.findAll(s).forEach { m ->
            val rawCn = m.groupValues[1]
            val mod = periodBefore(s, m.range.first)
            val prev = if (m.range.first > 0) s[m.range.first - 1] else ' '
            if (rawCn == "一" && mod.isBlank() && prev in "前早晚快慢多少有这那") return@forEach
            val h = cnToInt(rawCn) ?: return@forEach
            val mi = m.groupValues[2].takeIf { it.isNotEmpty() }?.let { cnToInt(it) } ?: 0
            val ldt = resolveDateTime(base.toLocalDate(), h, mi, mod, null)
            add(ldt, m.range.first, m.range.last + 1, 1, bareDay = true)
        }

        return hits
    }

    // —————————— 时间选择 ——————————

    private fun pickBestTime(
        s: String,
        base: ZonedDateTime,
        hits: List<TimeHit>,
        cues: List<Cue>,
        strict: Boolean
    ): Picked? {
        if (hits.isEmpty()) return null
        val post = base.toLocalDateTime()
        val explicitOverdue = EXPLICIT_OVERDUE.containsMatchIn(s)
        val candidates = ArrayList<Picked>()
        for (h in hits) {
            if (!strict) {
                // 到达类词只看同一短句内（标点截断），避免「已到达，请于20:00前取」被前一短语误伤
                val beforeRaw = s.substring(maxOf(0, h.start - 8), h.start)
                val before = beforeRaw.substringAfterLast('，').substringAfterLast(',')
                    .substringAfterLast('。').substringAfterLast('；').substringAfterLast(';')
                    .substringAfterLast('\n')
                val after = s.substring(h.end, minOf(s.length, h.end + 10))
                    .takeWhile { it !in "，,。；;\n" }
                if (ARRIVAL_HINT.containsMatchIn(before) || ARRIVAL_HINT.containsMatchIn(after)) continue
            }
            val hardDist = if (strict) null else nearestDist(cues, true, h.start, h.end)
            val softDist = if (strict) null else nearestDist(cues, false, h.start, h.end)
            val kind: DeadlineKind
            val score: Int
            if (strict) {
                kind = DeadlineKind.HARD
                score = 20 + h.kind * 15
            } else {
                kind = kindOf(hardDist, softDist) ?: continue
                // kindOf 已保证 minDist ≤ 25，这里只区分「≤12 字强邻近」与「13~25 字弱邻近」
                val minDist = minOf(hardDist ?: Int.MAX_VALUE, softDist ?: Int.MAX_VALUE)
                val cueScore = if (minDist <= 12) 40 else 25
                score = cueScore + h.kind * 15 + if (kind == DeadlineKind.HARD) 5 else 0
            }
            var ldt = h.ldt
            // 裸时钟已过且差距超过 12 小时、又无明确逾期表述 → 认为指次日，避免刚收到就“已逾期”
            if (!strict && h.bareDay && !ldt.isAfter(post) &&
                Duration.between(ldt, post).toMinutes() >= 12 * 60 && !explicitOverdue
            ) {
                ldt = ldt.plusDays(1)
            }
            candidates += Picked(ldt, kind, h.start, score)
        }
        return candidates.maxWithOrNull(
            compareBy<Picked>({ it.score }, { if (it.kind == DeadlineKind.HARD) 1 else 0 }, { -it.start })
        )
    }

    private fun pickDuration(
        s: String,
        base: ZonedDateTime,
        cues: List<Cue>,
        strict: Boolean
    ): Picked? {
        val valid = DURATION.findAll(s)
            .filterNot { isEarlyDelivery(s, it.range.first) }
            .filterNot { isFeeRelated(s, it) }
            .filterNot { isDeliveryDuration(s, it) }
            .toList()
        if (valid.isEmpty()) return null
        val candidates = ArrayList<Picked>()
        for (m in valid) {
            val n = m.groupValues[1].toLongOrNull() ?: continue
            val unit = m.groupValues[2]
            val start = m.range.first
            val end = m.range.last + 1
            val hardDist = if (strict) null else nearestDist(cues, true, start, end)
            val softDist = if (strict) null else nearestDist(cues, false, start, end)
            val kind: DeadlineKind
            val score: Int
            if (strict) {
                kind = DeadlineKind.HARD
                score = 20
            } else {
                kind = kindOf(hardDist, softDist) ?: continue
                // kindOf 已保证 minDist ≤ 25，这里只区分「≤12 字强邻近」与「13~25 字弱邻近」
                val minDist = minOf(hardDist ?: Int.MAX_VALUE, softDist ?: Int.MAX_VALUE)
                val cueScore = if (minDist <= 12) 40 else 25
                score = cueScore + if (kind == DeadlineKind.HARD) 5 else 0
            }
            val ldt = safeOffset(base, n, unit)?.toLocalDateTime() ?: continue
            candidates += Picked(ldt, kind, start, score)
        }
        return candidates.maxWithOrNull(
            compareBy<Picked>({ it.score }, { if (it.kind == DeadlineKind.HARD) 1 else 0 }, { -it.start })
        )
    }

    // —————————— 范围 / 时长辅助 ——————————

    private fun extractRanges(s: String, base: ZonedDateTime): List<RangeSpan> {
        val out = ArrayList<RangeSpan>()
        RANGE_COLON.findAll(s).forEach { m ->
            val h1 = m.groupValues[1].toIntOrNull() ?: return@forEach
            val mi1 = m.groupValues[2].toIntOrNull() ?: return@forEach
            val h2 = m.groupValues[3].toIntOrNull() ?: return@forEach
            val mi2 = m.groupValues[4].toIntOrNull() ?: return@forEach
            val close = rangeClose(base, h1, mi1, h2, mi2) ?: return@forEach
            out += RangeSpan(m.range.first, m.range.last + 1, close)
        }
        RANGE_POINT.findAll(s).forEach { m ->
            if (out.any { m.range.first < it.end && m.range.last + 1 > it.start }) return@forEach
            val h1 = m.groupValues[1].toIntOrNull() ?: return@forEach
            val mi1 = m.groupValues[2].takeIf { it.isNotEmpty() }?.toIntOrNull() ?: 0
            val h2 = m.groupValues[3].toIntOrNull() ?: return@forEach
            val mi2 = m.groupValues[4].takeIf { it.isNotEmpty() }?.toIntOrNull() ?: 0
            val close = rangeClose(base, h1, mi1, h2, mi2) ?: return@forEach
            out += RangeSpan(m.range.first, m.range.last + 1, close)
        }
        return out
    }

    private fun rangeClose(base: ZonedDateTime, h1: Int, mi1: Int, h2: Int, mi2: Int): LocalDateTime? {
        if (h1 !in 0..23 || h2 !in 0..23 || mi1 !in 0..59 || mi2 !in 0..59) return null
        val startMin = h1 * 60 + mi1
        val endMin = h2 * 60 + mi2
        if (startMin == endMin) return null
        val date = base.toLocalDate().let { if (endMin < startMin) it.plusDays(1) else it }
        return runCatching { date.atTime(h2, mi2) }.getOrNull()
    }

    private fun isFeeRelated(s: String, match: MatchResult): Boolean {
        val idx = match.range.first
        val end = match.range.last + 1
        val before = s.substring(maxOf(0, idx - 12), idx)
        val after = s.substring(end, minOf(s.length, end + 6))
        return FEE_BEFORE.containsMatchIn(before) ||
            FEE_AFTER.containsMatchIn(after) ||
            FEE_EACH_BEFORE.containsMatchIn(before.takeLast(3))
    }

    /** 「提前 N 天/小时送达」是派送提前量，不是保管期限 */
    private fun isEarlyDelivery(s: String, index: Int): Boolean =
        s.substring(maxOf(0, index - 6), index).contains("提前")

    /** 「预计 N 小时内送达 / N 天内发货」是配送预计，不是取件时限 */
    private fun isDeliveryDuration(s: String, match: MatchResult): Boolean {
        val before = s.substring(maxOf(0, match.range.first - 6), match.range.first)
        val after = s.substring(match.range.last + 1, minOf(s.length, match.range.last + 1 + 8))
        return DELIVERY_CONTEXT.containsMatchIn(before) || DELIVERY_CONTEXT.containsMatchIn(after)
    }

    // —————————— 时间解析辅助 ——————————

    private fun dayOffset(word: String): Long = when (word) {
        "明天", "明日", "明晚", "明早", "次日" -> 1L
        "后天" -> 2L
        else -> 0L
    }

    /** 取时刻前 5 个字内的时段修饰（遇到标点截断） */
    private fun periodBefore(s: String, idx: Int): String {
        val raw = s.substring(maxOf(0, idx - 5), idx)
        val cut = raw.indexOfLast { it in "，,。；;：:\n" }
        return if (cut >= 0) raw.substring(cut + 1) else raw
    }

    /**
     * 把「日期 + 时 + 分 + 时段修饰」组合成合法 LocalDateTime。
     * - 晚上/晚间/夜里 + 12 点 → 次日 00:00；下午 + 12 点 → 当日 12:00
     * - 晚上/下午 + 1..11 点 → +12；凌晨 12 点 → 00:00；上午/早上 12 点 → 00:00
     * - 24 点 → 次日 00:00
     */
    private fun resolveDateTime(
        date: LocalDate,
        hour: Int,
        minute: Int,
        modText: String,
        dateWord: String?
    ): LocalDateTime? {
        if (minute !in 0..59) return null
        var d = date
        var h = hour
        if (h == 24) {
            if (minute != 0) return null
            d = d.plusDays(1)
            h = 0
        } else if (h !in 0..23) {
            return null
        }
        val night = dateWord?.contains("晚") == true || modText.contains("晚") || modText.contains("夜")
        val afternoon = modText.contains("下午") || modText.contains("傍晚")
        val noon = modText.contains("中午")
        val dawn = modText.contains("凌晨")
        val early = modText.contains("上午") || modText.contains("早上") ||
            modText.contains("清晨") || modText.contains("今早") || modText.contains("明早") ||
            dateWord?.contains("早") == true
        when {
            dawn -> if (h == 12) h = 0
            night -> {
                if (h == 12) {
                    d = d.plusDays(1)
                    h = 0
                } else if (h in 1..11) {
                    h += 12
                }
            }
            afternoon -> if (h in 1..11) h += 12
            noon -> if (h in 1..10) h += 12
            early -> if (h == 12) h = 0
        }
        return runCatching { d.atTime(h, minute) }.getOrNull()
    }

    private fun inferMonthDay(today: LocalDate, mo: Int, d: Int): LocalDate? {
        if (mo !in 1..12 || d !in 1..31) return null
        val thisYear = runCatching { LocalDate.of(today.year, mo, d) }.getOrNull() ?: return null
        // 年末收到年初日期（如 12 月收到「1月3日」）→ 顺延到下一年
        return if (thisYear.isBefore(today.minusDays(1)) && (today.monthValue - mo) >= 6) {
            runCatching { LocalDate.of(today.year + 1, mo, d) }.getOrNull()
        } else {
            thisYear
        }
    }

    private fun cnToInt(raw: String): Int? {
        if (raw.isEmpty()) return null
        val map = mapOf(
            '零' to 0, '一' to 1, '二' to 2, '两' to 2, '三' to 3, '四' to 4,
            '五' to 5, '六' to 6, '七' to 7, '八' to 8, '九' to 9
        )
        if (raw == "十") return 10
        val tenIdx = raw.indexOf('十')
        if (tenIdx >= 0) {
            val tens = if (tenIdx == 0) 1 else map[raw[0]] ?: return null
            val ones = if (tenIdx == raw.length - 1) 0 else map[raw[tenIdx + 1]] ?: return null
            return tens * 10 + ones
        }
        if (raw.length == 1) return map[raw[0]]
        return null
    }

    private fun safeLocalDateTime(y: Int, mo: Int, d: Int, h: Int, mi: Int): LocalDateTime? {
        if (mo !in 1..12 || d !in 1..31) return null
        if (h !in 0..23 || mi !in 0..59) return null
        return runCatching { LocalDateTime.of(y, mo, d, h, mi) }.getOrNull()
    }

    private fun safeOffset(base: ZonedDateTime, n: Long, unit: String): ZonedDateTime? {
        if (n !in 1..1_000_000L) return null
        return runCatching {
            when (unit) {
                "分钟" -> base.plusMinutes(n)
                "小时", "钟头" -> base.plusHours(n)
                else -> base.plusDays(n)
            }
        }.getOrNull()
    }
}
