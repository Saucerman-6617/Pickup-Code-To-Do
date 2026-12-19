package com.example.pickup

import com.example.pickup.parse.DeadlineParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * 截止时间解析：时间候选必须与「截止线索」关联，到达/送达时间不得被当作截止时间。
 */
class DeadlineParserTest {

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val baseLdt: LocalDateTime = LocalDateTime.of(2026, 11, 30, 15, 0)
    private val baseTime: Long = baseLdt.atZone(zone).toInstant().toEpochMilli()

    @Test
    fun absoluteDateTime_arrivalBeforeDeadline_picksDeadline() {
        // 到达时间 11-29 10:30 在前，截止时间 12-05 18:00 在后（"请于…前"）
        val text = "【中通】您的快递于2026-11-29 10:30到达望京驿站，请于2026-12-05 18:00前取件"
        val r = DeadlineParser.parse(text, baseTime, zone)
        assertNotNull(r)
        assertEquals("2026-12-05 18:00", r!!.first)
        assertFalse(r.second)
    }

    @Test
    fun todayArrival_withDeadlineClock_picksDeadlineClock() {
        // 今日 10:30 已到达，截止是今日 19:00
        val text = "您的包裹今日10:30已到达望京驿站，请于19:00前取件"
        val r = DeadlineParser.parse(text, baseTime, zone)
        assertNotNull(r)
        assertEquals("2026-11-30 19:00", r!!.first)
        assertFalse(r.second)
    }

    @Test
    fun todayArrival_withTomorrowEveningDeadline_picksTomorrow() {
        val text = "您的快递已于今日10:30到达，请于明晚20点前取件"
        val r = DeadlineParser.parse(text, baseTime, zone)
        assertNotNull(r)
        assertEquals("2026-12-01 20:00", r!!.first)
    }

    @Test
    fun arrivalWithoutCue_isNotDeadline() {
        val text = "【中通快递】您的快递已到达2026-11-29 10:30望京SOHO菜鸟驿站，请凭16-4-0831取件"
        assertNull(DeadlineParser.parse(text, baseTime, zone))
    }

    @Test
    fun earlierDeadlineClock_afterArrivalTime_picksLaterClock() {
        val text = "10:30已到达，请于19:00前取件"
        val r = DeadlineParser.parse(text, baseTime, zone)
        assertNotNull(r)
        assertEquals("2026-11-30 19:00", r!!.first)
    }

    @Test
    fun todayCue_overdueDeadline_isOverdue() {
        val r = DeadlineParser.parse("已于今日10:00超时", baseTime, zone)
        assertNotNull(r)
        assertEquals("2026-11-30 10:00", r!!.first)
        assertTrue(r.second)
    }

    @Test
    fun freeStorageDuration_notSuppressedByFeeDuration() {
        val text = "会员专享:您有1件包裹享7天免费保管,非会员超时按0.5元/12小时计费。"
        val r = DeadlineParser.parse(text, baseTime, zone)
        assertNotNull(r)
        assertEquals("2026-12-07 15:00", r!!.first)
    }

    @Test
    fun durationWithoutCue_stillWorksForReminderText() {
        // 无明确 cue 但存在时长（FC-07 既有行为）：取最大时长
        val r = DeadlineParser.parse("请尽快领取,超24小时将计费", baseTime, zone)
        assertNotNull(r)
        assertEquals("2026-12-01 15:00", r!!.first)
    }

    @Test
    fun earlyDeliveryDuration_isNotDeadline() {
        val r = DeadlineParser.parse("包裹已提前1天送达，请凭取件码3-3-4-7876及时取件", baseTime, zone)
        assertNull(r)
    }

    @Test
    fun hint_absoluteDateTime_parsedWithoutCue() {
        val r = DeadlineParser.parseHint("2026-12-05 18:00", baseTime, zone)
        assertNotNull(r)
        assertEquals("2026-12-05 18:00", r!!.first)
    }

    @Test
    fun hint_earlyDeliveryDuration_returnsNull() {
        assertNull(DeadlineParser.parseHint("提前1天送达", baseTime, zone))
    }

    @Test
    fun hint_tomorrowEvening_parsed() {
        val r = DeadlineParser.parseHint("明晚8点", baseTime, zone)
        assertNotNull(r)
        assertEquals("2026-12-01 20:00", r!!.first)
    }

    @Test
    fun hint_durationHours_parsed() {
        val r = DeadlineParser.parseHint("48小时内", baseTime, zone)
        assertNotNull(r)
        assertEquals("2026-12-02 15:00", r!!.first)
    }
}
