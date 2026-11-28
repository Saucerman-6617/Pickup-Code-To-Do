package com.example.pickup.util

object Redact {
    fun mask(value: String): String =
        if (value.length <= 8) "****" else "${value.take(2)}…${value.takeLast(2)} (len=${value.length})"
}
