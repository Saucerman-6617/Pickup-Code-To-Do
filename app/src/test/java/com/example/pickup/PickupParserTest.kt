package com.example.pickup

import com.example.pickup.capture.NotificationText
import com.example.pickup.capture.SourceFilter
import com.example.pickup.capture.isRedacted
import com.example.pickup.data.PickupItem
import com.example.pickup.data.PickupRepository
import com.example.pickup.parse.PickupParser
import com.example.pickup.util.DisplayText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 文档 §11.1 解析用例表 T01–T16 */
class PickupParserTest {

    private fun parse(title: String, body: String = "") =
        PickupParser.parse(NotificationText(title, body))

    @Test
    fun t01_cainiaoClassic() {
        val text = NotificationText("【圆通快递】凭16-4-0831到望京SOHO菜鸟驿站取运单尾号0831包裹")
        assertTrue(SourceFilter.isPickupCandidate(text))
        val result = parse(text.title)
        assertNotNull(result)
        assertEquals("16-4-0831", result!!.code)
        assertEquals("望京SOHO菜鸟驿站", result.station)
        assertEquals("0831", result.trackingTail)
        assertTrue(result.confidence >= 0.8f)
    }

    @Test
    fun t02_fengchaoCabinet() {
        val text = NotificationText("【丰巢】您的取件码 447192，请到A123号柜取件，尾号9021")
        assertTrue(SourceFilter.isPickupCandidate(text))
        val result = parse(text.title)!!
        assertEquals("447192", result.code)
        assertTrue(result.station.contains("A123"))
        assertEquals("9021", result.trackingTail)
        assertTrue(result.confidence >= 0.8f)
    }

    @Test
    fun t03_fullAddress() {
        val text = NotificationText("菜鸟驿站：取件码：883726，碧桂园东轩百货熊猫柜，1区")
        assertTrue(SourceFilter.isPickupCandidate(text))
        val result = parse(text.title)!!
        assertEquals("883726", result.code)
        assertTrue(result.station.contains("东轩百货"))
        assertEquals("1区", result.cabinet)
        assertEquals("菜鸟", result.courier)
    }

    @Test
    fun t04_zhongtongExplicit() {
        val text = NotificationText("【中通】取货码 D-0831 到 XX 小区南门驿站取件")
        assertTrue(SourceFilter.isPickupCandidate(text))
        val result = parse(text.title)!!
        assertEquals("D-0831", result.code)
        assertTrue(result.station.contains("南门"))
        assertEquals("中通", result.courier)
    }

    @Test
    fun t05_unknownStationNeedsConfirm() {
        val text = NotificationText("【顺丰】您有包裹已到，凭 5-2-3011 取件")
        assertTrue(SourceFilter.isPickupCandidate(text))
        val result = parse(text.title)!!
        assertEquals("5-2-3011", result.code)
        assertEquals(PickupParser.UNKNOWN_STATION, result.station)
        assertTrue(result.confidence in 0.6f..0.79f)
    }

    @Test
    fun t06_bankOtpRejected() {
        val text = NotificationText("【银行】您的验证码 883726，请勿转发")
        assertFalse(SourceFilter.isPickupCandidate(text))
        assertNull(parse(text.title))
    }

    @Test
    fun t07_loginOtpRejected() {
        val text = NotificationText("【某App】登录验证码 447192")
        assertFalse(SourceFilter.isPickupCandidate(text))
        assertNull(parse(text.title))
    }

    @Test
    fun t08_signedRejected() {
        val text = NotificationText("您的快递已签收，签收人：本人")
        assertFalse(SourceFilter.isPickupCandidate(text))
        assertNull(parse(text.title))
    }

    @Test
    fun t09_deliveringRejected() {
        val text = NotificationText("【中通】快递正在派送中，请保持电话畅通")
        assertFalse(SourceFilter.isPickupCandidate(text))
        assertNull(parse(text.title))
    }

    @Test
    fun t10_marketingRejected() {
        val text = NotificationText("【电商】双11优惠来袭，满减促销")
        assertFalse(SourceFilter.isPickupCandidate(text))
        assertNull(parse(text.title))
    }

    @Test
    fun t11_sameNotificationDeduped() {
        val at = 1_764_000_000_000L
        val first = PickupRepository.dedupeKey("16-4-0831", "望京SOHO菜鸟驿站", "0831", at)
        val second = PickupRepository.dedupeKey("16-4-0831", "望京SOHO菜鸟驿站", "0831", at)
        val third = PickupRepository.dedupeKey("16-4-0831", "望京SOHO菜鸟驿站", "0831", at)
        assertEquals(first, second)
        assertEquals(first, third)
    }

    @Test
    fun t12_differentTailIsNewItem() {
        val at = 1_764_000_000_000L
        val a = PickupRepository.dedupeKey("16-4-0831", "望京SOHO菜鸟驿站", "0831", at)
        val b = PickupRepository.dedupeKey("16-4-0831", "望京SOHO菜鸟驿站", "0832", at)
        assertNotEquals(a, b)
    }

    @Test
    fun t13_foldedNotificationLines() {
        val text = NotificationText(
            title = "菜鸟驿站",
            body = "取件码：883726\n望京SOHO菜鸟驿站\n请于今日 21:00 前取件"
        )
        assertTrue(SourceFilter.isPickupCandidate(text))
        val result = PickupParser.parse(text)!!
        assertEquals("883726", result.code)
        assertTrue(result.station.contains("望京SOHO"))
    }

    @Test
    fun t14_redactedContentSkipped() {
        val text = NotificationText("Sensitive notification content hidden")
        assertTrue(text.isRedacted())
        assertFalse(SourceFilter.isPickupCandidate(text))
    }

    @Test
    fun t15_duplicateCabinetInMeta() {
        val meta = DisplayText.meta("XX小区4号柜1区", "1区", null, null)
        assertFalse(meta.contains("1区"))
    }

    @Test
    fun t16_twoCodesTakeFirst() {
        val text = NotificationText("取件码 883726，另一件取件码 447192，请到南门驿站取件")
        val result = PickupParser.parse(text)!!
        assertEquals("883726", result.code)
    }

    @Test
    fun t17_yixiaogeBuiltinRule() {
        val text = NotificationText("【驿小哥】您的包裹已到幸福小区南门驿站，凭1-2-3-123456 取件")
        assertTrue(SourceFilter.isPickupCandidate(text))
        val result = PickupParser.parse(text)!!
        assertEquals("1-2-3-123456", result.code)
        assertEquals("幸福小区南门驿站", result.station)
        assertTrue(result.confidence >= 0.8f)
        assertEquals("Y01", com.example.pickup.parse.RuleSet.builtinRules().first().first)
    }

    @Test
    fun t18_pinduoduoFourSegmentCode() {
        val raw = "您的商品已存放至驿加易代收点，请凭取件码（4-5-4-6729）及时取件，今日共1个快递待取。"
        val text = NotificationText(raw)
        assertTrue(SourceFilter.isPickupCandidate(text))
        val result = PickupParser.parse(text)!!
        assertEquals("4-5-4-6729", result.code)
    }

    @Test
    fun t19_fourSegmentCodeWithoutLabel() {
        val text = NotificationText("4-5-4-6729 请及时取件")
        assertTrue(SourceFilter.isPickupCandidate(text))
        assertEquals("4-5-4-6729", PickupParser.parse(text)!!.code)
    }

    @Test
    fun t20_duplicateCodeMergedWhenRicher() {
        val appText = NotificationText("您有1个包裹待取，取件码 4-5-4-6729", postTime = 1_764_000_000_000L)
        val appParsed = PickupParser.parse(appText)!!
        val existing = PickupItem(
            id = 7L,
            code = appParsed.code,
            station = appParsed.station,
            cabinet = appParsed.cabinet,
            trackingTail = appParsed.trackingTail,
            courier = appParsed.courier,
            sourcePkg = "com.xunmeng.pinduoduo",
            receivedAt = appText.postTime,
            status = PickupItem.STATUS_TAKEN,
            confidence = appParsed.confidence,
            dedupeKey = "k",
            rawHash = "h"
        )
        // 同样信息再次到达：不生成、不覆盖
        assertNull(PickupRepository.mergeIfRicher(existing, appParsed, appText))

        // 短信带快递公司，信息更全：覆盖旧记录，保留 id 与状态
        val smsText = NotificationText(
            "【中通】您的包裹已存放至幸福小区驿站，请凭取件码 4-5-4-6729 及时取件",
            postTime = appText.postTime + 60_000L
        )
        val smsParsed = PickupParser.parse(smsText)!!
        assertEquals("中通", smsParsed.courier)
        val merged = PickupRepository.mergeIfRicher(existing, smsParsed, smsText)!!
        assertEquals(7L, merged.id)
        assertEquals(PickupItem.STATUS_TAKEN, merged.status)
        assertEquals("中通", merged.courier)
    }

    @Test
    fun t21_smsThenShoppingAppNotDuplicated() {
        val smsText = NotificationText(
            "【驿小哥】您好，您的圆通快递6729已到枫林西路中联重科智慧产业城公寓楼，可凭4-5-4-6729到店中联公寓店提取。",
            postTime = 1_764_000_000_000L
        )
        val smsParsed = PickupParser.parse(smsText)!!
        assertEquals("4-5-4-6729", smsParsed.code)
        assertEquals("圆通", smsParsed.courier)
        val existing = PickupItem(
            id = 9L,
            code = smsParsed.code,
            station = smsParsed.station,
            cabinet = smsParsed.cabinet,
            trackingTail = smsParsed.trackingTail,
            courier = smsParsed.courier,
            sourcePkg = "com.android.mms",
            receivedAt = smsText.postTime,
            status = PickupItem.STATUS_PENDING,
            confidence = smsParsed.confidence,
            dedupeKey = "k",
            rawHash = "h"
        )
        // 购物 App 通知同码但信息更少：不合并、不生成新记录
        val shopText = NotificationText(
            "您的商品已存放至驿加易代收点，请凭取件码（4-5-4-6729）及时取件，今日共1个快递待取。",
            postTime = smsText.postTime + 60_000L
        )
        val shopParsed = PickupParser.parse(shopText)!!
        assertEquals("4-5-4-6729", shopParsed.code)
        assertNull(PickupRepository.mergeIfRicher(existing, shopParsed, shopText))
    }

    @Test
    fun t22_arrivalVerbNotIncludedInStation() {
        val text = NotificationText("您有包裹已到达苹果产业园区祥和酒楼隔壁中通快递，取件码为3-1-14087")
        val result = PickupParser.parse(text)!!
        assertEquals("3-1-14087", result.code)
        assertEquals("苹果产业园区祥和酒楼隔壁中通快递", result.station)
        assertEquals("中通", result.courier)
    }

    @Test
    fun t23_arrivedAtStationNotIncludedInStation() {
        val text = NotificationText(
            "【菜鸟驿站】您有4件包裹已到站:圆通取件码3-6-159、韵达取件码7-5-954、顺丰取件码7-2-125，中通取件码8-1-256，请今日22:00前领取,逾期退回。"
        )
        val results = PickupParser.parseAll(text)
        assertEquals(setOf("3-6-159", "7-5-954", "7-2-125", "8-1-256"), results.map { it.code }.toSet())
        assertEquals("菜鸟驿站", results.first().station)
    }
}
