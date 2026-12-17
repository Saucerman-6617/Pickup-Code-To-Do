package com.example.pickup.data

import com.example.pickup.util.TimeText
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * 待取排序权重：已逾期 0，24 小时内截止 1，其余 2
 */
fun deadlineUrgencyRank(item: PickupItem, now: Long = System.currentTimeMillis()): Int {
    val deadline = item.deadline ?: return 2
    return when {
        deadline <= now -> 0
        deadline <= now + 24 * 60 * 60 * 1000L -> 1
        else -> 2
    }
}

/**
 * 待取列表统一排序（主界面与桌面小组件共用）：
 * 已逾期按截止时间升序 → 24 小时内截止优先 → 其余按接收时间倒序。
 */
fun sortPending(items: List<PickupItem>, now: Long = System.currentTimeMillis()): List<PickupItem> =
    items.sortedWith { a, b ->
        val rankA = deadlineUrgencyRank(a, now)
        val rankB = deadlineUrgencyRank(b, now)
        when {
            rankA != rankB -> rankA - rankB
            rankA == 0 -> (a.deadline ?: 0L).compareTo(b.deadline ?: 0L)
            else -> b.receivedAt.compareTo(a.receivedAt)
        }
    }

/** 判断时间戳是否落在本地时间的当天 */
fun isToday(millis: Long, now: Long = System.currentTimeMillis()): Boolean {
    val zone = ZoneId.systemDefault()
    return Instant.ofEpochMilli(millis).atZone(zone).toLocalDate() ==
        Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
}

/**
 * 截止徽章文案（主界面与小组件共用）：
 * 已逾期保留完整日期，当天截止只显示时刻，跨天保留日期。
 */
fun deadlineBadgeText(deadline: Long, now: Long = System.currentTimeMillis()): String {
    val display = TimeText.deadline(deadline, now)?.fullText ?: return ""
    return if (deadline > now && isToday(deadline, now)) "截止 ${TimeText.clock(deadline)}" else display
}
