package com.example.pickup.capture

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.LruCache
import androidx.core.app.NotificationManagerCompat
import com.example.pickup.data.AppSettings

object ListenerHealth {

    private val seen = LruCache<String, Long>(256)

    fun isEnabled(context: Context): Boolean {
        val enabled = NotificationManagerCompat.getEnabledListenerPackages(context)
        return enabled.contains(context.packageName)
    }

    /** 部分 ROM 没有该设置页，必须捕获异常避免崩溃 */
    fun openSettings(context: Context): Boolean = try {
        context.startActivity(
            Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        true
    } catch (e: Exception) {
        try {
            context.startActivity(
                Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            true
        } catch (ignored: Exception) {
            false
        }
    }

    /** 覆盖安装 / 强停 / ROM 解绑后主动请求重绑 */
    fun rebind(context: Context) {
        runCatching {
            val cn = ComponentName(context, PickupNotificationListener::class.java)
            NotificationListenerService.requestRebind(cn)
        }
    }

    fun isBatteryUnrestricted(context: Context): Boolean = runCatching {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        pm.isIgnoringBatteryOptimizations(context.packageName)
    }.getOrDefault(false)

    /** 同一通知重复投递去重（sbn.key + postTime） */
    fun alreadySeen(sbn: StatusBarNotification): Boolean {
        val key = "${sbn.key}|${sbn.postTime}"
        synchronized(seen) {
            if (seen.get(key) != null) return true
            seen.put(key, System.currentTimeMillis())
        }
        return false
    }

    fun markConnected(context: Context) {
        AppSettings.get(context).lastConnectedAt = System.currentTimeMillis()
    }

    fun markDisconnected() {
        // 断开时只记录状态，不清空已有数据
    }

    fun isBoundRecently(context: Context): Boolean {
        val last = AppSettings.get(context).lastConnectedAt
        return last > 0 && System.currentTimeMillis() - last < 24 * 60 * 60 * 1000L
    }
}
