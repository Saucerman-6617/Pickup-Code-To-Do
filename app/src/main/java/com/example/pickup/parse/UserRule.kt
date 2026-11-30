package com.example.pickup.parse

data class UserRule(
    val id: String,
    val name: String,
    val pattern: String,
    val codeGroup: Int = 1,
    val stationGroup: Int? = null,
    /** 截止时间正则（独立于主 pattern；留空则由 DeadlineParser 从整条短信兜底） */
    val deadlineRegex: String? = null,
    /** 主 pattern 中的截止时间捕获组；设了 deadlineRegex 时优先用 deadlineRegex */
    val deadlineGroup: Int? = null
) {
    fun compileOrNull(): Regex? = runCatching { Regex(pattern) }.getOrNull()
    fun deadlineRegexOrNull(): Regex? = deadlineRegex?.let { runCatching { Regex(it) }.getOrNull() }
}
