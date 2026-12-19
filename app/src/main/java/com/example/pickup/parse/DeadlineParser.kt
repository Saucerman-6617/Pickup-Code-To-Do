package com.example.pickup.parse

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * 取件截止/收费时间解析：把短信中的相对时间（明晚20点、48小时内、3日内）
 * 或绝对时间折算为基于接收时间的绝对时刻，供待办展示与逾期判断。
 *
 * 所有 parseXxx 函数均包在 try/catch 里，避免非法日期/时间（25:00、2月30日）、
 * 溢出或 NumberFormatException 向上冒泡导致整条通知被丢弃。
 *
 * 时间选取原则：把所有时间候选（绝对日期时间/相对日/时钟/日期）与「截止线索」
 * 关联打分——优先取紧邻截止线索之后的时间，并剔除到达/送达/入库类时间，
 * 避免把「10:30已到达，请于19:00前取件」中的到达时间误当截止时间。
 */
object DeadlineParser {

    private val OUT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

    private val ABS_DATETIME =
        Regex("""(\d{4})[-/.年](\d{1,2})[-/.月](\d{1,2})[日号]?\s*(\d{1,2})[点:：](\d{1,2})""")
    private val ABS_DATE =
        Regex("""(\d{4})[-/.年](\d{1,2})[-/.月](\d{1,2})[日号]?""")
    private val TOMORROW_TIME =
        Regex("""(明晚|明日|明天|次日).{0,8}?(\d{1,2})[点:：](\d{1,2})?""")
    private val TODAY_TIME =
        Regex("""(今日|今天|今晚|当日).{0,8}?(\d{1,2})[点:：](\d{1,2})?""")
    private val CLOCK_TIME = Regex("""(\d{1,2}):(\d{2})""")
    private val DURATION = Regex("""(\d+)\s*(小时|钟头|天|日|分钟)""")
    // 截止线索：扩展覆盖"免费保管 X 天""24 小时内""X 日内"等口语；
    // 同时过滤过宽的单字「前」（会误命中「前往」「前门」），改为短语匹配
    private val DEADLINE_CUE = Regex(
        """到期|截止|逾期|超时|请于|请在|请.{0,25}?前|免费保管|保管至|领取至|最后取件|最终取件|日内|天内|小时内|分钟内|几天内|明日|明晚|次日|今日|今晚|当天|到期前"""
    )
    // 到达/送达类表述：紧邻这些词的时间是到达时间，不是截止时间
    private val ARRIVAL_HINT = Regex("""到达|送达|已到|入库|寄出|发出|揽收|派送""")
    // 费率上下文：紧邻时长的货币金额+斜杠（"0.5元/12小时"）或后接"计费/收费"，
    // 避免把同句中其它位置的"元"（如"1栋2单元大堂"）误判成费率而把免费保管时长过滤掉
    private val FEE_BEFORE = Regex("""\d*\.?\d+\s*元\s*[/／每]""")
    private val FEE_AFTER = Regex("""^\s*(计费|收费|费用)""")

    /** 时间候选类型：3=绝对日期时间，2=相对日（今日/明日），1=裸时钟，0=绝对日期(23:59) */
    private data class TimeHit(
        val ldt: LocalDateTime,
        val start: Int,
        val end: Int,
        val kind: Int
    )

    // —— 构造合法 LocalDateTime 的安全辅助 ——

    private fun safeLocalDateTime(y: Int, mo: Int, d: Int, h: Int, mi: Int): LocalDateTime? {
        if (mo !in 1..12 || d !in 1..31) return null
        if (h !in 0..23 || mi !in 0..59) return null
        return runCatching { LocalDateTime.of(y, mo, d, h, mi) }.getOrNull()
    }

    private fun safeOffset(base: ZonedDateTime, n: Long, unit: String): ZonedDateTime? {
        if (n !in 1..1_000_000L) return null  // 防止溢出与荒谬值
        return runCatching {
            when (unit) {
                "分钟" -> base.plusMinutes(n)
                "小时", "钟头" -> base.plusHours(n)
                else -> base.plusDays(n)
            }
        }.getOrNull()
    }

    /** 返回 (归一化文本 yyyy-MM-dd HH:mm, 是否逾期, 毫秒)；解析不到返回 null */
    fun parse(text: String, postTime: Long, zone: ZoneId): Triple<String, Boolean, Long>? {
        val base = Instant.ofEpochMilli(postTime).atZone(zone)
        val ldt = compute(text, base, strict = false) ?: return null
        val epoch = ZonedDateTime.of(ldt, zone).toInstant().toEpochMilli()
        return Triple(OUT.format(ldt), epoch < postTime, epoch)
    }

    /** 由用户规则或上游提示提取的截止时间子串优先解析；比整条短信更精准 */
    fun parseHint(hint: String, postTime: Long, zone: ZoneId): Triple<String, Boolean, Long>? {
        val base = Instant.ofEpochMilli(postTime).atZone(zone)
        val ldt = compute(hint, base, strict = true) ?: return null
        val epoch = ZonedDateTime.of(ldt, zone).toInstant().toEpochMilli()
        return Triple(OUT.format(ldt), epoch < postTime, epoch)
    }

    private fun compute(s: String, base: ZonedDateTime, strict: Boolean): LocalDateTime? {
        val cuePositions = DEADLINE_CUE.findAll(s).map { it.range.first }.toList()
        val hits = collectTimeHits(s, base)

        // 1~4. 统一对时间候选按「截止线索距离 + 类型 + 到达词惩罚」打分选最优
        pickBestTime(s, hits, cuePositions, strict)?.let { return it }

        // 5. 时长：遍历所有 DURATION，跳过「提前N天/小时送达」和费率（含 "0.5元/12小时"），
        //    取离截止线索最近（或无 cue 时取最大的）作为截止
        val allDurations = DURATION.findAll(s).toList()
        val isFeeRelated = { match: MatchResult ->
            val idx = match.range.first
            val end = match.range.last + 1
            val before = s.substring(maxOf(0, idx - 12), idx)
            val after = s.substring(end, minOf(s.length, end + 6))
            FEE_BEFORE.containsMatchIn(before) || FEE_AFTER.containsMatchIn(after)
        }
        val validDurations = allDurations
            .filterNot { isEarlyDelivery(s, it.range.first) }
            .filterNot { isFeeRelated(it) }

        val chosen = if (validDurations.isNotEmpty()) {
            if (cuePositions.isNotEmpty()) {
                validDurations.minByOrNull { dur ->
                    cuePositions.minOfOrNull { cuePos -> Math.abs(dur.range.first - cuePos) }
                        ?: Int.MAX_VALUE
                }
            } else {
                validDurations.maxByOrNull { it.groupValues[1].toLongOrNull() ?: 0L }
            }
        } else null

        chosen?.let { m ->
            val n = m.groupValues[1].toLongOrNull() ?: return null
            val zone = m.groupValues[2]
            return safeOffset(base, n, zone)?.toLocalDateTime()
        }

        // 6. strict=true（用户规则 hint）且无其它候选：回退取第一个合法时长
        if (strict) {
            validDurations.firstOrNull()?.let { m ->
                val n = m.groupValues[1].toLongOrNull() ?: return null
                val zone = m.groupValues[2]
                return safeOffset(base, n, zone)?.toLocalDateTime()
            }
        }
        return null
    }

    /** 收集文本中全部时间候选（不提前返回，交由打分统一裁决） */
    private fun collectTimeHits(s: String, base: ZonedDateTime): List<TimeHit> {
        val hits = ArrayList<TimeHit>()
        ABS_DATETIME.findAll(s).forEach { m ->
            safeLocalDateTime(
                m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt(),
                m.groupValues[4].toInt(), m.groupValues[5].toInt()
            )?.let { hits += TimeHit(it, m.range.first, m.range.last + 1, 3) }
        }
        ABS_DATE.findAll(s).forEach { m ->
            safeLocalDateTime(
                m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt(), 23, 59
            )?.let { hits += TimeHit(it, m.range.first, m.range.last + 1, 0) }
        }
        TOMORROW_TIME.findAll(s).forEach { m ->
            val ldt = relativeTime(m, base.plusDays(1).toLocalDate())
            if (ldt != null) hits += TimeHit(ldt, m.range.first, m.range.last + 1, 2)
        }
        TODAY_TIME.findAll(s).forEach { m ->
            val ldt = relativeTime(m, base.toLocalDate())
            if (ldt != null) hits += TimeHit(ldt, m.range.first, m.range.last + 1, 2)
        }
        CLOCK_TIME.findAll(s).forEach { m ->
            val h = m.groupValues[1].toIntOrNull() ?: return@forEach
            val mi = m.groupValues[2].toIntOrNull() ?: return@forEach
            if (h !in 0..23 || mi !in 0..59) return@forEach
            runCatching { base.toLocalDate().atTime(h, mi) }.getOrNull()
                ?.let { hits += TimeHit(it, m.range.first, m.range.last + 1, 1) }
        }
        return hits
    }

    private fun relativeTime(m: MatchResult, date: java.time.LocalDate): LocalDateTime? {
        val evening = m.groupValues[1].contains("晚")
        var h = m.groupValues[2].toIntOrNull() ?: return null
        val mi = m.groupValues.getOrNull(3)?.toIntOrNull() ?: 0
        if (evening && h in 1..11) h += 12
        if (h !in 0..23 || mi !in 0..59) return null
        return runCatching { date.atTime(h, mi) }.getOrNull()
    }

    /**
     * 给每个时间候选打分：
     * - 前后 8~10 字出现到达/送达/入库类词 → 直接判为到达时间（-100）
     * - 非 strict 必须存在位于候选之前的截止线索
     * - 候选紧邻线索（≤12 字）最高分；其次按类型（绝对时间 > 相对日 > 时钟 > 日期）
     */
    private fun pickBestTime(
        s: String,
        hits: List<TimeHit>,
        cues: List<Int>,
        strict: Boolean
    ): LocalDateTime? {
        if (hits.isEmpty()) return null
        if (!strict && cues.isEmpty()) return null
        val scored = hits.mapNotNull { h ->
            val cueBefore = cues.filter { it <= h.start }.maxOrNull()
            // 到达词仅在「截止线索之后、候选之前」或紧邻候选之后时才算到达时间：
            // 例 "…已经到达,请于20:00前取件" 中的「到达」在「请于」之前，不影响 20:00 作为截止时间
            val beforeStart = maxOf(0, h.start - 8, cueBefore ?: 0)
            val beforeArrival = s.substring(beforeStart, h.start).let { ARRIVAL_HINT.containsMatchIn(it) }
            val afterArrival = ARRIVAL_HINT.containsMatchIn(s.substring(h.end, minOf(s.length, h.end + 10)))
            val nearArrival = beforeArrival || afterArrival
            val score: Int? = when {
                nearArrival -> -100
                cueBefore != null -> {
                    val dist = h.start - cueBefore
                    val cueScore = when {
                        dist <= 12 -> 40
                        dist <= 25 -> 25
                        dist <= 45 -> 10
                        else -> -10
                    }
                    cueScore + h.kind * 15
                }
                strict -> h.kind * 15
                else -> null
            }
            score?.let { h to it }
        }
        return scored
            .filter { it.second > -60 }
            .maxWithOrNull(compareBy({ it.second }, { it.first.kind }, { -it.first.start }))
            ?.first?.ldt
    }

    /** 「提前N天/小时送达」是派送提前量，不是保管期限 */
    private fun isEarlyDelivery(s: String, index: Int): Boolean =
        s.substring(maxOf(0, index - 6), index).contains("提前")
}
