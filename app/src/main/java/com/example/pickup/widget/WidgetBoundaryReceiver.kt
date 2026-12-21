package com.example.pickup.widget

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.pickup.util.runCatchingCancellable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 小组件时间边界接收器：
 * - 边界闹钟（[WidgetRefreshScheduler.ACTION_BOUNDARY]）：到点刷新全部小组件，并在 refreshNow 内自动预约下一节点；
 * - 系统时间 / 时区 / 日期变更：重绘相对时间并重排下一节点。
 */
class WidgetBoundaryReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                runCatchingCancellable { WidgetRefresher.refreshNow(appContext) }
            } finally {
                pending.finish()
            }
        }
    }
}
