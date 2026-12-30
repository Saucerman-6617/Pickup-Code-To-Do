package com.example.pickup.data

import android.content.Context
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 用户主动删除条目后的「墓碑」记录：防止通知栏补偿 / 同日重放把刚删掉的条目重新入库。
 *
 * - 键 = rawHash + 本地日期，因此只拦截「同一条通知在同一天」的重放；次日同文案的新包裹不受影响；
 * - 24 小时过期，最多保留 100 条；
 * - 手动添加不走墓碑校验（用户明确输入不应被拦截）。
 */
object TombstoneStore {

    private const val PREFS_NAME = "pickup_tombstones"
    private const val KEY_ENTRIES = "entries"
    private const val SEP = "\u001F"
    private const val TTL_MS = 24L * 60 * 60 * 1000
    private const val MAX_ENTRIES = 100
    private val DAY_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd", Locale.ROOT)

    internal data class Entry(val createdAt: Long, val day: String, val rawHash: String)

    internal fun localDay(at: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        DAY_FORMAT.format(Instant.ofEpochMilli(at).atZone(zone))

    internal fun prune(entries: List<Entry>, now: Long): List<Entry> =
        entries.asSequence()
            .filter { now - it.createdAt in 0..TTL_MS }
            .sortedByDescending { it.createdAt }
            .take(MAX_ENTRIES)
            .toList()

    internal fun encode(entries: List<Entry>): String =
        entries.joinToString("\n") { "${it.createdAt}$SEP${it.day}$SEP${it.rawHash}" }

    internal fun parse(raw: String): List<Entry> =
        raw.lineSequence().mapNotNull { line ->
            val parts = line.split(SEP, limit = 3)
            if (parts.size != 3) return@mapNotNull null
            val createdAt = parts[0].toLongOrNull() ?: return@mapNotNull null
            Entry(createdAt, parts[1], parts[2])
        }.toList()

    internal fun contains(
        entries: List<Entry>,
        rawHash: String,
        receivedAt: Long,
        zone: ZoneId = ZoneId.systemDefault()
    ): Boolean {
        val day = localDay(receivedAt, zone)
        return entries.any { it.rawHash == rawHash && it.day == day }
    }

    fun record(
        context: Context,
        rawHash: String,
        receivedAt: Long,
        now: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault()
    ) {
        if (rawHash.isBlank()) return
        synchronized(this) {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val existing = parse(prefs.getString(KEY_ENTRIES, "").orEmpty())
            val entry = Entry(now, localDay(receivedAt, zone), rawHash)
            val pruned = prune(existing + entry, now)
            prefs.edit().putString(KEY_ENTRIES, encode(pruned)).commit()
        }
    }

    /** 撤销删除恢复条目后移除对应墓碑，允许后续通知重新合并到该条目 */
    fun remove(
        context: Context,
        rawHash: String,
        receivedAt: Long,
        zone: ZoneId = ZoneId.systemDefault()
    ) {
        if (rawHash.isBlank()) return
        synchronized(this) {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val existing = parse(prefs.getString(KEY_ENTRIES, "").orEmpty())
            val day = localDay(receivedAt, zone)
            val remaining = existing.filterNot { it.rawHash == rawHash && it.day == day }
            if (remaining.size != existing.size) {
                prefs.edit().putString(KEY_ENTRIES, encode(remaining)).commit()
            }
        }
    }

    fun isSuppressed(
        context: Context,
        rawHash: String,
        receivedAt: Long,
        now: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault()
    ): Boolean {
        if (rawHash.isBlank()) return false
        synchronized(this) {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val raw = prefs.getString(KEY_ENTRIES, "").orEmpty()
            val existing = parse(raw)
            val pruned = prune(existing, now)
            if (pruned.size != existing.size) {
                prefs.edit().putString(KEY_ENTRIES, encode(pruned)).commit()
            }
            return contains(pruned, rawHash, receivedAt, zone)
        }
    }
}
