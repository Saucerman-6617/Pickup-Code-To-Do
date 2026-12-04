package com.example.pickup.util

import java.security.MessageDigest
import java.util.Locale

object Hash {
    fun sha256(value: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        // 固定 Locale.ROOT 防止某些语言环境（如波斯语、泰语）把数字本地化输出为非 ASCII 十六进制，
        // 保证哈希在设备换语言后仍稳定可比对，避免同内容重入库。
        return bytes.joinToString("") { "%02x".format(Locale.ROOT, it) }
    }
}
