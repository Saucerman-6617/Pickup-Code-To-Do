package com.example.pickup.widget

import android.content.Context
import androidx.annotation.ColorRes
import androidx.annotation.LayoutRes
import androidx.core.content.ContextCompat
import com.example.pickup.R
import com.example.pickup.data.AppSettings
import com.example.pickup.data.WidgetThemeStyle

/** 小组件卡片类型：0=待取 1=逾期 2=疑似 3=已取（与 PickupViewsFactory.viewTypeOf 一致） */
internal const val WIDGET_TYPE_PENDING = 0
internal const val WIDGET_TYPE_OVERDUE = 1
internal const val WIDGET_TYPE_UNCERTAIN = 2
internal const val WIDGET_TYPE_TAKEN = 3

/** 小组件外观样式：跟随系统（宿主按夜间资源自动解析）/ 强制浅色 / 强制深色 */
internal enum class WidgetStyle { FOLLOW_SYSTEM, LIGHT, DARK }

internal fun currentWidgetStyle(context: Context): WidgetStyle =
    when (AppSettings.get(context).widgetThemeStyle) {
        WidgetThemeStyle.LIGHT -> WidgetStyle.LIGHT
        WidgetThemeStyle.DARK -> WidgetStyle.DARK
        else -> WidgetStyle.FOLLOW_SYSTEM
    }

/**
 * 每种样式使用一套独立静态布局，颜色全部写在 XML 中，渲染时不下发任何改色动作：
 * - 跟随系统：@color/widget_*（宿主按夜间模式解析）
 * - 强制浅色 / 深色：@color/wf_l_* / @color/wf_d_* 固定色
 * 样式切换即布局 id 变化，宿主必然重新 inflate，不存在 RemoteViews 旧动作残留问题。
 */
@LayoutRes
internal fun rootLayoutOf(style: WidgetStyle): Int = when (style) {
    WidgetStyle.LIGHT -> R.layout.widget_root_light
    WidgetStyle.DARK -> R.layout.widget_root_dark
    WidgetStyle.FOLLOW_SYSTEM -> R.layout.widget_root
}

@LayoutRes
internal fun itemLayoutOf(style: WidgetStyle, type: Int): Int = when (style) {
    WidgetStyle.LIGHT -> when (type) {
        WIDGET_TYPE_OVERDUE -> R.layout.widget_item_overdue_light
        WIDGET_TYPE_UNCERTAIN -> R.layout.widget_item_uncertain_light
        WIDGET_TYPE_TAKEN -> R.layout.widget_item_taken_light
        else -> R.layout.widget_item_pending_light
    }
    WidgetStyle.DARK -> when (type) {
        WIDGET_TYPE_OVERDUE -> R.layout.widget_item_overdue_dark
        WIDGET_TYPE_UNCERTAIN -> R.layout.widget_item_uncertain_dark
        WIDGET_TYPE_TAKEN -> R.layout.widget_item_taken_dark
        else -> R.layout.widget_item_pending_dark
    }
    WidgetStyle.FOLLOW_SYSTEM -> when (type) {
        WIDGET_TYPE_OVERDUE -> R.layout.widget_item_overdue
        WIDGET_TYPE_UNCERTAIN -> R.layout.widget_item_uncertain
        WIDGET_TYPE_TAKEN -> R.layout.widget_item_taken
        else -> R.layout.widget_item_pending
    }
}

@LayoutRes
internal fun loadingLayoutOf(style: WidgetStyle): Int = when (style) {
    WidgetStyle.LIGHT -> R.layout.widget_item_loading_light
    WidgetStyle.DARK -> R.layout.widget_item_loading_dark
    WidgetStyle.FOLLOW_SYSTEM -> R.layout.widget_item_loading
}

@ColorRes
internal fun overdueColorOf(style: WidgetStyle): Int = when (style) {
    WidgetStyle.LIGHT -> R.color.wf_l_overdue
    WidgetStyle.DARK -> R.color.wf_d_overdue
    WidgetStyle.FOLLOW_SYSTEM -> R.color.widget_overdue
}

internal fun Context.widgetColor(@ColorRes res: Int): Int = ContextCompat.getColor(this, res)
