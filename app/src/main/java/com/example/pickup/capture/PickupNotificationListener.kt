package com.example.pickup.capture

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.example.pickup.data.PickupRepository
import com.example.pickup.parse.PickupParser
import com.example.pickup.parse.UserRuleStore
import com.example.pickup.widget.WidgetRefresher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class PickupNotificationListener : NotificationListenerService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var ruleStore: UserRuleStore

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
        ListenerHealth.markDisconnected()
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
            // 注意：不再在入库前打 alreadySeen 标记（旧做法的 B-18 缺陷：入库失败后永久跳过）
            // 真正的去重由 dedupeKey 唯一索引 + upsertIfCodeWithin 事务保证。
            scope.launch { runCatching { ingest(text) } }
        } catch (_: Throwable) {
            // 吞掉异常让 Service 继续工作；解析/入库侧已有自己的 runCatching
        }
    }

    private suspend fun ingest(text: NotificationText) {
        val rules = runCatching { ruleStore.current() }.getOrDefault(emptyList())
        val results = PickupParser.parseAll(text, rules)
        if (results.isEmpty()) return
        var inserted = false
        for (parsed in results) {
            // 单条隔离：某个码入库失败不影响其它码（B-19）
            runCatching {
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
            for (sbn in active) {
                runCatching {
                    val text = NotificationText.from(sbn) ?: return@runCatching
                    if (!SourceFilter.isPickupCandidate(text)) return@runCatching
                    if (text.isRedacted()) return@runCatching
                    val rules = runCatching { ruleStore.current() }.getOrDefault(emptyList())
                    for (parsed in PickupParser.parseAll(text, rules)) {
                        runCatching {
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
