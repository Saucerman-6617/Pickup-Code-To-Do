package com.example.pickup

import com.example.pickup.capture.NotificationText
import com.example.pickup.data.PickupItem
import com.example.pickup.data.PickupRepository
import com.example.pickup.parse.PickupParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * 以《快递取件码解析_测试用例集_优化版》56 条用例驱动的解析回归测试。
 * 统一模拟接收时间：2026-11-30 15:00（Asia/Shanghai）。
 */
class PickupParserCasesTest {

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
}
