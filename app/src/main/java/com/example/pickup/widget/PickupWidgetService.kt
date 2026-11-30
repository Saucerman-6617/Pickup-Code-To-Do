package com.example.pickup.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import com.example.pickup.R
import com.example.pickup.data.PickupDatabase
import com.example.pickup.data.PickupItem
import com.example.pickup.data.WidgetConfig
import com.example.pickup.util.TimeText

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
        val statuses = buildList {
            add(PickupItem.STATUS_PENDING)
            if (WidgetConfig.showUncertain(context)) add(PickupItem.STATUS_UNCERTAIN)
            if (WidgetConfig.showTaken(context)) add(PickupItem.STATUS_TAKEN)
        }.toIntArray()
        items = runCatching {
            PickupDatabase.get(context).pickupDao().listSync(statuses)
        }.getOrDefault(emptyList())
    }

    override fun getCount(): Int = items.size

    override fun getItemId(position: Int): Long = items[position].id

    override fun hasStableIds(): Boolean = true

    override fun getViewTypeCount(): Int = 1

    override fun getLoadingView(): RemoteViews =
        RemoteViews(context.packageName, R.layout.widget_item_loading)

    override fun getViewAt(position: Int): RemoteViews {
        if (position >= items.size) return getLoadingView()
        val item = items[position]
        return RemoteViews(context.packageName, R.layout.widget_item).apply {
            setTextViewText(R.id.item_code, item.code)
            setTextViewText(R.id.item_station, item.station)
            val meta = buildMeta(item)
            setTextViewText(R.id.item_meta, meta)
            setViewVisibility(R.id.item_meta, if (meta.isBlank()) View.GONE else View.VISIBLE)
            val dot = when {
                item.status == PickupItem.STATUS_UNCERTAIN -> R.drawable.widget_dot_orange
                item.status == PickupItem.STATUS_TAKEN -> R.drawable.widget_dot_gray
                else -> R.drawable.widget_dot_blue
            }
            setInt(R.id.item_dot, "setBackgroundResource", dot)
            if (item.status == PickupItem.STATUS_UNCERTAIN) {
                setTextColor(R.id.item_code, 0xFFFA7806.toInt())
            } else {
                setTextColor(
                    R.id.item_code,
                    androidx.core.content.ContextCompat.getColor(context, R.color.widget_code)
                )
            }
            setOnClickFillInIntent(R.id.item_root, Intent().apply {
                putExtra(PickupWidgetProvider.EXTRA_ITEM_ID, item.id)
            })
        }
    }

    private fun buildMeta(item: PickupItem): String {
        val head = buildList {
            item.trackingTail?.let { add("尾号 $it") }
            item.courier?.let { add(it) }
        }
        val deadlinePart = item.deadline?.let {
            java.time.Instant.ofEpochMilli(it)
                .atZone(java.time.ZoneId.systemDefault())
                .format(java.time.format.DateTimeFormatter.ofPattern("MM-dd HH:mm", java.util.Locale.CHINA)) + "逾期"
        }
        val relative = TimeText.relative(item.receivedAt)
        val all = buildList {
            if (head.isNotEmpty()) add(head.joinToString(" · "))
            deadlinePart?.let { add(it) }
            add(relative)
        }
        return all.joinToString(" · ")
    }

    override fun onDestroy() {
        items = emptyList()
    }
}
