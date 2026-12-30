package com.example.pickup.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.pickup.R
import com.example.pickup.capture.ListenerHealth
import com.example.pickup.data.AppSettings
import com.example.pickup.ui.theme.pickupColors
import com.example.pickup.ui.theme.PickupTheme
import com.example.pickup.ui.theme.applyThemeMode
import com.example.pickup.ui.theme.configureEdgeToEdge

class PermissionGuideActivity : ComponentActivity() {

    companion object {
        const val EXTRA_INTRO = "extra_intro"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val settings = AppSettings.get(this)
        applyThemeMode(settings.themeMode)
        configureEdgeToEdge(window, this, settings.themeMode)
        val intro = intent.getBooleanExtra(EXTRA_INTRO, false)
        setContent {
            PickupTheme { GuideScreen(intro = intro, onFinish = { finish() }) }
        }
    }
}

@Composable
private fun GuideScreen(intro: Boolean, onFinish: () -> Unit) {
    val context = LocalContext.current
    val ink = MaterialTheme.colorScheme.onSurface
    val brandBlue = MaterialTheme.colorScheme.primary
    val inkTertiary = pickupColors().inkTertiary
    // 白字绿底对比度达标（> 4.5:1）
    val readyGreen = Color(0xFF2E7D32)

    var showPrivacy by remember { mutableStateOf(false) }
    var showStatus by remember { mutableStateOf(false) }

    // 每次 ON_RESUME 刷新权限状态，从系统设置页返回时自动更新
    var refreshTick by remember { mutableLongStateOf(0L) }
    DisposableEffect(context) {
        val activity = context as? ComponentActivity
        if (activity != null) {
            val ob = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    ListenerHealth.refresh(context)
                    refreshTick++
                }
            }
            activity.lifecycle.addObserver(ob)
            onDispose { activity.lifecycle.removeObserver(ob) }
        } else {
            onDispose { }
        }
    }
    val enabled = remember(refreshTick) { ListenerHealth.isEnabled(context) }
    val battery = remember(refreshTick) { ListenerHealth.isBatteryUnrestricted(context) }
    val listenerState by ListenerHealth.state.collectAsStateWithLifecycle()
    // 进程刚启动时 connected 可能短暂为 false：已授权且最近连接在阈值内视为等待连接，避免首屏误报
    val bound = listenerState is ListenerHealth.ListenerState.Connected ||
        remember(refreshTick, listenerState) { ListenerHealth.isWaitingForConnect(context) }
    val allGranted = enabled && bound && battery

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.height(28.dp))
        Image(
            painter = painterResource(R.drawable.onboarding_parcel),
            contentDescription = null,
            modifier = Modifier.height(150.dp)
        )
        Spacer(Modifier.height(10.dp))
        Text(
            "取件码，一屏可见",
            fontSize = 27.sp,
            fontWeight = FontWeight.Bold,
            color = ink
        )
        Spacer(Modifier.height(8.dp))
        Text(
            "自动识别快递通知，生成桌面待办",
            fontSize = 14.sp,
            color = inkTertiary
        )
        Spacer(Modifier.height(26.dp))
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            IconBullet("数据仅保存在本机", Icons.Filled.Lock)
            IconBullet("不读取验证码与聊天消息", Icons.Filled.Notifications)
            IconBullet("不开权限也能手动录入", Icons.Filled.Edit)
        }
        Spacer(Modifier.height(18.dp))

        if (intro) {
            PrimaryButton("开始使用", onClick = onFinish)
            Spacer(Modifier.height(16.dp))
            Text(
                "首次启动不申请任何权限；你可以在首页随时开启自动识别。",
                fontSize = 12.sp,
                color = inkTertiary,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 12.dp)
            )
        } else {
            // 主按钮始终蓝色「去授予权限」，点开自检弹窗
            PrimaryButton(
                "去授予权限",
                onClick = { showStatus = true }
            )
            Spacer(Modifier.height(12.dp))
            if (allGranted) {
                // 三项权限都齐了 → 副按钮变成绿色实心「开始使用」
                PrimaryButton("开始使用", bgColor = readyGreen, textColor = Color.White, onClick = onFinish)
            } else {
                OutlineButton("先手动用着", onClick = onFinish)
            }
        }
        if (!intro) {
            Spacer(Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(4.dp)
                        .background(inkTertiary)
                )
                Text(
                    "仅读取快递通知的标题与正文，本机解析，不上传、不存原文",
                    fontSize = 12.sp,
                    color = inkTertiary,
                    textAlign = TextAlign.Center,
                    lineHeight = 18.sp
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Box(
            modifier = Modifier
                .heightIn(min = 48.dp)
                .clip(androidx.compose.foundation.shape.RoundedCornerShape(10.dp))
                .clickable(onClickLabel = "查看完整隐私政策") { showPrivacy = true }
                .padding(horizontal = 8.dp),
            contentAlignment = Alignment.Center
        ) {
            Text("查看完整隐私政策", fontSize = 14.sp, color = brandBlue)
        }
        Spacer(Modifier.height(20.dp))
    }

    if (showPrivacy) PrivacyPolicyDialog { showPrivacy = false }
    // 自检弹窗关闭时触发一次刷新（弹窗内手动点了刷新按钮的场景），不在组合阶段写状态
    if (showStatus) ListenerStatusDialog {
        showStatus = false
        refreshTick++
    }
}
