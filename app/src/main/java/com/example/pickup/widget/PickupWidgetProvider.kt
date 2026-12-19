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
        WidgetRefresher.refresh(context)
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        manager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: android.os.Bundle
    ) {
        WidgetRefresher.render(context, manager, appWidgetId)
    }

    override fun onReceive(context: Context, intent: Intent) {
        // super.onReceive 会把 APPWIDGET_OPTIONS_CHANGED 分发到 onAppWidgetOptionsChanged（已渲染），
        // 因此这里不再重复处理该 action，避免一次变化渲染两次。
        super.onReceive(context, intent)
        when (intent.action) {
            ACTION_MARK_TAKEN -> {
                val itemId = intent.getLongExtra(EXTRA_ITEM_ID, -1L)
                if (itemId > 0 && intent.getBooleanExtra(EXTRA_OPEN_CONFIRM, false)) {
                    // 疑似条目：跳到 App 的确认弹窗，由用户核对后决定是否加入待取
                    runCatchingCancellable {
                        context.startActivity(
                            Intent(context, MainActivity::class.java).apply {
                                putExtra(MainActivity.EXTRA_CONFIRM_ITEM_ID, itemId)
                                addFlags(
                                    Intent.FLAG_ACTIVITY_NEW_TASK or
                                        Intent.FLAG_ACTIVITY_SINGLE_TOP
                                )
                            }
                        )
                    }
                } else if (itemId > 0) {
                    // 每次都用局部作用域，任务结束即回收，避免静态/实例级 scope 长期持有不取消；
                    // 协程内必须兜住异常（含 CancellationException 透传），否则未捕获异常会崩溃进程
                    val pending = goAsync()
                    val appContext = context.applicationContext
                    CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                        try {
                            runCatchingCancellable { PickupRepository.markTaken(appContext, itemId) }
                        } finally {
                            pending.finish()
                        }
                    }
                }
            }

            ACTION_REFRESH -> WidgetRefresher.refresh(context.applicationContext)
        }
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        appWidgetIds.forEach { WidgetConfig.delete(context, it) }
    }
}
