package com.example.pickup.data

import android.database.sqlite.SQLiteConstraintException
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface PickupDao {

    /** RemoteViewsFactory 在 Binder 线程运行，不能调用 suspend，因此提供同步查询 */
    @Query(
        """
        SELECT * FROM pickup_items
        WHERE status IN (:statuses)
        ORDER BY receivedAt DESC
        """
    )
    fun listSync(statuses: IntArray): List<PickupItem>

    @Query("SELECT * FROM pickup_items ORDER BY receivedAt DESC")
    fun observeAll(): Flow<List<PickupItem>>

    /** 严格唯一键查询 — dedupeKey 已在实体上标 unique */
    @Query("SELECT * FROM pickup_items WHERE dedupeKey = :key LIMIT 1")
    suspend fun findByDedupeKey(key: String): PickupItem?

    /**
     * 时间窗内同取件码的记录（走 codeNorm + receivedAt 复合索引）。
     * 入参必须是 [CodeNorm.key] 归一化后的值（去空白/横线，与 dedupeKey 同口径）。
     */
    @Query(
        "SELECT * FROM pickup_items WHERE codeNorm = :codeNorm AND receivedAt BETWEEN :from AND :to " +
            "ORDER BY receivedAt DESC"
    )
    suspend fun findByCodeWithin(codeNorm: String, from: Long, to: Long): List<PickupItem>

    @Query("SELECT MAX(receivedAt) FROM pickup_items")
    suspend fun latestReceivedAt(): Long?

    /** 按主键查询单条（编辑合并后用于回读最终落库结果） */
    @Query("SELECT * FROM pickup_items WHERE id = :id LIMIT 1")
    suspend fun findById(id: Long): PickupItem?

    /**
     * 仅更新包裹类型图标列：不重算 dedupeKey、不触碰状态与其它字段。
     * 返回受影响行数（0 表示条目已被删除/合并）。
     */
    @Query("UPDATE pickup_items SET iconId = :iconId WHERE id = :id")
    suspend fun setIcon(id: Long, iconId: String?): Int

    /**
     * 普通插入：仅在确认无同码记录时调用；使用 ABORT 而非 REPLACE，
     * 避免唯一键命中时静默删除旧行并更换自增 id（历史 REPLACE 会丢字段且 id 变化）。
     */
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun upsert(item: PickupItem): Long

    /** 撤销删除：按原主键回插条目，保留原 id 与全部业务字段 */
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertRestored(item: PickupItem): Long

    @Update
    suspend fun update(item: PickupItem)

    /**
     * 编辑后写入：若重算的 dedupeKey 命中另一条记录，不再直接删除冲突行，而是两行合一：
     * - 冲突行已取/归档 → 以冲突行为准保留其 id/状态，吸收本次编辑的字段；
     * - 否则以本次编辑行为准，吸收冲突行的非空补充字段；
     * 合并后删除被吸收的一行，返回最终保留的行 id。
     */
    @Transaction
    suspend fun updateMergingConflict(item: PickupItem): Long {
        val conflict = findByDedupeKey(item.dedupeKey)
        if (conflict == null || conflict.id == item.id) {
            update(item)
            return item.id
        }
        val conflictHandled = conflict.status == PickupItem.STATUS_TAKEN ||
            conflict.status == PickupItem.STATUS_ARCHIVED
        return if (conflictHandled) {
            val mergedTail = item.trackingTail ?: conflict.trackingTail
            val mergedKey = PickupRepository.dedupeKey(item.code, item.station, mergedTail, conflict.receivedAt)
            val merged = conflict.copy(
                code = item.code,
                codeNorm = item.codeNorm,
                station = item.station,
                cabinet = item.cabinet ?: conflict.cabinet,
                trackingTail = mergedTail,
                courier = item.courier ?: conflict.courier,
                deadline = listOfNotNull(item.deadline, conflict.deadline).maxOrNull(),
                pickupHint = if (item.deadline != null || conflict.deadline != null) {
                    null
                } else {
                    item.pickupHint ?: conflict.pickupHint
                },
                note = item.note ?: conflict.note,
                iconId = item.iconId ?: conflict.iconId,
                confidence = maxOf(item.confidence, conflict.confidence),
                dedupeKey = mergedKey
            )
            update(merged)
            deleteById(item.id)
            merged.id
        } else {
            val mergedTail = item.trackingTail ?: conflict.trackingTail
            val mergedKey = PickupRepository.dedupeKey(item.code, item.station, mergedTail, item.receivedAt)
            val merged = item.copy(
                cabinet = item.cabinet ?: conflict.cabinet,
                trackingTail = mergedTail,
                courier = item.courier ?: conflict.courier,
                deadline = listOfNotNull(item.deadline, conflict.deadline).maxOrNull(),
                pickupHint = if (item.deadline != null || conflict.deadline != null) {
                    null
                } else {
                    item.pickupHint ?: conflict.pickupHint
                },
                note = item.note ?: conflict.note,
                iconId = item.iconId ?: conflict.iconId,
                confidence = maxOf(item.confidence, conflict.confidence),
                dedupeKey = mergedKey
            )
            update(merged)
            deleteById(conflict.id)
            merged.id
        }
    }

    /**
     * 原子 upsert：先按 codeNorm 查找（当天时间窗），同码即合并；可带一个更早的兜底时间窗（跨天重复/催取）。
     *
     * 判定逻辑：
     *   1. 同 code + 同天 → 交给 onExisting 合并；
     *   2. 同天未命中且提供 fallbackFrom → 在 [fallbackFrom, to] 内再找：
     *      - reminder=true（催取/重发）→ 任意状态均可合并（合并保留原已取/归档状态，不复活）；
     *      - 非提醒 → 仅合并仍为 PENDING/UNCERTAIN 的记录（避免同码新包裹被旧件吞掉）；
     *   3. 仍无记录 → 插入新条目；若插入仍撞唯一键（dedupeKey 已存在），回查该行并合并。
     *
     * 合并安全：extras 仅在合并成功后才清理，并把 extras 中非空字段补进结果，
     * 不会出现「合并被跳过但同行已被删」的数据丢失；选 base 时已取/归档状态优先保留。
     */
    @Transaction
    suspend fun upsertIfCodeWithin(
        item: PickupItem,
        from: Long,
        to: Long,
        fallbackFrom: Long? = null,
        reminder: Boolean = false,
        onExisting: suspend (PickupItem) -> PickupItem?
    ): UpsertResult {
        var existingList = findByCodeWithin(item.codeNorm, from, to)
        if (existingList.isEmpty() && fallbackFrom != null && fallbackFrom < from) {
            val wide = findByCodeWithin(item.codeNorm, fallbackFrom, to)
            existingList = if (reminder) wide else wide.filter {
                it.status == PickupItem.STATUS_PENDING || it.status == PickupItem.STATUS_UNCERTAIN
            }
        }
        if (existingList.isEmpty()) {
            // 兜底：同码窗口未命中，但 dedupeKey 唯一键可能已存在（如历史数据/A+B 码格式差异）
            val byKey = findByDedupeKey(item.dedupeKey)
            if (byKey != null && (reminder || byKey.status == PickupItem.STATUS_PENDING ||
                    byKey.status == PickupItem.STATUS_UNCERTAIN)
            ) {
                existingList = listOf(byKey)
            }
        }
        if (existingList.isEmpty()) {
            return try {
                val id = upsert(item)
                if (id > 0) UpsertResult.Inserted(id) else UpsertResult.Skipped
            } catch (e: SQLiteConstraintException) {
                // 极端并发下"查→插"仍可能撞唯一索引：回查并合并，避免通知静默丢码
                val conflict = findByDedupeKey(item.dedupeKey) ?: return UpsertResult.Skipped
                mergeExisting(conflict, emptyList(), onExisting)
            }
        }

        val (base, extras) = pickBestBase(existingList)
        return mergeExisting(base, extras, onExisting)
    }

    private suspend fun mergeExisting(
        base: PickupItem,
        extras: List<PickupItem>,
        onExisting: suspend (PickupItem) -> PickupItem?
    ): UpsertResult {
        // 先合并：未产生新信息（Skipped）时不删除任何行
        val merged = onExisting(base) ?: return UpsertResult.Skipped
        val enriched = enrichFromExtras(merged, extras)
        // 先清理 extras 再更新，避免新 dedupeKey 与即将删除的 extras 唯一键冲突
        for (extra in extras) deleteById(extra.id)
        update(enriched)
        return UpsertResult.Updated(enriched.id)
    }

    /**
     * 从同码多行中选出保留的 base；状态保留优先级（已取/归档 > 待取 > 疑似）由
     * [PickupMergePolicy.statusScore] 决定，其次再比信息完整度与 receivedAt。
     */
    private fun pickBestBase(list: List<PickupItem>): Pair<PickupItem, List<PickupItem>> {
        fun score(it: PickupItem): Int =
            PickupMergePolicy.statusScore(it.status) * 20 +
                PickupMergePolicy.infoScore(it.courier, it.station, it.cabinet, it.trackingTail, it.deadline)
        val sorted = list.sortedWith(
            compareByDescending<PickupItem> { score(it) }.thenByDescending { it.receivedAt }
        )
        return sorted.first() to sorted.drop(1)
    }

    /** 把同码 extras 中非空的有效字段补进 base，避免清理重复行时丢信息 */
    private fun enrichFromExtras(base: PickupItem, extras: List<PickupItem>): PickupItem {
        if (extras.isEmpty()) return base
        var courier = base.courier
        var tail = base.trackingTail
        var cabinet = base.cabinet
        var deadline = base.deadline
        var station = base.station
        var confidence = base.confidence
        val iconId = base.iconId ?: extras.firstNotNullOfOrNull { it.iconId }
        for (e in extras) {
            if (courier.isNullOrBlank() && !e.courier.isNullOrBlank()) courier = e.courier
            if (tail.isNullOrBlank() && !e.trackingTail.isNullOrBlank()) tail = e.trackingTail
            if (cabinet.isNullOrBlank() && !e.cabinet.isNullOrBlank()) cabinet = e.cabinet
            deadline = listOfNotNull(deadline, e.deadline).maxOrNull()
            if (PickupMergePolicy.isGenericStation(station) &&
                !PickupMergePolicy.isGenericStation(e.station) &&
                e.station.length > station.length
            ) {
                station = e.station
            }
            confidence = maxOf(confidence, e.confidence)
        }
        val changed = courier != base.courier || tail != base.trackingTail || cabinet != base.cabinet ||
            deadline != base.deadline || station != base.station || confidence != base.confidence ||
            iconId != base.iconId
        if (!changed) return base
        val newKey = if (station != base.station || tail != base.trackingTail) {
            PickupRepository.dedupeKey(base.code, station, tail, base.receivedAt)
        } else {
            base.dedupeKey
        }
        return base.copy(
            courier = courier,
            trackingTail = tail,
            cabinet = cabinet,
            deadline = deadline,
            station = station,
            confidence = confidence,
            iconId = iconId,
            dedupeKey = newKey
        )
    }

    /** upsertIfCodeWithin 的结构化返回值 */
    sealed interface UpsertResult {
        data class Inserted(val rowId: Long) : UpsertResult
        data class Updated(val id: Long) : UpsertResult
        data object Skipped : UpsertResult
    }

    /** 回到待取（确认疑似/回退状态）：同时清空已取/归档时间戳，避免字段语义残留 */
    @Query("UPDATE pickup_items SET status = :status, takenAt = NULL, archivedAt = NULL WHERE id = :id")
    suspend fun setStatus(id: Long, status: Int)

    /**
     * 条件撤销状态变更：仅当当前状态仍等于 [expectedStatus] 时恢复状态与两个时间戳列，
     * 不整行覆盖业务字段；返回更新行数（0 表示期间条目状态已变化、无法撤销）。
     */
    @Query(
        "UPDATE pickup_items SET status = :status, takenAt = :takenAt, archivedAt = :archivedAt " +
            "WHERE id = :id AND status = :expectedStatus"
    )
    suspend fun restoreStatusIfMatches(
        id: Long,
        expectedStatus: Int,
        status: Int,
        takenAt: Long?,
        archivedAt: Long?
    ): Int

    /**
     * 标记已取：仅对「待取 / 疑似」状态生效；
     * 已取/归档条目不受影响，避免重复点击重置 takenAt 或把归档条目改回已取。
     */
    @Query("UPDATE pickup_items SET status = 1, takenAt = :now, archivedAt = NULL WHERE id = :id AND status IN (0, 3)")
    suspend fun markTakenIfOpen(id: Long, now: Long)

    @Query("UPDATE pickup_items SET status = 2, archivedAt = :now WHERE id = :id")
    suspend fun setStatusArchivedNow(id: Long, now: Long)

    @Query("DELETE FROM pickup_items WHERE id = :id")
    suspend fun deleteById(id: Long)

    /** 归档：已取且 takenAt < before（按"标记已取"计时，修正原按 receivedAt 的误归档） */
    @Query("UPDATE pickup_items SET status = 2, archivedAt = :now WHERE status = 1 AND takenAt IS NOT NULL AND takenAt < :before")
    suspend fun archiveTakenAt(before: Long, now: Long = System.currentTimeMillis())

    /** 清理：已归档且 archivedAt < before */
    @Query("DELETE FROM pickup_items WHERE status = 2 AND archivedAt IS NOT NULL AND archivedAt < :before")
    suspend fun purgeArchivedOlderThan(before: Long)

    @Query("DELETE FROM pickup_items")
    suspend fun clearAll()

    /** 全部取件记录条数（含待取、已取、已归档），用于清空前提示影响范围 */
    @Query("SELECT COUNT(*) FROM pickup_items")
    suspend fun countAll(): Int
}
