package com.example.pickup.util

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** 展示层统一拼装，避免地址末尾的区号/柜号重复出现 */
object DisplayText {

    private val DAY = DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.CHINA)

    /** 列表辅助信息：快递公司 · 柜号 · 尾号（顺序即截断优先级，尾号最先被省略） */
    fun meta(station: String, cabinet: String?, tail: String?, courier: String?): String = buildList {
        courier?.let { add(it) }
        cabinet?.let { if (!station.contains(it)) add(it) }
        tail?.let { add("尾号 $it") }
    }.joinToString(" · ")

    /** 单行详情：快递 · 截止 · 获取时间；截止缺失时显示「无截止日期」占位 */
    fun detail(
        station: String,
        cabinet: String?,
        tail: String?,
        courier: String?,
        deadlineMillis: Long?,
        receivedAt: Long,
        zone: ZoneId = ZoneId.systemDefault()
    ): String {
        val courierPart = courier?.let { it } ?: ""
        val deadlinePart = if (deadlineMillis != null) DAY.format(Instant.ofEpochMilli(deadlineMillis).atZone(zone))
                           else "无截止日期"
        val parts = buildList {
            courierPart.let { if (it.isNotBlank()) add(it) }
            add(deadlinePart)
        }
        val detailHead = parts.joinToString(" · ")
        return if (detailHead.isBlank()) TimeText.relative(receivedAt)
               else "$detailHead · ${TimeText.relative(receivedAt)}"
    }
}
