package com.example.pickup

import com.example.pickup.parse.DeadlineKind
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
 * 时间解析：区分 HARD（超时收费/到期/逾期退回）与 SOFT（门店营业/建议取件），
 * 到达/配送预计时间不得被当作截止时间。
 */
class DeadlineParserTest {

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val baseLdt: LocalDateTime = LocalDateTime.of(2026, 11, 30, 15, 0)
    private val baseTime: Long = baseLdt.atZone(zone).toInstant().toEpochMilli()

    @Test
    fun storeClosing_beforePickup_isSoftNotHard() {
        // 门店 21 点关门：「请21:00前凭取件码来取」没有超时/收费/退回，只能是 SOFT
        val hit = DeadlineParser.analyze("请21:00前凭取件码666来取", baseTime, zone)
        assertNotNull(hit)
        assertEquals(DeadlineKind.SOFT, hit!!.kind)
        assertEquals("2026-11-30 21:00", hit.text)
        assertFalse(hit.overdue)
        assertNull(DeadlineParser.parse("请21:00前凭取件码666来取", baseTime, zone))
    }

    @Test
    fun storeClosing_afterTime_isStillNotOverdue() {
        // 21:30 收到同一短信：SOFT 不应判定已逾期
        val late = LocalDateTime.of(2026, 11, 30, 21, 30).atZone(zone).toInstant().toEpochMilli()
        val hit = DeadlineParser.analyze("请21:00前凭取件码666来取", late, zone)
        assertNotNull(hit)
        assertEquals(DeadlineKind.SOFT, hit!!.kind)
        assertFalse(hit.overdue)
    }

    @Test
    fun absoluteDateTime_arrivalBeforeDeadline_isSoft() {
        val text = "【中通】您的快递于2026-11-29 10:30到达望京驿站，请于2026-12-05 18:00前取件"
        val hit = DeadlineParser.analyze(text, baseTime, zone)
        assertNotNull(hit)
        assertEquals(DeadlineKind.SOFT, hit!!.kind)
        assertEquals("2026-12-05 18:00", hit.text)
        assertFalse(hit.overdue)
    }

    @Test
    fun sameSoftTime_withFeeWording_becomesHard() {
        val text = "请于2026-12-05 18:00前取件，超时收费"
        val r = DeadlineParser.parse(text, baseTime, zone)
        assertNotNull(r)
        assertEquals("2026-12-05 18:00", r!!.first)
        assertFalse(r.second)
    }

    @Test
    fun todayArrival_withStoreClock_isSoft() {
        val text = "您的包裹今日10:30已到达望京驿站，请于19:00前取件"
        val hit = DeadlineParser.analyze(text, baseTime, zone)
        assertNotNull(hit)
        assertEquals(DeadlineKind.SOFT, hit!!.kind)
        assertEquals("2026-11-30 19:00", hit.text)
    }

    @Test
    fun todayArrival_withTomorrowEvening_isSoft() {
        val text = "您的快递已于今日10:30到达，请于明晚20点前取件"
        val hit = DeadlineParser.analyze(text, baseTime, zone)
        assertNotNull(hit)
        assertEquals(DeadlineKind.SOFT, hit!!.kind)
        assertEquals("2026-12-01 20:00", hit.text)
    }

    @Test
    fun arrivalWithoutCue_isNotDeadline() {
        val text = "【中通快递】您的快递已到达2026-11-29 10:30望京SOHO菜鸟驿站，请凭16-4-0831取件"
        assertNull(DeadlineParser.analyze(text, baseTime, zone))
    }

    @Test
    fun todayCue_overdueDeadline_isOverdue() {
        val r = DeadlineParser.parse("已于今日10:00超时", baseTime, zone)
        assertNotNull(r)
        assertEquals("2026-11-30 10:00", r!!.first)
        assertTrue(r.second)
    }

    @Test
    fun freeStorageDuration_isHard() {
        val text = "会员专享:您有1件包裹享7天免费保管,非会员超时按0.5元/12小时计费。"
        val r = DeadlineParser.parse(text, baseTime, zone)
        assertNotNull(r)
        assertEquals("2026-12-07 15:00", r!!.first)
    }

    @Test
    fun feeDurationWithCue_isHard() {
        val r = DeadlineParser.parse("请尽快领取,超24小时将计费", baseTime, zone)
        assertNotNull(r)
        assertEquals("2026-12-01 15:00", r!!.first)
    }

    @Test
    fun earlyDeliveryDuration_isNotDeadline() {
        val r = DeadlineParser.analyze("包裹已提前1天送达，请凭取件码3-3-4-7876及时取件", baseTime, zone)
        assertNull(r)
    }

    @Test
    fun deliveryEstimateDuration_isNotDeadline() {
        assertNull(DeadlineParser.analyze("预计2小时内送达", baseTime, zone))
        assertNull(DeadlineParser.analyze("预计3天内发货", baseTime, zone))
    }

    @Test
    fun durationWithInnerCueNoFee_isSoft() {
        val hit = DeadlineParser.analyze("24小时内取件", baseTime, zone)
        assertNotNull(hit)
        assertEquals(DeadlineKind.SOFT, hit!!.kind)
        assertEquals("2026-12-01 15:00", hit.text)
        assertNull(DeadlineParser.parse("24小时内取件", baseTime, zone))
    }

    @Test
    fun businessHourRange_usesClosingTime_notOpening() {
        // 10:00 收到：若把开门 9:00 当截止会立刻逾期；正确应为 SOFT 关门 21:00
        val ten = LocalDateTime.of(2026, 11, 30, 10, 0).atZone(zone).toInstant().toEpochMilli()
        val hit = DeadlineParser.analyze("请在营业时间（9:00-21:00）内取件", ten, zone)
        assertNotNull(hit)
        assertEquals(DeadlineKind.SOFT, hit!!.kind)
        assertEquals("2026-11-30 21:00", hit.text)
        assertFalse(hit.overdue)
    }

    @Test
    fun businessHourRange_withExplicitBefore_picksClosingTime() {
        val text = "营业时间 9:00-21:00，请于21:00前取件"
        val hit = DeadlineParser.analyze(text, baseTime, zone)
        assertNotNull(hit)
        assertEquals(DeadlineKind.SOFT, hit!!.kind)
        assertEquals("2026-11-30 21:00", hit.text)
    }

    @Test
    fun pointHourWithoutDateWord_isParsed() {
        val hit = DeadlineParser.analyze("请于20点前取件", baseTime, zone)
        assertNotNull(hit)
        assertEquals(DeadlineKind.SOFT, hit!!.kind)
        assertEquals("2026-11-30 20:00", hit.text)
    }

    @Test
    fun tonightTwelve_isNextDayMidnight() {
        val hit = DeadlineParser.analyze("今晚12点前取件", baseTime, zone)
        assertNotNull(hit)
        assertEquals("2026-12-01 00:00", hit!!.text)
    }

    @Test
    fun hour24_isNextDayMidnight() {
        val hit = DeadlineParser.analyze("请于24点前取件", baseTime, zone)
        assertNotNull(hit)
        assertEquals("2026-12-01 00:00", hit!!.text)
    }

    @Test
    fun chineseNumeralHour_isParsed() {
        val hit = DeadlineParser.analyze("请于今晚八点前取件", baseTime, zone)
        assertNotNull(hit)
        assertEquals(DeadlineKind.SOFT, hit!!.kind)
        assertEquals("2026-11-30 20:00", hit.text)
    }

    @Test
    fun monthDayWithoutYear_rollsToNextYear() {
        val hit = DeadlineParser.analyze("请于1月3日18点前取件", baseTime, zone)
        assertNotNull(hit)
        assertEquals("2027-01-03 18:00", hit!!.text)
    }

    @Test
    fun monthDayWithoutYear_sameYearFuture() {
        val hit = DeadlineParser.analyze("请于12月25日18点前取件", baseTime, zone)
        assertNotNull(hit)
        assertEquals("2026-12-25 18:00", hit!!.text)
    }

    @Test
    fun absDateWithHour_noMinute_notDegradedToEndOfDay() {
        val hit = DeadlineParser.analyze("2026年12月25日18点前到期", baseTime, zone)
        assertNotNull(hit)
        assertEquals(DeadlineKind.HARD, hit!!.kind)
        assertEquals("2026-12-25 18:00", hit.text)
    }

    @Test
    fun suffixCueDate_isHard() {
        val hit = DeadlineParser.analyze("12月25日23:59截止", baseTime, zone)
        assertNotNull(hit)
        assertEquals(DeadlineKind.HARD, hit!!.kind)
        assertEquals("2026-12-25 23:59", hit.text)
    }

    @Test
    fun suffixCueClock_isHard() {
        val hit = DeadlineParser.analyze("21:00到期", baseTime, zone)
        assertNotNull(hit)
        assertEquals(DeadlineKind.HARD, hit!!.kind)
        assertEquals("2026-11-30 21:00", hit.text)
    }

    @Test
    fun bareClockJustAfterMidnight_rollsToNextDay() {
        val late = LocalDateTime.of(2026, 11, 30, 23, 50).atZone(zone).toInstant().toEpochMilli()
        val hit = DeadlineParser.analyze("00:30到期", late, zone)
        assertNotNull(hit)
        assertEquals(DeadlineKind.HARD, hit!!.kind)
        assertEquals("2026-12-01 00:30", hit.text)
        assertFalse(hit.overdue)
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

    @Test
    fun jinZaoTwelve_isSameDayMidnight() {
        // BUG-09：今早/明早捕获在 dateWord 里，12 点应按早时段归零
        val hit = DeadlineParser.analyze("请于今早12点前取件，取件码 8-3-110。", baseTime, zone)
        assertNotNull(hit)
        assertEquals(DeadlineKind.SOFT, hit!!.kind)
        assertEquals("2026-11-30 00:00", hit.text)
    }

    @Test
    fun mingZaoTwelve_isNextDayMidnight() {
        val hit = DeadlineParser.analyze("请于明早12点前取件", baseTime, zone)
        assertNotNull(hit)
        assertEquals("2026-12-01 00:00", hit!!.text)
    }

    @Test
    fun monthDay_notParsedAsDuration() {
        // BUG-10：合法日期「12月30日」中的「30日」不得被时长正则拆成 30 天（否则截止会变成次年 1-29）
        val hit = DeadlineParser.analyze("取件码 8-3-110，请于12月30日前取件。", baseTime, zone)
        assertNotNull(hit)
        assertEquals("2026-12-30 23:59", hit!!.text)
    }

    @Test
    fun invalidDateInSms_doesNotCrashOrOffsetThirtyDays() {
        // 防御：短信模板误写无效日期（2 月最多 29 天）时安全忽略，既不崩溃也不折算成 30 天时长
        val hit = DeadlineParser.analyze("取件码 8-3-110，请于2月30日前取件。", baseTime, zone)
        assertNull(hit)
    }
}
