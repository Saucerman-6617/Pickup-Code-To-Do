package com.example.pickup.capture

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.pickup.widget.WidgetRefresher
import com.example.pickup.work.CleanupWorker

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> {
                ListenerHealth.rebind(context)
                WidgetRefresher.refresh(context)
                CleanupWorker.schedule(context)
            }
        }
    }
}
