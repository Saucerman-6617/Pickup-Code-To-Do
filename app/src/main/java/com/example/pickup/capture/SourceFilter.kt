package com.example.pickup.capture

/**
 * 三重过滤：负面词 → 正面词 → 取件码信号。
 * 未通过的通知直接丢弃，不落库、不记日志、不进内存缓存。
 */
object SourceFilter {

    private val NEGATIVE = Regex(
        "验证码|动态密码|口令|OTP|payment|支付|扣款|银行|登录|注册|退款|积分|优惠|促销|广告|" +
            "贷款|征信|快递已签收|签收成功|派送中|运输中|已发货|评价|抽奖",
        RegexOption.IGNORE_CASE
    )

    private val POSITIVE = Regex(
        "取件码|取货码|取件|到.*取|凭.*取|驿站|丰巢|菜鸟|快递柜|包裹|" +
            "格口|货架|柜号|取件通知|自提|代收点|存件",
        RegexOption.IGNORE_CASE
    )

    private val CODE_SIGNAL = Regex(
        "取件码|取货码|凭.{2,24}?取|取件密码|\\d{1,3}-\\d{1,3}-\\d{1,3}-\\d{3,6}|\\d{1,3}-\\d{1,3}-\\d{3,6}|\\d{4,8}\\s*号?柜",
        RegexOption.IGNORE_CASE
    )

    fun isPickupCandidate(t: NotificationText): Boolean {
        val s = t.merged
        if (s.length > 800) return false
        if (NEGATIVE.containsMatchIn(s)) return false
        if (!POSITIVE.containsMatchIn(s)) return false
        if (!CODE_SIGNAL.containsMatchIn(s)) return false
        return true
    }
}
