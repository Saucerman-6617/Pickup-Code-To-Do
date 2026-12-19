package com.example.pickup.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.RemoteViews
import com.example.pickup.R
import com.example.pickup.ui.MainActivity
import com.example.pickup.util.TimeText

/**
 * 统一刷新入口：数据变化后先让 Factory 重载，再整体 update 一次。
 */
object WidgetRefresher {

    fun render(context: Context, manager: AppWidgetManager, appWidgetId: Int) {
        // 按当前样式选择独立根布局，颜色全部来自布局默认值，不下发任何运行时改色动作
        val views = RemoteViews(context.packageName, rootLayoutOf(currentWidgetStyle(context)))

        val adapter = Intent(context, PickupWidgetService::class.java).apply {
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            data = Uri.parse("pickup://widget/$appWidgetId")
        }
        views.setRemoteAdapter(R.id.widget_list, adapter)
        views.setEmptyView(R.id.widget_list, R.id.widget_empty)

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

    fun refresh(context: Context) {
        val manager = AppWidgetManager.getInstance(context)
        val ids = manager.getAppWidgetIds(ComponentName(context, PickupWidgetProvider::class.java))
        if (ids.isEmpty()) return
        // 三种样式对应三套不同布局 id（widget_root / _light / _dark）：
        // 样式切换即布局 id 变化，宿主会重新 inflate 整棵视图树；颜色均来自布局默认值，无需重置动作
        ids.forEach { id ->
            manager.notifyAppWidgetViewDataChanged(id, R.id.widget_list)
            render(context, manager, id)
        }
    }
}
