package com.example.pickup.widget

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.text.Spannable
import android.text.SpannableString
import android.text.style.ForegroundColorSpan
import android.view.View
import android.widget.RemoteViews
import androidx.annotation.RequiresApi
import com.example.pickup.R
import com.example.pickup.data.PickupDatabase
import com.example.pickup.data.PickupItem
import com.example.pickup.data.WidgetConfig
import com.example.pickup.data.deadlineBadgeText
import com.example.pickup.data.orderPendingFlat
import com.example.pickup.ui.MainActivity
import com.example.pickup.util.DisplayText
import com.example.pickup.util.TimeText

/**
 * 小组件数据加载与条目渲染的统一入口：
 * - API 26~30：仍由 [PickupWidgetService] / [PickupViewsFactory] 通过 RemoteViewsService 提供数据；
 * - API 31+：由 [WidgetRefresher] 直接下发 RemoteCollectionItems，不再绑定 Service。
 * 两条路径共用同一套排序、视图类型与文案逻辑，避免口径漂移。
 */
internal object WidgetItemRenderer {

    /** 两条小组件路径（API 31+ 集合 / API 26~30 Factory）共用的最大条目数，避免列表过长放大 Binder 事务（P2-5） */
    const val MAX_COLLECTION_ITEMS = 100

    /** 两条路径统一使用的条目数上限计算（纯函数，便于单测） */
    fun widgetItemLimit(total: Int): Int = total.coerceIn(0, MAX_COLLECTION_ITEMS)

    /** 读取当前应展示的条目并按主界面口径排序（已逾期 + 临期 + 日期分组拍平，疑似/已取排后） */
    fun loadItems(context: Context): List<PickupItem> {
        val statuses = buildList {
            add(PickupItem.STATUS_PENDING)
            if (WidgetConfig.showUncertain(context)) add(PickupItem.STATUS_UNCERTAIN)
            if (WidgetConfig.showTaken(context)) add(PickupItem.STATUS_TAKEN)
        }.toIntArray()
        return try {
            val all = PickupDatabase.get(context).pickupDao().listSync(statuses)
            // 与主界面完全共用同一分节排序口径，拍平后顺序一致；
            // 疑似条目排在待取之后（对应主界面底部「疑似」分组），已取条目按接收时间倒序排最后。
            val (taken, active) = all.partition { it.status == PickupItem.STATUS_TAKEN }
            val (uncertain, pending) = active.partition { it.status == PickupItem.STATUS_UNCERTAIN }
            val now = System.currentTimeMillis()
            orderPendingFlat(pending, now) +
                uncertain.sortedByDescending { it.receivedAt } +
                taken.sortedByDescending { it.receivedAt }
        } catch (e: Exception) {
            // 数据库异常时记录日志，便于区分「无数据」与「加载失败」（P2-5）
            android.util.Log.w("WidgetItemRenderer", "loadItems failed", e)
            emptyList()
        }
    }

    /** 条目类型：0=待取 1=逾期 2=疑似 3=已取；决定使用哪套 XML */
    fun viewTypeOf(item: PickupItem, now: Long = System.currentTimeMillis()): Int = when {
        item.status == PickupItem.STATUS_UNCERTAIN -> WIDGET_TYPE_UNCERTAIN
        item.status == PickupItem.STATUS_TAKEN -> WIDGET_TYPE_TAKEN
        isOverdue(item, now) -> WIDGET_TYPE_OVERDUE
        else -> WIDGET_TYPE_PENDING
    }

    /** 是否逾期：已设截止时间、已过期，且尚未取件（已取条目不再提示逾期） */
    fun isOverdue(item: PickupItem, now: Long = System.currentTimeMillis()): Boolean =
        item.status != PickupItem.STATUS_TAKEN &&
            item.deadline != null &&
            item.deadline <= now

    /** 渲染单个条目基础视图（不含点击行为），旧 Factory 与新集合路径共用 */
    fun buildItemView(context: Context, item: PickupItem, style: WidgetStyle): RemoteViews {
        val layoutRes = itemLayoutOf(style, viewTypeOf(item))
        return RemoteViews(context.packageName, layoutRes).apply {
            setTextViewText(R.id.item_code, item.code)
            setTextViewText(R.id.item_station, item.station)
            val meta = buildMeta(context, style, item)
            setTextViewText(R.id.item_meta, meta)
            setViewVisibility(R.id.item_meta, if (meta.isBlank()) View.GONE else View.VISIBLE)
        }
    }

    /**
     * API 31+：构建 RemoteCollectionItems。
     * - 待取：整条点击 → 广播标记已取；
     * - 疑似：整条点击 → 打开主界面确认弹窗（不直接标记已取）；
     * - 已取：不设置点击，点击无响应。
     * 每条使用独立 data URI 的 Immutable PendingIntent，避免不同条目的点击互相覆盖。
     */
    @RequiresApi(Build.VERSION_CODES.S)
    fun buildCollection(
        context: Context,
        appWidgetId: Int,
        items: List<PickupItem>,
        style: WidgetStyle
    ): RemoteViews.RemoteCollectionItems {
        val builder = RemoteViews.RemoteCollectionItems.Builder()
            .setViewTypeCount(4)
            .setHasStableIds(true)
        items.take(widgetItemLimit(items.size)).forEach { item ->
            val views = buildItemView(context, item, style)
            when (item.status) {
                PickupItem.STATUS_PENDING -> views.setOnClickPendingIntent(
                    R.id.item_root,
                    markTakenPendingIntent(context, appWidgetId, item.id)
                )
                PickupItem.STATUS_UNCERTAIN -> views.setOnClickPendingIntent(
                    R.id.item_root,
                    openConfirmPendingIntent(context, appWidgetId, item.id)
                )
                else -> Unit // 已取条目点击无响应
            }
            builder.addItem(item.id, views)
        }
        return builder.build()
    }

    private fun markTakenPendingIntent(context: Context, appWidgetId: Int, itemId: Long): PendingIntent {
        val intent = Intent(context, PickupWidgetProvider::class.java).apply {
            action = PickupWidgetProvider.ACTION_MARK_TAKEN
            putExtra(PickupWidgetProvider.EXTRA_ITEM_ID, itemId)
            putExtra(PickupWidgetProvider.EXTRA_APPWIDGET_ID, appWidgetId)
            data = Uri.parse("pickup://widget/$appWidgetId/mark/$itemId")
        }
        return PendingIntent.getBroadcast(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun openConfirmPendingIntent(context: Context, appWidgetId: Int, itemId: Long): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            action = MainActivity.ACTION_OPEN_CONFIRM
            putExtra(MainActivity.EXTRA_CONFIRM_ITEM_ID, itemId)
            putExtra(PickupWidgetProvider.EXTRA_OPEN_CONFIRM, true)
            data = Uri.parse("pickup://widget/$appWidgetId/confirm/$itemId")
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
        }
        return PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /**
     * 小组件 meta 行：快递 · 柜号 · 尾号 · 截止时间 · 相对时间（已取条目不显示截止）。
     * deadline 已逾期时，"已逾期" 三个字用红色高亮。
     */
    private fun buildMeta(context: Context, style: WidgetStyle, item: PickupItem): CharSequence {
        // 与主界面共用 DisplayText，保证「快递 · 柜号 · 尾号」顺序一致
        val head = DisplayText.meta(item.station, item.cabinet, item.trackingTail, item.courier)
        val deadline = TimeText.deadline(item.deadline)
        val relative = TimeText.relative(item.receivedAt)
        val parts = buildList<String> {
            if (head.isNotBlank()) add(head)
            // 已取条目不再展示截止时间，与主界面已取/归档列表保持一致
            if (item.status != PickupItem.STATUS_TAKEN && item.status != PickupItem.STATUS_ARCHIVED) {
                if (item.deadline != null) {
                    add(deadlineBadgeText(item.deadline))
                } else {
                    // 软提示（门店营业/建议取件）：中性文案，与主界面信息条一致，不参与逾期
                    TimeText.pickupHint(item.pickupHint)?.let { add(it) }
                }
            }
            add(relative)
        }
        val joined = parts.joinToString(" · ")
        if (deadline == null || !deadline.isOverdue) return joined
        val idx = joined.indexOf(deadline.label)
        if (idx < 0) return joined
        val spannable = SpannableString(joined)
        // 逾期红按当前样式取对应资源：跟随系统随夜间解析，强制模式用固定色
        val overdueColorRes = overdueColorOf(style)
        spannable.setSpan(
            ForegroundColorSpan(context.widgetColor(overdueColorRes)),
            idx,
            idx + deadline.label.length,
            Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        return spannable
    }
}
