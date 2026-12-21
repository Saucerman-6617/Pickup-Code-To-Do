package com.example.pickup.parse

/**
 * 用户规则编译缓存与安全性校验。
 *
 * - 缓存：按 pattern + deadlineRegex 缓存已编译的 Regex 与分组数，避免每条通知重复编译；
 * - 安全：Java 正则不可中断且无超时，用户输入的危险嵌套量词（如 (a+)+）可能导致
 *   灾难性回溯卡死后台线程，保存/解析前先做校验与长度限制。
 */
object UserRuleCompiler {

    /** 用户规则仅对不超过该长度的文本生效，避免超长文本放大回溯开销 */
    const val MAX_RULE_TEXT_LENGTH = 1500
    const val MAX_PATTERN_LENGTH = 300

    data class Compiled(
        val regex: Regex,
        val deadlineRegex: Regex?,
        val groupCount: Int
    )

    // 允许 value 为 null（非法正则），用 synchronized HashMap 而非 ConcurrentHashMap
    private val cache = HashMap<String, Compiled?>()

    private val DANGEROUS_QUANTIFIER =
        Regex("""\([^()]*(?:[+*]|\{\d*,?\d*\})[^()]*\)[+*?{]""")
    /** 多分支分组被重复（如 (a|ab)+）在重叠分支时也可能导致回溯爆炸 */
    private val DANGEROUS_ALT_GROUP = Regex("""\([^()]*\|[^()]*\)[+*{]""")

    /** 危险模式：超长、嵌套量词（如 (a+)+、(a*)*）或多分支重复（如 (a|ab)+） */
    fun isPotentiallyDangerous(pattern: String): Boolean {
        if (pattern.length > MAX_PATTERN_LENGTH) return true
        return DANGEROUS_QUANTIFIER.containsMatchIn(pattern) ||
            DANGEROUS_ALT_GROUP.containsMatchIn(pattern)
    }

    fun compile(rule: UserRule): Compiled? {
        val key = rule.pattern + "\u0000" + rule.deadlineRegex.orEmpty()
        synchronized(cache) {
            if (cache.containsKey(key)) return cache[key]
            val compiled = runCatching {
                val regex = Regex(rule.pattern)
                val deadline = rule.deadlineRegex
                    ?.takeIf { it.isNotBlank() }
                    ?.let { runCatching { Regex(it) }.getOrNull() }
                Compiled(
                    regex = regex,
                    deadlineRegex = deadline,
                    groupCount = regex.toPattern().matcher("").groupCount()
                )
            }.getOrNull()
            cache[key] = compiled
            return compiled
        }
    }

    /** 测试/规则变更后可清理缓存 */
    fun clear() {
        synchronized(cache) { cache.clear() }
    }

    /** 单独校验正则并返回捕获组数量；非法正则返回 null */
    fun groupCountOf(pattern: String): Int? =
        runCatching { Regex(pattern).toPattern().matcher("").groupCount() }.getOrNull()
}
