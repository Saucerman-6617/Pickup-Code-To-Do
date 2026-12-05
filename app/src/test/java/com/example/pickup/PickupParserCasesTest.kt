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
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * 解析回归测试：
 * - 文档《快递取件码解析_测试用例集_优化版》56 条用例统一模拟接收时间 2026-11-30 15:00（Asia/Shanghai）
 * - 文档 §11.1 解析用例表 T01–T25（含后续补丁用例）
 */
class PickupParserCasesTest {

    private fun parse(title: String, body: String = "") =
        PickupParser.parse(NotificationText(title, body))

    private val zone = ZoneId.of("Asia/Shanghai")
    private val baseTime = LocalDateTime.of(2026, 11, 30, 15, 0)
        .atZone(zone).toInstant().toEpochMilli()

    private fun nt(text: String) = NotificationText(text, postTime = baseTime)

    private data class Case(
        val id: String,
        val text: String,
        val create: Boolean?,       // true=是 / false=否 / null=条件(更新不新建)
        val codes: List<String> = emptyList(),
        val courier: String? = null,
        val couriers: List<String>? = null, // 多码多公司：结果集需覆盖这些公司
        val station: String? = null,
        val tail: String? = null,
        val confidence: Char? = null, // H / M / L
        val deadline: String? = null,
        val overdue: Boolean? = null,
        val reminder: Boolean? = null,
        val fraud: Boolean = false
    )

    private val cases = listOf(
        // —— 二、智能快递柜 ——
        Case("FC-01", "【丰巢】请凭取件码『57276710』至昆嵛新城60号楼东丰巢快递柜取邮政包裹/平邮的包裹。关注“丰巢智能柜”公众号取快递更方便哦~",
            true, listOf("57276710"), courier = "邮政", station = "昆嵛新城", confidence = 'H'),
        Case("FC-02", "【丰巢】请凭取件码『90638161』至星雨华府6号楼西丰巢快递柜取D速快递的包裹。非常时期建议使用扫码取件,减少接触更安全~",
            true, listOf("90638161"), courier = "D速快递", station = "星雨华府", confidence = 'H'),
        Case("FC-03", "【丰巢】您的包裹即将超过12小时,请凭取件码『90638161』至弘盛现代城16号楼东丰巢快递柜及时取出哦~",
            null, listOf("90638161"), station = "弘盛现代城", confidence = 'M', reminder = true),
        Case("FC-04", "[丰巢]凭取件码535212至花园大门左侧丰巢柜取件。快递员及畅存规则p.fcbox.com/y3zR",
            true, listOf("535212"), station = "花园", confidence = 'H'),
        Case("FC-05", "【丰巢】取件码:96846975,巢柜领取,邮政尾数569636。如有问题,详询:95333",
            true, listOf("96846975"), courier = "邮政", station = "丰巢", tail = "569636", confidence = 'H'),
        Case("FC-06", "【丰巢】您的快递已入柜,取件码##384920##,请于48小时内至A123号柜取件,超时将收取滞留费。",
            true, listOf("384920"), station = "丰巢", confidence = 'H', deadline = "2026-12-02"),
        Case("FC-07", "【速递易】您有一个中通快递包裹已投至速递易快递柜(3号柜),取件码1234-5678,请尽快领取,超24小时将计费。",
            true, listOf("1234-5678"), courier = "中通", station = "速递易", confidence = 'H', deadline = "2026-12-01"),
        Case("FC-08", "【中邮速递易】包裹已放入小区南门速递易柜,取件码 8-2-309,免费保管至明晚20点,请及时取件。",
            true, listOf("8-2-309"), station = "速递易", confidence = 'H', deadline = "2026-12-01 20:00"),
        Case("FC-09", "【菜鸟智能柜】您的菜鸟包裹已到南航5号教学楼负一层菜鸟驿站5号柜,取件码41-4-2012,请于19:00前尽早取。",
            true, listOf("41-4-2012"), courier = "菜鸟", station = "南航", confidence = 'H', deadline = "2026-11-30 19:00"),
        Case("FC-10", "【云柜】尊敬的客户,您的韵达快件已存入云柜(取件码:660913),柜址:1栋2单元大堂,24小时内免费。",
            true, listOf("660913"), courier = "韵达", station = "1栋2单元", confidence = 'H', deadline = "2026-12-01"),
        Case("FC-11", "【丰巢】您有2件包裹已入柜,取件码分别为『57276710』和『384920』,请至60号楼东丰巢柜一并取出哦~",
            true, listOf("57276710", "384920"), station = "60号楼", confidence = 'H'),
        Case("FC-12", "【丰巢】提示:您于昨日存入的包裹取件码57276710已超时,已产生滞留费用0.5元,请尽快取件。",
            null, listOf("57276710"), confidence = 'M', reminder = true),

        // —— 三、菜鸟驿站 / 连锁驿站 ——
        Case("ST-01", "【菜鸟驿站】您有1个包裹到明故宫校区大学生活动中心菜鸟驿站,请41-4-2012在19:00前尽早取。",
            true, listOf("41-4-2012"), courier = "菜鸟", station = "明故宫", confidence = 'H', deadline = "2026-11-30 19:00"),
        Case("ST-02", "【菜鸟驿站】您的包裹已到站,凭60-5-2899到杭州西湖蒋村花园晴川街4号店取件。",
            true, listOf("60-5-2899"), courier = "菜鸟", station = "4号店", confidence = 'H'),
        Case("ST-03", "【妈妈驿站】取货码3-6-159,您有圆通快递包裹,已到王楼东大桥往西200米兽医旁妈妈驿站。",
            true, listOf("3-6-159"), courier = "圆通", station = "妈妈驿站", confidence = 'H'),
        Case("ST-04", "【妈妈驿站】取货码2-1-210,您有圆通快递包裹,已到王楼东大桥往西200米兽医旁。",
            true, listOf("2-1-210"), courier = "圆通", station = "妈妈驿站", confidence = 'H'),
        Case("ST-05", "【欢猫驿站】您的韵达快递包裹已到王楼东大桥,桥南头往西200米,请凭7-5-954取件。",
            true, listOf("7-5-954"), courier = "韵达", station = "王楼东大桥", confidence = 'H'),
        Case("ST-06", "【菜鸟驿站】您有3件待取:60-5-2899、60-5-2901、60-5-2903,请于明晚8点前凭码领取,电138xxxx1111。",
            true, listOf("60-5-2899", "60-5-2901", "60-5-2903"), courier = "菜鸟", station = "菜鸟驿站", confidence = 'H', deadline = "2026-12-01 20:00"),
        Case("ST-07", "【菜鸟驿站】提醒:取件码60-5-2899的快件今日20点到期,逾期退回,请尽快领取。",
            null, listOf("60-5-2899"), courier = "菜鸟", station = "菜鸟驿站", confidence = 'M', reminder = true, deadline = "2026-11-30 20:00"),
        Case("ST-08", "【XX驿站】您的快递已到站,取件码A1-2345,共1件,位于XX路XX号,3日内未取将退回,电138xxxx2222。",
            true, listOf("A1-2345"), station = "XX路", confidence = 'H', deadline = "2026-12-03"),
        Case("ST-09", "【菜鸟驿站】尊敬的用户,你的快递已经到达,请于20:00前凭 8-3-110 取件,详询0571-88888888。",
            true, listOf("8-3-110"), courier = "菜鸟", station = "菜鸟驿站", confidence = 'H', deadline = "2026-11-30 20:00"),
        Case("ST-10", "【菜鸟驿站】您有包裹已到XX小区15号楼菜鸟驿站,请凭取件码 6-8-5021 及时取件 🧡 记得带走包装哦~",
            true, listOf("6-8-5021"), courier = "菜鸟", station = "菜鸟驿站", confidence = 'H'),

        // —— 四、社区代收点 / 快递超市 ——
        Case("PT-01", "【快递超市】您的快递已到达,请凭300173到昆嵛新城南门立健药店对面,兔喜快递超市来取,电话156xxxxxxxx。",
            true, listOf("300173"), station = "兔喜快递超市", confidence = 'H'),
        Case("PT-02", "【中通快递】您好,我是中通快递,快件编号102已为您放在晴雨超市,请24小时内领取快件,有问题请联系177xxxxxxxx!",
            true, listOf("102"), courier = "中通", station = "晴雨超市", confidence = 'M', deadline = "2026-12-01"),
        Case("PT-03", "【包裹侠】您的快递4304020252858.编号25.已放在昆俞新城门口的五龙超市请及时来取,有问题请联系132xxxxxxxx。",
            true, listOf("25"), station = "五龙超市", tail = "4304020252858", confidence = 'M'),
        Case("PT-04", "【中国邮政】您的快递9899085567404由昆嵛新城南门对面兔喜快递超市于6月30日代收,请速取。揽投员xx电话157xxxxxxxx。",
            false),
        Case("PT-05", "顺丰速运:您的快件(尾号8899)已放至【丰巢】/便利店代收,取件码 SF2026,地址:XX路18号美宜佳,感谢使用顺丰。",
            true, listOf("SF2026"), courier = "顺丰", station = "美宜佳", tail = "8899", confidence = 'H'),

        // —— 五、快递公司自营网点 / 官方通知 ——
        Case("EX-01", "【顺丰速运】您的快件已到达收方城市,派件员李师傅(180xxxx)将尽快送达,请保持电话畅通。",
            false),
        Case("EX-02", "【京东物流】您的订单已到达京东便利店自提点,取货码 9-88-6,请于3日内到XX小区北门京东便利店领取。",
            true, listOf("9-88-6"), courier = "京东", station = "京东便利店", confidence = 'H', deadline = "2026-12-03"),
        Case("EX-03", "【邮政EMS】您的邮件9737881122445已投递至XX邮政支局自取,凭身份证及取件码 556677 领取,网点电话010-12345678。",
            true, listOf("556677"), courier = "邮政", station = "邮政支局", tail = "9737881122445", confidence = 'H'),
        Case("EX-04", "【中通快递】凭3-5-5200到王楼兔喜取尾号6996包裹。",
            true, listOf("3-5-5200"), courier = "中通", station = "王楼兔喜", tail = "6996", confidence = 'H'),
        Case("EX-05", "【德邦快递】您好,贵司货物已到长沙分拨中心,请安排收货,单号DPK20261129001,详询95353。",
            false),
        Case("EX-06", "【菜鸟】您的包裹已签收(本人签收),如有疑问请联系派件员。",
            false),

        // —— 六、快递员个人号 / 非标准渠道 ——
        Case("PS-01", "快递员138xxxx9999:你的圆通到了放小区门卫室了,取件码20261129,下班记得拿,别放太久丢了我可不负责哈。",
            true, listOf("20261129"), courier = "圆通", station = "门卫室", confidence = 'M'),
        Case("PS-02", "老板,你那个申通包裹搁在厂门口小卖部了,号儿是66,快来拿。",
            false),
        Case("PS-03", "您好!您的订单已安排快递员xxx(电话180xxxx)稍后上门收取,寄件、查件可关注[吉通同城快递]公众号,谢谢!",
            false),

        // —— 七、复杂 / 边界 ——
        Case("CX-01", "【菜鸟驿站】您有2件包裹已到站:圆通取件码3-6-159、韵达取件码7-5-954,请今日21:00前领取,逾期退回。",
            true, listOf("3-6-159", "7-5-954"), couriers = listOf("圆通", "韵达"), station = "菜鸟驿站", confidence = 'H', deadline = "2026-11-30 21:00"),
        Case("CX-02", "[丰巢]取件码【57276710】运单尾号【5636】,超时产生费用,如有问题:400-000-0000",
            true, listOf("57276710"), station = "丰巢", tail = "5636", confidence = 'H'),
        Case("CX-03", "【丰巢】<br/>您的快递已入柜<br/>取件码：<br/>384920<br/>请于2026-12-05 18:00:00前<br/>至星雨华府6号楼西丰巢柜取件。",
            true, listOf("384920"), station = "星雨华府", confidence = 'H', deadline = "2026-12-05 18:00"),
        Case("CX-04", "【XX驿站】您的快递已到,取件码1-1-1,件数1,位于XX路XX号XX小区XX栋XX单元楼下超市隔壁菜鸟驿站旁边红色门头店。",
            true, listOf("1-1-1"), station = "菜鸟驿站", confidence = 'H'),
        Case("CX-05", "【诈骗样本·丰巣】凭取件码68953562至丰巣柜领取,运单后六位563648,超时产生费用,如有问题:177xxxx/182xxxx。",
            false, fraud = true),
        Case("CX-06", "【菜鸟驿站】您的账户已签订缴费协议立即生效并自动缴费9600元,取消请致电:189xxxx或184xxxx。",
            false, fraud = true),
        Case("CX-07", "【丰巢】取件码:96846975 巢柜领取,邮政尾数569636 如有问题,详询:95333",
            true, listOf("96846975"), courier = "邮政", station = "丰巢", tail = "569636", confidence = 'H'),
        Case("CX-08", "【菜鸟驿站】您有包裹已到站,凭 60-5-2899 取件。(本条为重发提醒,若已取请忽略)",
            true, listOf("60-5-2899"), courier = "菜鸟", station = "菜鸟驿站", confidence = 'H', reminder = true),
        Case("CX-09", "【妈妈驿站】取货码2-6-53,您有圆通快递包裹,已到王楼东大桥往西200米兽医旁妈妈驿站 圆通 · 11/23 09:47",
            true, listOf("2-6-53"), courier = "圆通", station = "妈妈驿站", confidence = 'H'),
        Case("CX-10", "【丰巢】会员专享:您有1件包裹享7天免费保管,取件码『11223344』,至XX花园丰巢柜取件,非会员超时按0.5元/12小时计费。",
            true, listOf("11223344"), station = "XX花园", confidence = 'H', deadline = "2026-12-07"),
        Case("CX-11", "【中通快递】凭3-5-5200到王楼兔喜取尾号6996包裹。<br/>【中通快递】凭3-5-5200到王楼兔喜取尾号6996包裹。",
            true, listOf("3-5-5200"), courier = "中通", station = "王楼兔喜", tail = "6996", confidence = 'H'),
        Case("CX-12", "【驿站】取件码：ABC。地址：XX路。",
            false),

        // —— 八、补充边界 ——
        Case("BC-01", "【丰巢】您的快递已入柜,取件码000123,凭码取件。",
            true, listOf("000123"), station = "丰巢", confidence = 'H'),
        Case("BC-02", "【中通】取件码12345(仅5位,疑似过短)。",
            false),
        Case("BC-03", "【菜鸟】取件码13812345678 已入柜,请取件。",
            false),
        Case("BC-04", "【菜鸟驿站】凭６５４３２取件(全角数字)。",
            true, listOf("65432"), courier = "菜鸟", station = "菜鸟驿站", confidence = 'H'),
        Case("BC-05", "【丰巢】取件码:57276710,已于今日10:00超时,请尽快取。",
            true, listOf("57276710"), station = "丰巢", confidence = 'H', deadline = "2026-11-30 10:00", overdue = true),
        Case("BC-06", "",
            false),
        Case("BC-07", "【快递柜】取件码000000。",
            true, listOf("000000"), station = "快递柜", confidence = 'M'),
        Case("BC-08", "【圆通】取件码 56789012，运单 56789012(码与运单同号)。",
            true, listOf("56789012"), courier = "圆通", tail = "56789012", confidence = 'M')
    )

    @Test
    fun allDocxCasesPass() {
        val failures = mutableListOf<String>()
        fun expect(cond: Boolean, msg: String) { if (!cond) failures.add(msg) }
        fun eq(expected: Any?, actual: Any?, msg: String) {
            if (expected != actual) failures.add("$msg [期望:$expected 实际:$actual]")
        }

        for (c in cases) {
            val tag = "用例[${c.id}]"
            val results = PickupParser.parseAll(nt(c.text), zone = zone)

            if (c.fraud) {
                expect(PickupParser.fraudReason(c.text) != null, "$tag 应识别为诈骗")
                expect(results.isEmpty(), "$tag 诈骗短信不应解析出待办(实际 ${results.map { it.code }})")
                continue
            }
            if (c.create == false) {
                expect(
                    results.isEmpty() || results.all { it.confidence < 0.6f },
                    "$tag 应不建待办(实际解析出 ${results.map { it.code }})"
                )
                continue
            }

            // create == true 或 null（条件更新）：都应能解析出取件码
            expect(results.isNotEmpty(), "$tag 应解析出取件码(实际空)")
            if (results.isEmpty()) continue
            eq(c.codes.toSet(), results.map { it.code }.toSet(), "$tag 取件码集合")

            val first = results.first()
            c.courier?.let {
                expect(first.courier?.contains(it) == true, "$tag 快递公司应包含 '$it'(实际 ${first.courier})")
            }
            c.couriers?.let { expected ->
                val actual = results.mapNotNull { it.courier }.joinToString("")
                for (e in expected) {
                    expect(actual.contains(e), "$tag 结果集公司应覆盖 '$e'(实际 ${results.map { it.courier }})")
                }
            }
            c.station?.let {
                expect(first.station.contains(it), "$tag 位置应包含 '$it'(实际 '${first.station}')")
            }
            c.tail?.let { eq(it, first.trackingTail, "$tag 运单尾号") }
            c.confidence?.let { lvl ->
                when (lvl) {
                    'H' -> expect(first.confidence >= 0.8f, "$tag 置信度应为高(≥0.8), 实际 ${first.confidence}")
                    'M' -> expect(first.confidence in 0.6f..0.8f, "$tag 置信度应为中(0.6~0.8), 实际 ${first.confidence}")
                    'L' -> expect(first.confidence < 0.6f, "$tag 置信度应为低(<0.6), 实际 ${first.confidence}")
                }
            }
            c.deadline?.let {
                expect(first.deadline?.startsWith(it) == true, "$tag 截止时间应以 '$it' 开头(实际 ${first.deadline})")
            }
            c.overdue?.let { eq(it, first.overdue, "$tag 逾期标记") }
            c.reminder?.let { eq(it, first.isReminder, "$tag 提醒标记") }
        }
        assertTrue("以下用例未通过:\n${failures.joinToString("\n")}", failures.isEmpty())
    }

    // —— 去重 / 条件不新建 验证（会话组语义）——

    @Test
    fun fc11_splitTwoCodes() {
        val text = "【丰巢】您有2件包裹已入柜,取件码分别为『57276710』和『384920』,请至60号楼东丰巢柜一并取出哦~"
        val results = PickupParser.parseAll(nt(text), zone = zone)
        assertEquals(2, results.size)
        assertEquals(listOf("57276710", "384920"), results.map { it.code })
    }

    @Test
    fun cx11_dedupSameContent() {
        val text = "【中通快递】凭3-5-5200到王楼兔喜取尾号6996包裹。<br/>【中通快递】凭3-5-5200到王楼兔喜取尾号6996包裹。"
        val results = PickupParser.parseAll(nt(text), zone = zone)
        assertEquals(1, results.size)
    }

    @Test
    fun reminderDoesNotCreateNew() {
        val existing = PickupItem(
            code = "57276710",
            station = "丰巢柜",
            courier = "丰巢",
            sourcePkg = "com.android.mms",
            receivedAt = baseTime - 3600_000,
            status = PickupItem.STATUS_PENDING,
            confidence = 0.9f,
            dedupeKey = "k",
            rawHash = "h"
        )
        val reminder = PickupParser.parse(nt("【丰巢】提示:您于昨日存入的包裹取件码57276710已超时,已产生滞留费用0.5元,请尽快取件。"), zone = zone)
        assertNotNull(reminder)
        assertEquals("57276710", reminder!!.code)
        assertTrue(reminder.isReminder)
        assertTrue(reminder.confidence < 0.8f)   // 催取/超时 → 中置信，不抢占高置信待办
        // 催取短信无更丰富信息 → 合并不产生新待办（mergeIfRicher 返回 null）
        assertNull(PickupRepository.mergeIfRicher(existing, reminder, nt("")))
    }

    // —————————— §11.1 基础解析用例 T01–T25 ——————————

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

    @Test
    fun t24_tailWithWeiSeparator() {
        val text = NotificationText("【递管家】请凭取件码1490-6510到联合厂小区快递柜取运单尾号为14734的包裹")
        val result = PickupParser.parse(text)!!
        assertEquals("1490-6510", result.code)
        assertEquals("14734", result.trackingTail)
        assertEquals("联合厂小区快递柜", result.station)
    }

    @Test
    fun t25_stationMergedWithInAddress() {
        val text = NotificationText(
            "【多多代收点】您有4个包裹在丰城河州邑桥嘉园C7号店，取件码9-3-5022、11-2-5004、 10-1-4009、8-6-4002"
        )
        val results = PickupParser.parseAll(text)
        assertEquals(setOf("9-3-5022", "11-2-5004", "10-1-4009", "8-6-4002"), results.map { it.code }.toSet())
        assertEquals("多多代收点丰城河州邑桥嘉园C7号店", results.first().station)
    }

    /** 真实短信场景：title 为短信短号，body 为消息正文 */
    @Test
    fun t26_realSmsSenderAndBody() {
        val body = "【驿小哥】您好，您的中通快递7876已到枫林西路中联重科智慧产业城公寓楼，可凭3-3-4-7876到店中联公寓店提取。"
        val nt = NotificationText(title = "10687676006812", body = body)
        val results = PickupParser.parseAll(nt)
        assertEquals(1, results.size)
        val r = results.first()
        assertEquals("3-3-4-7876", r.code)
        assertEquals("中通", r.courier)
        // 驿站应包含地址 + 到店
        assertTrue("驿站错误: ${r.station}", r.station.contains("枫林西路") || r.station.contains("中联公寓店"))
        assertNull("不该有截止时间: ${r.deadlineMillis}", r.deadlineMillis)
    }

    /** title 为空，body 为整条短信 */
    @Test
    fun t27_smsOnlyInBody() {
        val body = "【驿小哥】您好，您的中通快递7876已到枫林西路中联重科智慧产业城公寓楼，可凭3-3-4-7876到店中联公寓店提取。"
        val nt = NotificationText(title = "", body = body)
        val results = PickupParser.parseAll(nt)
        assertEquals(1, results.size)
        val r = results.first()
        assertEquals("3-3-4-7876", r.code)
        assertNull("不该有截止时间: ${r.deadlineMillis}", r.deadlineMillis)
    }

    /** 回归：脏 App 推送先到（误识别 cabinet/deadline），干净 SMS 后到应能纠正 */
    @Test
    fun t28_cleanSmsOverridesDirtyAppPush() {
        // 第一步：模拟 App 推送先到，解析被模板语干扰
        val appParsed = PickupParser.parse(
            NotificationText("【驿小哥App】您的包裹已到，24小时内到自提柜取件，取件码 3-3-4-7876")
        )!!
        // 构造一条模拟脏数据的已存在记录
        val dirtyExisting = PickupItem(
            id = 11L,
            code = appParsed.code,
            station = "自提柜",             // App 推送可能把驿站解析成"自提柜"这类弱关键词
            cabinet = "自提柜",             // 误识别的柜号
            trackingTail = appParsed.trackingTail,
            courier = appParsed.courier,
            sourcePkg = "com.example.yigege.app",
            receivedAt = 1_764_000_000_000L,
            status = PickupItem.STATUS_PENDING,
            confidence = 0.7f,
            dedupeKey = "k",
            rawHash = "h",
            deadline = 1_764_086_400_000L   // 误识别的截止时间（24小时后）
        )

        // 第二步：干净 SMS 后到，解析正确
        val smsParsed = PickupParser.parse(
            NotificationText(
                "【驿小哥】您好，您的中通快递7876已到枫林西路中联重科智慧产业城公寓楼，可凭3-3-4-7876到店中联公寓店提取。",
                postTime = dirtyExisting.receivedAt + 60_000L
            )
        )!!
        assertEquals("3-3-4-7876", smsParsed.code)
        assertEquals("中通", smsParsed.courier)
        assertNull("干净 SMS 不该解析出 deadline", smsParsed.deadlineMillis)

        // 合并后：cabinet 和 deadline 应被清掉（只取新值），station 更新为正确值
        val merged = PickupRepository.mergeIfRicher(dirtyExisting, smsParsed,
            NotificationText("", postTime = dirtyExisting.receivedAt + 60_000L))!!
        assertEquals("枫林西路中联重科智慧产业城公寓楼", merged.station)
        assertNull("脏数据 cabinet 应被清掉", merged.cabinet)
        assertNull("脏数据 deadline 应被清掉（干净 SMS 没有）", merged.deadline)
        assertEquals("中通", merged.courier)
    }

    /** 抖音商城推送：标题模板语「自提柜/代收点」不得污染驿站名，「提前1天送达」不得当截止时间 */
    @Test
    fun t29_douyinPushTemplateNotPolluteStation() {
        val push = NotificationText(
            title = "你的包裹已放至自提柜/代收点",
            body = "包裹已提前1天送达，放至驿收发驿站(中联公寓店)，请凭取件码3-3-4-7876及时取件，点击查看详情>>",
            postTime = baseTime
        )
        val results = PickupParser.parseAll(push, zone = zone)
        assertEquals(listOf("3-3-4-7876"), results.map { it.code })
        val r = results.first()
        assertEquals("驿收发驿站(中联公寓店)", r.station)
        assertNull("「提前1天送达」不是截止时间", r.deadlineMillis)
    }

    /** 推送先到、SMS 后到：合并后驿站取 SMS 的完整地址，且不残留推送噪声 */
    @Test
    fun t30_pushThenSmsMergedStation() {
        val pushTime = baseTime
        val push = NotificationText(
            title = "你的包裹已放至自提柜/代收点",
            body = "包裹已提前1天送达，放至驿收发驿站(中联公寓店)，请凭取件码3-3-4-7876及时取件，点击查看详情>>",
            postTime = pushTime
        )
        val pushParsed = PickupParser.parse(push, zone = zone)!!
        val existing = PickupItem(
            code = pushParsed.code,
            station = pushParsed.station,
            cabinet = pushParsed.cabinet,
            trackingTail = pushParsed.trackingTail,
            courier = pushParsed.courier,
            sourcePkg = "com.ss.android.ugc.aweme",
            receivedAt = pushTime,
            status = PickupItem.STATUS_PENDING,
            confidence = pushParsed.confidence,
            dedupeKey = "k",
            rawHash = "h",
            deadline = pushParsed.deadlineMillis
        )
        val sms = NotificationText(
            title = "10687676006812",
            body = "【驿小哥】您好，您的中通快递7876已到枫林西路中联重科智慧产业城公寓楼，可凭3-3-4-7876到店中联公寓店提取。",
            postTime = pushTime + 60_000L
        )
        val smsParsed = PickupParser.parse(sms, zone = zone)!!
        assertEquals("中通", smsParsed.courier)
        val merged = PickupRepository.mergeIfRicher(existing, smsParsed, sms)!!
        assertEquals("枫林西路中联重科智慧产业城公寓楼", merged.station)
        assertEquals("中通", merged.courier)
        assertNull("推送噪声 deadline 应被清除", merged.deadline)
        assertNull(merged.cabinet)
    }

    // ———————————————— 批次 C：修复点边界回归 ————————————————

    /** C-01 Unicode normalize：短信中混入 NBSP(0xA0)/ZWSP(0x200B)/VS16(0xFE0F) 应不影响取件码提取 */
    @Test
    fun t31_normalizeHandlesInvisibleWhitespace() {
        // U+00A0 NBSP、U+200B ZWSP、U+FE0F VS16 混入正文
        val body = "【丰巢】\u00A0您的包裹已入柜\u200B取件码\uFE0F57276710\uFE0F至星雨华府6号楼取件"
        val r = PickupParser.parse(NotificationText(body))!!
        assertEquals("57276710", r.code)
    }

    /** C-02 normalizeCode 清理前后破折号：em dash/en dash 应被剥离 */
    @Test
    fun t32_normalizeCodeStripsLeadingTrailingDashes() {
        // 取件码标签后直接跟 em dash，码尾跟 en dash —— 都应被 normalizeCode 清掉
        val body = "【菜鸟驿站】取件码\u20143-4-5201\u2013请凭此码取件"
        val r = PickupParser.parse(NotificationText(body))!!
        assertEquals("3-4-5201", r.code)
    }

    /** C-03 Courier 按离码绝对距离取最近，而非"第一次出现的"。
     *  场景：码前面先出现"圆通"（远）、后出现"韵达"（近）。应取韵达。 */
    @Test
    fun t33_courierClosestToCodeWins() {
        val body = "【驿站】圆通快递包裹已到XX路驿站,韵达取件码7-5-954请及时取件"
        val r = PickupParser.parse(NotificationText(body))!!
        assertEquals("韵达", r.courier)
    }

    /** C-04 Fraud 短掩码号 4 位也应命中。
     *  phoneCue 改为 [\dx]{3,9} 后，189xxxx / 184xxxxxx 这类短掩码号不再被漏掉 */
    @Test
    fun t34_fraudFourDigitMaskedPhoneDetected() {
        val body = "【菜鸟驿站】您的账户已签订缴费协议立即生效，取消请致电:189xxxx 或184xxxx"
        assertTrue(PickupParser.fraudReason(body) != null)
        val results = PickupParser.parseAll(NotificationText(body))
        assertTrue(results.isEmpty())
    }

    /** C-05 SourceFilter 对 en dash / em dash 取件码信号、"提货码/提取码"新关键词应放行 */
    @Test
    fun t35_sourceFilterRecognizesEnDashAndTiHuoMa() {
        assertTrue(SourceFilter.isPickupCandidate(NotificationText("【快递柜】提货码\u20133-4-5201 请取件")))
        assertTrue(SourceFilter.isPickupCandidate(NotificationText("【菜鸟】您的提取码 57276710 已到驿站")))
        // 已有 dash / 取件码 的正常组合也不受影响
        assertTrue(SourceFilter.isPickupCandidate(NotificationText("【丰巢】请凭取件码 57276710 取件")))
    }

    /** C-06 dedupeKey 应大小写归一化：同码 "ABC-123" vs "abc-123" 生成同一 key */
    @Test
    fun t36_dedupeKeyCaseNormalized() {
        val at = baseTime
        val a = PickupRepository.dedupeKey("A1-2-3011", "望京SOHO菜鸟驿站", "0831", at)
        val b = PickupRepository.dedupeKey("a1-2-3011", "望京SOHO菜鸟驿站", "0831", at)
        assertEquals(a, b)
    }

    /** C-07 merge 应保留 ARCHIVED 状态：后到的 PENDING 新通知不能把归档状态改回待取 */
    @Test
    fun t37_mergeDoesNotChangeArchivedStatus() {
        val archivedExisting = PickupItem(
            id = 15L,
            code = "4-5-4-6729",
            station = "枫林西路中联公寓店",
            courier = "圆通",
            sourcePkg = "com.android.mms",
            receivedAt = baseTime - 3600_000,
            status = PickupItem.STATUS_ARCHIVED,
            confidence = 0.95f,
            dedupeKey = "k",
            rawHash = "h"
        )
        val newParsed = PickupParser.parse(
            NotificationText("【驿小哥】圆通快递已到中联公寓店取件码4-5-4-6729", postTime = baseTime)
        )!!
        val merged = PickupRepository.mergeIfRicher(archivedExisting, newParsed,
            NotificationText("", postTime = baseTime))!!
        assertEquals(PickupItem.STATUS_ARCHIVED, merged.status)
        assertEquals(15L, merged.id)
    }

    /** C-08 merge generic→specific：旧 station/courier 都是 generic，新 station/courier 都是具体，应覆盖 */
    @Test
    fun t38_mergeGenericCourierToSpecific() {
        // 故意让 existing 自身就是 generic 的，这样 smsParsed（specific）一定能覆盖
        val existing = PickupItem(
            code = "90638161",
            station = "丰巢柜",            // generic
            courier = null,                // generic（null = 无价值）
            sourcePkg = "com.fcbox.app",
            receivedAt = baseTime - 3600_000,
            status = PickupItem.STATUS_PENDING,
            confidence = 0.75f,
            dedupeKey = "k", rawHash = "h"
        )
        // FC-02 同款：带 D速快递（具体承运商），station 是具体地址
        val sms = NotificationText(
            "【丰巢】请凭取件码『90638161』至星雨华府6号楼西丰巢快递柜取D速快递的包裹。",
            postTime = baseTime
        )
        val smsParsed = PickupParser.parse(sms)!!
        // smsParsed.courier 应为 "D速快递"（TAKE_COURIER_REGEX 匹配）
        assertNotNull("smsParsed 应识别到承运商 D速快递", smsParsed.courier)
        val merged = PickupRepository.mergeIfRicher(existing, smsParsed, sms)!!
        // station 从 generic 丰巢柜 升级到 specific 星雨华府6号楼
        assertTrue("station 应升级为具体地址", merged.station.contains("号楼"))
        // courier 也应从 null 变成 D速快递
        assertEquals("D速快递", merged.courier)
    }

    /** C-09 merge deadline 保留更晚的：旧 deadline=较晚（12-15），新 deadline=较早（12-01），应保留较晚的旧值 */
    @Test
    fun t39_mergeDeadlineKeepsLater() {
        val laterDeadline = LocalDateTime.of(2026, 12, 15, 23, 59)
            .atZone(zone).toInstant().toEpochMilli()
        val earlierDeadline = LocalDateTime.of(2026, 12, 1, 23, 59)
            .atZone(zone).toInstant().toEpochMilli()
        val existing = PickupItem(
            code = "57276710",
            station = "昆嵛新城",
            courier = null,
            sourcePkg = "com.android.mms",
            receivedAt = baseTime - 3600_000,
            status = PickupItem.STATUS_PENDING,
            confidence = 0.85f,
            dedupeKey = "k", rawHash = "h",
            deadline = laterDeadline
        )
        // 新通知解析出更早的 deadline
        val parsedWithEarlier = PickupItem(
            code = "57276710",
            station = "昆嵛新城6号楼",  // station 更具体，保证 merge 返回非 null
            courier = null,
            sourcePkg = "com.example.app",
            receivedAt = baseTime,
            status = PickupItem.STATUS_PENDING,
            confidence = 0.88f,
            dedupeKey = "k", rawHash = "h",
            deadline = earlierDeadline
        )
        // 构造一个 ParseResult 壳走 mergeIfRicher
        // 直接用 PickupRepository.mergeIfRicher 需要 ParseResult，这里测纯逻辑：先看 merge 是否返回 null
        // 因为 station 更具体，应合并（非 null）且保留较晚的 deadline
        val pickups = listOf(existing, parsedWithEarlier)
        // 用 PickupRepository 的内部 mergeFieldsIfRicher 不容易直接调用，改为 parse + 构造更方便：
        val sms = NotificationText(
            "【丰巢】您的包裹已到【昆嵛新城6号楼】丰巢柜，取件码57276710，超48小时将计费。",
            postTime = baseTime
        )
        val smsParsed = PickupParser.parse(sms)!!
        // sms 自己也解析出一个 48h 的 deadline（baseTime+48h），比 existing 的 12-15 早
        // 所以 merge 后应保留 existing 的较晚 deadline
        val merged = PickupRepository.mergeIfRicher(existing, smsParsed, sms)
        assertNotNull(merged)
        merged?.let { assertEquals("应保留较晚的旧 deadline", laterDeadline, it.deadline) }
    }

    /** C-10 无 DEADLINE_CUE 的裸绝对时间戳不应被当成截止（防止"已到达 2026-11-29 10:30"被误抓） */
    @Test
    fun t40_absoluteDateTimeRequiresDeadlineCue() {
        val body = "【中通快递】您的快递已到达2026-11-29 10:30望京SOHO菜鸟驿站，请凭16-4-0831取件"
        val r = PickupParser.parse(NotificationText(body, postTime = baseTime))!!
        assertEquals("16-4-0831", r.code)
        assertNull("无 cue 的绝对时间戳不应被当成 deadline", r.deadlineMillis)
    }

    /** C-11 费率 "元/每" 和 免费保管 并存时，免费保管时长应被保留（费率先过滤掉跟费率连在一起的时长，
     *  剩下的免费保管时长仍可用）—— 本质是 CX-10 的专门单测形式 */
    @Test
    fun t41_freeStorageDurationNotSuppressedBySameTextFee() {
        val body = "【丰巢】会员专享:您有1件包裹享7天免费保管,取件码11223344,至XX花园丰巢柜取件,非会员超时按0.5元/12小时计费。"
        val r = PickupParser.parse(NotificationText(body, postTime = baseTime))!!
        assertEquals("11223344", r.code)
        assertNotNull("免费保管时长应被识别成 deadline", r.deadlineMillis)
    }

    /** C-12 DeadlineParser 「保管至明晚20点」应正确解析成次日 20:00（明晚 = 明天晚上 8 点） */
    @Test
    fun t42_mingWan20PointsParseAsNextDay2000() {
        val body = "【丰巢】您的快递已入柜,取件码384920,保管至明晚20点,请及时取件。"
        val r = PickupParser.parse(NotificationText(body, postTime = baseTime))!!
        assertNotNull("明晚20点应被识别为 deadline", r.deadlineMillis)
        val actualFmt = java.time.Instant.ofEpochMilli(r.deadlineMillis!!)
            .atZone(zone).toLocalDateTime()
            .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
        assertEquals("明晚20点应是次日20:00", "2026-12-01 20:00", actualFmt)
    }

    /** C-13 多个 Courier 时按离码距离的精确计算：码前先出"圆通"，后 1 字再出"韵达"，按绝对距离韵达更近 */
    @Test
    fun t43_courierDistanceBoundaryTwoCharsApart() {
        // "韵达" 直接跟在码前，比远在前面的"圆通"更近
        val body = "【驿站】圆通包裹已到XX驿站,韵达取件码2-6-53请凭码取件"
        val r = PickupParser.parse(NotificationText(body))!!
        assertEquals("韵达", r.courier)
    }

    /** C-14 BC-02 反向验证：短码 12345 + 有位置线索（菜鸟驿站） → 应该接受（有 hint 不算模板伪码） */
    @Test
    fun t44_shortCodeWithLocationHintAccepted() {
        val body = "【菜鸟驿站】您的包裹已到菜鸟驿站,请凭6729取件。"
        val r = PickupParser.parse(NotificationText(body))!!
        assertEquals("6729", r.code)
    }

    // —— C-15 SourceFilter：已送达正/反向回归 ——

    /** C-15-01 正向：菜鸟驿站「包裹已送达，请凭取货码XX领取」应放行（已送达≠已签收） */
    @Test
    fun t45_cainiaoDeliveredShouldPassFilter() {
        val text = NotificationText(
            "【菜鸟驿站】您好，您微信小店的包裹已送达，请您凭取货码30-1-6003至汇悦城二期西北角领取包裹。"
        )
        assertTrue(
            "菜鸟驿站包裹已送达应放行（已送达=到驿站，不是已签收）",
            SourceFilter.isPickupCandidate(text)
        )
    }

    /** C-15-02 正向：丰巢「包裹已送达XX柜」应放行 */
    @Test
    fun t46_fengchaoDeliveredShouldPassFilter() {
        val text = NotificationText(
            "【丰巢】您的快递已送达至小区东门丰巢柜，请凭取件码 57276710 取件"
        )
        assertTrue(
            "丰巢已送达至柜应放行",
            SourceFilter.isPickupCandidate(text)
        )
    }

    /** C-15-03 反向：已送达 + 本人签收 → 组合负面拦截 */
    @Test
    fun t47_deliveredAndSignedShouldBeRejected() {
        val text = NotificationText("您的快递已送达，签收人：本人签收")
        assertFalse(
            "已送达+本人签收应被组合负面拦截",
            SourceFilter.isPickupCandidate(text)
        )
    }

    /** C-15-04 反向：已送达 + 妥投 → 组合负面拦截 */
    @Test
    fun t48_deliveredAndTuotouShouldBeRejected() {
        val text = NotificationText("【物流】您的包裹已送达，状态：妥投")
        assertFalse(
            "已送达+妥投应被组合负面拦截",
            SourceFilter.isPickupCandidate(text)
        )
    }

    /** C-15-05 反向：已签收（已被纯负面词拦截，非组合） */
    @Test
    fun t49_signedWithoutDeliveredRejected() {
        val text = NotificationText("【中通】快递已签收，签收人：本人")
        assertFalse(
            "已签收应被纯负面词直接拦截",
            SourceFilter.isPickupCandidate(text)
        )
    }

    // —— C-16 PING_REGEX：副词修饰结构（免费取/及时取等） ——

    /** C-16-01 PING_REGEX 应捕获「凭XX免费取」（用户原始故障场景） */
    @Test
    fun t50_pingRegexHandlesFreePickup() {
        val body = "【驿小哥】您的快递韵达，已到枫林西路中联重科智慧产业城公寓楼，凭5-4-3-5746免费取，如有疑问可到店咨询，谢谢。"
        assertTrue(SourceFilter.isPickupCandidate(NotificationText(body)))
        val r = PickupParser.parse(NotificationText(body))!!
        assertEquals("5-4-3-5746", r.code)
        assertEquals("韵达", r.courier)
        assertTrue(
            "驿站应含枫林西路或公寓楼，实际: ${r.station}",
            r.station.contains("枫林西路") || r.station.contains("公寓楼")
        )
        // 修复前 ruleId=R05（SEGMENT 兜底）、confidence≈0.95；
        // 修复后 ruleId=R04（PING 命中）、confidence=1.0
        assertEquals("R04", r.ruleId)
        assertTrue("confidence 应 >= 1.0", r.confidence >= 0.99f)
    }

    /** C-16-02 PING_REGEX 应捕获「凭XX及时取」 */
    @Test
    fun t51_pingRegexHandlesTimelyPickup() {
        val body = "【菜鸟驿站】请凭取件码3-2-1-4729及时取件，超时将产生保管费。"
        val r = PickupParser.parse(NotificationText(body))!!
        assertEquals("3-2-1-4729", r.code)
    }

    /** C-16-03 PING_REGEX 应捕获「凭XX尽快领取」 */
    @Test
    fun t52_pingRegexHandlesAsSoonAsPickup() {
        val body = "【丰巢】您的包裹请凭9-8-7-6543尽快领取。"
        val r = PickupParser.parse(NotificationText(body))!!
        assertEquals("9-8-7-6543", r.code)
    }

    /** C-16-04 原有 PING_REGEX 场景（凭XX来取 / 凭XX到XX领）不应被破坏 */
    @Test
    fun t53_pingRegexOriginalPatternsStillWork() {
        val a = PickupParser.parse(NotificationText("【中通】请凭4-5-4-4131来取"))!!
        assertEquals("4-5-4-4131", a.code)
        val b = PickupParser.parse(NotificationText("凭7890到菜鸟驿站领"))!!
        assertEquals("7890", b.code)
    }

    // —— C-17 SourceFilter：DELIVERED_AND_SIGNED 模板排除 ——

    /** C-17-01 正向：催取模板「若已领取请忽略」应放行（之前被 DELIVERED_AND_SIGNED 误拦截） */
    @Test
    fun t54_deliveredAndIfAlreadyPickedUpShouldPass() {
        val body = "【菜鸟驿站】包裹已送达，请凭取件码5-4-3-5746取件，若已领取请忽略。"
        assertTrue(
            "若已领取请忽略 是催取模板，应放行",
            SourceFilter.isPickupCandidate(NotificationText(body))
        )
        val r = PickupParser.parse(NotificationText(body))
        assertNotNull(r)
    }

    /** C-17-02 正向：催取模板「如已签收请忽略」应放行 */
    @Test
    fun t55_deliveredAndIfAlreadySignedShouldPass() {
        val body = "【丰巢】快递已送达至丰巢柜，请凭取件码57276710取件，如已签收请忽略。"
        assertTrue(
            "如已签收请忽略 是催取模板，应放行",
            SourceFilter.isPickupCandidate(NotificationText(body))
        )
        assertNotNull(PickupParser.parse(NotificationText(body)))
    }

    /** C-17-03 正向：催取模板「已签收请忽略」应放行（只有"请忽略"后缀） */
    @Test
    fun t56_deliveredAndSignedPleaseIgnoreShouldPass() {
        val body = "【韵达】您的快递已送达，请凭取件码3-2-1-4729到代收点取件，已签收请忽略。"
        assertTrue(
            "已签收请忽略 是催取模板，应放行",
            SourceFilter.isPickupCandidate(NotificationText(body))
        )
        assertNotNull(PickupParser.parse(NotificationText(body)))
    }

    /** C-17-04 反向：真已完成「已送达+本人签收」且无模板语 → 应拦截（不受模板排除影响） */
    @Test
    fun t57_deliveredAndReallySignedShouldBeRejected() {
        assertFalse(
            "真已送达+本人签收 应拦截",
            SourceFilter.isPickupCandidate(NotificationText("您的快递已送达，签收人：本人签收"))
        )
        assertFalse(
            "真已送达+妥投 应拦截",
            SourceFilter.isPickupCandidate(NotificationText("【物流】您的包裹已送达，状态：妥投"))
        )
    }
}
