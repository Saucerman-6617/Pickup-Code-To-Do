package com.example.pickup.util

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

object TimeText {
    private val clock: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.CHINA)
    private val monthDay: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.CHINA)
    private val monthDayOnly: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd", Locale.CHINA)

    fun relative(at: Long, now: Long = System.currentTimeMillis()): String {
        val zone = ZoneId.systemDefault()
        val target = Instant.ofEpochMilli(at).atZone(zone)
        // 以传入的 now 计算「今天/昨天」，保证与 compact/测试注入的时间口径一致
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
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

    /**
     * 列表卡片时间（短格式，保证右对齐时列宽稳定）：
     * - 今天 → "今天 HH:mm"
     * - 昨天 → "昨天 HH:mm"
     * - 更早 → "MM-dd"（不再带时分）
     */
    fun compact(at: Long, now: Long = System.currentTimeMillis()): String {
        val zone = ZoneId.systemDefault()
        val target = Instant.ofEpochMilli(at).atZone(zone)
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        return when (target.toLocalDate()) {
            today -> "今天 ${clock.format(target)}"
            today.minusDays(1) -> "昨天 ${clock.format(target)}"
            else -> monthDayOnly.format(target)
        }
    }

    /**
     * 取件截止时间展示的结构化结果。
     * - isOverdue = true  → fullText = "已逾期 MM-dd HH:mm"，label = "已逾期"
     * - isOverdue = false → fullText = "截止 MM-dd HH:mm"，label = "截止"
     *
     * UI 层根据 isOverdue 决定是否把 label 片段高亮为红色。
     */
    data class DeadlineDisplay(
        val isOverdue: Boolean,
        val label: String,
        val timeText: String,
        val fullText: String
    )

    /**
     * 软提示时间（门店营业/建议取件时间）展示：
     * 当天只显示时刻，跨天带月日，格式统一为「HH:mm」或「MM-dd HH:mm」。
     * 不参与逾期判定，不作为 null 之外的状态返回。
     */
    fun pickupHintTime(hintMillis: Long?, now: Long = System.currentTimeMillis()): String? {
        if (hintMillis == null) return null
        val zone = ZoneId.systemDefault()
        val target = Instant.ofEpochMilli(hintMillis).atZone(zone)
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val time = clock.format(target)
        return if (target.toLocalDate() == today) time else "${monthDayOnly.format(target)} $time"
    }

    /** 软提示统一文案：「HH:mm 前可取」/「MM-dd HH:mm 前可取」，主界面与小组件共用 */
    fun pickupHint(hintMillis: Long?, now: Long = System.currentTimeMillis()): String? =
        pickupHintTime(hintMillis, now)?.let { "$it 前可取" }

    /**
     * 取件截止时间展示。
     * - null 表示未设截止，返回 null（调用方跳过）
     * - 否则返回结构化 DeadlineDisplay，UI 层按 isOverdue 渲染颜色。
     */
    fun deadline(deadlineMillis: Long?, nowMillis: Long = System.currentTimeMillis()): DeadlineDisplay? {
        if (deadlineMillis == null) return null
        val zone = ZoneId.systemDefault()
        val overdue = deadlineMillis <= nowMillis
        val label = if (overdue) "已逾期" else "截止"
        val time = monthDay.format(Instant.ofEpochMilli(deadlineMillis).atZone(zone))
        return DeadlineDisplay(
            isOverdue = overdue,
            label = label,
            timeText = time,
            fullText = "$label $time"
        )
    }
}
