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
 * 用户自定义规则：DataStore 本地保存，格式为
 * name \u001F pattern \u001F codeGroup \u001F stationGroup，规则之间用 \u001E 分隔。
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

        private fun encode(rules: List<UserRule>): String = rules.joinToString("\u001E") { rule ->
            listOf(
                rule.name,
                rule.pattern,
                rule.codeGroup.toString(),
                rule.stationGroup?.toString().orEmpty()
            ).joinToString("\u001F")
        }

        private fun decode(raw: String): List<UserRule> {
            if (raw.isBlank()) return emptyList()
            return raw.split("\u001E").mapNotNull { line ->
                val parts = line.split("\u001F")
                if (parts.size < 4) return@mapNotNull null
                val codeGroup = parts[2].toIntOrNull() ?: return@mapNotNull null
                UserRule(
                    id = "U-${parts[0].hashCode()}",
                    name = parts[0],
                    pattern = parts[1],
                    codeGroup = codeGroup,
                    stationGroup = parts[3].toIntOrNull()
                )
            }
        }
    }
}
