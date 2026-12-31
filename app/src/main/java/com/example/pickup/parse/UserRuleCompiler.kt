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

    /**
     * 危险模式：超长、嵌套量词（如 (a+)+、((a+))+、(a*)*）或多分支重复（如 (a|ab)+、((a|aa))+$）。
     * 用括号栈扫描而非单层正则，可识别任意层嵌套（P1-2）。
     */
    fun isPotentiallyDangerous(pattern: String): Boolean {
        if (pattern.length > MAX_PATTERN_LENGTH) return true
        class Frame {
            var hasQuantifier = false
            var hasAlternation = false
        }
        val stack = ArrayDeque<Frame>()
        var i = 0
        var inClass = false
        while (i < pattern.length) {
            val c = pattern[i]
            if (c == '\\') {
                i += 2
                continue
            }
            if (inClass) {
                if (c == ']') inClass = false
                i++
                continue
            }
            when (c) {
                '[' -> { inClass = true; i++ }
                '(' -> {
                    stack.addLast(Frame())
                    i++
                    // 跳过分组前缀 ?: / ?= / ?! / ?<= / ?<! / ?<name> / (?i) / (?i:...)，避免把 '?' 误当量词
                    if (i < pattern.length && pattern[i] == '?') {
                        i++
                        if (i < pattern.length) {
                            when (pattern[i]) {
                                ':', '=', '!' -> i++
                                '<' -> {
                                    i++
                                    if (i < pattern.length && (pattern[i] == '=' || pattern[i] == '!')) {
                                        i++
                                    } else {
                                        while (i < pattern.length && pattern[i] != '>') i++
                                        if (i < pattern.length) i++
                                    }
                                }
                                else -> {
                                    while (i < pattern.length && (pattern[i].isLetter() || pattern[i] == '-')) i++
                                    if (i < pattern.length && pattern[i] == ':') i++
                                }
                            }
                        }
                    }
                }
                ')' -> {
                    val frame = if (stack.isNotEmpty()) stack.removeLast() else null
                    i++
                    val next = pattern.getOrNull(i)
                    if (frame != null) {
                        val nestedQuantifier = frame.hasQuantifier &&
                            (next == '+' || next == '*' || next == '?' || next == '{')
                        val repeatedAlt = frame.hasAlternation && (next == '+' || next == '*' || next == '{')
                        if (nestedQuantifier || repeatedAlt) return true
                        // 把「内部已含量词/歧义分支，或本组自身被重复」传播给外层，捕获 ((a+))+ 这类嵌套绕过
                        if (stack.isNotEmpty() && (frame.hasQuantifier || frame.hasAlternation)) {
                            stack.last().hasQuantifier = true
                        }
                    }
                }
                '|' -> {
                    if (stack.isNotEmpty()) stack.last().hasAlternation = true
                    i++
                }
                '+', '*', '?', '{' -> {
                    if (stack.isNotEmpty()) stack.last().hasQuantifier = true
                    i++
                }
                else -> i++
            }
        }
        return false
    }

    fun compile(rule: UserRule): Compiled? {
        val key = rule.pattern + "\u0000" + rule.deadlineRegex.orEmpty()
        synchronized(cache) {
            if (cache.containsKey(key)) return cache[key]
            val deadlineRaw = rule.deadlineRegex?.takeIf { it.isNotBlank() }
            // 安全校验下沉到编译入口：旧版本规则 / 被篡改规则也无法绕过保存页校验（P1-2）
            val compiled = if (isPotentiallyDangerous(rule.pattern) ||
                (deadlineRaw != null && isPotentiallyDangerous(deadlineRaw))
            ) {
                null
            } else {
                runCatching {
                    val regex = Regex(rule.pattern)
                    val deadline = deadlineRaw?.let { runCatching { Regex(it) }.getOrNull() }
                    Compiled(
                        regex = regex,
                        deadlineRegex = deadline,
                        groupCount = regex.toPattern().matcher("").groupCount()
                    )
                }.getOrNull()
            }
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
