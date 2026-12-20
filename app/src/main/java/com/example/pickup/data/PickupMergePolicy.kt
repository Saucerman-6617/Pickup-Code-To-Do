package com.example.pickup.data

import com.example.pickup.parse.PickupParser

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
