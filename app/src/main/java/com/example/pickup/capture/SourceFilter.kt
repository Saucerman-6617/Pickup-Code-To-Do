package com.example.pickup.capture

/**
 * 三重过滤：负面词 → 正面词 → 取件码信号。
 * 未通过的通知直接丢弃，不落库、不记日志、不进内存缓存。
 *
 * 过滤前先做轻量归一化（统一横线、全角/半角、空格折叠），避免跨设备格式差异。
 */
object SourceFilter {

    private val WHITESPACE = Regex("\\s+")

    /** 轻量归一化：统一三种横线 → -，全角数字 → 半角，全角空格 → 半角 */
    private fun lightNormalize(s: String): String = s
        .map { c ->
            when (c) {
                '–', '—' -> '-'
                '\u00A0', '\u3000' -> ' '
                in '\uFF10'..'\uFF19' -> (c.code - 0xFEE0).toChar()  // 全角数字
                in '\uFF21'..'\uFF3A' -> (c.code - 0xFEE0).toChar()  // 全角大写字母
                in '\uFF41'..'\uFF5A' -> (c.code - 0xFEE0).toChar()  // 全角小写字母
                else -> c
            }
        }.joinToString("")
        .replace(WHITESPACE, " ")
        .trim()

    // 硬负面词：只拦明显非取件场景；"支付/保管费/登录/优惠"过宽，由上游解析器再细分
    // 注意：已送达 从纯负面词中移除 —— 菜鸟驿站"包裹已送达请取"是正常取件通知，
    // 真正表示用户已签收的场景由下方 SIGNED / DELIVERED_AND_SIGNED 组合判定拦截
    private val NEGATIVE = Regex(
        "验证码|动态密码|一次性密码|OTP|\\bpayment\\b|密码重置|改密|修改密码|" +
            "派送中|运输中|已发货|订单已发货|交易完成",
        RegexOption.IGNORE_CASE
    )

    // 签收类负面词：正常情况下拦截；若文本是「如/若已签收请忽略」催取模板则豁免（P2-2）
    private val SIGNED = Regex(
        "快递已签收|签收成功",
        RegexOption.IGNORE_CASE
    )

    // 组合负面判定："已送达" + 签收/取走/领取 —— 同一文本同时命中才拦
    // 避免菜鸟驿站"您的包裹已送达，请凭XX取货码领取"这类合法通知被误杀
    private val DELIVERED_AND_SIGNED = Regex(
        "已送达(?s).{0,80}?(本人签收|已签收|签收成功|已取走|已领取|妥投|本人已签收)|" +
            "(本人签收|已签收|签收成功|已取走|已领取|妥投|本人已签收).{0,80}?已送达",
        RegexOption.IGNORE_CASE
    )

    // 模板排除：通知里出现「若已XX请忽略」「如已XX请忽略」是催取模板，不是真完成
    // 例："若已领取请忽略" / "如已签收请忽略" / "已签收请忽略"
    private val TEMPLATE_EXCLUSION = Regex(
        "(若已|如已)(?s).{0,10}?(已领取|已取走|已签收|本人签收|妥投|本人已签收|签收成功)" +
            "|" +
            "(已领取|已取走|已签收|本人签收|妥投|本人已签收|签收成功)(?s).{0,10}?请忽略",
        RegexOption.IGNORE_CASE
    )

    private val POSITIVE = Regex(
        "取件码|取货码|取件密码|取件|到(?s).{0,40}?取|凭(?s).{0,24}?取|驿站|丰巢|菜鸟|速递易|云柜|" +
            "快递柜|包裹|格口|货架|柜号|取件通知|自提|代收点|存件|提货码|提取码|兔喜|妈妈驿站|熊猫柜",
        RegexOption.IGNORE_CASE
    )

    // 取件码信号：三种横线（- U+002D / – U+2013 / — U+2014）统一覆盖
    private val CODE_SIGNAL = Regex(
        "取件码|取货码|取件密码|提货码|提取码|自提码|" +
            "凭.{2,24}?取|" +
            "[\\dA-Za-z]{1,3}[-–—][\\d]{1,3}[-–—][\\d]{1,3}[-–—][\\d]{3,6}|" +   // 4 段
            "[\\dA-Za-z]{1,3}[-–—][\\d]{1,3}[-–—][\\d]{3,6}|" +                    // 3 段
            "\\d{4,8}\\s*号?柜",
        RegexOption.IGNORE_CASE
    )

    // 原始通知阈值（1500 字以上才丢弃）：避免 NotificationText 的重复拼接把正常长通知放大误杀
    private const val MAX_RAW_LENGTH = 1500

    fun isPickupCandidate(t: NotificationText): Boolean {
        val s = lightNormalize(t.merged)
        if (s.length > MAX_RAW_LENGTH) return false
        // ① 硬负面词：验证码、支付、派送中等明显非取件场景（催取模板不豁免这些）
        if (NEGATIVE.containsMatchIn(s)) return false
        // ② 签收类负面判定：仅"已送达"不算负面，同时命中签收/妥投才算真已完成；
        //    但如果命中「若已/如已 XX 请忽略」催取模板语，视为未完成，豁免签收类拦截（含「快递已签收」）
        val reminderTemplate = TEMPLATE_EXCLUSION.containsMatchIn(s)
        if (!reminderTemplate) {
            if (SIGNED.containsMatchIn(s)) return false
            if (DELIVERED_AND_SIGNED.containsMatchIn(s)) return false
        }
        // ③ 正面词：必须命中取件相关关键词
        if (!POSITIVE.containsMatchIn(s)) return false
        // ④ 取件码信号：必须有码或码相关格式
        if (!CODE_SIGNAL.containsMatchIn(s)) return false
        return true
    }
}
