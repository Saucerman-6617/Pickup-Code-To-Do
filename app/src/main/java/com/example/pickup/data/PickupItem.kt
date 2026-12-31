package com.example.pickup.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "pickup_items",
    indices = [
        Index(value = ["dedupeKey"], unique = true),
        // 同码查询（codeNorm = CodeNorm.key(code) + receivedAt 区间）走复合索引
        Index(value = ["codeNorm", "receivedAt"])
    ]
)
data class PickupItem(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    /** 取件码，如 "16-4-0831"、"883726" */
    val code: String,
    /** 取件码规范化值（CodeNorm.key：去空白/横线并小写），仅用于同码查询索引，不用于展示 */
    val codeNorm: String = "",
    /** 驿站/柜名 */
    val station: String,
    /** 货架号 / 区号 / 柜号 */
    val cabinet: String? = null,
    /** 运单尾号，用于同柜多件区分 */
    val trackingTail: String? = null,
    /** 快递公司 */
    val courier: String? = null,
    /** 通知来源包名（仅用于展示角标与排查） */
    val sourcePkg: String,
    /** 通知 postTime / 解析时间 */
    val receivedAt: Long,
    /** 0=待取 1=已取 2=已归档 3=疑似待确认 */
    val status: Int = STATUS_PENDING,
    /** 解析置信度 0..1 */
    val confidence: Float = 1f,
    /** sha256(code + station + 当天日期 + trackingTail) */
    val dedupeKey: String,
    /** 通知文本规范化后的哈希，绝不存原文 */
    val rawHash: String,
    /** 取件截止时间毫秒（自动识别或手动录入）；null 表示未设截止 */
    val deadline: Long? = null,
    /** 软提示时间毫秒（门店营业/建议取件时间，不参与逾期判定）；null 表示无提示 */
    val pickupHint: Long? = null,
    val note: String? = null,
    /** 标记为"已取"的时间戳（用于归档计时）；null 表示未取 */
    val takenAt: Long? = null,
    /** 标记为"已归档"的时间戳（用于清理计时）；null 表示未归档 */
    val archivedAt: Long? = null,
    /**
     * 包裹类型图标 key（ParcelIcon.key）；null 表示未选择，展示默认快递图标。
     * 仅用于展示，不参与 dedupeKey / rawHash / 合并判定。
     */
    val iconId: String? = null,
    /**
     * 用户手动编辑过的字段位掩码（EDIT_* 常量），用于合并时保护手工值（含显式清空为 null）。
     * 0 表示从未手动编辑。
     */
    @ColumnInfo(defaultValue = "0")
    val editedMask: Int = 0
) {
    fun hasEdited(bit: Int): Boolean = editedMask and bit != 0

    companion object {
        const val STATUS_PENDING = 0
        const val STATUS_TAKEN = 1
        const val STATUS_ARCHIVED = 2
        const val STATUS_UNCERTAIN = 3

        const val EDIT_CODE = 1 shl 0
        const val EDIT_STATION = 1 shl 1
        const val EDIT_CABINET = 1 shl 2
        const val EDIT_TAIL = 1 shl 3
        const val EDIT_COURIER = 1 shl 4
        const val EDIT_DEADLINE = 1 shl 5
    }
}
