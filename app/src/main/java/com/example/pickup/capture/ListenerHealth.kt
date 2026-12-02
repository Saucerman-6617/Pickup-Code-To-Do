package com.example.pickup.capture

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.LruCache
import androidx.core.app.NotificationManagerCompat
import com.example.pickup.data.AppSettings

object ListenerHealth {

    private val seen = LruCache<String, Long>(256)

    /** 自启动检测结果：UNKNOWN 表示无法确定（多数 ROM 没有公开 API） */
    enum class AutoStart { ENABLED, DISABLED, UNKNOWN }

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

    /**
     * 自启动权限检测。原生 Android 没有公开 API，国产 ROM 各家实现不同，
     * 因此只使用确定性的探测信号：
     *  1. 应用被强制停止 → DISABLED（可靠，任何方式都不会被拉起）
     *  2. MIUI 安全中心 Settings.Secure 的 auto_start 位 → ENABLED
     *  3. 其他 ROM 一律 UNKNOWN（不做不可靠推断，避免误导）
     *
     * 历史上曾尝试用 elapsedRealtime 差值推断是否重启过，但该逻辑在同一开机
     * 周期内两次打开应用且间隔 > 60s 时会误判为 ENABLED，已废弃。
     */
    fun checkAutoStart(context: Context): AutoStart {
        // 1. 强制停止检测
        val appInfo = runCatching {
            context.packageManager.getApplicationInfo(context.packageName, 0)
        }.getOrNull() ?: return AutoStart.UNKNOWN
        if (appInfo.flags and ApplicationInfo.FLAG_STOPPED != 0) {
            return AutoStart.DISABLED
        }

        // 2. MIUI 检测（com.miui.securitycenter:auto_start）
        runCatching {
            val value = Settings.Secure.getLong(
                context.contentResolver,
                "com.miui.securitycenter:auto_start",
                0L
            )
            if (value > 0) return AutoStart.ENABLED
        }

        return AutoStart.UNKNOWN
    }

    /** 跳转厂商自启动设置页，找不到时落到应用详情页 */
    fun openAutoStartSettings(context: Context) {
        val pm = context.packageManager
        val pkg = context.packageName
        val intents = arrayOf(
            // MIUI
            Intent("miui.intent.action.OP_AUTO_START").addCategory(Intent.CATEGORY_DEFAULT),
            // MIUI 备用
            Intent().setComponent(ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")),
            // EMUI / HarmonyOS
            Intent("huawei.intent.action.HSM_BOOT_START_SETTINGS"),
            // EMUI 备用
            Intent().setComponent(ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity")),
            // OPPO / ColorOS
            Intent().setComponent(ComponentName("com.coloros.safecenter", "com.coloros.safecenter.startupmanager.StartupAppListActivity")),
            // OPPO 新版
            Intent().setComponent(ComponentName("com.oplus.safecenter", "com.oplus.safecenter.startupmanager.StartupAppListActivity")),
            // vivo
            Intent().setComponent(ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.optimizemanager.performance.PerformanceAppDetailsActivity")),
            // vivo 备用
            Intent().setComponent(ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity")),
            // 三星 OneUI — battery optimization 页面，间接触达自启动
            Intent("android.settings.APPLICATION_DETAILS_SETTINGS").setData(android.net.Uri.parse("package:$pkg")),
        )
        for (i in intents) {
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { i.resolveActivity(pm) != null }.getOrDefault(false)) {
                runCatching { context.startActivity(i) }
                return
            }
        }
        // 兜底：应用详情
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                    .setData(android.net.Uri.parse("package:$pkg"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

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
        // 节流：至少间隔 60s 才写一次 SP，避免 onListenerConnected 频繁回调（ROM 重绑、ADB 触发）
        AppSettings.get(context).let { settings ->
            val now = System.currentTimeMillis()
            if (now - settings.lastConnectedAt > 60_000) {
                settings.lastConnectedAt = now
            }
        }
    }

    fun markDisconnected() {
        // 断开时只记录状态，不清空已有数据
    }

    fun isBoundRecently(context: Context): Boolean {
        val last = AppSettings.get(context).lastConnectedAt
        return last > 0 && System.currentTimeMillis() - last < 24 * 60 * 60 * 1000L
    }
}
