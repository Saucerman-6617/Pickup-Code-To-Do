package com.example.pickup

import android.app.Notification
import androidx.compose.ui.graphics.Color
import com.example.pickup.capture.NotificationText
import com.example.pickup.capture.SourceFilter
import com.example.pickup.capture.isGroupSummary
import com.example.pickup.data.CodeNorm
import com.example.pickup.data.PickupItem
import com.example.pickup.data.PickupMergePolicy
import com.example.pickup.data.PickupRepository
import com.example.pickup.data.TombstoneStore
import com.example.pickup.parse.PickupParser
import com.example.pickup.parse.UserRule
import com.example.pickup.parse.UserRuleCompiler
import com.example.pickup.ui.theme.darkColorSchemeForTest
import com.example.pickup.ui.theme.darkExtraColorsForTest
import com.example.pickup.ui.theme.lightColorSchemeForTest
import com.example.pickup.ui.theme.lightExtraColorsForTest
import com.example.pickup.widget.WidgetItemRenderer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.math.pow

/**
 * v1.1.25 审查修复回归：逐项覆盖 P0 / P1 / P2 的纯逻辑修复点。
 *
 * 覆盖映射：
 * - P0-1 同码合并口径（驿站 + 尾号）
 * - P0-2 状态校验依赖 DAO 条件更新（SQL 由编译期校验，纯 JVM 不可执行，另有 UI 回归说明）
 * - P1-1 手动编辑字段保护 + 编辑掩码计算 + 冲突合并
 * - P1-2 嵌套量词 / 歧义分支识别 + 编译入口拒绝危险规则
 * - P1-6 主题文字对比度（WCAG 4.5:1）
 * - P2-1 滚动 72 小时兜底窗口边界
 * - P2-2 催取模板豁免签收负面词 + 分组摘要跳过
 * - P2-5 小组件两条路径统一条目上限
 * - P2-6 清空水位线判定
 */
class ReviewFixesRegressionTest {

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int): Long =
        LocalDateTime.of(y, mo, d, h, mi).atZone(zone).toInstant().toEpochMilli()

    private val baseTime = at(2026, 11, 30, 15, 0)

    private fun item(
        code: String = "11-2-3020",
        station: String = "东门菜鸟驿站",
        tail: String? = "1111",
        courier: String? = "中通",
        cabinet: String? = null,
        deadline: Long? = null,
        pickupHint: Long? = null,
        status: Int = PickupItem.STATUS_PENDING,
        editedMask: Int = 0,
        iconId: String? = null,
        id: Long = 1L,
        receivedAt: Long = baseTime,
        note: String? = null,
        sourcePkg: String = "com.sms",
        confidence: Float = 0.85f
    ) = PickupItem(
        id = id,
        code = code,
        codeNorm = CodeNorm.key(code),
        station = station,
        cabinet = cabinet,
        trackingTail = tail,
        courier = courier,
        sourcePkg = sourcePkg,
        receivedAt = receivedAt,
        status = status,
        confidence = confidence,
        dedupeKey = PickupRepository.dedupeKey(code, station, tail, receivedAt, zone),
        rawHash = "h-$id",
        deadline = deadline,
        pickupHint = pickupHint,
        note = note,
        iconId = iconId,
        editedMask = editedMask
    )

    // ==================== P0-1：同码合并口径 ====================

    @Test
    fun p0_1_sameCodeSameStationSameTail_isSamePackage() {
        assertTrue(
            PickupMergePolicy.isSamePackageCandidate(
                item(tail = "1111"),
                item(tail = "1111", id = 2L)
            )
        )
    }

    @Test
    fun p0_1_sameCodeSameStationDifferentTail_isDifferentPackage() {
        // 审查最小复现：同码同站，尾号 1111 与 2222 必须视为两个包裹，不能合并覆盖
        assertFalse(
            PickupMergePolicy.isSamePackageCandidate(
                item(tail = "1111"),
                item(tail = "2222", id = 2L)
            )
        )
    }

    @Test
    fun p0_1_sameCodeDifferentSpecificStation_isDifferentPackage() {
        assertFalse(
            PickupMergePolicy.isSamePackageCandidate(
                item(station = "东门菜鸟驿站", tail = "1111"),
                item(station = "西门菜鸟驿站", tail = "1111", id = 2L)
            )
        )
    }

    @Test
    fun p0_1_genericOrUnknownStation_isCompatible() {
        assertTrue(
            PickupMergePolicy.isSamePackageCandidate(
                item(station = PickupParser.UNKNOWN_STATION, tail = "1111"),
                item(station = "东门菜鸟驿站", tail = "1111", id = 2L)
            )
        )
        assertTrue(
            PickupMergePolicy.isSamePackageCandidate(
                item(station = "菜鸟驿站", tail = "1111"),
                item(station = "东门菜鸟驿站", tail = "1111", id = 2L)
            )
        )
    }

    @Test
    fun p0_1_stationContainment_isSamePackage() {
        // 同一驿站的不同详细度（包含关系）仍应视为同一包裹，避免同件重复建档
        assertTrue(
            PickupMergePolicy.isSamePackageCandidate(
                item(station = "明故宫", tail = "1111"),
                item(station = "明故宫校区菜鸟驿站", tail = "1111", id = 2L)
            )
        )
    }

    @Test
    fun p0_1_missingTail_isCompatibleForEnrichment() {
        assertTrue(
            PickupMergePolicy.isSamePackageCandidate(
                item(tail = null),
                item(tail = "1111", id = 2L)
            )
        )
        assertTrue(
            PickupMergePolicy.isSamePackageCandidate(
                item(tail = "1111"),
                item(tail = null, id = 2L)
            )
        )
    }

    // ==================== P1-1：手动编辑保护 ====================

    @Test
    fun p1_1_editedTailIsNotOverwrittenByNotification() {
        val existing = item(tail = "9999", editedMask = PickupItem.EDIT_TAIL)
        val merged = PickupRepository.mergeFieldsIfRicher(
            existing = existing,
            code = existing.code,
            station = existing.station,
            cabinet = null,
            tail = "1111",
            courier = null,
            sourcePkg = "com.sms",
            confidence = 0.9f,
            rawHash = "h-notify",
            deadline = null,
            zone = zone
        )
        assertNotNull(merged)
        assertEquals("9999", merged!!.trackingTail)
        assertEquals(PickupItem.EDIT_TAIL, merged.editedMask)
    }

    @Test
    fun p1_1_clearedDeadlineIsNotRestoredByNotification() {
        // 用户把截止时间清空（null）后，后续带截止时间的同码通知不得写回
        val deadline = at(2026, 12, 1, 20, 0)
        val existing = item(deadline = null, editedMask = PickupItem.EDIT_DEADLINE)
        val merged = PickupRepository.mergeFieldsIfRicher(
            existing = existing,
            code = existing.code,
            station = existing.station,
            cabinet = null,
            tail = null,
            courier = null,
            sourcePkg = "com.sms",
            confidence = 0.95f,
            rawHash = "h-notify",
            deadline = deadline,
            pickupHint = at(2026, 12, 1, 21, 0),
            zone = zone
        )
        assertNotNull(merged)
        assertNull(merged!!.deadline)
        assertNull(merged.pickupHint)
    }

    @Test
    fun p1_1_editedDeadlineIsNotReplacedByLaterDeadline() {
        val mine = at(2026, 12, 1, 18, 0)
        val later = at(2026, 12, 2, 20, 0)
        val existing = item(deadline = mine, editedMask = PickupItem.EDIT_DEADLINE)
        val merged = PickupRepository.mergeFieldsIfRicher(
            existing = existing,
            code = existing.code,
            station = existing.station,
            cabinet = null,
            tail = null,
            courier = null,
            sourcePkg = "com.sms",
            confidence = 0.95f,
            rawHash = "h-notify",
            deadline = later,
            zone = zone
        )
        assertNotNull(merged)
        assertEquals(mine, merged!!.deadline)
    }

    @Test
    fun p1_1_editedFieldsProtected_butUneditedFieldsStillEnrich() {
        val existing = item(
            courier = "中通",
            cabinet = "3号柜",
            station = "东门菜鸟驿站",
            tail = "9999",
            editedMask = PickupItem.EDIT_TAIL or PickupItem.EDIT_COURIER
        )
        val merged = PickupRepository.mergeFieldsIfRicher(
            existing = existing,
            code = existing.code,
            station = "东门菜鸟驿站3号教学楼",
            cabinet = "5号柜",
            tail = "1111",
            courier = "圆通",
            sourcePkg = "com.sms",
            confidence = 0.9f,
            rawHash = "h-notify",
            deadline = at(2026, 12, 1, 20, 0),
            zone = zone
        )
        assertNotNull(merged)
        merged!!
        // 手动编辑的尾号 / 快递商保持不变
        assertEquals("9999", merged.trackingTail)
        assertEquals("中通", merged.courier)
        // 未编辑的柜号（新值非通用）与截止时间仍按原规则补全
        assertEquals("5号柜", merged.cabinet)
        assertEquals(at(2026, 12, 1, 20, 0), merged.deadline)
        // 未编辑的驿站按"更具体"更新（新值带地址细节）
        assertEquals("东门菜鸟驿站3号教学楼", merged.station)
    }

    @Test
    fun p1_1_editedStationAndCabinetAreProtected() {
        val existing = item(
            station = "东门菜鸟驿站",
            cabinet = null,
            editedMask = PickupItem.EDIT_STATION or PickupItem.EDIT_CABINET
        )
        val merged = PickupRepository.mergeFieldsIfRicher(
            existing = existing,
            code = existing.code,
            station = "东门菜鸟驿站3号教学楼",
            cabinet = "5号柜",
            tail = null,
            courier = null,
            sourcePkg = "com.sms",
            confidence = 0.9f,
            rawHash = "h-notify",
            deadline = null,
            zone = zone
        )
        assertNotNull(merged)
        assertEquals("东门菜鸟驿站", merged!!.station)
        assertNull(merged.cabinet)
    }

    @Test
    fun p1_1_computeEditedMask_detectsOnlyChangedFields() {
        val old = item(courier = "中通", tail = "1111", deadline = at(2026, 12, 1, 20, 0))
        // 只改尾号
        val mask1 = PickupMergePolicy.computeEditedMask(old, old.copy(trackingTail = "2222"))
        assertEquals(PickupItem.EDIT_TAIL, mask1)
        // 清空截止时间也算编辑
        val mask2 = PickupMergePolicy.computeEditedMask(old, old.copy(deadline = null))
        assertEquals(PickupItem.EDIT_DEADLINE, mask2)
        // 未改动不产生新位
        assertEquals(0, PickupMergePolicy.computeEditedMask(old, old))
        // 旧掩码保留
        val withOld = old.copy(editedMask = PickupItem.EDIT_COURIER)
        assertEquals(
            PickupItem.EDIT_COURIER or PickupItem.EDIT_CABINET,
            PickupMergePolicy.computeEditedMask(withOld, withOld.copy(cabinet = "2号柜"))
        )
        // 首尾空白差异不算编辑
        assertEquals(0, PickupMergePolicy.computeEditedMask(old, old.copy(trackingTail = " 1111 ")))
    }

    @Test
    fun p1_1_mergeConflict_preservesEditedFieldsAndHandledStatus() {
        val mine = at(2026, 12, 1, 18, 0)
        val otherDeadline = at(2026, 12, 2, 20, 0)
        val edited = item(
            id = 2L,
            status = PickupItem.STATUS_PENDING,
            tail = "2222",
            deadline = null,
            editedMask = PickupItem.EDIT_DEADLINE or PickupItem.EDIT_TAIL,
            iconId = null
        )
        val handled = item(
            id = 1L,
            status = PickupItem.STATUS_TAKEN,
            tail = "1111",
            deadline = otherDeadline,
            iconId = "fruit"
        )
        val (merged, absorbedId) = PickupMergePolicy.mergeConflict(edited, handled, zone)
        // 已取行保留 id / 状态
        assertEquals(1L, merged.id)
        assertEquals(PickupItem.STATUS_TAKEN, merged.status)
        assertEquals(2L, absorbedId)
        // 本次编辑行手动清空的截止时间、手动编辑的尾号优先生效
        assertNull(merged.deadline)
        assertEquals("2222", merged.trackingTail)
        // 双方掩码合并
        assertEquals(PickupItem.EDIT_DEADLINE or PickupItem.EDIT_TAIL, merged.editedMask)
        // 编辑行无图标时保留冲突行图标
        assertEquals("fruit", merged.iconId)
        // 编辑行有最新图标时以编辑行为准（P2-4）
        val withIcon = edited.copy(iconId = "box")
        val (merged2, _) = PickupMergePolicy.mergeConflict(withIcon, handled, zone)
        assertEquals("box", merged2.iconId)
    }

    @Test
    fun p1_1_mergeConflict_unhandledConflictKeepsEditedRowId() {
        val edited = item(id = 5L, status = PickupItem.STATUS_PENDING, tail = "2222")
        val pendingConflict = item(id = 3L, status = PickupItem.STATUS_PENDING, tail = "1111")
        val (merged, absorbedId) = PickupMergePolicy.mergeConflict(edited, pendingConflict, zone)
        assertEquals(5L, merged.id)
        assertEquals(3L, absorbedId)
        assertEquals("2222", merged.trackingTail)
    }

    // ==================== P1-2：自定义正则安全 ====================

    @Test
    fun p1_2_nestedQuantifiers_andAmbiguousAlternations_areDangerous() {
        val dangerous = listOf(
            "(a+)+",
            "((a+))+",
            "(a*)*",
            "((a*)*)",
            "(a+)?",
            "((a+)?)+",
            "((?:a+))+",
            "(a+){2}",
            "(a|aa)+",
            "((a|aa))+$",
            "(a|ab)+",
            "(?:a|b)+",
            "(a+|b)+"
        )
        for (p in dangerous) {
            assertTrue("应判定为危险正则: $p", UserRuleCompiler.isPotentiallyDangerous(p))
        }
    }

    @Test
    fun p1_2_safePatterns_areNotDangerous() {
        val safe = listOf(
            """取件码\s*(\d{4,8})""",
            """(顺丰|中通)\s*取件码\s*(\d{4,8})""",
            """(\d{1,2})-(\d{1,2})-(\d{4})""",
            """(?:取件码|取货码)\s*(\d{4,8})""",
            """编号(\d{4})""",
            """[+*()]+\s*(\d{4})""",
            """(\+)+(\d{4})""",
            """(a|b)?"""
        )
        for (p in safe) {
            assertFalse("不应误判为危险正则: $p", UserRuleCompiler.isPotentiallyDangerous(p))
        }
    }

    @Test
    fun p1_2_overLengthPattern_isDangerous() {
        assertTrue(UserRuleCompiler.isPotentiallyDangerous("a".repeat(UserRuleCompiler.MAX_PATTERN_LENGTH + 1)))
        assertFalse(UserRuleCompiler.isPotentiallyDangerous("a".repeat(UserRuleCompiler.MAX_PATTERN_LENGTH)))
    }

    @Test
    fun p1_2_compileRejectsDangerousPattern_evenIfSampleMatches() {
        val rule = UserRule(
            id = "U-danger",
            name = "危险",
            pattern = "((a+))+",
            codeGroup = 1
        )
        assertNull(UserRuleCompiler.compile(rule))
    }

    @Test
    fun p1_2_compileRejectsDangerousDeadlineRegex() {
        val rule = UserRule(
            id = "U-danger-deadline",
            name = "危险截止",
            pattern = """取件码(\d{6})""",
            codeGroup = 1,
            deadlineRegex = "((a+))+",
            deadlineGroup = 1
        )
        assertNull(UserRuleCompiler.compile(rule))
    }

    @Test
    fun p1_2_compileAcceptsSafeRule_andParses() {
        val rule = UserRule(
            id = "U-safe",
            name = "安全规则",
            pattern = """编号(\d{4})""",
            codeGroup = 1
        )
        val compiled = UserRuleCompiler.compile(rule)
        assertNotNull(compiled)
        val results = PickupParser.parseAll(
            NotificationText("您的物品编号8721请查收", postTime = baseTime),
            listOf(rule), zone = zone
        )
        assertEquals(1, results.size)
        assertEquals("8721", results.first().code)
    }

    @Test
    fun p1_2_dangerousRuleInList_isSkippedDuringParse() {
        val danger = UserRule(
            id = "U-danger", name = "危险", pattern = "((a+))+", codeGroup = 1
        )
        val results = PickupParser.parseAll(
            NotificationText("取件码 11-2-3020 请到东门菜鸟驿站取件", postTime = baseTime),
            listOf(danger), zone = zone
        )
        // 危险用户规则被跳过，内置规则仍正常识别
        assertEquals(1, results.size)
        assertEquals("11-2-3020", results.first().code)
    }

    // ==================== P1-6：对比度 ====================

    private fun luminance(c: Color): Double {
        fun channel(v: Float): Double {
            val d = v.toDouble()
            return if (d <= 0.03928) d / 12.92 else ((d + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(c.red) + 0.7152 * channel(c.green) + 0.0722 * channel(c.blue)
    }

    private fun contrast(fg: Color, bg: Color): Double {
        val l1 = luminance(fg)
        val l2 = luminance(bg)
        val hi = maxOf(l1, l2)
        val lo = minOf(l1, l2)
        return (hi + 0.05) / (lo + 0.05)
    }

    @Test
    fun p1_6_orangeTextContrast_meetsWCAG() {
        val light = lightExtraColorsForTest
        val dark = darkExtraColorsForTest
        // 浅色：未逾期徽章（橙底）与顶部权限提示（页底）
        assertTrue(contrast(light.orangeText, light.orangeSoft) >= 4.5)
        assertTrue(contrast(light.orangeText, lightColorSchemeForTest.background) >= 4.5)
        // 深色：橙底与页底
        assertTrue(contrast(dark.orangeText, dark.orangeSoft) >= 4.5)
        assertTrue(contrast(dark.orangeText, darkColorSchemeForTest.background) >= 4.5)
    }

    @Test
    fun p1_6_darkErrorTextContrast_meetsWCAG() {
        val dark = darkColorSchemeForTest
        // 深色错误文字用于卡片底与弹窗容器底
        assertTrue(contrast(dark.error, dark.surface) >= 4.5)
        assertTrue(contrast(dark.error, dark.surfaceContainer) >= 4.5)
        // 破坏性按钮：浅红底上的深色文字
        assertTrue(contrast(dark.onError, dark.error) >= 4.5)
        val light = lightColorSchemeForTest
        assertTrue(contrast(light.error, light.surface) >= 4.5)
        assertTrue(contrast(light.onError, light.error) >= 4.5)
    }

    // ==================== P2-1：滚动 72 小时窗口 ====================

    @Test
    fun p2_1_fallbackWindowIsRolling72Hours() {
        val t = at(2027, 1, 2, 0, 30)
        val from = PickupRepository.fallbackFromFor(t)
        assertEquals(72L * 60 * 60 * 1000, t - from)
        // 报告原例子：1/2 00:30 的新通知，12/31 23:30（49 小时前）应被包含
        val old = at(2026, 12, 31, 23, 30)
        assertTrue(old >= from)
        // 恰好 72 小时前的边界仍包含，超出 1ms 即排除
        val exactly72h = t - 72L * 60 * 60 * 1000
        assertTrue(exactly72h >= from)
        assertFalse(exactly72h - 1 >= from)
        // 凌晨 00:30 不再只有 48.5 小时回看
        val old49h = t - 49L * 60 * 60 * 1000
        assertTrue(old49h >= from)
    }

    // ==================== P2-2：来源过滤 ====================

    @Test
    fun p2_2_reminderTemplateWithSignedWord_isNotBlocked() {
        // 报告假阴性场景：模板排除应豁免「快递已签收 / 签收成功」签收类负面词
        val body = "如快递已签收请忽略，取件码 11-2-3020"
        assertTrue(SourceFilter.isPickupCandidate(NotificationText(body)))
        val parsed = PickupParser.parse(NotificationText(body, postTime = baseTime))
        assertNotNull(parsed)
        assertEquals("11-2-3020", parsed!!.code)
    }

    @Test
    fun p2_2_realSignedNotification_stillBlocked() {
        assertFalse(SourceFilter.isPickupCandidate(NotificationText("【中通】快递已签收，签收人：本人")))
        assertFalse(SourceFilter.isPickupCandidate(NotificationText("您的包裹签收成功，感谢使用")))
    }

    @Test
    fun p2_2_hardNegativeNotExemptedByTemplate() {
        // 验证码等硬负面词即使带「请忽略」模板也不能放行
        assertFalse(
            SourceFilter.isPickupCandidate(NotificationText("验证码 123456，如已签收请忽略，取件码 11-2-3020"))
        )
        assertFalse(
            SourceFilter.isPickupCandidate(NotificationText("您的包裹派送中，若已领取请忽略"))
        )
    }

    @Test
    fun p2_2_groupSummaryFlags_areDetected() {
        assertTrue(isGroupSummary(Notification.FLAG_GROUP_SUMMARY))
        assertTrue(isGroupSummary(Notification.FLAG_GROUP_SUMMARY or Notification.FLAG_AUTO_CANCEL))
        assertFalse(isGroupSummary(0))
        assertFalse(isGroupSummary(Notification.FLAG_AUTO_CANCEL or Notification.FLAG_ONGOING_EVENT))
    }

    // ==================== P2-5：小组件条目上限 ====================

    @Test
    fun p2_5_widgetItemLimit_isUnifiedAt100() {
        assertEquals(0, WidgetItemRenderer.widgetItemLimit(0))
        assertEquals(1, WidgetItemRenderer.widgetItemLimit(1))
        assertEquals(100, WidgetItemRenderer.widgetItemLimit(100))
        assertEquals(100, WidgetItemRenderer.widgetItemLimit(101))
        assertEquals(100, WidgetItemRenderer.widgetItemLimit(500))
        assertEquals(0, WidgetItemRenderer.widgetItemLimit(-3))
    }

    // ==================== P2-6：清空水位线 ====================

    @Test
    fun p2_6_watermarkSuppressesOnlyNotificationsPostedBeforeClear() {
        val clearedAt = 1_000_000L
        // 未清空过（clearedAt = 0）不拦截
        assertFalse(TombstoneStore.isClearedByWatermark(500L, 0L))
        // 清空前发布的通知被拦截（含同一毫秒）
        assertTrue(TombstoneStore.isClearedByWatermark(999_999L, clearedAt))
        assertTrue(TombstoneStore.isClearedByWatermark(clearedAt, clearedAt))
        // 清空后新到的通知放行
        assertFalse(TombstoneStore.isClearedByWatermark(clearedAt + 1, clearedAt))
    }
}
