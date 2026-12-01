package com.example.pickup.parse

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * 取件截止/收费时间解析：把短信中的相对时间（明晚20点、48小时内、3日内）
 * 或绝对时间折算为基于接收时间的绝对时刻，供待办展示与逾期判断。
 */
object DeadlineParser {

    private val OUT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

    private val ABS_DATETIME =
        Regex("""(\d{4})[-/.年](\d{1,2})[-/.月](\d{1,2})[日号]?\s*(\d{1,2}):(\d{2})""")
    private val ABS_DATE =
        Regex("""(\d{4})[-/.年](\d{1,2})[-/.月](\d{1,2})[日号]?""")
    private val TOMORROW_TIME =
        Regex("""(明晚|明日|明天|次日).{0,8}?(\d{1,2})[点:：](\d{1,2})?""")
    private val TODAY_TIME =
        Regex("""(今日|今天|今晚|当日).{0,8}?(\d{1,2})[点:：](\d{1,2})?""")
    private val CLOCK_TIME = Regex("""(\d{1,2}):(\d{2})""")
    private val DURATION = Regex("""(\d+)\s*(小时|钟头|天|日|分钟)""")
    private val DEADLINE_CUE = Regex("前|到期|截止|逾期|超时|之前|请于|免费保管至")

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
        ABS_DATETIME.find(s)?.let {
            return LocalDateTime.of(
                it.groupValues[1].toInt(), it.groupValues[2].toInt(), it.groupValues[3].toInt(),
                it.groupValues[4].toInt(), it.groupValues[5].toInt()
            )
        }
        ABS_DATE.find(s)?.let {
            return LocalDateTime.of(
                it.groupValues[1].toInt(), it.groupValues[2].toInt(), it.groupValues[3].toInt(),
                23, 59
            )
        }
        TOMORROW_TIME.find(s)?.let {
            val evening = it.groupValues[1].contains("晚")
            var h = it.groupValues[2].toInt()
            val m = it.groupValues.getOrNull(3)?.toIntOrNull() ?: 0
            if (evening && h in 1..11) h += 12          // 明晚8点 → 20:00
            return base.plusDays(1).toLocalDate().atTime(h, m)
        }
        TODAY_TIME.find(s)?.let {
            val evening = it.groupValues[1].contains("晚")
            var h = it.groupValues[2].toInt()
            val m = it.groupValues.getOrNull(3)?.toIntOrNull() ?: 0
            if (evening && h in 1..11) h += 12          // 今晚8点 → 20:00
            return base.toLocalDate().atTime(h, m)
        }
        // strict = true（用户规则 hint）：接受裸时钟，无需任何 cue
        // strict = false（整条短信）：必须有 DEADLINE_CUE 命中的上下文，再接受 CLOCK_TIME（防止误抓 12:34 这种普通时间）
        if (strict) {
            CLOCK_TIME.find(s)?.let {
                return base.toLocalDate().atTime(it.groupValues[1].toInt(), it.groupValues[2].toInt())
            }
        } else if (DEADLINE_CUE.containsMatchIn(s)) {
            CLOCK_TIME.find(s)?.let {
                return base.toLocalDate().atTime(it.groupValues[1].toInt(), it.groupValues[2].toInt())
            }
        }
        // 只取首个时长：避免把「0.5 元/12 小时」这类计费费率误当保管期限；
        // 「已提前1天送达」描述的是派送提前量，不是领取截止，需跳过
        val m = DURATION.findAll(s).firstOrNull { !isEarlyDelivery(s, it.range.first) } ?: return null
        val n = m.groupValues[1].toLong()
        val total = when (m.groupValues[2]) {
            "分钟" -> base.plusMinutes(n)
            "小时", "钟头" -> base.plusHours(n)
            else -> base.plusDays(n)
        }
        return total.toLocalDateTime()
    }

    /** 「提前N天/小时送达」是派送提前量，不是保管期限 */
    private fun isEarlyDelivery(s: String, index: Int): Boolean =
        s.substring(maxOf(0, index - 4), index).contains("提前")
}
