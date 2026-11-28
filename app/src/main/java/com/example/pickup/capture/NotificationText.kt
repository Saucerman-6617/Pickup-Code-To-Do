package com.example.pickup.capture

import android.app.Notification
import android.service.notification.StatusBarNotification

/**
 * 通知文本快照。merged 只在本机内存中短暂存在，落库前会转换为哈希。
 */
data class NotificationText(
    val pkg: String,
    val key: String,
    val postTime: Long,
    val title: String,
    val body: String,
    val merged: String
) {
    constructor(title: String, body: String = "", postTime: Long = System.currentTimeMillis()) : this(
        pkg = "",
        key = "",
        postTime = postTime,
        title = title,
        body = body,
        merged = "$title\n$body"
    )

    companion object
}

fun NotificationText.Companion.from(sbn: StatusBarNotification): NotificationText? {
    val n = sbn.notification ?: return null
    val e = n.extras ?: return null
    val title = e.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
    val text = e.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
    val big = e.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
    val lines = e.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
        ?.joinToString("\n") { it?.toString().orEmpty() }.orEmpty()
    val ticker = n.tickerText?.toString().orEmpty()
    val body = listOf(big, lines, text, ticker).filter { it.isNotBlank() }.joinToString("\n")
    if (title.isBlank() && body.isBlank()) return null
    return NotificationText(
        pkg = sbn.packageName.orEmpty(),
        key = sbn.key.orEmpty(),
        postTime = sbn.postTime,
        title = title,
        body = body,
        merged = "$title\n$body"
    )
}

fun NotificationText.isRedacted(): Boolean =
    merged.contains("Sensitive notification content hidden", ignoreCase = true) ||
        merged.contains("敏感通知内容", ignoreCase = true) ||
        merged.contains("已隐藏敏感内容", ignoreCase = true)
