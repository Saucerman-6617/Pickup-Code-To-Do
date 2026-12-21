package com.example.pickup

import com.example.pickup.data.PickupItem
import com.example.pickup.widget.WidgetRefreshScheduler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * 小组件时间边界调度的纯函数回归：截止变红、临期 24h 窗口、本地零点、边界过滤。
 */
class WidgetRefreshSchedulerTest {

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")

    /** 基准时间 2026-11-30 15:00，下一个本地零点为 2026-12-01 00:00（+9h） */
    private val base: Long = at(2026, 11, 30, 15, 0)
    private val nextMidnight: Long = at(2026, 12, 1, 0, 0)

    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int): Long =
        LocalDateTime.of(y, mo, d, h, mi).atZone(zone).toInstant().toEpochMilli()

    private fun item(
        status: Int = PickupItem.STATUS_PENDING,
        deadline: Long? = null,
        id: Long = 1L
    ): PickupItem = PickupItem(
        id = id,
        code = "8-3-110",
        codeNorm = "83110",
        station = "东门菜鸟驿站",
        sourcePkg = "com.sms",
        receivedAt = base,
        status = status,
        dedupeKey = "key-$id",
        rawHash = "hash-$id",
        deadline = deadline
    )

    @Test
    fun emptyItems_returnsNull() {
        assertNull(WidgetRefreshScheduler.nextBoundary(emptyList(), base, zone))
    }

    @Test
    fun pendingDeadlineBeforeMidnight_schedulesDeadline() {
        val deadline = at(2026, 11, 30, 20, 0)
        assertEquals(deadline, WidgetRefreshScheduler.nextBoundary(listOf(item(deadline = deadline)), base, zone))
    }

    @Test
    fun pendingDeadlineLateToday_deadlineBeforeMidnight() {
        val deadline = at(2026, 11, 30, 23, 0)
        assertEquals(deadline, WidgetRefreshScheduler.nextBoundary(listOf(item(deadline = deadline)), base, zone))
    }

    @Test
    fun pendingDeadline25hLater_schedulesSoonWindowStart() {
        // 截止 12-01 16:00，提前 24h 即 11-30 16:00 进入临期排序，早于零点与截止时刻
        val deadline = at(2026, 12, 1, 16, 0)
        assertEquals(
            at(2026, 11, 30, 16, 0),
            WidgetRefreshScheduler.nextBoundary(listOf(item(deadline = deadline)), base, zone)
        )
    }

    @Test
    fun pendingDeadlineFarFuture_midnightComesFirst() {
        val deadline = at(2026, 12, 3, 12, 0)
        assertEquals(nextMidnight, WidgetRefreshScheduler.nextBoundary(listOf(item(deadline = deadline)), base, zone))
    }

    @Test
    fun overdueAndTakenDeadlinesIgnored_midnightStillScheduled() {
        val items = listOf(
            item(id = 1, deadline = at(2026, 11, 30, 10, 0)),
            item(id = 2, status = PickupItem.STATUS_TAKEN, deadline = at(2026, 11, 30, 20, 0)),
            item(id = 3, status = PickupItem.STATUS_ARCHIVED, deadline = at(2026, 11, 30, 18, 0)),
            item(id = 4)
        )
        assertEquals(nextMidnight, WidgetRefreshScheduler.nextBoundary(items, base, zone))
    }

    @Test
    fun uncertainDeadline_redTextAtDeadline_withoutSoonWindow() {
        // 疑似不参与「即将到期」排序：25h 后截止不应在提前 24h 时触发，只需等零点或截止
        val far = item(status = PickupItem.STATUS_UNCERTAIN, deadline = at(2026, 12, 1, 16, 0))
        assertEquals(nextMidnight, WidgetRefreshScheduler.nextBoundary(listOf(far), base, zone))
        // 当天 18:00 截止则按截止时刻触发
        val near = item(status = PickupItem.STATUS_UNCERTAIN, deadline = at(2026, 11, 30, 18, 0))
        assertEquals(
            at(2026, 11, 30, 18, 0),
            WidgetRefreshScheduler.nextBoundary(listOf(near), base, zone)
        )
    }

    @Test
    fun multipleItems_picksEarliestBoundary() {
        val items = listOf(
            item(id = 1, deadline = at(2026, 11, 30, 22, 0)),
            item(id = 2, deadline = at(2026, 12, 1, 16, 0))
        )
        assertEquals(
            at(2026, 11, 30, 16, 0),
            WidgetRefreshScheduler.nextBoundary(items, base, zone)
        )
    }

    @Test
    fun boundaryAtOrBeforeNow_ignored() {
        // 截止恰好等于 now 已属于逾期，不再作为未来边界
        val exact = item(id = 1, deadline = base)
        assertEquals(nextMidnight, WidgetRefreshScheduler.nextBoundary(listOf(exact), base, zone))
        // 截止恰为 now+24h：提前 24h 边界等于 now 应忽略，随后最早是零点
        val exactly24h = item(id = 2, deadline = base + 24L * 60 * 60 * 1000)
        assertEquals(nextMidnight, WidgetRefreshScheduler.nextBoundary(listOf(exactly24h), base, zone))
    }

    @Test
    fun takenOnly_stillSchedulesMidnightForRelativeText() {
        val taken = item(status = PickupItem.STATUS_TAKEN, deadline = at(2026, 11, 30, 20, 0))
        assertEquals(nextMidnight, WidgetRefreshScheduler.nextBoundary(listOf(taken), base, zone))
    }
}
