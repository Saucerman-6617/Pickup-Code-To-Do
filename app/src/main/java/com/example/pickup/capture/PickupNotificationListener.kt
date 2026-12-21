package com.example.pickup.capture

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.os.SystemClock
import android.util.LruCache
import com.example.pickup.data.PickupRepository
import com.example.pickup.parse.PickupParser
import com.example.pickup.parse.UserRuleStore
import com.example.pickup.util.Hash
import com.example.pickup.util.runCatchingCancellable
import com.example.pickup.widget.WidgetRefresher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class PickupNotificationListener : NotificationListenerService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var ruleStore: UserRuleStore

    /** 进程内短时防抖：同一通知 key 短时间内重复 post 相同内容时跳过（不持久化，避免永久漏采） */
    private data class Seen(val hash: String, val atElapsed: Long)
    private val recent = object : LruCache<String, Seen>(32) {}

    override fun onCreate() {
        super.onCreate()
        ruleStore = UserRuleStore(this)
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        ListenerHealth.markConnected(this)
        compensateActiveNotifications()
    }

    override fun onListenerDisconnected() {
        ListenerHealth.markDisconnected(this)
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        // 系统回调主线程，加 try/catch 防止任何运行时异常冒泡（OOM、LruCache 并发等）
        try {
            val text = NotificationText.from(sbn) ?: return
            // ① 硬过滤：非快递通知当场丢弃，不落库、不记日志
            if (!SourceFilter.isPickupCandidate(text)) return
            // ② Android 15+ 敏感通知被系统隐去内容时静默跳过
            if (text.isRedacted()) return
            // ③ 同一通知 key 短时间内相同内容重复回调 → 防抖（例如进度更新、重复 post）
            if (isDuplicateBurst(text)) return
            // 注意：不在入库前持久化 seen 标记（旧做法的 B-18 缺陷：入库失败后永久跳过）
            // 真正的去重由 dedupeKey 唯一索引 + upsertIfCodeWithin 事务保证。
            scope.launch { runCatchingCancellable { ingest(text, ruleStore.current()) } }
        } catch (_: Throwable) {
            // 吞掉异常让 Service 继续工作；解析/入库侧已有自己的异常隔离
        }
    }

    private fun isDuplicateBurst(text: NotificationText): Boolean {
        if (text.key.isEmpty()) return false
        val now = SystemClock.elapsedRealtime()
        val hash = Hash.sha256(text.merged)
        val prev = recent.get(text.key)
        if (prev != null && prev.hash == hash && now - prev.atElapsed < 3_000L) return true
        recent.put(text.key, Seen(hash, now))
        return false
    }

    private suspend fun ingest(text: NotificationText, rules: List<com.example.pickup.parse.UserRule>) {
        val results = PickupParser.parseAll(text, rules)
        if (results.isEmpty()) return
        var inserted = false
        for (parsed in results) {
            // 单条隔离：某个码入库失败不影响其它码（B-19）
            runCatchingCancellable {
                if (PickupRepository.insertIfAbsent(applicationContext, parsed, text)) inserted = true
            }
        }
        if (inserted) WidgetRefresher.refresh(applicationContext)
    }

    /** 首次连接时对通知栏仍存在的取件通知做一次补偿 —— 去重键保证幂等 */
    private fun compensateActiveNotifications() {
        val active = runCatching { activeNotifications }.getOrNull() ?: return
        if (active.isEmpty()) return
        scope.launch {
            var inserted = false
            // 规则只读一次，循环内复用，避免每条通知都读一次 DataStore
            val rules = runCatchingCancellable { ruleStore.current() }.getOrDefault(emptyList())
            for (sbn in active) {
                runCatchingCancellable {
                    val text = NotificationText.from(sbn) ?: return@runCatchingCancellable
                    if (!SourceFilter.isPickupCandidate(text)) return@runCatchingCancellable
                    if (text.isRedacted()) return@runCatchingCancellable
                    for (parsed in PickupParser.parseAll(text, rules)) {
                        runCatchingCancellable {
                            if (PickupRepository.insertIfAbsent(applicationContext, parsed, text)) inserted = true
                        }
                    }
                }
            }
            if (inserted) WidgetRefresher.refresh(applicationContext)
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
