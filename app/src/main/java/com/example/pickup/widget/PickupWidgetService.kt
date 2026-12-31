package com.example.pickup.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import com.example.pickup.R
import com.example.pickup.data.PickupItem

/** API 26~30 的小组件数据源；API 31+ 由 [WidgetRefresher] 直接下发 RemoteCollectionItems */
class PickupWidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory =
        PickupViewsFactory(applicationContext, intent)
}

class PickupViewsFactory(
    private val context: Context,
    intent: Intent
) : RemoteViewsService.RemoteViewsFactory {

    private val appWidgetId = intent.getIntExtra(
        AppWidgetManager.EXTRA_APPWIDGET_ID,
        AppWidgetManager.INVALID_APPWIDGET_ID
    )

    private var items: List<PickupItem> = emptyList()

    override fun onCreate() = load()

    /** 由 notifyAppWidgetViewDataChanged 触发，可同步做 IO，期间显示旧数据 */
    override fun onDataSetChanged() = load()

    private fun load() {
        items = WidgetItemRenderer.loadItems(context)
    }

    // 与 API 31+ 集合路径统一上限（P2-5）
    override fun getCount(): Int = WidgetItemRenderer.widgetItemLimit(items.size)

    override fun getItemId(position: Int): Long = items[position].id

    override fun hasStableIds(): Boolean = true

    override fun getViewTypeCount(): Int = 4

    override fun getLoadingView(): RemoteViews =
        RemoteViews(context.packageName, loadingLayoutOf(currentWidgetStyle(context)))

    override fun getViewAt(position: Int): RemoteViews {
        if (position >= items.size) return getLoadingView()
        val item = items[position]
        val views = WidgetItemRenderer.buildItemView(context, item, currentWidgetStyle(context))
        // 旧路径通过 fill-in Intent + PendingIntent template 触发点击：
        // 待取 → 标记已取；疑似 → 打开确认弹窗；已取 → 不设置 fill-in，点击无响应
        when (item.status) {
            PickupItem.STATUS_PENDING -> views.setOnClickFillInIntent(R.id.item_root, Intent().apply {
                putExtra(PickupWidgetProvider.EXTRA_ITEM_ID, item.id)
            })
            PickupItem.STATUS_UNCERTAIN -> views.setOnClickFillInIntent(R.id.item_root, Intent().apply {
                putExtra(PickupWidgetProvider.EXTRA_ITEM_ID, item.id)
                putExtra(PickupWidgetProvider.EXTRA_OPEN_CONFIRM, true)
            })
        }
        return views
    }

    override fun onDestroy() {
        items = emptyList()
    }
}
