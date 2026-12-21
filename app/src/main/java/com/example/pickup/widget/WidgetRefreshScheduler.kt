package com.example.pickup.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.example.pickup.data.PickupItem
import java.time.Instant
import java.time.ZoneId

/**
 * 小组件时间边界调度：
 * 不轮询，只在下一个会影响展示的时间节点设置一次性非精确闹钟（setAndAllowWhileIdle，无需精确闹钟权限）；
 * 触发后由 [WidgetBoundaryReceiver] 刷新组件并重新预约下一节点。
 */
object WidgetRefreshScheduler {

    const val ACTION_BOUNDARY = "com.example.pickup.action.WIDGET_BOUNDARY"

    private const val REQUEST_CODE = 1001
    private const val DAY_MS = 24L * 60 * 60 * 1000L

    /** 触发时刻下限，避免边界刚过或时钟微调时立即重复触发 */
    private const val MIN_TRIGGER_DELAY_MS = 1_000L

    /**
     * 计算下一个会影响小组件展示的时间节点（严格大于 now），没有可见条目时返回 null：
     * - 待取 / 疑似硬截止 deadline（到达后变逾期：待取切逾期样式并置顶，疑似 meta 文字变红）
     * - 待取 deadline - 24h（进入「即将到期」排序窗口）
     * - 下一个本地 00:00（今天 / 昨天、截止与软提示日期格式、相对时间文案变化）
     */
    fun nextBoundary(
        items: List<PickupItem>,
        now: Long,
        zone: ZoneId = ZoneId.systemDefault()
    ): Long? {
        if (items.isEmpty()) return null
        var next: Long? = null
        fun consider(candidate: Long) {
            if (candidate <= now) return
            val current = next
            if (current == null || candidate < current) next = candidate
        }
        for (item in items) {
            if (item.status == PickupItem.STATUS_TAKEN || item.status == PickupItem.STATUS_ARCHIVED) continue
            val deadline = item.deadline ?: continue
            // 待取与疑似条目的 deadline 到达后都会从「截止」变为「已逾期」红色文案
            consider(deadline)
            if (item.status == PickupItem.STATUS_PENDING) {
                // 仅待取参与「即将到期」临期分组排序
                consider(deadline - DAY_MS)
            }
        }
        // 本地零点：相对日期与截止 / 软提示的当日格式在跨日时需要重绘
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        consider(today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli())
        return next
    }

    /** 取消已预约的边界闹钟（无小组件实例时调用） */
    fun cancel(context: Context) {
        val appContext = context.applicationContext
        val alarmManager = appContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        alarmManager.cancel(boundaryPendingIntent(appContext))
    }

    /**
     * 按当前数据库与小组件实例重新计算并预约下一次刷新。
     * 调用方必须处于后台线程（会同步查库并访问 AppWidgetManager）。
     */
    fun reschedule(context: Context) {
        val appContext = context.applicationContext
        val manager = AppWidgetManager.getInstance(appContext)
        val ids = manager.getAppWidgetIds(ComponentName(appContext, PickupWidgetProvider::class.java))
        if (ids.isEmpty()) {
            cancel(appContext)
            return
        }
        val items = WidgetItemRenderer.loadItems(appContext)
        val now = System.currentTimeMillis()
        val boundary = nextBoundary(items, now)
        val alarmManager = appContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pendingIntent = boundaryPendingIntent(appContext)
        if (boundary == null) {
            alarmManager.cancel(pendingIntent)
        } else {
            // 非精确闹钟：不申请 SCHEDULE_EXACT_ALARM，Doze 下由系统合并延迟触发
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                maxOf(boundary, now + MIN_TRIGGER_DELAY_MS),
                pendingIntent
            )
        }
    }

    private fun boundaryPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, WidgetBoundaryReceiver::class.java).apply {
            action = ACTION_BOUNDARY
            data = Uri.parse("pickup://widget/boundary")
        }
        return PendingIntent.getBroadcast(
            context,
            REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
