package com.example.pickup.data

import android.content.Context
import android.content.SharedPreferences

class AppSettings private constructor(context: Context) {

    private val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences("pickup_settings", Context.MODE_PRIVATE)

    var introShown: Boolean
        get() = sp.getBoolean(KEY_INTRO_SHOWN, false)
        set(value) = sp.edit().putBoolean(KEY_INTRO_SHOWN, value).apply()

    /** 已取条目自动归档开关（7 天后） */
    var autoArchiveTaken: Boolean
        get() = sp.getBoolean(KEY_AUTO_ARCHIVE, true)
        set(value) = sp.edit().putBoolean(KEY_AUTO_ARCHIVE, value).apply()

    /** 归档数据自动清理天数，0 表示永不清理 */
    var autoPurgeDays: Int
        get() = sp.getInt(KEY_AUTO_PURGE_DAYS, 30)
        set(value) = sp.edit().putInt(KEY_AUTO_PURGE_DAYS, value).apply()

    /** 小组件显示已取包裹 */
    var widgetShowTaken: Boolean
        get() = sp.getBoolean(KEY_WIDGET_SHOW_TAKEN, false)
        set(value) = sp.edit().putBoolean(KEY_WIDGET_SHOW_TAKEN, value).apply()

    /** 小组件显示疑似待确认 */
    var widgetShowUncertain: Boolean
        get() = sp.getBoolean(KEY_WIDGET_SHOW_UNCERTAIN, true)
        set(value) = sp.edit().putBoolean(KEY_WIDGET_SHOW_UNCERTAIN, value).apply()

    /** 小组件主题样式：0=跟随系统 1=浅色 2=深色 */
    var widgetThemeStyle: Int
        get() = sp.getInt(KEY_WIDGET_THEME_STYLE, WidgetThemeStyle.FOLLOW_SYSTEM)
        set(value) = sp.edit().putInt(KEY_WIDGET_THEME_STYLE, value).apply()

    /** 主题模式：0=跟随系统 1=浅色 2=深色 */
    var themeMode: Int
        get() = sp.getInt(KEY_THEME_MODE, 0)
        set(value) = sp.edit().putInt(KEY_THEME_MODE, value).apply()

    /** 操作模式：0=按钮+滑动 1=仅按钮 2=仅滑动 */
    var opMode: Int
        get() = sp.getInt(KEY_OP_MODE, 0)
        set(value) = sp.edit().putInt(KEY_OP_MODE, value).apply()

    var lastCollectAt: Long
        get() = sp.getLong(KEY_LAST_COLLECT, 0L)
        set(value) = sp.edit().putLong(KEY_LAST_COLLECT, value).apply()

    var lastConnectedAt: Long
        get() = sp.getLong(KEY_LAST_CONNECTED, 0L)
        set(value) = sp.edit().putLong(KEY_LAST_CONNECTED, value).apply()

    companion object {
        private const val KEY_INTRO_SHOWN = "intro_shown"
        private const val KEY_AUTO_ARCHIVE = "auto_archive"
        private const val KEY_AUTO_PURGE_DAYS = "auto_purge_days"
        private const val KEY_WIDGET_SHOW_TAKEN = "widget_show_taken"
        private const val KEY_WIDGET_SHOW_UNCERTAIN = "widget_show_uncertain"
        private const val KEY_WIDGET_THEME_STYLE = "widget_theme_style"
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_OP_MODE = "op_mode"
        private const val KEY_LAST_COLLECT = "last_collect"
        private const val KEY_LAST_CONNECTED = "last_connected"

        @Volatile
        private var instance: AppSettings? = null

        fun get(context: Context): AppSettings =
            instance ?: synchronized(this) {
                instance ?: AppSettings(context).also { instance = it }
            }
    }
}

/** 操作模式取值：0=按钮+滑动 1=仅按钮 2=仅滑动 */
object OpMode {
    const val BOTH = 0
    const val BUTTON_ONLY = 1
    const val SWIPE_ONLY = 2
}

/** 小组件主题样式取值：0=跟随系统 1=浅色 2=深色 */
object WidgetThemeStyle {
    const val FOLLOW_SYSTEM = 0
    const val LIGHT = 1
    const val DARK = 2
}
