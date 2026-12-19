package com.example.pickup.data

import android.content.Context

/**
 * 桌面组件配置入口。统一从 AppSettings 读取，保证 App 设置页与小组件配置页数据一致。
 * 不再按 appWidgetId 独立存储。
 */
object WidgetConfig {

    fun showTaken(context: Context): Boolean =
        AppSettings.get(context).widgetShowTaken

    fun showUncertain(context: Context): Boolean =
        AppSettings.get(context).widgetShowUncertain

    fun themeStyle(context: Context): Int =
        AppSettings.get(context).widgetThemeStyle

    fun save(context: Context, showTaken: Boolean, showUncertain: Boolean, themeStyle: Int) {
        val s = AppSettings.get(context)
        s.widgetShowTaken = showTaken
        s.widgetShowUncertain = showUncertain
        s.widgetThemeStyle = themeStyle
    }

    /** 实例删除时无需清理，统一存储在 AppSettings */
    @Suppress("UNUSED_PARAMETER")
    fun delete(context: Context, appWidgetId: Int) { /* no-op */ }
}
