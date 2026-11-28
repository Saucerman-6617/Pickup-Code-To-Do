package com.example.pickup.data

import android.content.Context
import com.example.pickup.capture.NotificationText
import com.example.pickup.parse.ParseResult
import com.example.pickup.util.Hash
import com.example.pickup.widget.WidgetRefresher
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.TimeUnit

object PickupRepository {

    private val DAY = DateTimeFormatter.ofPattern("yyyyMMdd", Locale.CHINA)

    fun dao(context: Context): PickupDao = PickupDatabase.get(context).pickupDao()

    /** 同一驿站同一取件码同一天只记一条；不同尾号视为不同包裹 */
    fun dedupeKey(code: String, station: String, tail: String?, at: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val day = DAY.format(Instant.ofEpochMilli(at).atZone(zone))
        return Hash.sha256("${code.trim()}|${station.trim()}|${tail.orEmpty()}|$day")
    }

    suspend fun insertIfAbsent(context: Context, parsed: ParseResult, text: NotificationText): Boolean {
        if (parsed.confidence < 0.6f) return false
        val status = if (parsed.confidence >= 0.8f) {
            PickupItem.STATUS_PENDING
        } else {
            PickupItem.STATUS_UNCERTAIN
        }
        val item = PickupItem(
            code = parsed.code,
            station = parsed.station,
            cabinet = parsed.cabinet,
            trackingTail = parsed.trackingTail,
            courier = parsed.courier,
            sourcePkg = text.pkg,
            receivedAt = text.postTime,
            status = status,
            confidence = parsed.confidence,
            dedupeKey = dedupeKey(parsed.code, parsed.station, parsed.trackingTail, text.postTime),
            rawHash = Hash.sha256(text.merged.trim())
        )
        val id = dao(context).insert(item)
        if (id > 0) {
            AppSettings.get(context).lastCollectAt = System.currentTimeMillis()
        }
        return id > 0
    }

    /** 手动新增，返回 false 表示重复 */
    suspend fun addManual(
        context: Context,
        code: String,
        station: String,
        cabinet: String?,
        tail: String?,
        courier: String?
    ): Boolean {
        val now = System.currentTimeMillis()
        val item = PickupItem(
            code = code.trim(),
            station = station.trim(),
            cabinet = cabinet?.trim()?.ifBlank { null },
            trackingTail = tail?.trim()?.ifBlank { null },
            courier = courier?.trim()?.ifBlank { null },
            sourcePkg = "manual",
            receivedAt = now,
            status = PickupItem.STATUS_PENDING,
            confidence = 1f,
            dedupeKey = dedupeKey(code, station, tail, now),
            rawHash = Hash.sha256("manual|${code.trim()}|${station.trim()}")
        )
        val id = dao(context).insert(item)
        if (id > 0) WidgetRefresher.refresh(context)
        return id > 0
    }

    suspend fun markTaken(context: Context, id: Long) {
        dao(context).setStatus(id, PickupItem.STATUS_TAKEN)
        WidgetRefresher.refresh(context)
    }

    suspend fun markPending(context: Context, id: Long) {
        dao(context).setStatus(id, PickupItem.STATUS_PENDING)
        WidgetRefresher.refresh(context)
    }

    suspend fun confirmUncertain(context: Context, id: Long) {
        dao(context).setStatus(id, PickupItem.STATUS_PENDING)
        WidgetRefresher.refresh(context)
    }

    suspend fun archive(context: Context, id: Long) {
        dao(context).setStatus(id, PickupItem.STATUS_ARCHIVED)
        WidgetRefresher.refresh(context)
    }

    suspend fun ignoreUncertain(context: Context, id: Long) {
        dao(context).setStatus(id, PickupItem.STATUS_ARCHIVED)
        WidgetRefresher.refresh(context)
    }

    suspend fun update(context: Context, item: PickupItem) {
        dao(context).update(item)
        WidgetRefresher.refresh(context)
    }

    suspend fun delete(context: Context, id: Long) {
        dao(context).deleteById(id)
        WidgetRefresher.refresh(context)
    }

    suspend fun clearAll(context: Context) {
        dao(context).clearAll()
        WidgetRefresher.refresh(context)
    }

    /** 每日归档/清理：已取 7 天归档，归档数据按用户配置清理，不删除未取条目 */
    suspend fun runCleanup(context: Context) {
        val settings = AppSettings.get(context)
        val now = System.currentTimeMillis()
        val dao = dao(context)
        if (settings.autoArchiveTaken) {
            dao.archiveTaken(now - TimeUnit.DAYS.toMillis(7))
        }
        val days = settings.autoPurgeDays
        if (days > 0) {
            dao.purgeOld(now - TimeUnit.DAYS.toMillis(days.toLong()))
        }
        WidgetRefresher.refresh(context)
    }
}
