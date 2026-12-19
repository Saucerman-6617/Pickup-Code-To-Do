package com.example.pickup

import com.example.pickup.capture.NotificationText
import com.example.pickup.data.PickupMergePolicy
import com.example.pickup.data.PickupItem
import com.example.pickup.parse.PickupParser
import com.example.pickup.parse.UserRule
import com.example.pickup.parse.UserRuleCodec
import com.example.pickup.parse.UserRuleCompiler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * 用户自定义规则链路 + 编解码 + 合并策略口径。
 */
class UserRuleParserTest {

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val baseTime: Long =
        LocalDateTime.of(2026, 11, 30, 15, 0).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun userRule_shortNumericCode_withoutLocationHint_isAccepted() {
        // 文本里没有任何驿站/柜/店等位置线索，常规路径会拒绝 4 位短码；用户规则显式命中应放行
        val rule = UserRule(id = "U-自提编号", name = "自提编号", pattern = """编号(\d{4})""", codeGroup = 1)
        val results = PickupParser.parseAll(
            NotificationText("您的物品编号8721请查收", postTime = baseTime),
            listOf(rule), zone = zone
        )
        assertEquals(1, results.size)
        assertEquals("8721", results.first().code)
        assertEquals("U-自提编号", results.first().ruleId)
    }

    @Test
    fun userRule_stationGroup_overridesGlobalStation() {
        val rule = UserRule(
            id = "U-自定义驿站", name = "自定义驿站", pattern = """取件码(\d{6})在(.{2,10})取""",
            codeGroup = 1, stationGroup = 2
        )
        val results = PickupParser.parseAll(
            NotificationText("取件码883726在金陵苑北门取", postTime = baseTime),
            listOf(rule), zone = zone
        )
        assertEquals(1, results.size)
        assertEquals("883726", results.first().code)
        assertEquals("金陵苑北门", results.first().station)
    }

    @Test
    fun userRule_deadlineGroup_isParsed() {
        val rule = UserRule(
            id = "U-带截止", name = "带截止", pattern = """取件码(\d{6})于(明晚8点)前取""",
            codeGroup = 1, deadlineGroup = 2
        )
        val results = PickupParser.parseAll(
            NotificationText("取件码883726于明晚8点前取", postTime = baseTime),
            listOf(rule), zone = zone
        )
        assertEquals(1, results.size)
        assertEquals(
            LocalDateTime.of(2026, 12, 1, 20, 0).atZone(zone).toInstant().toEpochMilli(),
            results.first().deadlineMillis
        )
    }

    @Test
    fun userRule_outOfRangeGroup_isSkippedGracefully() {
        val rule = UserRule(id = "U-越界", name = "越界", pattern = """编号(\d{4})""", codeGroup = 5)
        val results = PickupParser.parseAll(
            NotificationText("您的物品编号8721请查收", postTime = baseTime),
            listOf(rule), zone = zone
        )
        assertTrue(results.isEmpty())
    }

    @Test
    fun compiler_detectsDangerousPatterns_andGroupCount() {
        assertTrue(UserRuleCompiler.isPotentiallyDangerous("(a+)+"))
        assertTrue(UserRuleCompiler.isPotentiallyDangerous("(.*)*"))
        assertFalse(UserRuleCompiler.isPotentiallyDangerous("""取件码\s*(\d{4,8})"""))
        assertEquals(1, UserRuleCompiler.groupCountOf("""取件码(\d{4,8})"""))
        assertEquals(2, UserRuleCompiler.groupCountOf("""(\d+)-(\d+)"""))
        assertNull(UserRuleCompiler.groupCountOf("(unclosed"))
    }

    @Test
    fun codec_roundTripWithSpecialChars() {
        val rules = listOf(
            UserRule(
                id = "U-1",
                name = "带\\反斜杠和\u001F分隔符",
                pattern = """取件码(\d{4,8})""",
                codeGroup = 1,
                stationGroup = null,
                deadlineRegex = """(\d+小时内)""",
                deadlineGroup = null
            ),
            UserRule(
                id = "U-2", name = "第二条", pattern = """(\d{6})""",
                codeGroup = 1, stationGroup = 1, deadlineRegex = null, deadlineGroup = 2
            )
        )
        val raw = UserRuleCodec.encode(rules)
        assertEquals(rules, UserRuleCodec.decode(raw))
    }

    @Test
    fun codec_legacyFourFieldsWithoutIdOrDeadline() {
        val raw = "老规则\u001F编号(\\\\d{4})\u001F1\u001F\u001F\u001F"
        val decoded = UserRuleCodec.decode(raw)
        assertEquals(1, decoded.size)
        assertEquals("老规则", decoded[0].name)
        assertEquals("编号(\\d{4})", decoded[0].pattern)
        assertEquals("U-老规则", decoded[0].id)
        assertNull(decoded[0].deadlineRegex)
        assertNull(decoded[0].deadlineGroup)
    }

    @Test
    fun mergePolicy_statusPriorityAndGenericStation() {
        // 已取/归档优先级高于待取/疑似（合并选主时保留历史状态）
        assertTrue(PickupMergePolicy.statusScore(PickupItem.STATUS_TAKEN) > PickupMergePolicy.statusScore(PickupItem.STATUS_PENDING))
        assertTrue(PickupMergePolicy.statusScore(PickupItem.STATUS_ARCHIVED) > PickupMergePolicy.statusScore(PickupItem.STATUS_PENDING))
        assertTrue(PickupMergePolicy.statusScore(PickupItem.STATUS_PENDING) > PickupMergePolicy.statusScore(PickupItem.STATUS_UNCERTAIN))

        assertTrue(PickupMergePolicy.isGenericStation("驿站"))
        assertTrue(PickupMergePolicy.isGenericStation("代收点"))
        assertFalse(PickupMergePolicy.isGenericStation("望京SOHO菜鸟驿站"))
        assertTrue(PickupMergePolicy.isGenericCourier("丰巢"))
        assertFalse(PickupMergePolicy.isGenericCourier("中通"))
        assertNotNull(PickupMergePolicy.infoScore("中通", "望京SOHO菜鸟驿站", "3号柜", "7876", baseTime))
    }
}
