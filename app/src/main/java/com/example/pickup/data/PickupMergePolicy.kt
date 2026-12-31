package com.example.pickup.data

import com.example.pickup.parse.PickupParser
import java.time.ZoneId

/**
 * 同码记录合并/选主策略（PickupRepository 与 PickupDao 共用同一口径）：
 * - 通用站点/通用承运商判定
 * - 信息完整度打分
 * - 状态保留优先级（已取/归档 > 待取 > 疑似，避免合并时丢失历史状态）
 */
object PickupMergePolicy {

    // 纯通用词（去掉后 ≤2 字即为 generic），如"代收点""自提柜""驿站"等没有具体位置的站点名
    private val GENERIC_STATION_WORDS = setOf(
        "代收点", "自提柜", "丰巢柜", "丰巢", "速递易", "云柜", "驿站", "代收",
        "快递柜", "快递驿站", "快递代收点", "快递代收"
    )

    // 平台/柜机品牌，不是实际承运商（丰巢≠顺丰、菜鸟≠中通）
    private val GENERIC_COURIERS = setOf("丰巢", "菜鸟", "速递易", "云柜")

    // 表示站点是地址级别（真正具体）的关键词
    private val ADDRESS_WORDS = setOf(
        "路", "街", "大道", "西路", "东路", "南路", "北路", "号", "栋", "号楼",
        "楼", "小区", "花园", "公寓", "城", "镇", "广场", "大厦", "商厦", "中心"
    )

    fun isGenericStation(name: String): Boolean {
        if (name == PickupParser.UNKNOWN_STATION) return true
        val stripped = GENERIC_STATION_WORDS.fold(name) { acc, w -> acc.replace(w, "") }.trim()
        return stripped.length <= 2
    }

    fun hasAddressDetail(name: String): Boolean = ADDRESS_WORDS.any { name.contains(it) }

    fun isGenericCourier(courier: String): Boolean = courier in GENERIC_COURIERS

    /** 是否为具体站点（非空、非未知占位、非通用词） */
    fun isSpecificStation(name: String): Boolean =
        name.isNotBlank() && name != PickupParser.UNKNOWN_STATION && !isGenericStation(name)

    /**
     * 同码记录是否可能属于同一包裹（P0-1 口径，与 dedupeKey 保持一致）：
     * - 尾号：两边都非空且不同 → 不同包裹；任一方缺失视为可合并（允许补齐）；
     * - 驿站：两边都是具体站点、不同且互不包含 → 不同包裹；任一方为通用/未知/缺失视为可合并；
     *   一方名称包含另一方（如「明故宫」与「明故宫校区…菜鸟驿站」）视为同一站点。
     */
    fun isSamePackageCandidate(existing: PickupItem, incoming: PickupItem): Boolean {
        val oldTail = existing.trackingTail?.trim().orEmpty()
        val newTail = incoming.trackingTail?.trim().orEmpty()
        if (oldTail.isNotEmpty() && newTail.isNotEmpty() && oldTail != newTail) return false
        val oldStation = existing.station.trim()
        val newStation = incoming.station.trim()
        if (oldStation == newStation) return true
        if (!isSpecificStation(oldStation) || !isSpecificStation(newStation)) return true
        return oldStation.contains(newStation) || newStation.contains(oldStation)
    }

    /**
     * 计算本次编辑相对数据库旧值新增的手动编辑位（保留旧掩码）。
     * 清空字段（如把 deadline 改为 null）同样视为手动编辑，避免后续合并重新写回。
     */
    fun computeEditedMask(old: PickupItem, edited: PickupItem): Int {
        var mask = old.editedMask
        if (old.code.trim() != edited.code.trim()) mask = mask or PickupItem.EDIT_CODE
        if (old.station.trim() != edited.station.trim()) mask = mask or PickupItem.EDIT_STATION
        if (old.cabinet?.trim().orEmpty() != edited.cabinet?.trim().orEmpty()) {
            mask = mask or PickupItem.EDIT_CABINET
        }
        if (old.trackingTail?.trim().orEmpty() != edited.trackingTail?.trim().orEmpty()) {
            mask = mask or PickupItem.EDIT_TAIL
        }
        if (old.courier?.trim().orEmpty() != edited.courier?.trim().orEmpty()) {
            mask = mask or PickupItem.EDIT_COURIER
        }
        if (old.deadline != edited.deadline) mask = mask or PickupItem.EDIT_DEADLINE
        return mask
    }

    /**
     * 编辑保存时 dedupeKey 撞到另一条记录（conflict）的纯合并逻辑：
     * - 已取/归档行优先保留为 base（保留其 id/状态/时间戳），否则以本次编辑行为 base；
     * - 用户手动编辑过的字段优先保留编辑值（两边都编辑过时以本次编辑为准），不被未编辑值覆盖；
     * - 未编辑字段沿用原有「非空优先」合并规则；
     * - 返回值：合并后的行（id 为保留行 id）与被吸收删除的行 id。
     */
    fun mergeConflict(
        item: PickupItem,
        conflict: PickupItem,
        zone: ZoneId = ZoneId.systemDefault()
    ): Pair<PickupItem, Long> {
        val conflictHandled = conflict.status == PickupItem.STATUS_TAKEN ||
            conflict.status == PickupItem.STATUS_ARCHIVED
        val base = if (conflictHandled) conflict else item
        val other = if (conflictHandled) item else conflict
        val itemMask = item.editedMask
        val conflictMask = conflict.editedMask

        fun pickText(itemValue: String?, conflictValue: String?, bit: Int): String? = when {
            itemMask and bit != 0 -> itemValue
            conflictMask and bit != 0 -> conflictValue
            else -> itemValue ?: conflictValue
        }

        val mergedCode = when {
            itemMask and PickupItem.EDIT_CODE != 0 -> item.code
            conflictMask and PickupItem.EDIT_CODE != 0 -> conflict.code
            else -> item.code
        }.trim()
        val mergedStation = (when {
            itemMask and PickupItem.EDIT_STATION != 0 -> item.station
            conflictMask and PickupItem.EDIT_STATION != 0 -> conflict.station
            else -> item.station
        }).trim().ifBlank { PickupParser.UNKNOWN_STATION }
        val mergedTail = pickText(item.trackingTail, conflict.trackingTail, PickupItem.EDIT_TAIL)
        val mergedDeadline = when {
            itemMask and PickupItem.EDIT_DEADLINE != 0 -> item.deadline
            conflictMask and PickupItem.EDIT_DEADLINE != 0 -> conflict.deadline
            else -> listOfNotNull(item.deadline, conflict.deadline).maxOrNull()
        }
        val mergedHint = when {
            mergedDeadline != null -> null
            itemMask and PickupItem.EDIT_DEADLINE != 0 -> item.pickupHint
            conflictMask and PickupItem.EDIT_DEADLINE != 0 -> conflict.pickupHint
            else -> item.pickupHint ?: conflict.pickupHint
        }
        val merged = base.copy(
            code = mergedCode,
            codeNorm = CodeNorm.key(mergedCode),
            station = mergedStation,
            cabinet = pickText(item.cabinet, conflict.cabinet, PickupItem.EDIT_CABINET),
            trackingTail = mergedTail,
            courier = pickText(item.courier, conflict.courier, PickupItem.EDIT_COURIER),
            deadline = mergedDeadline,
            pickupHint = mergedHint,
            note = item.note ?: conflict.note,
            iconId = item.iconId ?: conflict.iconId,
            confidence = maxOf(item.confidence, conflict.confidence),
            editedMask = itemMask or conflictMask,
            dedupeKey = PickupRepository.dedupeKey(mergedCode, mergedStation, mergedTail, base.receivedAt, zone)
        )
        return merged to other.id
    }

    /**
     * 状态保留优先级：已取/归档高于待取/疑似。
     * 同码合并选 base 时必须优先保留已取/归档行，避免历史状态被新通知行淘汰。
     */
    fun statusScore(status: Int): Int = when (status) {
        PickupItem.STATUS_TAKEN -> 4
        PickupItem.STATUS_ARCHIVED -> 3
        PickupItem.STATUS_PENDING -> 2
        PickupItem.STATUS_UNCERTAIN -> 1
        else -> 0
    }

    /** 信息量打分：站点具体 +2、具体承运商 +2（通用品牌 +1）、尾号/柜号/截止（或软提示）各 +1 */
    fun infoScore(
        courier: String?,
        station: String,
        cabinet: String?,
        tail: String?,
        deadline: Long?,
        pickupHint: Long? = null
    ): Int {
        var s = 0
        if (station != PickupParser.UNKNOWN_STATION && !isGenericStation(station)) s += 2
        if (courier != null) s += if (isGenericCourier(courier)) 1 else 2
        if (tail != null) s += 1
        if (cabinet != null) s += 1
        if (deadline != null || pickupHint != null) s += 1
        return s
    }
}
