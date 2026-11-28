package com.example.pickup.parse

import com.example.pickup.capture.NotificationText

object PickupParser {

    const val UNKNOWN_STATION = "未知驿站"

    private val STATION_HINTS = listOf(
        "驿站", "代收", "自提", "柜", "小区", "门", "店", "站", "中心",
        "园", "苑", "城", "广场", "大厦", "超市", "便利", "仓", "楼", "货架"
    )

    private val CODE_PATTERN = Regex("""^[A-Za-z0-9][A-Za-z0-9\-–]{3,19}$""")

    fun parse(t: NotificationText, userRules: List<UserRule> = emptyList()): ParseResult? {
        val s = t.merged.replace(Regex("[\\r\\n]+"), " ").trim()
        if (s.isBlank()) return null
        // 双保险：即使过滤器被绕过也不解析验证码/支付类文本
        if (s.contains("验证码") || s.contains("动态密码") || s.contains("支付")) return null

        val tracking = firstMatch(RuleSet.TRACKING_RULES, s)
        val matchedCode = findCode(s, userRules, tracking) ?: return null
        // 规则显式给出的驿站捕获组直接信任，仅做长度校验
        var station = matchedCode.station?.let(::cleanStation)
            ?.takeIf { it.length in 2..40 }
            ?: findStation(s)
            ?: UNKNOWN_STATION

        val cabinet = matchedCode.cabinet
            ?: firstMatch(RuleSet.CABINET_RULES, s)?.takeIf { it != station && it != matchedCode.code }
        val tail = firstMatch(RuleSet.TAIL_RULES, s)
        val courier = RuleSet.COURIERS.firstOrNull { s.contains(it) }

        var score = 0.5f
        if (s.contains("取件码") || s.contains("取货码") || s.contains("凭")) score += 0.2f
        if (station != UNKNOWN_STATION) score += 0.15f
        if (tail != null) score += 0.05f
        if (courier != null) score += 0.05f
        if (matchedCode.code.length in 4..20) score += 0.05f

        if (station == UNKNOWN_STATION && cabinet != null) station = cabinet
        // 驿站未知时最高只能进入「疑似待确认」
        if (station == UNKNOWN_STATION) score = minOf(score, 0.79f)

        return ParseResult(
            code = matchedCode.code,
            station = station,
            cabinet = cabinet,
            trackingTail = tail,
            courier = courier,
            confidence = score.coerceIn(0f, 1f),
            ruleId = matchedCode.ruleId
        )
    }

    private data class CodeMatch(
        val code: String,
        val ruleId: String,
        val station: String? = null,
        val cabinet: String? = null
    )

    private fun findCode(s: String, userRules: List<UserRule>, tracking: String?): CodeMatch? {
        for (rule in userRules) {
            val regex = rule.compileOrNull() ?: continue
            val m = regex.find(s) ?: continue
            val code = normalizeCode(m.groupValues.getOrNull(rule.codeGroup).orEmpty())
            if (!isValidCode(code)) continue
            if (tracking != null && (tracking == code || tracking.contains(code))) continue
            val station = rule.stationGroup
                ?.let { m.groupValues.getOrNull(it) }
                ?.takeIf { it.isNotBlank() }
            return CodeMatch(code, rule.id, station)
        }
        for (rule in RuleSet.CODE_RULES) {
            val m = rule.regex.find(s) ?: continue
            val code = normalizeCode(m.groupValues.getOrNull(rule.codeGroup).orEmpty())
            if (!isValidCode(code)) continue
            if (tracking != null && (tracking == code || tracking.contains(code))) continue
            val station = rule.stationGroup
                ?.let { m.groupValues.getOrNull(it) }
                ?.takeIf { it.isNotBlank() }
            val cabinet = rule.cabinetGroup
                ?.let { m.groupValues.getOrNull(it) }
                ?.takeIf { it.isNotBlank() }
            return CodeMatch(code, rule.id, station, cabinet)
        }
        return null
    }

    private fun findStation(s: String): String? {
        // S01：优先「到 XX 取」结构
        val s01 = RuleSet.STATION_RULES.first()
        s01.regex.find(s)?.groupValues?.getOrNull(1)?.let(::cleanStation)
            ?.takeIf(::looksLikeStation)
            ?.let { return it }
        // S02：可能先命中品牌名（如「菜鸟驿站」），取最后一个以拿到完整地址
        val s02 = RuleSet.STATION_RULES[1]
        s02.regex.findAll(s).lastOrNull()?.groupValues?.getOrNull(1)?.let(::cleanStation)
            ?.takeIf(::looksLikeStation)
            ?.let { return it }
        // S03：丰巢柜名
        val s03 = RuleSet.STATION_RULES[2]
        s03.regex.find(s)?.groupValues?.getOrNull(1)?.let(::cleanStation)
            ?.takeIf(::looksLikeStation)
            ?.let { return it }
        return null
    }

    private fun firstMatch(rules: List<RuleSet.TextRule>, s: String): String? {
        for (rule in rules) {
            val value = rule.regex.find(s)?.groupValues?.getOrNull(1)?.trim()
            if (!value.isNullOrBlank()) return value
        }
        return null
    }

    private fun cleanStation(raw: String): String =
        raw.trim().trim('，', '。', ',', '.', '；', ';', '：', ':', ' ')

    private fun looksLikeStation(value: String): Boolean {
        if (value.length !in 2..40) return false
        if (value.startsWith("凭")) return false
        if (value.matches(Regex("""[\d\-–\s]+"""))) return false
        return STATION_HINTS.any { value.contains(it) }
    }

    private fun normalizeCode(raw: String): String =
        raw.trim().trim('.', ',', '，', '。', '：', ':', '；', ';')

    private fun isValidCode(code: String): Boolean =
        code.length in 4..20 && code.any { it.isDigit() } && CODE_PATTERN.matches(code)
}
