package com.example.pickup.util

import java.security.MessageDigest
import java.util.Locale

object Hash {
    private const val HEX = "0123456789abcdef"

    fun sha256(value: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        // 手工拼接固定 ASCII 十六进制，不依赖 Locale 格式化（避免某些语言环境输出非 ASCII 数字）
        val out = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            out[i * 2] = HEX[v ushr 4]
            out[i * 2 + 1] = HEX[v and 0x0F]
        }
        return String(out)
    }
}
