package com.example.pickup.data

import android.content.Context
import com.example.pickup.capture.NotificationText
import com.example.pickup.parse.ParseResult
import com.example.pickup.parse.PickupParser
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
        val dao = dao(context)
        val zone = ZoneId.systemDefault()
        // 入库前校验：同一天内相同取件码只保留一条
        val from = startOfDay(text.postTime, zone)
        val to = from + TimeUnit.DAYS.toMillis(1) - 1
        val existing = dao.findByCodeWithin(parsed.code.trim(), from, to)
        if (existing.isNotEmpty()) {
            // 已有同码记录：信息更全时用新解析结果覆盖原记录（状态保持不变），否则不生成
            val merged = mergeIfRicher(existing.first(), parsed, text, zone) ?: return false
            dao.update(merged)
            AppSettings.get(context).lastCollectAt = System.currentTimeMillis()
            return true
        }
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
            rawHash = Hash.sha256(text.merged.trim()),
            deadline = parsed.deadlineMillis
        )
        val id = dao.insert(item)
        if (id > 0) {
            AppSettings.get(context).lastCollectAt = System.currentTimeMillis()
        }
        return id > 0
    }

    /**
     * 同码记录合并：新解析结果逐字段补齐，驿站优先采用已知的新值。
     * 若合并没有带来任何新信息则返回 null（表示不生成新记录）。
     */
    internal fun mergeIfRicher(
        existing: PickupItem,
        parsed: ParseResult,
        text: NotificationText,
        zone: ZoneId = ZoneId.systemDefault()
    ): PickupItem? = mergeFieldsIfRicher(
        existing = existing,
        code = parsed.code,
        station = parsed.station,
        cabinet = parsed.cabinet,
        tail = parsed.trackingTail,
        courier = parsed.courier,
        sourcePkg = text.pkg,
        confidence = parsed.confidence,
        rawHash = Hash.sha256(text.merged.trim()),
        deadline = parsed.deadlineMillis,
        zone = zone
    )

    private fun mergeFieldsIfRicher(
        existing: PickupItem,
        code: String,
        station: String,
        cabinet: String?,
        tail: String?,
        courier: String?,
        sourcePkg: String,
        confidence: Float,
        rawHash: String,
        deadline: Long?,
        zone: ZoneId = ZoneId.systemDefault()
    ): PickupItem? {
        // 合并后的值：station/courier/tail 新值优先，缺失时兜底旧值
        val newStation = if (station.isNotBlank() && station != PickupParser.UNKNOWN_STATION) station else existing.station
        val newTail = tail?.takeIf { it.isNotBlank() } ?: existing.trackingTail
        val newCourier = courier?.takeIf { it.isNotBlank() } ?: existing.courier
        // 易误识别字段（cabinet/deadline）：只取新解析结果，不保留旧值
        // — 防止旧通知（如 App 推送模板语）解析出的脏数据被新通知（干净 SMS）覆盖不掉
        val newCabinet = cabinet?.takeIf { it.isNotBlank() }
        val newDeadline = deadline

        // 核心分比较用纯新解析值（不兜底旧值），判断的是"新通知本身是否更可信"
        // 而不是"合并后是否更全"。否则购物 App 通知（无 courier）会因为旧记录有 courier 而被误判为同核心分
        val rawCoreNow = coreCompleteness(courier, tail, station)
        val coreOld = coreCompleteness(existing.courier, existing.trackingTail, existing.station)
        val stationChanged = newStation != existing.station

        if (rawCoreNow < coreOld) return null                         // 新通知核心信息更差：不覆盖
        if (rawCoreNow == coreOld && !stationChanged) return null     // 核心分相同且 station 未变：不覆盖

        return existing.copy(
            code = code,
            station = newStation,
            cabinet = newCabinet,
            trackingTail = newTail,
            courier = newCourier,
            sourcePkg = sourcePkg.ifBlank { existing.sourcePkg },
            confidence = maxOf(existing.confidence, confidence),
            dedupeKey = dedupeKey(code, newStation, newTail, existing.receivedAt, zone),
            rawHash = rawHash,
            deadline = newDeadline
        )
    }

    /** 核心字段完整度：快递公司 / 运单尾号 / 已知驿站 各计 1 分；cabinet/deadline 不计（易误识别） */
    private fun coreCompleteness(courier: String?, tail: String?, station: String): Int =
        (if (!courier.isNullOrBlank()) 1 else 0) +
            (if (!tail.isNullOrBlank()) 1 else 0) +
            (if (station.isNotBlank() && station != PickupParser.UNKNOWN_STATION) 1 else 0)

    private fun startOfDay(at: Long, zone: ZoneId): Long =
        Instant.ofEpochMilli(at).atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()

    /** 手动新增结果，用于向用户提示保存失败的具体原因 */
    sealed interface AddResult {
        /** 新增成功 */
        data object Inserted : AddResult

        /** 同码记录已存在，但本次信息更完整，已覆盖更新 */
        data object Updated : AddResult

        /** 同码记录已存在且没有新增信息，未重复保存 */
        data object Duplicate : AddResult

        /** 数据库写入失败 */
        data object Failed : AddResult
    }

    /** 手动新增（含剪贴板导入），返回具体保存结果 */
    suspend fun addManual(
        context: Context,
        code: String,
        station: String,
        cabinet: String?,
        tail: String?,
        courier: String?,
        deadline: Long? = null
    ): AddResult {
        val now = System.currentTimeMillis()
        val dao = dao(context)
        val zone = ZoneId.systemDefault()
        val trimmedCode = code.trim()
        val trimmedStation = station.trim()
        val trimmedCabinet = cabinet?.trim()?.ifBlank { null }
        val trimmedTail = tail?.trim()?.ifBlank { null }
        val trimmedCourier = courier?.trim()?.ifBlank { null }
        // 入库前校验：同一天内相同取件码只保留一条
        val from = startOfDay(now, zone)
        val to = from + TimeUnit.DAYS.toMillis(1) - 1
        val existing = dao.findByCodeWithin(trimmedCode, from, to)
        if (existing.isNotEmpty()) {
            val merged = mergeFieldsIfRicher(
                existing = existing.first(),
                code = trimmedCode,
                station = trimmedStation,
                cabinet = trimmedCabinet,
                tail = trimmedTail,
                courier = trimmedCourier,
                sourcePkg = "manual",
                confidence = 1f,
                rawHash = Hash.sha256("manual|$trimmedCode|$trimmedStation"),
                deadline = deadline,
                zone = zone
            ) ?: return AddResult.Duplicate
            dao.update(merged)
            WidgetRefresher.refresh(context)
            return AddResult.Updated
        }
        val item = PickupItem(
            code = trimmedCode,
            station = trimmedStation,
            cabinet = trimmedCabinet,
            trackingTail = trimmedTail,
            courier = trimmedCourier,
            sourcePkg = "manual",
            receivedAt = now,
            status = PickupItem.STATUS_PENDING,
            confidence = 1f,
            dedupeKey = dedupeKey(trimmedCode, trimmedStation, trimmedTail, now),
            rawHash = Hash.sha256("manual|$trimmedCode|$trimmedStation"),
            deadline = deadline
        )
        val id = dao.insert(item)
        return if (id > 0) {
            WidgetRefresher.refresh(context)
            AddResult.Inserted
        } else {
            AddResult.Failed
        }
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
