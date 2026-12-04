package com.example.pickup.capture

/**
 * 三重过滤：负面词 → 正面词 → 取件码信号。
 * 未通过的通知直接丢弃，不落库、不记日志、不进内存缓存。
 *
 * 过滤前先做轻量归一化（统一横线、全角/半角、空格折叠），避免跨设备格式差异。
 */
object SourceFilter {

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
        .replace(Regex("\\s+"), " ")
        .trim()

    // 负面词：只拦明显非取件场景；"支付/保管费/登录/优惠"过宽，由上游解析器再细分
    private val NEGATIVE = Regex(
        "验证码|动态密码|一次性密码|OTP|\\bpayment\\b|密码重置|改密|修改密码|" +
            "快递已签收|签收成功|派送中|运输中|已发货|订单已发货|交易完成|已送达",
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
        if (NEGATIVE.containsMatchIn(s)) return false
        if (!POSITIVE.containsMatchIn(s)) return false
        if (!CODE_SIGNAL.containsMatchIn(s)) return false
        return true
    }
}
