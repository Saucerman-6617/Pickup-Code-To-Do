package com.example.pickup.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.RemoteViews
import com.example.pickup.R
import com.example.pickup.ui.MainActivity
import com.example.pickup.util.TimeText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 统一刷新入口：
 * - API 31+：直接以 RemoteCollectionItems 下发条目（无需 RemoteViewsService / notifyAppWidgetViewDataChanged）；
 * - API 26~30：沿用 RemoteViewsService + notifyAppWidgetViewDataChanged 旧路径。
 */
object WidgetRefresher {

    // 串行执行刷新，避免并发查库/更新互相覆盖；Widget 刷新是后台工作，不阻塞调用方主线程
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    fun render(context: Context, manager: AppWidgetManager, appWidgetId: Int) {
        // 按当前样式选择独立根布局，颜色全部来自布局默认值，不下发任何运行时改色动作
        val style = currentWidgetStyle(context)
        val views = RemoteViews(context.packageName, rootLayoutOf(style))

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // API 31+：条目集合直接内嵌在 RemoteViews 中，数据在渲染时一次查好
            val collection = WidgetItemRenderer.buildCollection(
                context = context,
                appWidgetId = appWidgetId,
                items = WidgetItemRenderer.loadItems(context),
                style = style
            )
            views.setRemoteAdapter(R.id.widget_list, collection)
        } else {
            setLegacyAdapter(context, views, appWidgetId)
        }
        views.setEmptyView(R.id.widget_list, R.id.widget_empty)

        views.setOnClickPendingIntent(
            R.id.widget_refresh,
            PendingIntent.getBroadcast(
                context,
                appWidgetId * 10 + 1,
                Intent(context, PickupWidgetProvider::class.java).apply {
                    action = PickupWidgetProvider.ACTION_REFRESH
                    data = Uri.parse("pickup://refresh/$appWidgetId")
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        )

        views.setOnClickPendingIntent(
            R.id.widget_title,
            PendingIntent.getActivity(
                context,
                appWidgetId * 10 + 2,
                Intent(context, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        )

        views.setTextViewText(
            R.id.widget_updated,
            context.getString(R.string.widget_updated_at, TimeText.clock(System.currentTimeMillis()))
        )

        // 窄尺寸下隐藏底部更新时间，避免裁切
        val options = manager.getAppWidgetOptions(appWidgetId)
        val minWidth = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
        if (minWidth in 1..180) {
            views.setViewVisibility(R.id.widget_updated, android.view.View.GONE)
        } else {
            views.setViewVisibility(R.id.widget_updated, android.view.View.VISIBLE)
        }

        manager.updateAppWidget(appWidgetId, views)
    }

    /** API 26~30 旧路径：绑定 RemoteViewsService 并设置 fill-in 模板（API 31+ 已废弃这两个调用） */
    @Suppress("DEPRECATION")
    private fun setLegacyAdapter(context: Context, views: RemoteViews, appWidgetId: Int) {
        val adapter = Intent(context, PickupWidgetService::class.java).apply {
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            data = Uri.parse("pickup://widget/$appWidgetId")
        }
        views.setRemoteAdapter(R.id.widget_list, adapter)

        // fill-in 场景必须显式 Intent + FLAG_MUTABLE，且只填充 itemId
        val template = PendingIntent.getBroadcast(
            context,
            appWidgetId * 10,
            Intent(context, PickupWidgetProvider::class.java).apply {
                action = PickupWidgetProvider.ACTION_MARK_TAKEN
                putExtra(PickupWidgetProvider.EXTRA_APPWIDGET_ID, appWidgetId)
                data = Uri.parse("pickup://mark/$appWidgetId")
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        )
        views.setPendingIntentTemplate(R.id.widget_list, template)
    }

    /** 异步刷新所有小组件实例（供 UI/仓库层调用，不阻塞主线程） */
    fun refresh(context: Context) {
        val appContext = context.applicationContext
        scope.launch { refreshNow(appContext) }
    }

    /** 同步刷新所有小组件实例：调用方必须处于后台线程 */
    @Suppress("DEPRECATION")
    fun refreshNow(context: Context) {
        val manager = AppWidgetManager.getInstance(context)
        val ids = manager.getAppWidgetIds(ComponentName(context, PickupWidgetProvider::class.java))
        if (ids.isEmpty()) {
            WidgetRefreshScheduler.cancel(context)
            return
        }
        try {
            // 三种样式对应三套不同布局 id（widget_root / _light / _dark）：
            // 样式切换即布局 id 变化，宿主会重新 inflate 整棵视图树；颜色均来自布局默认值，无需重置动作
            ids.forEach { id ->
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                    manager.notifyAppWidgetViewDataChanged(id, R.id.widget_list)
                }
                render(context, manager, id)
            }
        } finally {
            // 无论本次渲染是否异常，都按最新数据重排下一个时间节点，避免边界闹钟断链
            runCatching { WidgetRefreshScheduler.reschedule(context) }
        }
    }
}
