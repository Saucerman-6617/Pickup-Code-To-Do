package com.example.pickup.util

/** 展示层统一拼装，避免地址末尾的区号/柜号重复出现 */
object DisplayText {

    fun meta(station: String, cabinet: String?, tail: String?, courier: String?): String = buildList {
        tail?.let { add("尾号 $it") }
        courier?.let { add(it) }
        cabinet?.let { if (!station.contains(it)) add(it) }
    }.joinToString(" · ")
}
