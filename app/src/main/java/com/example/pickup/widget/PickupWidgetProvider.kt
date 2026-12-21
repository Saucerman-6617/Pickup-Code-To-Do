package com.example.pickup.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import com.example.pickup.data.PickupRepository
import com.example.pickup.data.WidgetConfig
import com.example.pickup.ui.MainActivity
import com.example.pickup.util.runCatchingCancellable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class PickupWidgetProvider : AppWidgetProvider() {

    companion object {
        const val ACTION_MARK_TAKEN = "com.example.pickup.action.MARK_TAKEN"
        const val ACTION_REFRESH = "com.example.pickup.action.REFRESH"
        const val EXTRA_ITEM_ID = "extra_item_id"
        const val EXTRA_APPWIDGET_ID = "extra_appwidget_id"
        /** 点击疑似条目：打开 App 的确认弹窗，而不是直接标记已取 */
        const val EXTRA_OPEN_CONFIRM = "extra_open_confirm"
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        // 统一走 refresh，确保样式切换检测与重置逻辑在添加 / 系统更新入口同样生效
        runAsync(context) { appContext -> WidgetRefresher.refreshNow(appContext) }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        manager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: android.os.Bundle
    ) {
        runAsync(context) { appContext ->
            WidgetRefresher.render(appContext, AppWidgetManager.getInstance(appContext), appWidgetId)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        // super.onReceive 会把 APPWIDGET_OPTIONS_CHANGED 分发到 onAppWidgetOptionsChanged（已渲染），
        // 因此这里不再重复处理该 action，避免一次变化渲染两次。
        super.onReceive(context, intent)
        when (intent.action) {
            ACTION_MARK_TAKEN -> {
                val itemId = intent.getLongExtra(EXTRA_ITEM_ID, -1L)
                if (itemId > 0 && intent.getBooleanExtra(EXTRA_OPEN_CONFIRM, false)) {
                    // 旧路径（API 26~30 fill-in Intent）携带 EXTRA_OPEN_CONFIRM：跳到 App 确认弹窗
                    runCatchingCancellable {
                        context.startActivity(
                            Intent(context, MainActivity::class.java).apply {
                                action = MainActivity.ACTION_OPEN_CONFIRM
                                putExtra(MainActivity.EXTRA_CONFIRM_ITEM_ID, itemId)
                                addFlags(
                                    Intent.FLAG_ACTIVITY_NEW_TASK or
                                        Intent.FLAG_ACTIVITY_SINGLE_TOP
                                )
                            }
                        )
                    }
                } else if (itemId > 0) {
                    runAsync(context) { appContext ->
                        runCatchingCancellable {
                            PickupRepository.markTaken(appContext, itemId)
                        }
                        // 接收器 finish 前同步刷新一次，确保小组件立即反映最新状态
                        WidgetRefresher.refreshNow(appContext)
                    }
                }
            }

            ACTION_REFRESH -> runAsync(context) { appContext -> WidgetRefresher.refreshNow(appContext) }
        }
    }

    /** 在 goAsync 窗口内用 IO 协程完成查库/渲染，避免主线程同步 I/O */
    private fun runAsync(context: Context, block: suspend (Context) -> Unit) {
        val pending = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                block(appContext)
            } finally {
                pending.finish()
            }
        }
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        appWidgetIds.forEach { WidgetConfig.delete(context, it) }
    }

    override fun onDisabled(context: Context) {
        // 最后一个小组件被移除：取消已预约的时间边界闹钟，避免无意义唤醒
        WidgetRefreshScheduler.cancel(context)
    }
}
