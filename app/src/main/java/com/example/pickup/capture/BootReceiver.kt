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

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> {
                val pending = goAsync()
                val appContext = context.applicationContext
                CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                    try {
                        runCatching { ListenerHealth.rebind(appContext) }
                        runCatching { WidgetRefresher.refresh(appContext) }
                        runCatching { CleanupWorker.schedule(appContext) }
                    } finally {
                        pending.finish()
                    }
                }
            }
        }
    }
}
