package com.example.pickup.data

/**
 * 取件码归一化口径（同码查询 codeNorm 与去重键 dedupeKey 必须共用同一公式）。
 *
 * 公式与历史 dedupeKey 保持一致：trim + lowercase，并忽略普通连字符 / EN DASH / EM DASH 与普通空格。
 * 不要随意扩展其它空白或横线，否则存量 dedupeKey 会与新口径失配。
 */
object CodeNorm {
    fun key(code: String): String =
        code.trim().lowercase()
            .replace('-', ' ')
            .replace('–', ' ')
            .replace('—', ' ')
            .replace(" ", "")
}
