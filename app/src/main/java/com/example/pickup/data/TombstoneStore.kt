package com.example.pickup.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
    private const val KEY_CLEARED_AT = "cleared_at"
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

    /**
     * 清空水位线判定：清空动作发生时已发布（receivedAt ≤ clearedAt）的通知视为已被清空，
     * 不得经通知栏补偿 / 重放重新入库；清空之后新到的通知不受影响。
     */
    internal fun isClearedByWatermark(receivedAt: Long, clearedAt: Long): Boolean =
        clearedAt > 0L && receivedAt <= clearedAt

    suspend fun record(
        context: Context,
        rawHash: String,
        receivedAt: Long,
        now: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault()
    ) {
        if (rawHash.isBlank()) return
        withContext(Dispatchers.IO) {
            synchronized(this@TombstoneStore) {
                val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val existing = parse(prefs.getString(KEY_ENTRIES, "").orEmpty())
                val entry = Entry(now, localDay(receivedAt, zone), rawHash)
                val pruned = prune(existing + entry, now)
                // 已在 IO 线程，用 apply 异步落盘，避免同步 commit 阻塞主线程（P2-6）
                prefs.edit().putString(KEY_ENTRIES, encode(pruned)).apply()
            }
        }
    }

    /** 撤销删除恢复条目后移除对应墓碑，允许后续通知重新合并到该条目 */
    suspend fun remove(
        context: Context,
        rawHash: String,
        receivedAt: Long,
        zone: ZoneId = ZoneId.systemDefault()
    ) {
        if (rawHash.isBlank()) return
        withContext(Dispatchers.IO) {
            synchronized(this@TombstoneStore) {
                val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val existing = parse(prefs.getString(KEY_ENTRIES, "").orEmpty())
                val day = localDay(receivedAt, zone)
                val remaining = existing.filterNot { it.rawHash == rawHash && it.day == day }
                if (remaining.size != existing.size) {
                    prefs.edit().putString(KEY_ENTRIES, encode(remaining)).apply()
                }
            }
        }
    }

    /** 记录「清空全部记录」时间水位线：用于拦截清空前活跃通知在补偿/重放时复活条目 */
    suspend fun markClearedAll(context: Context, now: Long = System.currentTimeMillis()) {
        withContext(Dispatchers.IO) {
            synchronized(this@TombstoneStore) {
                val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                prefs.edit().putLong(KEY_CLEARED_AT, now).apply()
            }
        }
    }

    suspend fun isSuppressed(
        context: Context,
        rawHash: String,
        receivedAt: Long,
        now: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault()
    ): Boolean {
        if (rawHash.isBlank()) return false
        return withContext(Dispatchers.IO) {
            synchronized(this@TombstoneStore) {
                val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                if (isClearedByWatermark(receivedAt, prefs.getLong(KEY_CLEARED_AT, 0L))) return@withContext true
                val raw = prefs.getString(KEY_ENTRIES, "").orEmpty()
                val existing = parse(raw)
                val pruned = prune(existing, now)
                if (pruned.size != existing.size) {
                    prefs.edit().putString(KEY_ENTRIES, encode(pruned)).apply()
                }
                contains(pruned, rawHash, receivedAt, zone)
            }
        }
    }
}
