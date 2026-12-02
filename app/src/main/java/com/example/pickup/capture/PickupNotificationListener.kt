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
        val text = NotificationText.from(sbn) ?: return
        // ① 硬过滤：非快递通知当场丢弃，不落库、不记日志
        if (!SourceFilter.isPickupCandidate(text)) return
        // ② Android 15+ 敏感通知被系统隐去内容时静默跳过
        if (text.isRedacted()) return
        // ③ 同一通知重复投递去重
        if (ListenerHealth.alreadySeen(sbn)) return
        scope.launch { ingest(text) }
    }

    private suspend fun ingest(text: NotificationText) {
        runCatching {
            val rules = runCatching { ruleStore.current() }.getOrDefault(emptyList())
            val results = PickupParser.parseAll(text, rules)
            if (results.isEmpty()) return@runCatching
            var inserted = false
            for (parsed in results) {
                if (PickupRepository.insertIfAbsent(applicationContext, parsed, text)) inserted = true
            }
            if (inserted) WidgetRefresher.refresh(applicationContext)
        }
    }

    /** 首次连接时对通知栏仍存在的取件通知做一次补偿，去重键保证幂等 */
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
                    if (ListenerHealth.alreadySeen(sbn)) return@runCatching
                    val rules = runCatching { ruleStore.current() }.getOrDefault(emptyList())
                    for (parsed in PickupParser.parseAll(text, rules)) {
                        if (PickupRepository.insertIfAbsent(applicationContext, parsed, text)) {
                            inserted = true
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
