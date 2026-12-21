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

/** 列表分组（主页与小组件共用排序口径） */
data class PickupSection(val title: String, val items: List<PickupItem>)

/**
 * 按接收日期分组：今天 / 昨天 / 更早。
 * 输入需已排好序，分组内保持原顺序；单分组也返回（是否显示标题由 UI 决定）。
 */
fun groupByReceivedDate(
    items: List<PickupItem>,
    now: Long = System.currentTimeMillis()
): List<PickupSection> {
    if (items.isEmpty()) return emptyList()
    val zone = ZoneId.systemDefault()
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val yesterday = today.minusDays(1)
    val todayItems = ArrayList<PickupItem>()
    val yesterdayItems = ArrayList<PickupItem>()
    val earlierItems = ArrayList<PickupItem>()
    for (item in items) {
        val date = Instant.ofEpochMilli(item.receivedAt).atZone(zone).toLocalDate()
        when {
            date == today -> todayItems += item
            date == yesterday -> yesterdayItems += item
            else -> earlierItems += item
        }
    }
    return buildList {
        if (todayItems.isNotEmpty()) add(PickupSection("今天", todayItems))
        if (yesterdayItems.isNotEmpty()) add(PickupSection("昨天", yesterdayItems))
        if (earlierItems.isNotEmpty()) add(PickupSection("更早", earlierItems))
    }
}

/**
 * 待取列表统一分节（主界面直接渲染分节标题，桌面小组件拍平使用同一结果）：
 * 已逾期（按截止时间升序）→ 即将到期（24 小时内截止，按截止时间升序）→
 * 其余按 sortPending 排序后再按接收日期分组。
 */
fun pendingSections(
    items: List<PickupItem>,
    now: Long = System.currentTimeMillis()
): List<PickupSection> {
    val soonLimit = now + 24 * 60 * 60 * 1000L
    val overdue = ArrayList<PickupItem>()
    val dueSoon = ArrayList<PickupItem>()
    val rest = ArrayList<PickupItem>()
    for (item in items) {
        val deadline = item.deadline
        when {
            deadline == null -> rest += item
            deadline <= now -> overdue += item
            deadline <= soonLimit -> dueSoon += item
            else -> rest += item
        }
    }
    val result = ArrayList<PickupSection>()
    if (overdue.isNotEmpty()) {
        result += PickupSection("已逾期", overdue.sortedBy { it.deadline ?: Long.MAX_VALUE })
    }
    if (dueSoon.isNotEmpty()) {
        result += PickupSection("即将到期", dueSoon.sortedBy { it.deadline ?: Long.MAX_VALUE })
    }
    result += groupByReceivedDate(sortPending(rest, now), now)
    return result
}

/** 待取列表拍平顺序（桌面小组件使用，保证与主界面分节展开后的顺序完全一致） */
fun orderPendingFlat(
    items: List<PickupItem>,
    now: Long = System.currentTimeMillis()
): List<PickupItem> = pendingSections(items, now).flatMap { it.items }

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
