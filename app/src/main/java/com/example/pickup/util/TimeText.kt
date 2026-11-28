package com.example.pickup.util

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

object TimeText {
    private val clock: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.CHINA)
    private val monthDay: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.CHINA)

    fun relative(at: Long, now: Long = System.currentTimeMillis()): String {
        val zone = ZoneId.systemDefault()
        val target = Instant.ofEpochMilli(at).atZone(zone)
        val today = LocalDate.now(zone)
        val diff = now - at
        return when {
            diff in 0 until 60_000L -> "刚刚"
            diff in 60_000L until 3_600_000L -> "${diff / 60_000}分钟前"
            target.toLocalDate() == today -> "今天 ${clock.format(target)}"
            target.toLocalDate() == today.minusDays(1) -> "昨天 ${clock.format(target)}"
            else -> monthDay.format(target)
        }
    }

    fun clock(at: Long): String =
        clock.format(Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()))
}
