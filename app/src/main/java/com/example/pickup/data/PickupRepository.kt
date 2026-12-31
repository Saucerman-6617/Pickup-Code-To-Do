package com.example.pickup.data

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import android.database.sqlite.SQLiteFullException
import com.example.pickup.capture.NotificationText
import com.example.pickup.parse.ParseResult
import com.example.pickup.parse.PickupParser
import com.example.pickup.util.Hash
import com.example.pickup.util.runCatchingCancellable
import com.example.pickup.widget.WidgetRefresher
import kotlinx.coroutines.CancellationException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.TimeUnit

object PickupRepository {

    private val DAY = DateTimeFormatter.ofPattern("yyyyMMdd", Locale.CHINA)

    /** 跨天同码兜底合并窗口：滚动 72 小时（从通知时间向前回溯，不再按日历零点截断） */
    private const val ROLLING_FALLBACK_MS = 72L * 60 * 60 * 1000

    /** 兜底窗口起点：通知时间向前滚动 72 小时（纯函数，便于单测边界） */
    internal fun fallbackFromFor(at: Long): Long = at - ROLLING_FALLBACK_MS

    /** 手动录入来源标记：手动录入没有解析截止的能力，合并不允许清空已解析出的截止时间 */
    const val SOURCE_MANUAL = "manual"

    fun dao(context: Context): PickupDao = PickupDatabase.get(context).pickupDao()

    /**
     * 去重键：code(大小写归一) + station + tail + 日期
     * 同一驿站同一取件码同一天只记一条；不同尾号视为不同包裹（不同 dedupeKey → 新条目）
     */
    fun dedupeKey(code: String, station: String, tail: String?, at: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val day = DAY.format(Instant.ofEpochMilli(at).atZone(zone))
        // 去重时忽略横线差异：1-2-3456 与 123456 视为同一码（展示仍保留原格式）
        return Hash.sha256("${CodeNorm.key(code)}|${station.trim()}|${tail.orEmpty()}|$day")
    }

    suspend fun insertIfAbsent(context: Context, parsed: ParseResult, text: NotificationText): Boolean {
        if (parsed.confidence < 0.6f) return false
        val dao = dao(context)
        val zone = ZoneId.systemDefault()
        val rawHash = Hash.sha256(text.merged.trim())
        // 用户刚删除的同一条通知（同日重放 / 在栏补偿）不再复活；次日同文案不受影响
        if (TombstoneStore.isSuppressed(context, rawHash, text.postTime)) return false
        val (from, to) = dayRange(text.postTime, zone)
        val status = if (parsed.confidence >= 0.8f) {
            PickupItem.STATUS_PENDING
        } else {
            PickupItem.STATUS_UNCERTAIN
        }
        val item = PickupItem(
            code = parsed.code,
            codeNorm = normalizedCode(parsed.code),
            station = parsed.station,
            cabinet = parsed.cabinet,
            trackingTail = parsed.trackingTail,
            courier = parsed.courier,
            sourcePkg = text.pkg,
            receivedAt = text.postTime,
            status = status,
            confidence = parsed.confidence,
            dedupeKey = dedupeKey(parsed.code, parsed.station, parsed.trackingTail, text.postTime),
            rawHash = rawHash,
            deadline = parsed.deadlineMillis,
            pickupHint = parsed.pickupHintMillis
        )
        // upsertIfCodeWithin 同一 SQLite 事务内完成 find + (update if exists | insert if absent)，
        // 消除 Repository 层 "先查后插" 的极窄竞态窗口；跨天兜底用于催取/重发或跨午夜重发。
        val result = try {
            dao.upsertIfCodeWithin(
                item = item,
                from = from,
                to = to,
                fallbackFrom = fallbackFromFor(text.postTime),
                reminder = parsed.isReminder
            ) { existing ->
                mergeIfRicher(existing, parsed, text, zone)
            }
        } catch (e: SQLiteConstraintException) {
            // 极端并发下"查→插"仍可能撞唯一索引：回查 dedupeKey 并合并，避免通知静默丢码
            val conflict = dao.findByDedupeKey(item.dedupeKey)
            if (conflict != null) {
                mergeIfRicher(conflict, parsed, text, zone)?.let { dao.updateMergingConflict(it) }
                PickupDao.UpsertResult.Updated(conflict.id)
            } else {
                PickupDao.UpsertResult.Skipped
            }
        }
        // 无论 insert / update / skip 都刷新采集时间（skip 也是一次有效监听）
        AppSettings.get(context).lastCollectAt = System.currentTimeMillis()
        return result != PickupDao.UpsertResult.Skipped
    }

    /**
     * 同码记录合并：新解析结果逐字段补齐，驿站优先采用已知的新值。
     * 只要合并带来任何新信息（station / tail / courier / cabinet / deadline / confidence / 状态 之一变化）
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
        pickupHint = parsed.pickupHintMillis,
        zone = zone,
        promoteToPending = true
    )

    internal fun mergeFieldsIfRicher(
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
        pickupHint: Long? = null,
        zone: ZoneId = ZoneId.systemDefault(),
        promoteToPending: Boolean = true
    ): PickupItem? {
        // —— 合并后的值（用户手动编辑过的字段受保护，不被通知值覆盖，含显式清空为 null） ——
        val newCourier = if (existing.hasEdited(PickupItem.EDIT_COURIER)) {
            existing.courier
        } else {
            courier?.takeIf { it.isNotBlank() } ?: existing.courier     // null 不覆盖
        }
        val newTail = if (existing.hasEdited(PickupItem.EDIT_TAIL)) {
            existing.trackingTail
        } else {
            tail?.takeIf { it.isNotBlank() } ?: existing.trackingTail       // null 不覆盖
        }
        val newCode = if (existing.hasEdited(PickupItem.EDIT_CODE)) existing.code else code

        // cabinet：新值非空且非 generic 才保留；新值没提供且旧值是 generic → 清掉
        val newCabinetUseful = cabinet?.takeIf { it.isNotBlank() && !PickupMergePolicy.isGenericStation(it) }
        val finalCabinet = when {
            existing.hasEdited(PickupItem.EDIT_CABINET) -> existing.cabinet
            newCabinetUseful != null -> newCabinetUseful      // 新值有用 → 覆盖
            existing.cabinet != null && !PickupMergePolicy.isGenericStation(existing.cabinet) -> existing.cabinet  // 旧值有用 → 保留
            else -> null                                      // 都没用 → null
        }

        // station：只有新值"更具体"才更新
        val oldStationGeneric = PickupMergePolicy.isGenericStation(existing.station)
        val oldStationAddr = PickupMergePolicy.hasAddressDetail(existing.station)
        val newStationNonGeneric = station.isNotBlank() && station != PickupParser.UNKNOWN_STATION &&
            !PickupMergePolicy.isGenericStation(station)
        val newStationAddr = PickupMergePolicy.hasAddressDetail(station)
        val shouldUpdateStation = when {
            existing.hasEdited(PickupItem.EDIT_STATION) -> false
            !newStationNonGeneric -> false                                          // 新值 generic 或 UNKNOWN
            oldStationGeneric -> true                                              // 旧值 generic → 新值非 generic 覆盖
            newStationAddr && !oldStationAddr -> true                               // 新值有地址细节、旧值没有
            newStationAddr && oldStationAddr && station.length > existing.station.length -> true  // 都有地址但新值更长
            else -> false
        }
        val newStation = if (shouldUpdateStation) station else existing.station

        // deadline：新值非 null 取更晚的；
        // 新值为 null 时，仅当新来源置信度严格更高（更权威的干净消息，如脏推送后的短信）才清掉旧值，
        // 避免后到的低信息推送/提醒把有效截止时间清空。
        val newDeadline = when {
            existing.hasEdited(PickupItem.EDIT_DEADLINE) -> existing.deadline  // 手动设过/清空过，合并不得改回
            deadline != null -> if (existing.deadline == null || deadline > existing.deadline) deadline else existing.deadline
            existing.deadline == null -> null
            // 手动录入没有解析截止的能力，不能借 confidence=1f 清掉通知解析出的截止
            sourcePkg != SOURCE_MANUAL && confidence > existing.confidence + 0.0001f -> null
            else -> existing.deadline
        }

        // 软提示：硬截止存在时不保留；否则新值优先，其次沿用旧值
        val newPickupHint = when {
            existing.hasEdited(PickupItem.EDIT_DEADLINE) -> existing.pickupHint
            newDeadline != null -> null
            pickupHint != null -> pickupHint
            else -> existing.pickupHint
        }

        // 疑似记录收到更高置信度信息后晋升为待取（保留原 receivedAt）
        val promotedStatus = if (promoteToPending &&
            existing.status == PickupItem.STATUS_UNCERTAIN &&
            maxOf(existing.confidence, confidence) >= 0.8f
        ) PickupItem.STATUS_PENDING else existing.status

        // —— 判断是否真的有新信息 ——
        val anyStationImproved = newStation != existing.station
        val anyCourierImproved = newCourier != existing.courier
        val anyTailImproved = newTail != existing.trackingTail
        val anyCabinetImproved = finalCabinet != existing.cabinet   // 允许"从 generic 变成 null"也是改进
        val anyDeadlineImproved = newDeadline != existing.deadline
        val anyPickupHintImproved = newPickupHint != existing.pickupHint
        val anyConfidenceUp = confidence > existing.confidence + 0.0001f
        val anyStatusPromoted = promotedStatus != existing.status

        // 总体信息量对比：新值信息量不能比旧值少（t21: shop 信息更少 → 拒绝合并）
        val oldInfo = PickupMergePolicy.infoScore(
            existing.courier, existing.station, existing.cabinet, existing.trackingTail,
            existing.deadline, existing.pickupHint
        )
        val newInfo = PickupMergePolicy.infoScore(
            newCourier, newStation, finalCabinet, newTail, newDeadline, newPickupHint
        )
        if (newInfo < oldInfo) return null

        // 无任何可更新字段：跳过
        if (!anyStationImproved && !anyCourierImproved && !anyTailImproved &&
            !anyCabinetImproved && !anyDeadlineImproved && !anyPickupHintImproved &&
            !anyConfidenceUp && !anyStatusPromoted
        ) {
            return null
        }

        return existing.copy(
            code = newCode,
            codeNorm = normalizedCode(newCode),
            station = newStation,
            cabinet = finalCabinet,
            trackingTail = newTail,
            courier = newCourier,
            sourcePkg = sourcePkg.ifBlank { existing.sourcePkg },
            status = promotedStatus,
            confidence = maxOf(existing.confidence, confidence),
            dedupeKey = dedupeKey(newCode, newStation, newTail, existing.receivedAt, zone),
            rawHash = rawHash,
            deadline = newDeadline,
            pickupHint = newPickupHint
        )
    }

    private fun normalizedCode(code: String): String = CodeNorm.key(code)

    /** 本地日期的 [起, 止] 毫秒区间（按日历日计算，规避固定 24h 在 DST 时区的偏移） */
    private fun dayRange(at: Long, zone: ZoneId): Pair<Long, Long> {
        val date = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
        val from = date.atStartOfDay(zone).toInstant().toEpochMilli()
        val to = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1
        return from to to
    }

    private fun failReason(e: Throwable): String = when (e) {
        is SQLiteConstraintException -> "唯一键冲突"
        is SQLiteFullException -> "存储空间不足"
        else -> e.javaClass.simpleName
    }

    /** 手动新增结果，用于向用户提示保存失败的具体原因与已处理状态 */
    sealed interface AddResult {
        /** 新增成功 */
        data object Inserted : AddResult

        /** 同码记录已存在，但本次信息更完整，已覆盖更新 */
        data object Updated : AddResult

        /** 同码记录已存在且没有新增信息，未重复保存 */
        data object Duplicate : AddResult

        /** 同码记录已处于已取或已归档状态（status 为对应状态值），不会重新变为待取 */
        data class AlreadyHandled(val status: Int) : AddResult

        /** 数据库写入失败，reason 为具体错误类型 */
        data class Failed(val reason: String) : AddResult
    }

    /** 手动新增（含剪贴板导入），返回具体保存结果 */
    suspend fun addManual(
        context: Context,
        code: String,
        station: String,
        cabinet: String?,
        tail: String?,
        courier: String?,
        deadline: Long? = null,
        pickupHintMillis: Long? = null
    ): AddResult {
        val now = System.currentTimeMillis()
        val dao = dao(context)
        val zone = ZoneId.systemDefault()
        val trimmedCode = code.trim()
        // 驿站选填：空值统一落「未知驿站」占位，保证卡片/小组件展示一致
        val trimmedStation = station.trim().ifBlank { PickupParser.UNKNOWN_STATION }
        val trimmedCabinet = cabinet?.trim()?.ifBlank { null }
        val trimmedTail = tail?.trim()?.ifBlank { null }
        val trimmedCourier = courier?.trim()?.ifBlank { null }
        val (from, to) = dayRange(now, zone)
        val rawHash = Hash.sha256("manual|$trimmedCode|$trimmedStation")
        val effectiveHint = if (deadline != null) null else pickupHintMillis
        val item = PickupItem(
            code = trimmedCode,
            codeNorm = normalizedCode(trimmedCode),
            station = trimmedStation,
            cabinet = trimmedCabinet,
            trackingTail = trimmedTail,
            courier = trimmedCourier,
            sourcePkg = SOURCE_MANUAL,
            receivedAt = now,
            status = PickupItem.STATUS_PENDING,
            confidence = 1f,
            dedupeKey = dedupeKey(trimmedCode, trimmedStation, trimmedTail, now),
            rawHash = rawHash,
            deadline = deadline,
            pickupHint = effectiveHint
        )
        var handledStatus: Int? = null
        val result = try {
            dao.upsertIfCodeWithin(
                item = item,
                from = from,
                to = to,
                fallbackFrom = fallbackFromFor(now),
                reminder = false
            ) { existing ->
                if (existing.status == PickupItem.STATUS_TAKEN ||
                    existing.status == PickupItem.STATUS_ARCHIVED
                ) {
                    handledStatus = existing.status
                }
                mergeFieldsIfRicher(
                    existing = existing,
                    code = trimmedCode,
                    station = trimmedStation,
                    cabinet = trimmedCabinet,
                    tail = trimmedTail,
                    courier = trimmedCourier,
                    sourcePkg = SOURCE_MANUAL,
                    confidence = 1f,
                    rawHash = rawHash,
                    deadline = deadline,
                    pickupHint = effectiveHint,
                    zone = zone,
                    promoteToPending = true
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            return AddResult.Failed(failReason(e))
        }
        runCatchingCancellable { WidgetRefresher.refresh(context) }
        return when (result) {
            is PickupDao.UpsertResult.Inserted -> AddResult.Inserted
            is PickupDao.UpsertResult.Updated -> handledStatus?.let { AddResult.AlreadyHandled(it) } ?: AddResult.Updated
            PickupDao.UpsertResult.Skipped -> handledStatus?.let { AddResult.AlreadyHandled(it) } ?: AddResult.Duplicate
        }
    }

    /**
     * 仅保存包裹类型图标（null = 默认）。
     * 不走 update()：update() 会重算 codeNorm/dedupeKey 并触发 updateMergingConflict 跨行合并，
     * 仅改图标不需要也不应该经过那条路径。
     * @return false 表示条目已不存在（被删除/合并），调用方直接关闭弹窗即可，不提示错误
     */
    suspend fun setIcon(context: Context, id: Long, iconId: String?): Boolean {
        val normalized = ParcelIcon.persistKey(ParcelIcon.byKey(iconId))
        val rows = dao(context).setIcon(id, normalized)
        runCatchingCancellable { WidgetRefresher.refresh(context) }
        return rows > 0
    }

    suspend fun markTaken(context: Context, id: Long) {
        val dao = dao(context)
        // 仅待取/疑似可标记已取：已取条目重复点击不会重置 takenAt，归档条目也不会被改回已取
        dao.markTakenIfOpen(id, System.currentTimeMillis())
        WidgetRefresher.refresh(context)
    }

    suspend fun markPending(context: Context, id: Long) {
        dao(context).setStatus(id, PickupItem.STATUS_PENDING)
        WidgetRefresher.refresh(context)
    }

    /**
     * 撤销状态变更：仅按变更前的快照恢复状态与时间戳（takenAt/archivedAt），不覆盖业务字段。
     * 条件更新要求当前状态仍等于 [expectedStatus]，返回 false 表示期间条目已变化、无法撤销。
     */
    suspend fun restoreSnapshot(context: Context, item: PickupItem, expectedStatus: Int): Boolean {
        val changed = dao(context).restoreStatusIfMatches(
            id = item.id,
            expectedStatus = expectedStatus,
            status = item.status,
            takenAt = item.takenAt,
            archivedAt = item.archivedAt
        ) > 0
        WidgetRefresher.refresh(context)
        return changed
    }

    /**
     * 确认疑似条目加入待取：仅当当前状态仍为 STATUS_UNCERTAIN 时生效。
     * 返回 false 表示条目已被取/归档/删除或状态已变化，未做任何修改（防止已取/归档条目被复活）。
     */
    suspend fun confirmUncertain(context: Context, id: Long): Boolean {
        val changed = dao(context).confirmUncertainIfUncertain(id) > 0
        if (changed) WidgetRefresher.refresh(context)
        return changed
    }

    suspend fun archive(context: Context, id: Long) {
        dao(context).setStatusArchivedNow(id, System.currentTimeMillis())
        WidgetRefresher.refresh(context)
    }

    suspend fun ignoreUncertain(context: Context, id: Long) {
        dao(context).setStatusArchivedNow(id, System.currentTimeMillis())
        WidgetRefresher.refresh(context)
    }

    /**
     * 保存编辑结果，返回最终落库的记录（可能因 dedupeKey 冲突被合并到另一行）。
     * 编辑疑似条目后需要回读真实数据重新展示确认弹窗，因此返回值可能为 null（记录已被合并删除）。
     */
    suspend fun update(context: Context, item: PickupItem): PickupItem? {
        val dao = dao(context)
        val current = dao.findById(item.id)
        // UI 编辑后 code/station/tail 可能变了，重算 codeNorm/dedupeKey 避免键与字段失配
        val normalizedStation = item.station.trim().ifBlank { PickupParser.UNKNOWN_STATION }
        val trimmedCode = item.code.trim()
        // 记录本次实际改动的字段（含显式清空），后续通知合并时保护手工值（P1-1）
        val editedMask = if (current != null) {
            PickupMergePolicy.computeEditedMask(
                current,
                item.copy(code = trimmedCode, station = normalizedStation)
            )
        } else {
            item.editedMask
        }
        val updated = item.copy(
            code = trimmedCode,
            codeNorm = normalizedCode(trimmedCode),
            station = normalizedStation,
            // iconId 有专用写入路径 setIcon；编辑保存不得用旧快照覆盖编辑期间并发更新的图标（P2-4）
            iconId = current?.iconId ?: item.iconId,
            editedMask = editedMask,
            // 有硬截止时一律清空软提示，保证 deadline / pickupHint 互斥
            pickupHint = if (item.deadline != null) null else item.pickupHint,
            dedupeKey = dedupeKey(trimmedCode, normalizedStation, item.trackingTail, item.receivedAt)
        )
        // updateMergingConflict 在事务内处理与既有记录 dedupeKey 相同的情况（合并而非直接删除），
        // 避免唯一键冲突崩溃与历史状态丢失
        val finalId = dao.updateMergingConflict(updated)
        WidgetRefresher.refresh(context)
        return dao.findById(finalId)
    }

    suspend fun delete(context: Context, id: Long) {
        val dao = dao(context)
        val item = dao.findById(id)
        if (item != null && item.sourcePkg != SOURCE_MANUAL) {
            // 记录墓碑：防止通知栏补偿 / 同日重放把用户刚删掉的条目复活
            TombstoneStore.record(context, item.rawHash, item.receivedAt)
        }
        dao.deleteById(id)
        WidgetRefresher.refresh(context)
    }

    /**
     * 撤销删除：按原快照回插条目，并移除删除时写入的墓碑。
     * 返回 false 表示原条目已存在或同去重键记录已重新入库，无法恢复。
     */
    suspend fun restoreDeleted(context: Context, item: PickupItem): Boolean {
        val dao = dao(context)
        if (dao.findById(item.id) != null) return false
        val inserted = try {
            dao.insertRestored(item)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            return false
        }
        if (inserted <= 0L) return false
        if (item.sourcePkg != SOURCE_MANUAL) {
            TombstoneStore.remove(context, item.rawHash, item.receivedAt)
        }
        runCatchingCancellable { WidgetRefresher.refresh(context) }
        return true
    }

    suspend fun clearAll(context: Context) {
        // 记录清空水位线：清空前已发布的通知（通知栏补偿 / 重放）不得把刚清空的条目重新导入（P2-6）
        TombstoneStore.markClearedAll(context, System.currentTimeMillis())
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
