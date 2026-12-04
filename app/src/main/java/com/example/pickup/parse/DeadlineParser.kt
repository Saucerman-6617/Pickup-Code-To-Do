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
        // 1. 先匹配绝对时间戳（含具体的时分）—— 必须有明确的截止线索，避免把"已到达 2026-11-29 10:30"这类到达时间当成截止
        if (DEADLINE_CUE.containsMatchIn(s)) {
            ABS_DATETIME.find(s)?.let { m ->
                safeLocalDateTime(
                    m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt(),
                    m.groupValues[4].toInt(), m.groupValues[5].toInt()
                )?.let { return it }
            }
        }
        // 2. 相对时间优先（明日/明晚/今日/今晚）
        TOMORROW_TIME.find(s)?.let { m ->
            val evening = m.groupValues[1].contains("晚")
            var h = m.groupValues[2].toIntOrNull() ?: return@let null
            val mi = m.groupValues.getOrNull(3)?.toIntOrNull() ?: 0
            if (evening && h in 1..11) h += 12
            if (h !in 0..23 || mi !in 0..59) return@let null
            return runCatching {
                base.plusDays(1).toLocalDate().atTime(h, mi)
            }.getOrNull()
        }
        TODAY_TIME.find(s)?.let { m ->
            val evening = m.groupValues[1].contains("晚")
            var h = m.groupValues[2].toIntOrNull() ?: return@let null
            val mi = m.groupValues.getOrNull(3)?.toIntOrNull() ?: 0
            if (evening && h in 1..11) h += 12
            if (h !in 0..23 || mi !in 0..59) return@let null
            return runCatching {
                base.toLocalDate().atTime(h, mi)
            }.getOrNull()
        }
        // 3. 绝对日期（无时分）—— 需要明确的截止线索，取当日 23:59
        if (DEADLINE_CUE.containsMatchIn(s)) {
            ABS_DATE.find(s)?.let { m ->
                safeLocalDateTime(
                    m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt(),
                    23, 59
                )?.let { return it }
            }
        }
        // 4. strict = true（用户规则 hint）：接受裸时钟，无需任何 cue
        //    strict = false（整条短信）：必须有 DEADLINE_CUE 命中的上下文，再接受 CLOCK_TIME
        //    这样可防止误抓"今日10:30已到达"（无 cue 的 TODAY_TIME 不再自动命中）
        if (strict) {
            CLOCK_TIME.find(s)?.let { m ->
                val h = m.groupValues[1].toIntOrNull() ?: return@let null
                val mi = m.groupValues[2].toIntOrNull() ?: return@let null
                if (h !in 0..23 || mi !in 0..59) return@let null
                return runCatching { base.toLocalDate().atTime(h, mi) }.getOrNull()
            }
        } else if (DEADLINE_CUE.containsMatchIn(s)) {
            CLOCK_TIME.find(s)?.let { m ->
                val h = m.groupValues[1].toIntOrNull() ?: return@let null
                val mi = m.groupValues[2].toIntOrNull() ?: return@let null
                if (h !in 0..23 || mi !in 0..59) return@let null
                return runCatching { base.toLocalDate().atTime(h, mi) }.getOrNull()
            }
        }
        // 5. 时长：遍历所有 DURATION，跳过「提前N天/小时送达」和费率（含 "0.5元/12小时"），
        //    取离截止线索最近（或无 cue 时取最大的）作为截止
        // FEE_MARKER：只匹配货币上下文的"元"（跟数字连用或紧跟 /、每），
        // 避免把"单元楼""元件"里的"元"误判成费率（FC-10: 1栋2单元大堂）
        val FEE_MARKER = Regex("""\d*\.?\d+元|元[/／每]|¥|￥""")
        val allDurations = DURATION.findAll(s).toList()
        val isFeeRelated = { match: MatchResult ->
            val idx = match.range.first
            val end = match.range.last + 1
            // before：时长前 15 字；after：时长后 15 字（紧接 match 之后，不是 idx+20 之后！）
            val before = s.substring(maxOf(0, idx - 15), idx)
            val after = s.substring(end, minOf(s.length, end + 15))
            val feeBefore = FEE_MARKER.containsMatchIn(before)
            val feeAfter = FEE_MARKER.containsMatchIn(after)
            feeBefore || feeAfter
        }
        val validDurations = allDurations
            .filterNot { isEarlyDelivery(s, it.range.first) }
            .filterNot { isFeeRelated(it) }

        // 如果有多个合法时长：优先取离 DEADLINE_CUE 最近的；无 cue 时取最大的
        val chosen = if (validDurations.isNotEmpty()) {
            val cuePositions = DEADLINE_CUE.findAll(s).map { it.range.first }.toList()
            if (cuePositions.isNotEmpty()) {
                validDurations.minByOrNull { dur ->
                    cuePositions.minOfOrNull { cuePos -> Math.abs(dur.range.first - cuePos) } ?: Int.MAX_VALUE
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

        // 6. 无任何明确截止线索：最后回退，只有 strict=true 时（用户规则 hint）才尝试取第一个时长
        if (strict) {
            allDurations.firstOrNull()?.let { m ->
                val n = m.groupValues[1].toLongOrNull() ?: return null
                val zone = m.groupValues[2]
                return safeOffset(base, n, zone)?.toLocalDateTime()
            }
        }
        return null
    }

    /** 「提前N天/小时送达」是派送提前量，不是保管期限 */
    private fun isEarlyDelivery(s: String, index: Int): Boolean =
        s.substring(maxOf(0, index - 6), index).contains("提前")
}
