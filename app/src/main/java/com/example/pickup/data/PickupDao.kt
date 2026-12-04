package com.example.pickup.data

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

    @Query("SELECT * FROM pickup_items WHERE status IN (:statuses) ORDER BY receivedAt DESC")
    fun observe(statuses: IntArray): Flow<List<PickupItem>>

    /** 严格唯一键查询 — dedupeKey 已在实体上标 unique */
    @Query("SELECT * FROM pickup_items WHERE dedupeKey = :key LIMIT 1")
    suspend fun findByDedupeKey(key: String): PickupItem?

    /**
     * 同一天内同取件码的记录，用于「同码不重复入库 / 信息更全时覆盖」的降级校验。
     * 注意：真正的去重主键是 dedupeKey（code+station+tail+date），这里是兜底。
     */
    @Query(
        "SELECT * FROM pickup_items WHERE code = :code AND receivedAt BETWEEN :from AND :to " +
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
     * 原子 upsert：
     *   1. 按 dedupeKey 精确匹配（这是实体上真正的唯一约束）
     *      —— 同码不同驿站/不同尾号 = 不同 dedupeKey = 新条目，不再被合并覆盖/丢弃
     *   2. 同码同驿站同尾号同天 = 同 dedupeKey = 命中，交给 onExisting 判断是否信息更全
     *   3. 事务内完成 find + (update if exists | insert if absent)，Room @Transaction 在 SQLite WAL 下串行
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
        val existing = findByDedupeKey(item.dedupeKey)
        return if (existing != null) {
            // 同 dedupeKey：是真正的同一条包裹（同码同站同尾同天），交给合并逻辑判断
            val merged = onExisting(existing) ?: return UpsertResult.Skipped
            update(merged)
            UpsertResult.Updated(merged.id)
        } else {
            // dedupeKey 不存在：新条目（可能是同码不同站/尾号/天），直接插入
            val id = upsert(item)
            if (id > 0) UpsertResult.Inserted(id) else UpsertResult.Skipped
        }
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

    @Query("DELETE FROM pickup_items WHERE receivedAt < :before AND status IN (1, 2)")
    suspend fun purgeOld(before: Long)

    @Query("DELETE FROM pickup_items")
    suspend fun clearAll()
}
