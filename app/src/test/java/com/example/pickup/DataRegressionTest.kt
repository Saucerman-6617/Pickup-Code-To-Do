package com.example.pickup

import com.example.pickup.capture.tailTrimMessagingBody
import com.example.pickup.data.CodeNorm
import com.example.pickup.data.PickupItem
import com.example.pickup.data.PickupRepository
import com.example.pickup.data.TombstoneStore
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
 * 纯函数回归：同码归一化、去重键、删除墓碑、合并字段不变量、长会话截尾、用户规则危险模式。
 */
class DataRegressionTest {

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int): Long =
        LocalDateTime.of(y, mo, d, h, mi).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun codeNorm_ignoresDashesAndSpaces_caseInsensitive() {
        assertEquals("83110", CodeNorm.key(" 8-3-110 "))
        assertEquals(CodeNorm.key("1–2—3456"), CodeNorm.key("12-3456"))
        assertEquals("ab12", CodeNorm.key("AB-12"))
    }

    @Test
    fun dedupeKey_sameCodeWithDifferentDashes_matches() {
        val t = at(2026, 11, 30, 15, 0)
        assertEquals(
            PickupRepository.dedupeKey("8-3-110", "东门菜鸟驿站", null, t, zone),
            PickupRepository.dedupeKey("83110", "东门菜鸟驿站", null, t, zone)
        )
    }

    @Test
    fun tombstone_pruneExpiresAndCaps() {
        val now = 10_000_000_000L
        val fresh = TombstoneStore.Entry(now - 1_000, "20261130", "h1")
        val expired = TombstoneStore.Entry(now - 25L * 60 * 60 * 1000, "20261130", "h2")
        assertEquals(listOf("h1"), TombstoneStore.prune(listOf(fresh, expired), now).map { it.rawHash })
        // 上限 100，保留最近创建的
        val many = (1..120).map { TombstoneStore.Entry(now - it, "20261130", "h$it") }
        val pruned = TombstoneStore.prune(many, now)
        assertEquals(100, pruned.size)
        assertEquals("h1", pruned.first().rawHash)
    }

    @Test
    fun tombstone_encodeParseRoundTrip() {
        val list = listOf(
            TombstoneStore.Entry(123L, "20261130", "abc"),
            TombstoneStore.Entry(456L, "20261201", "def")
        )
        assertEquals(list, TombstoneStore.parse(TombstoneStore.encode(list)))
    }

    @Test
    fun tombstone_containsOnlySameLocalDay() {
        val received = at(2026, 11, 30, 23, 50)
        val entries = listOf(TombstoneStore.Entry(received, TombstoneStore.localDay(received, zone), "h1"))
        assertTrue(TombstoneStore.contains(entries, "h1", received, zone))
        // 次日同文案不拦截
        val nextDay = at(2026, 12, 1, 0, 10)
        assertFalse(TombstoneStore.contains(entries, "h1", nextDay, zone))
        assertFalse(TombstoneStore.contains(entries, "h2", received, zone))
    }

    @Test
    fun merge_manualWithoutDeadline_keepsExistingDeadline() {
        val deadline = at(2026, 12, 2, 20, 0)
        val existing = sampleItem(deadline = deadline, confidence = 0.9f)
        val merged = PickupRepository.mergeFieldsIfRicher(
            existing = existing,
            code = existing.code,
            station = existing.station,
            cabinet = null,
            tail = null,
            courier = "中通",
            sourcePkg = PickupRepository.SOURCE_MANUAL,
            confidence = 1f,
            rawHash = "h-manual",
            deadline = null,
            pickupHint = null,
            zone = zone
        )
        assertNotNull(merged)
        assertEquals(deadline, merged!!.deadline)
        assertEquals("中通", merged.courier)
        assertEquals(1f, merged.confidence, 0.0001f)
    }

    @Test
    fun merge_higherConfidenceNonManualWithoutDeadline_clearsDeadline() {
        val deadline = at(2026, 12, 2, 20, 0)
        val existing = sampleItem(deadline = deadline, confidence = 0.7f)
        val merged = PickupRepository.mergeFieldsIfRicher(
            existing = existing,
            code = existing.code,
            station = existing.station,
            cabinet = null,
            tail = null,
            courier = "中通", // 新增信息使 newInfo >= oldInfo
            sourcePkg = "com.sms",
            confidence = 0.95f,
            rawHash = "h-sms",
            deadline = null,
            pickupHint = null,
            zone = zone
        )
        assertNotNull(merged)
        assertNull(merged!!.deadline)
    }

    @Test
    fun merge_deadlineClearsPickupHint() {
        val hint = at(2026, 11, 30, 21, 0)
        val existing = sampleItem(deadline = null, confidence = 0.9f).copy(pickupHint = hint)
        val deadline = at(2026, 12, 1, 20, 0)
        val merged = PickupRepository.mergeFieldsIfRicher(
            existing = existing,
            code = existing.code,
            station = existing.station,
            cabinet = null,
            tail = null,
            courier = null,
            sourcePkg = "com.sms",
            confidence = 0.9f,
            rawHash = "h",
            deadline = deadline,
            pickupHint = null,
            zone = zone
        )
        assertNotNull(merged)
        assertEquals(deadline, merged!!.deadline)
        assertNull(merged.pickupHint)
    }

    @Test
    fun messagingBody_longConversationKeepsTail1200() {
        val tail = "取件码8-3-110请到东门菜鸟驿站取件"
        val joined = "旧消息".repeat(1000) + "\n" + tail
        val trimmed = tailTrimMessagingBody(joined)
        assertEquals(1200, trimmed.length)
        assertTrue(trimmed.endsWith(tail))
        assertEquals("short", tailTrimMessagingBody("short"))
    }

    @Test
    fun userRuleCompiler_altGroupRepeated_isDangerous() {
        assertTrue(UserRuleCompiler.isPotentiallyDangerous("(a|aa)+"))
        assertTrue(UserRuleCompiler.isPotentiallyDangerous("(a+)+"))
        assertFalse(UserRuleCompiler.isPotentiallyDangerous("(顺丰|中通)\\s*取件码\\s*(\\d{4,8})"))
    }

    private fun sampleItem(deadline: Long?, confidence: Float): PickupItem {
        val t = at(2026, 11, 30, 15, 0)
        return PickupItem(
            id = 1L,
            code = "8-3-110",
            codeNorm = CodeNorm.key("8-3-110"),
            station = "东门菜鸟驿站",
            sourcePkg = "com.sms",
            receivedAt = t,
            confidence = confidence,
            dedupeKey = PickupRepository.dedupeKey("8-3-110", "东门菜鸟驿站", null, t, zone),
            rawHash = "h1",
            deadline = deadline
        )
    }
}
