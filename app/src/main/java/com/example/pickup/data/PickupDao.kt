package com.example.pickup.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.example.pickup.parse.PickupParser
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

    @Query("SELECT * FROM pickup_items WHERE status IN (:statuses) ORDER BY receivedAt DESC")
    fun observe(statuses: IntArray): Flow<List<PickupItem>>

    /** 严格唯一键查询 — dedupeKey 已在实体上标 unique */
    @Query("SELECT * FROM pickup_items WHERE dedupeKey = :key LIMIT 1")
    suspend fun findByDedupeKey(key: String): PickupItem?

    /**
     * 同一天内同取件码的记录（大小写不敏感匹配），用于「同码不重复入库 / 信息更全时覆盖」。
     * v1.1.11 起这是主要的同码查找路径——不再用 dedupeKey 精确匹配。
     */
    @Query(
        "SELECT * FROM pickup_items WHERE LOWER(code) = LOWER(:code) AND receivedAt BETWEEN :from AND :to " +
            "ORDER BY receivedAt DESC"
    )
    suspend fun findByCodeWithin(code: String, from: Long, to: Long): List<PickupItem>

    @Query("SELECT MAX(receivedAt) FROM pickup_items")
    suspend fun latestReceivedAt(): Long?

    /** 按 dedupeKey 做 upsert：存在则 update，不存在则 insert。冲突用 REPLACE 确保不撞唯一键 */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: PickupItem): Long

    @Update
    suspend fun update(item: PickupItem)

    /**
     * 编辑后写入：若重算的 dedupeKey 命中另一条记录，先删除冲突旧行再更新，
     * 避免唯一索引冲突抛 SQLiteConstraintException 导致 App 崩溃。
     * 编辑后字段相同即视为同一逻辑条目（code + station + tail + 当天），保留本次编辑结果。
     */
    @Transaction
    suspend fun updateMergingConflict(item: PickupItem) {
        val conflict = findByDedupeKey(item.dedupeKey)
        if (conflict != null && conflict.id != item.id) {
            deleteById(conflict.id)
        }
        update(item)
    }

    /**
     * 原子 upsert：先按 code 查找（同一天内），同码即合并。
     *
     * 判定逻辑（v1.1.11 起）：
     *   1. 同 code + 同天 → 找到已有记录（无论 station/tail 是否相同）→ 交给 onExisting 合并
     *      合并逻辑负责：station 取更长的地址、courier/tail/cabinet 补全空值、deadline 取更晚的
     *   2. 同 code 不存在 → 直接插入新条目
     *
     * R1 唯一索引冲突防护（v1.1.11 修复）：
     *   旧版本遗留同码重复数据（code 相同但 station/tail 不同 → dedupeKey 不同），
     *   合并后 station 可能与遗留行 station 相同 → dedupeKey 碰撞 → SQLiteConstraintException。
     *   修复：事务内先清理同码多余行，仅保留信息最完整的一条作为 base，再 merge + update。
     *
     * 事务内完成 find + delete extras + (update if exists | insert if absent)，Room @Transaction 在 SQLite WAL 下串行。
     *
     * @return Inserted(rowId) — 新建记录
     *         Updated(id)    — 已有记录，信息更全，已覆盖
     *         Skipped        — 已有记录且无新信息，跳过
     */
    @Transaction
    suspend fun upsertIfCodeWithin(
        item: PickupItem,
        from: Long,
        to: Long,
        onExisting: suspend (PickupItem) -> PickupItem?
    ): UpsertResult {
        // v1.1.11 修复：按 code 查找，同码即合并，不再依赖 dedupeKey 的 station/tail 精确匹配
        val existingList = findByCodeWithin(item.code, from, to)
        if (existingList.isEmpty()) {
            // 同 code 不存在：新条目
            val id = upsert(item)
            return if (id > 0) UpsertResult.Inserted(id) else UpsertResult.Skipped
        }

        // —— R1 修复：同码多余行清理 ——
        // 选一条"最佳 base"保留，删除其余同码行，避免 dedupeKey 唯一索引冲突
        val (base, extras) = pickBestBase(existingList)
        for (extra in extras) {
            deleteById(extra.id)
        }

        // 交给合并逻辑判断是否信息更全
        val merged = onExisting(base) ?: return UpsertResult.Skipped
        update(merged)
        return UpsertResult.Updated(merged.id)
    }

    /**
     * 从同码多行中选出"最佳 base"保留一条，其余作为 extras 删除。
     *
     * 优先级（按信息完整度打分，取最高分）：
     *   1. status 优先级：PENDING > UNCERTAIN > TAKEN > ARCHIVED
     *   2. 有 courier +2、有 tail +1、有 cabinet +1、有 deadline +1
     *   3. station 非 UNKNOWN 且非 generic +2
     *   4. 以上全部相同则取最新 receivedAt
     */
    private fun pickBestBase(list: List<PickupItem>): Pair<PickupItem, List<PickupItem>> {
        val GENERIC_STATION_WORDS = setOf(
            "代收点", "自提柜", "丰巢柜", "丰巢", "速递易", "云柜", "驿站", "代收",
            "快递柜", "快递驿站", "快递代收点", "快递代收"
        )
        fun isGeneric(name: String): Boolean {
            if (name == PickupParser.UNKNOWN_STATION) return true
            val stripped = GENERIC_STATION_WORDS.fold(name) { acc, w -> acc.replace(w, "") }.trim()
            return stripped.length <= 2
        }
        fun scoreStatus(status: Int): Int = when (status) {
            PickupItem.STATUS_PENDING -> 4
            PickupItem.STATUS_UNCERTAIN -> 3
            PickupItem.STATUS_TAKEN -> 2
            PickupItem.STATUS_ARCHIVED -> 1
            else -> 0
        }
        fun infoScore(it: PickupItem): Int {
            var s = scoreStatus(it.status) * 10
            if (!isGeneric(it.station)) s += 2
            if (it.courier != null) s += 2
            if (it.trackingTail != null) s += 1
            if (it.cabinet != null) s += 1
            if (it.deadline != null) s += 1
            return s
        }

        // 先按信息完整度降序；完整度相同时再取最新 receivedAt。
        // 不能把 receivedAt 折算后直接加进 infoScore——其量级（约 1700）会淹没上面的权重。
        val sorted = list.sortedWith(
            compareByDescending<PickupItem> { infoScore(it) }.thenByDescending { it.receivedAt }
        )
        return sorted.first() to sorted.drop(1)
    }

    /** upsertIfCodeWithin 的结构化返回值 */
    sealed interface UpsertResult {
        data class Inserted(val rowId: Long) : UpsertResult
        data class Updated(val id: Long) : UpsertResult
        data object Skipped : UpsertResult
    }

    @Query("UPDATE pickup_items SET status = :status WHERE id = :id")
    suspend fun setStatus(id: Long, status: Int)

    @Query("UPDATE pickup_items SET status = 1, takenAt = :now WHERE id = :id")
    suspend fun setStatusTakenNow(id: Long, now: Long)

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
