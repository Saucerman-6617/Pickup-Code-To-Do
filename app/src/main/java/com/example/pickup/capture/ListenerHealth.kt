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
     * 自启动权限检测。
     * 原生 Android 无公开 API，国产 ROM 各家实现不同，因此综合多种方式探测：
     *  1. 应用被强制停止 → DISABLED（强制停止状态下任何方式都不会被拉起）
     *  2. MIUI 安全中心的 auto_start 设置位
     *  3. AppSettings 中记录的 bootSelfStartAt：开机后首次进入应用时写入，下次开机仍有值说明自启动成功
     *  4. 其余 ROM 一律返回 UNKNOWN，引导用户手动确认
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

        // 3. 开机自启动历史成功标记：bootTs 为 SystemProperties 模拟，用 elapsedRealtime 差值
        val settings = AppSettings.get(context)
        val bootElapsed = SystemClock.elapsedRealtime()
        val savedBoot = settings.bootElapsedAt
        if (savedBoot > 0L && bootElapsed - savedBoot > 60_000L) {
            // 差值超过 60s 表示发生过重启，且本次能读到 savedBoot → 自启动成功
            return AutoStart.ENABLED
        }

        return AutoStart.UNKNOWN
    }

    /**
     * 记录开机基准 elapsedRealtime，供下次开机后 checkAutoStart 比对。
     * 在 Application.onCreate 或任何 Activity 的首帧调用一次即可。
     */
    fun markBootMoment(context: Context) {
        AppSettings.get(context).bootElapsedAt = SystemClock.elapsedRealtime()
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
