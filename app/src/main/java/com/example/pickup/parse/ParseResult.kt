package com.example.pickup.parse

data class ParseResult(
    val code: String,
    val station: String,
    val cabinet: String?,
    val trackingTail: String?,
    val courier: String?,
    val confidence: Float,
    /** 命中的内置规则 ID，用于本地纠错统计 */
    val ruleId: String? = null
)
