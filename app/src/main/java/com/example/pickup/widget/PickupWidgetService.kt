package com.example.pickup.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.text.Spannable
import android.text.SpannableString
import android.text.style.ForegroundColorSpan
import android.view.View
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import com.example.pickup.R
import com.example.pickup.data.PickupDatabase
import com.example.pickup.data.PickupItem
import com.example.pickup.data.WidgetConfig
import com.example.pickup.data.deadlineBadgeText
import com.example.pickup.data.orderPendingFlat
import com.example.pickup.util.DisplayText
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
            val all = PickupDatabase.get(context).pickupDao().listSync(statuses)
            // 与主界面完全共用同一分节排序口径（已逾期 + 今天/昨天/更早），拍平后顺序一致；
            // 疑似条目排在待取之后（对应主界面底部「疑似」分组），已取条目按接收时间倒序排最后。
            val (taken, active) = all.partition { it.status == PickupItem.STATUS_TAKEN }
            val (uncertain, pending) = active.partition { it.status == PickupItem.STATUS_UNCERTAIN }
            val now = System.currentTimeMillis()
            orderPendingFlat(pending, now) +
                uncertain.sortedByDescending { it.receivedAt } +
                taken.sortedByDescending { it.receivedAt }
        }.getOrDefault(emptyList())
    }

    override fun getCount(): Int = items.size

    override fun getItemId(position: Int): Long = items[position].id

    override fun hasStableIds(): Boolean = true

    override fun getViewTypeCount(): Int = 4

    override fun getLoadingView(): RemoteViews =
        RemoteViews(context.packageName, R.layout.widget_item_loading)

    /** 条目类型：0=待取 1=逾期 2=疑似 3=已取；决定使用哪套 XML（文字颜色随宿主夜间模式解析，避免与卡片底色错配） */
    private fun viewTypeOf(item: PickupItem): Int = when {
        item.status == PickupItem.STATUS_UNCERTAIN -> 2
        item.status == PickupItem.STATUS_TAKEN -> 3
        isOverdue(item) -> 1
        else -> 0
    }

    override fun getViewAt(position: Int): RemoteViews {
        if (position >= items.size) return getLoadingView()
        val item = items[position]
        val type = viewTypeOf(item)
        val layoutRes = when (type) {
            1 -> R.layout.widget_item_overdue
            2 -> R.layout.widget_item_uncertain
            3 -> R.layout.widget_item_taken
            else -> R.layout.widget_item_pending
        }
        return RemoteViews(context.packageName, layoutRes).apply {
            setTextViewText(R.id.item_code, item.code)
            setTextViewText(R.id.item_station, item.station)
            val meta = buildMeta(item)
            setTextViewText(R.id.item_meta, meta)
            setViewVisibility(R.id.item_meta, if (meta.isBlank()) View.GONE else View.VISIBLE)
            // 卡片配色对齐主界面：疑似紫罗兰（优先于逾期）、已取弱化白底、逾期暖橙、普通冷蓝
            val dot = when {
                item.status == PickupItem.STATUS_UNCERTAIN -> R.drawable.widget_dot_uncertain
                item.status == PickupItem.STATUS_TAKEN -> R.drawable.widget_dot_taken
                isOverdue(item) -> R.drawable.widget_dot_overdue
                else -> R.drawable.widget_dot_pending
            }
            setInt(R.id.item_dot, "setBackgroundResource", dot)
            // 待取：点击标记已取；疑似：点击进入 App 确认弹窗（不直接标记已取）；已取：点击无响应
            if (item.status == PickupItem.STATUS_PENDING) {
                setOnClickFillInIntent(R.id.item_root, Intent().apply {
                    putExtra(PickupWidgetProvider.EXTRA_ITEM_ID, item.id)
                })
            } else if (item.status == PickupItem.STATUS_UNCERTAIN) {
                setOnClickFillInIntent(R.id.item_root, Intent().apply {
                    putExtra(PickupWidgetProvider.EXTRA_ITEM_ID, item.id)
                    putExtra(PickupWidgetProvider.EXTRA_OPEN_CONFIRM, true)
                })
            }
        }
    }

    /**
     * 是否逾期：已设截止时间、已过期，且尚未取件（已取条目不再提示逾期）。
     */
    private fun isOverdue(item: PickupItem): Boolean =
        item.status != PickupItem.STATUS_TAKEN &&
            item.deadline != null &&
            item.deadline <= System.currentTimeMillis()

    /**
     * 小组件 meta 行：快递 · 柜号 · 尾号 · 截止时间 · 相对时间（已取条目不显示截止）。
     * deadline 已逾期时，"已逾期" 三个字用红色（@color/widget_overdue）高亮。
     *
     * 返回 CharSequence 以便 RemoteViews.setTextViewText 兼容 String 和 SpannableString。
     */
    private fun buildMeta(item: PickupItem): CharSequence {
        // 与主界面共用 DisplayText，保证「快递 · 柜号 · 尾号」顺序一致
        val head = DisplayText.meta(item.station, item.cabinet, item.trackingTail, item.courier)
        val deadline = TimeText.deadline(item.deadline)
        val relative = TimeText.relative(item.receivedAt)
        val parts = buildList<String> {
            if (head.isNotBlank()) add(head)
            // 已取条目不再展示截止时间，与主界面已取/归档列表保持一致
            if (item.status != PickupItem.STATUS_TAKEN) {
                item.deadline?.let { add(deadlineBadgeText(it)) }
            }
            add(relative)
        }
        val joined = parts.joinToString(" · ")
        if (deadline == null || !deadline.isOverdue) return joined
        val idx = joined.indexOf(deadline.label)
        if (idx < 0) return joined
        val spannable = SpannableString(joined)
        spannable.setSpan(
            ForegroundColorSpan(androidx.core.content.ContextCompat.getColor(context, R.color.widget_overdue)),
            idx,
            idx + deadline.label.length,
            Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        return spannable
    }

    override fun onDestroy() {
        items = emptyList()
    }
}
