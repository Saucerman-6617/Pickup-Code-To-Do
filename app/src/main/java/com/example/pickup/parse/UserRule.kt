package com.example.pickup.parse

data class UserRule(
    val id: String,
    val name: String,
    val pattern: String,
    val codeGroup: Int = 1,
    val stationGroup: Int? = null
) {
    fun compileOrNull(): Regex? = runCatching { Regex(pattern) }.getOrNull()
}
