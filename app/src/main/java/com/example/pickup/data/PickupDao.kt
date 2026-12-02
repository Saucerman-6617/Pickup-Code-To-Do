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

    @Query("SELECT * FROM pickup_items WHERE dedupeKey = :key LIMIT 1")
    suspend fun findByDedupeKey(key: String): PickupItem?

    /** 同一天内同取件码的记录，用于「同码不重复入库 / 信息更全时覆盖」校验 */
    @Query(
        "SELECT * FROM pickup_items WHERE code = :code AND receivedAt BETWEEN :from AND :to " +
            "ORDER BY receivedAt DESC"
    )
    suspend fun findByCodeWithin(code: String, from: Long, to: Long): List<PickupItem>

    @Query("SELECT MAX(receivedAt) FROM pickup_items")
    suspend fun latestReceivedAt(): Long?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(item: PickupItem): Long

    @Update
    suspend fun update(item: PickupItem)

    /**
     * 原子的 upsert：同一事务内先查同码记录，存在则调用 [onExisting] 生成合并后结果再 update；
     * 不存在则直接 insert。Room @Transaction 在 SQLite WAL 下保证串行，
     * 消除了 Repository 层 "先查后插" 的极窄竞态窗口。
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
        val existing = findByCodeWithin(item.code, from, to)
        return if (existing.isNotEmpty()) {
            val merged = onExisting(existing.first()) ?: return UpsertResult.Skipped
            update(merged)
            UpsertResult.Updated(merged.id)
        } else {
            val id = insert(item)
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

    @Query("DELETE FROM pickup_items WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("UPDATE pickup_items SET status = 2 WHERE status = 1 AND receivedAt < :before")
    suspend fun archiveTaken(before: Long)

    @Query("DELETE FROM pickup_items WHERE receivedAt < :before AND status IN (1, 2)")
    suspend fun purgeOld(before: Long)

    @Query("DELETE FROM pickup_items")
    suspend fun clearAll()
}
