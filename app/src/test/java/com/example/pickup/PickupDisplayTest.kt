package com.example.pickup

import com.example.pickup.data.PickupItem
import com.example.pickup.data.groupByReceivedDate
import com.example.pickup.data.orderPendingFlat
import com.example.pickup.data.pendingSections
import com.example.pickup.util.DisplayText
import com.example.pickup.util.TimeText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * 主页与桌面小组件共用的排序/分节口径 + 文案占位 + 相对时间口径。
 */
class PickupDisplayTest {

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int): Long =
        LocalDateTime.of(y, mo, d, h, mi).atZone(zone).toInstant().toEpochMilli()

    private fun item(
        id: Long,
        code: String,
        receivedAt: Long,
        deadline: Long? = null,
        status: Int = PickupItem.STATUS_PENDING
    ) = PickupItem(
        id = id,
        code = code,
        station = "望京SOHO菜鸟驿站",
        sourcePkg = "test",
        receivedAt = receivedAt,
        status = status,
        confidence = 1f,
        dedupeKey = "k$id",
        rawHash = "h$id",
        deadline = deadline
    )

    @Test
    fun pendingSections_overdueFirst_thenGroupedByDate() {
        val now = at(2026, 11, 30, 12, 0)
        val overdueNew = item(1, "A1", receivedAt = at(2026, 11, 30, 11, 0), deadline = at(2026, 11, 30, 11, 30))
        val overdueOld = item(2, "A2", receivedAt = at(2026, 11, 30, 10, 0), deadline = at(2026, 11, 30, 9, 0))
        val today = item(3, "B1", receivedAt = at(2026, 11, 30, 9, 0))
        val yesterday = item(4, "C1", receivedAt = at(2026, 11, 29, 9, 0))
        val earlier = item(5, "D1", receivedAt = at(2026, 11, 20, 9, 0))

        val sections = pendingSections(listOf(today, yesterday, earlier, overdueNew, overdueOld), now)
        assertEquals(listOf("已逾期", "今天", "昨天", "更早"), sections.map { it.title })
        // 逾期节按截止时间升序
        assertEquals(listOf(2L, 1L), sections[0].items.map { it.id })
        // 拍平顺序 = 小组件使用顺序
        assertEquals(
            listOf(2L, 1L, 3L, 4L, 5L),
            orderPendingFlat(listOf(today, yesterday, earlier, overdueNew, overdueOld), now).map { it.id }
        )
    }

    @Test
    fun pendingSections_withinToday_24hDeadlineComesFirst() {
        val now = at(2026, 11, 30, 12, 0)
        val noDeadlineNew = item(1, "A1", receivedAt = at(2026, 11, 30, 11, 0))
        val dueSoon = item(2, "A2", receivedAt = at(2026, 11, 30, 8, 0), deadline = at(2026, 11, 30, 20, 0))
        val sections = pendingSections(listOf(noDeadlineNew, dueSoon), now)
        // 24 小时内截止独立成「即将到期」分节，排在日期分组之前
        assertEquals(listOf("即将到期", "今天"), sections.map { it.title })
        assertEquals(listOf(2L), sections[0].items.map { it.id })
        assertEquals(listOf(1L), sections[1].items.map { it.id })
        assertEquals(listOf(2L, 1L), orderPendingFlat(listOf(noDeadlineNew, dueSoon), now).map { it.id })
    }

    @Test
    fun pendingSections_dueSoonFromYesterday_precedesTodayNoDeadline() {
        // BUG-13 反例：昨天收到、今天 18:00 截止的包裹应排在今天收到但无截止的包裹之前
        val now = at(2026, 11, 30, 12, 0)
        val yesterdayDueSoon = item(1, "Y1", receivedAt = at(2026, 11, 29, 9, 0), deadline = at(2026, 11, 30, 18, 0))
        val todayNoDeadline = item(2, "T1", receivedAt = at(2026, 11, 30, 11, 0))
        val tomorrowDueSoon = item(3, "T2", receivedAt = at(2026, 11, 30, 10, 0), deadline = at(2026, 12, 1, 10, 0))
        val sections = pendingSections(listOf(todayNoDeadline, yesterdayDueSoon, tomorrowDueSoon), now)
        assertEquals(listOf("即将到期", "今天"), sections.map { it.title })
        assertEquals(listOf(1L, 3L), sections[0].items.map { it.id }) // 临期节按 deadline 升序
        assertEquals(listOf(2L), sections[1].items.map { it.id })
    }

    @Test
    fun groupByReceivedDate_emptyAndSingleGroup() {
        assertTrue(groupByReceivedDate(emptyList(), at(2026, 11, 30, 12, 0)).isEmpty())
        val now = at(2026, 11, 30, 12, 0)
        val sections = groupByReceivedDate(listOf(item(1, "A", at(2026, 11, 30, 8, 0))), now)
        assertEquals(listOf("今天"), sections.map { it.title })
    }

    @Test
    fun displayMeta_unknownCourierPlaceholderIsFirst() {
        val meta = DisplayText.meta("望京SOHO菜鸟驿站", "3号柜", "7876", null)
        assertEquals("未知快递公司 · 3号柜 · 尾号 7876", meta)
        val meta2 = DisplayText.meta("望京SOHO菜鸟驿站", null, null, "中通")
        assertEquals("中通", meta2)
    }

    @Test
    fun relative_usesProvidedNowForTodayYesterday() {
        val now = at(2026, 11, 30, 12, 0)
        val todayAt = at(2026, 11, 30, 9, 30)
        val yesterdayAt = at(2026, 11, 29, 9, 30)
        assertTrue(TimeText.relative(todayAt, now).startsWith("今天"))
        assertTrue(TimeText.relative(yesterdayAt, now).startsWith("昨天"))
        // 固定 now（12-02）时，同一个时间戳应被判定为"更早"而非"今天"
        val futureNow = at(2026, 12, 2, 12, 0)
        assertFalse(TimeText.relative(todayAt, futureNow).startsWith("今天"))
    }
}
