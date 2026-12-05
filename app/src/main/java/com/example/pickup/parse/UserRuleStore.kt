package com.example.pickup.parse

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.userRuleDataStore by preferencesDataStore(name = "user_rules")

/**
 * 用户自定义规则：DataStore 本地保存。
 *
 * 编码格式：name \u001F pattern \u001F codeGroup \u001F stationGroup \u001F deadlineRegex \u001F deadlineGroup \u001F id
 * 规则之间用 \u001E 分隔。字段内出现的 \u001F/\u001E/\u005C 会被转义（\\f/\\r/\\b）。
 */
class UserRuleStore(context: Context) {

    private val appContext = context.applicationContext

    val rules: Flow<List<UserRule>> = appContext.userRuleDataStore.data.map { prefs ->
        decode(prefs[KEY].orEmpty())
    }

    suspend fun current(): List<UserRule> = rules.first()

    suspend fun save(rules: List<UserRule>) {
        appContext.userRuleDataStore.edit { prefs ->
            prefs[KEY] = encode(rules)
        }
    }

    companion object {
        private val KEY = stringPreferencesKey("rules")

        // 转义分隔符 U+001F (field sep) / U+001E (record sep) / \ (escape char)
        private const val ESC = '\\'
        private const val FSEP = '\u001F'
        private const val RSEP = '\u001E'

        private fun escape(s: String): String = s
            .replace("\\", "\\b")   // 先转义转义符本身
            .replace("\u001E", "\\r")
            .replace("\u001F", "\\f")

        private fun unescape(s: String): String {
            val sb = StringBuilder()
            var i = 0
            while (i < s.length) {
                val c = s[i]
                if (c == ESC && i + 1 < s.length) {
                    val next = s[i + 1]
                    sb.append(when (next) {
                        'b' -> '\\'
                        'r' -> '\u001E'
                        'f' -> '\u001F'
                        else -> next  // 未知转义保留原字符
                    })
                    i += 2
                } else {
                    sb.append(c)
                    i++
                }
            }
            return sb.toString()
        }

        private fun encode(rules: List<UserRule>): String = rules.joinToString(RSEP.toString()) { rule ->
            listOf(
                escape(rule.name),
                escape(rule.pattern),
                rule.codeGroup.toString(),
                rule.stationGroup?.toString().orEmpty(),
                escape(rule.deadlineRegex.orEmpty()),
                rule.deadlineGroup?.toString().orEmpty(),
                escape(rule.id)
            ).joinToString(FSEP.toString())
        }

        private fun decode(raw: String): List<UserRule> {
            if (raw.isBlank()) return emptyList()
            return raw.split(RSEP).mapNotNull { line ->
                val parts = line.split(FSEP)
                if (parts.size < 4) return@mapNotNull null
                val codeGroup = parts[2].toIntOrNull() ?: return@mapNotNull null
                val name = unescape(parts[0])
                val pattern = unescape(parts[1])
                val stationGroup = parts[3].toIntOrNull()
                val deadlineRegex = if (parts.size > 4 && parts[4].isNotBlank()) unescape(parts[4]) else null
                val deadlineGroup = if (parts.size > 5 && parts[5].isNotBlank()) parts[5].toIntOrNull() else null
                // 持久化 id 优先（同名规则也能区分）；老数据无 id 字段，回退按名称生成保持兼容
                val id = if (parts.size > 6 && parts[6].isNotBlank()) unescape(parts[6]) else "U-$name"
                UserRule(
                    id = id,
                    name = name,
                    pattern = pattern,
                    codeGroup = codeGroup,
                    stationGroup = stationGroup,
                    deadlineRegex = deadlineRegex,
                    deadlineGroup = deadlineGroup
                )
            }
        }
    }
}
