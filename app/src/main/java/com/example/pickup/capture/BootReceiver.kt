package com.example.pickup.capture

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.pickup.widget.WidgetRefresher
import com.example.pickup.work.CleanupWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** 系统广播公共处理：在 goAsync 窗口内重绑监听、刷新小组件并重新注册清理任务 */
abstract class SystemRefreshReceiver : BroadcastReceiver() {
    protected fun launchRefresh(context: Context) {
        val pending = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                runCatching { ListenerHealth.rebind(appContext) }
                runCatching { WidgetRefresher.refreshNow(appContext) }
                runCatching { CleanupWorker.schedule(appContext) }
            } finally {
                pending.finish()
            }
        }
    }
}

/** 开机广播：重新申请绑定通知监听、刷新小组件并重新注册清理任务 */
class BootReceiver : SystemRefreshReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            launchRefresh(context)
        }
    }
}

/**
 * 覆盖安装完成：仅接收本包对应的 MY_PACKAGE_REPLACED（Manifest 中 exported=false），
 * 避免与开机广播共用 exported=true 的 receiver。
 */
class PackageReplacedReceiver : SystemRefreshReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            launchRefresh(context)
        }
    }
}
