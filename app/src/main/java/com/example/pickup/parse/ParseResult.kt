package com.example.pickup.parse

data class ParseResult(
    val code: String,
    val station: String,
    val cabinet: String?,
    val trackingTail: String?,
    val courier: String?,
    val confidence: Float,
    /** 命中的用户自定义规则 ID（如 U-…）；内置规则命中时为 null */
    val ruleId: String? = null,
    /** 归一化后的取件截止时间，格式 yyyy-MM-dd HH:mm（相对接收时间折算） */
    val deadline: String? = null,
    /** 截止时间毫秒（可用于排序与相对时间显示） */
    val deadlineMillis: Long? = null,
    /** 截止时间早于接收时间 → 已逾期 */
    val overdue: Boolean = false,
    /** 软提示时间（门店营业/建议取件时间），格式 yyyy-MM-dd HH:mm；不参与逾期判定 */
    val pickupHint: String? = null,
    /** 软提示时间毫秒 */
    val pickupHintMillis: Long? = null,
    /** 催取 / 重发提醒：非新包裹，应关联已有待办而非新建 */
    val isReminder: Boolean = false
)
