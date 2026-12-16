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

    /**
     * 去重键：code(大小写归一) + station + tail + 日期
     * 同一驿站同一取件码同一天只记一条；不同尾号视为不同包裹（不同 dedupeKey → 新条目）
     */
    fun dedupeKey(code: String, station: String, tail: String?, at: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val day = DAY.format(Instant.ofEpochMilli(at).atZone(zone))
        return Hash.sha256("${code.trim().lowercase()}|${station.trim()}|${tail.orEmpty()}|$day")
    }

    suspend fun insertIfAbsent(context: Context, parsed: ParseResult, text: NotificationText): Boolean {
        if (parsed.confidence < 0.6f) return false
        val dao = dao(context)
        val zone = ZoneId.systemDefault()
        val from = startOfDay(text.postTime, zone)
        val to = from + TimeUnit.DAYS.toMillis(1) - 1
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
        // upsertIfCodeWithin 同一 SQLite 事务内完成 find + (update if exists | insert if absent)，
        // 消除 Repository 层 "先查后插" 的极窄竞态窗口。
        val rowId = dao.upsertIfCodeWithin(item, from, to) { existing ->
            mergeIfRicher(existing, parsed, text, zone)
        }
        // 无论 insert / update / skip 都刷新采集时间（skip 也是一次有效监听）
        AppSettings.get(context).lastCollectAt = System.currentTimeMillis()
        return rowId != PickupDao.UpsertResult.Skipped
    }

    /**
     * 同码记录合并：新解析结果逐字段补齐，驿站优先采用已知的新值。
     * 只要合并带来任何新信息（station / tail / courier / cabinet / deadline / confidence 之一变化）
     * 就返回合并结果；完全无新信息才返回 null。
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
        // GENERIC_STATION_WORDS：纯通用词（去掉后 ≤2 字即为 generic），
        // 如"代收点""自提柜""驿站"等没有具体位置的站点名
        val GENERIC_STATION_WORDS = setOf(
            "代收点", "自提柜", "丰巢柜", "丰巢", "速递易", "云柜", "驿站", "代收",
            "快递柜", "快递驿站", "快递代收点", "快递代收"
        )
        // GENERIC_COURIERS：平台/柜机品牌，不是实际承运商（丰巢≠顺丰、菜鸟≠中通）
        val GENERIC_COURIERS = setOf("丰巢", "菜鸟", "速递易", "云柜")
        // ADDRESS_WORDS：表示站点是地址级别（真正具体）的关键词
        val ADDRESS_WORDS = setOf(
            "路", "街", "大道", "西路", "东路", "南路", "北路", "号", "栋", "号楼",
            "楼", "小区", "花园", "公寓", "城", "镇", "广场", "大厦", "商厦", "中心"
        )
        fun isGenericStation(name: String): Boolean {
            if (name == PickupParser.UNKNOWN_STATION) return true
            val stripped = GENERIC_STATION_WORDS.fold(name) { acc, w -> acc.replace(w, "") }.trim()
            return stripped.length <= 2
        }
        fun hasAddressDetail(name: String): Boolean = ADDRESS_WORDS.any { name.contains(it) }

        // —— 合并后的值 ——
        val newCourier = courier?.takeIf { it.isNotBlank() } ?: existing.courier     // null 不覆盖
        val newTail = tail?.takeIf { it.isNotBlank() } ?: existing.trackingTail       // null 不覆盖

        // cabinet：新值非空且非 generic 才保留；新值没提供且旧值是 generic → 清掉
        val newCabinetUseful = cabinet?.takeIf { it.isNotBlank() && !isGenericStation(it) }
        val finalCabinet = when {
            newCabinetUseful != null -> newCabinetUseful      // 新值有用 → 覆盖
            existing.cabinet != null && !isGenericStation(existing.cabinet) -> existing.cabinet  // 旧值有用 → 保留
            else -> null                                      // 都没用 → null
        }

        // station：只有新值"更具体"才更新
        val oldStationGeneric = isGenericStation(existing.station)
        val oldStationAddr = hasAddressDetail(existing.station)
        val newStationNonGeneric = station.isNotBlank() && station != PickupParser.UNKNOWN_STATION && !isGenericStation(station)
        val newStationAddr = hasAddressDetail(station)
        val shouldUpdateStation = when {
            !newStationNonGeneric -> false                                          // 新值 generic 或 UNKNOWN
            oldStationGeneric -> true                                              // 旧值 generic → 新值非 generic 覆盖
            newStationAddr && !oldStationAddr -> true                               // 新值有地址细节、旧值没有
            newStationAddr && oldStationAddr && station.length > existing.station.length -> true  // 都有地址但新值更长
            else -> false
        }
        val newStation = if (shouldUpdateStation) station else existing.station

        // deadline：新值为 null → 清掉旧值（后到的干净通知没提截止 = 旧值可能是模板误解析）
        // 新值非 null 时，取更晚的那个
        val newDeadline = when {
            deadline == null -> null
            existing.deadline == null -> deadline
            deadline > existing.deadline -> deadline
            else -> existing.deadline
        }

        // —— 判断是否真的有新信息 ——
        val anyStationImproved = newStation != existing.station
        val anyCourierImproved = newCourier != existing.courier
        val anyTailImproved = newTail != existing.trackingTail
        val anyCabinetImproved = finalCabinet != existing.cabinet   // 允许"从 generic 变成 null"也是改进
        val anyDeadlineImproved = newDeadline != existing.deadline
        val anyConfidenceUp = confidence > existing.confidence + 0.0001f

        // 总体信息量对比：新值信息量不能比旧值少（t21: shop 信息更少 → 拒绝合并）
        val infoContentOf = { c: String?, s: String, ca: String?, t: String?, d: Long? ->
            var c2 = 0
            if (s != PickupParser.UNKNOWN_STATION && !isGenericStation(s)) c2 += 2
            if (c != null) c2 += if (c in GENERIC_COURIERS) 1 else 2   // generic courier 1 分，具体承运商 2 分
            if (t != null) c2 += 1
            if (ca != null) c2 += 1
            if (d != null) c2 += 1
            c2
        }
        val oldInfo = infoContentOf(existing.courier, existing.station, existing.cabinet, existing.trackingTail, existing.deadline)
        val newInfo = infoContentOf(newCourier, newStation, finalCabinet, newTail, newDeadline)
        if (newInfo < oldInfo) return null

        // 无任何可更新字段：跳过
        if (!anyStationImproved && !anyCourierImproved && !anyTailImproved &&
            !anyCabinetImproved && !anyDeadlineImproved && !anyConfidenceUp) {
            return null
        }

        return existing.copy(
            code = code,
            station = newStation,
            cabinet = finalCabinet,
            trackingTail = newTail,
            courier = newCourier,
            sourcePkg = sourcePkg.ifBlank { existing.sourcePkg },
            confidence = maxOf(existing.confidence, confidence),
            dedupeKey = dedupeKey(code, newStation, newTail, existing.receivedAt, zone),
            rawHash = rawHash,
            deadline = newDeadline  // null 就保留 null（干净后到通知没提截止 → 清掉旧值）
        )
    }

    /** 核心字段完整度：快递公司 / 运单尾号 / 已知驿站 各计 1 分 */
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
        val from = startOfDay(now, zone)
        val to = from + TimeUnit.DAYS.toMillis(1) - 1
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
        val result = runCatching {
            dao.upsertIfCodeWithin(item, from, to) { existing ->
                mergeFieldsIfRicher(
                    existing = existing,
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
                )
            }
        }.getOrNull() ?: return AddResult.Failed
        runCatching { WidgetRefresher.refresh(context) }
        return when (result) {
            is PickupDao.UpsertResult.Inserted -> AddResult.Inserted
            is PickupDao.UpsertResult.Updated -> AddResult.Updated
            PickupDao.UpsertResult.Skipped -> AddResult.Duplicate
        }
    }

    suspend fun markTaken(context: Context, id: Long) {
        val dao = dao(context)
        dao.setStatusTakenNow(id, System.currentTimeMillis())
        WidgetRefresher.refresh(context)
    }

    suspend fun markPending(context: Context, id: Long) {
        dao(context).setStatus(id, PickupItem.STATUS_PENDING)
        WidgetRefresher.refresh(context)
    }

    /** 撤销状态变更：按变更前的条目快照精确还原状态与时间戳（takenAt/archivedAt） */
    suspend fun restoreSnapshot(context: Context, item: PickupItem) {
        dao(context).update(item)
        WidgetRefresher.refresh(context)
    }

    suspend fun confirmUncertain(context: Context, id: Long) {
        dao(context).setStatus(id, PickupItem.STATUS_PENDING)
        WidgetRefresher.refresh(context)
    }

    suspend fun archive(context: Context, id: Long) {
        dao(context).setStatusArchivedNow(id, System.currentTimeMillis())
        WidgetRefresher.refresh(context)
    }

    suspend fun ignoreUncertain(context: Context, id: Long) {
        dao(context).setStatusArchivedNow(id, System.currentTimeMillis())
        WidgetRefresher.refresh(context)
    }

    suspend fun update(context: Context, item: PickupItem) {
        // UI 编辑后 code/station/tail 可能变了，重算 dedupeKey 避免键与字段失配
        val updated = item.copy(
            dedupeKey = dedupeKey(item.code, item.station, item.trackingTail, item.receivedAt)
        )
        // updateMergingConflict 在事务内处理与既有记录 dedupeKey 相同的情况，避免唯一键冲突崩溃
        dao(context).updateMergingConflict(updated)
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

    suspend fun countAll(context: Context): Int = dao(context).countAll()

    /**
     * 每日归档/清理：
     *   1. 已取满 7 天（按 takenAt 计，修正了原按 receivedAt 的 B-12）归档
     *   2. 归档数据按用户配置清理（autoPurgeDays 天前）
     * 未取条目不清理。
     */
    suspend fun runCleanup(context: Context) {
        val settings = AppSettings.get(context)
        val now = System.currentTimeMillis()
        val dao = dao(context)
        if (settings.autoArchiveTaken) {
            dao.archiveTakenAt(now - TimeUnit.DAYS.toMillis(7))
        }
        val days = settings.autoPurgeDays
        if (days > 0) {
            dao.purgeArchivedOlderThan(now - TimeUnit.DAYS.toMillis(days.toLong()))
        }
        WidgetRefresher.refresh(context)
    }
}
