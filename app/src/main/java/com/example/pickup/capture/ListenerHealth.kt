package com.example.pickup.capture

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import androidx.core.app.NotificationManagerCompat
import com.example.pickup.data.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

object ListenerHealth {

    /** 自启动检测结果：UNKNOWN 表示无法确定（多数 ROM 没有公开 API） */
    enum class AutoStart { ENABLED, DISABLED, UNKNOWN }

    /** 监听连接三态：未授权 / 当前已连接 / 已授权但当前断开（附带上次连接时间） */
    sealed interface ListenerState {
        data object NotGranted : ListenerState
        data object Connected : ListenerState
        data class Disconnected(val lastConnectedAt: Long) : ListenerState
    }

    private const val STALE_CONNECTED_MS = 24L * 60 * 60 * 1000
    private val REBIND_DELAYS_MS = longArrayOf(5_000L, 15_000L, 30_000L)

    private val _state = MutableStateFlow<ListenerState>(ListenerState.NotGranted)
    val state: StateFlow<ListenerState> = _state.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** 进程内连接标志：与 Service/UI 同进程共享（Manifest 未声明 android:process） */
    @Volatile
    private var connected: Boolean = false

    /** 本进程内是否明确收到过断开回调：用于区分「刚启动尚未绑定」与「确实断开」 */
    @Volatile
    private var disconnectedInProcess: Boolean = false

    private var rebindJob: Job? = null

    /** 权限或进程状态变化后刷新对外状态（UI ON_RESUME 时调用） */
    fun refresh(context: Context) {
        _state.value = currentState(context)
    }

    private fun currentState(context: Context): ListenerState = when {
        !isEnabled(context) -> ListenerState.NotGranted
        connected -> ListenerState.Connected
        else -> ListenerState.Disconnected(AppSettings.get(context).lastConnectedAt)
    }

    /**
     * 已授权但当前未连接是否可疑：从未连接，或上次连接超过 24h 且此后没有采集记录。
     * 用于 UI 区分「刚刚等待连接（中性）」与「可能已断开（异常）」。
     */
    fun isSuspicious(context: Context, now: Long = System.currentTimeMillis()): Boolean {
        if (!isEnabled(context) || connected) return false
        val settings = AppSettings.get(context)
        val lastConnected = settings.lastConnectedAt
        if (lastConnected <= 0L) return true
        if (now - lastConnected <= STALE_CONNECTED_MS) return false
        return settings.lastCollectAt <= lastConnected
    }

    /**
     * 进程刚启动、Service 尚未回调 onListenerConnected 时的等待态：
     * 已授权、本次进程未明确断开、最近连接在阈值内且无可疑信号 → 视为「等待连接」，
     * 避免首屏把短暂未连接误报为已断开。
     */
    fun isWaitingForConnect(context: Context): Boolean {
        if (!isEnabled(context) || connected || disconnectedInProcess) return false
        val lastConnected = AppSettings.get(context).lastConnectedAt
        return lastConnected > 0L && !isSuspicious(context)
    }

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

    /**
     * 跳转厂商自启动设置页，找不到时落到应用详情页。
     * Android 11+ 包可见性限制下 resolveActivity 可能对未声明的厂商页返回 null，
     * 因此不依赖 resolveActivity，直接尝试 startActivity，失败即尝试下一个候选。
     */
    fun openAutoStartSettings(context: Context) {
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
            if (runCatching { context.startActivity(i) }.isSuccess) return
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

    /**
     * onListenerConnected 回调：标记当前已连接、记录连接时间并取消待执行的重绑。
     * 去掉 60s 写入节流，保证自检看到的是最近一次真实连接时间。
     */
    fun markConnected(context: Context) {
        connected = true
        disconnectedInProcess = false
        cancelRebind()
        val appContext = context.applicationContext
        AppSettings.get(appContext).lastConnectedAt = System.currentTimeMillis()
        _state.value = ListenerState.Connected
    }

    /**
     * onListenerDisconnected 回调：标记断开并刷新三态；
     * 仅当通知使用权仍开启时按 5s/15s/30s 退避最多重绑 3 次（连接成功即取消），
     * 权限已关闭则只提示不重试。
     */
    fun markDisconnected(context: Context) {
        connected = false
        disconnectedInProcess = true
        val appContext = context.applicationContext
        _state.value = currentState(appContext)
        if (isEnabled(appContext)) scheduleRebind(appContext)
    }

    /** 用户手动点击「重新绑定」：立即请求重绑，并在未连上时继续按退避重试 */
    fun manualRebind(context: Context) {
        val appContext = context.applicationContext
        if (!isEnabled(appContext)) return
        cancelRebind()
        rebind(appContext)
        scheduleRebind(appContext)
    }

    /** 限频自动重绑：最多 3 次，退避 5s / 15s / 30s；权限关闭或已连上时立即停止 */
    private fun scheduleRebind(context: Context) {
        synchronized(this) {
            if (!isEnabled(context)) return
            if (rebindJob?.isActive == true) return
            rebindJob = scope.launch {
                for (delayMs in REBIND_DELAYS_MS) {
                    delay(delayMs)
                    if (connected || !isEnabled(context)) break
                    runCatching { rebind(context) }
                }
            }
        }
    }

    private fun cancelRebind() {
        synchronized(this) {
            rebindJob?.cancel()
            rebindJob = null
        }
    }
}
