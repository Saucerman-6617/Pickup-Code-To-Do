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

/** 分组摘要通知（FLAG_GROUP_SUMMARY）只含折叠预览，跳过避免与子通知重复解析/误解析（P2-2） */
internal fun isGroupSummary(flags: Int): Boolean = (flags and Notification.FLAG_GROUP_SUMMARY) != 0

fun NotificationText.Companion.from(sbn: StatusBarNotification): NotificationText? {
    val n = sbn.notification ?: return null
    if (isGroupSummary(n.flags)) return null
    val e = n.extras ?: return null
    val title = e.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()

    // 依次尝试各来源：MessagingStyle (sms) > BigText > Lines > Text > Ticker
    // 不去重：直接取优先级最高的一个，避免 big=text 时 body 被拼两遍
    val body = pickBestBody(n, e)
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

/** 按可读性优先级挑一条正文来源 */
@Suppress("DEPRECATION")
private fun pickBestBody(n: Notification, extras: android.os.Bundle): String {
    // 1. MessagingStyle（短信 App 常用）：EXTRA_MESSAGES 实际存放 Parcelable[]
    //    （Notification.MessagingStyle.Message），必须用 getParcelableArray 读取，
    //    getCharSequenceArray 会因类型不匹配返回 null 导致整条分支永不生效。
    val rawMessages = extras.getParcelableArray(Notification.EXTRA_MESSAGES)
    if (rawMessages != null && rawMessages.isNotEmpty()) {
        // MessagingStyle.Message.writeToBundle 把正文写入 Bundle 的 "text" 键；
        // 直接按 Bundle 读取，兼容 API 26+（getMessagesFromBundleArray 需 API 30，minSdk 26 不可用）
        val joined = rawMessages
            .mapNotNull { (it as? android.os.Bundle)?.getCharSequence("text")?.toString() }
            .filter { it.isNotBlank() }
            .joinToString("\n")
        if (joined.isNotBlank()) {
            // 长会话只保留末尾 1200 字：最新一条取件码通常在最后，避免整条被长度限制过滤
            return tailTrimMessagingBody(joined)
        }
    }
    // 2. BigText（折叠通知的完整正文）
    val big = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
    if (big.isNotBlank()) return big
    // 3. TextLines（InboxStyle）
    val lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
        ?.joinToString("\n") { it?.toString().orEmpty() }.orEmpty()
    if (lines.isNotBlank()) return lines
    // 4. Text（普通通知）
    val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
    if (text.isNotBlank()) return text
    // 5. ticker 兜底
    return n.tickerText?.toString().orEmpty()
}

/** MessagingStyle 长会话截尾：最多保留末尾 1200 字，最新取件码通常在会话最后 */
internal fun tailTrimMessagingBody(joined: String, maxLength: Int = 1200): String =
    if (joined.length > maxLength) joined.takeLast(maxLength) else joined

fun NotificationText.isRedacted(): Boolean =
    merged.contains("Sensitive notification content hidden", ignoreCase = true) ||
        merged.contains("敏感通知内容", ignoreCase = true) ||
        merged.contains("已隐藏敏感内容", ignoreCase = true)
