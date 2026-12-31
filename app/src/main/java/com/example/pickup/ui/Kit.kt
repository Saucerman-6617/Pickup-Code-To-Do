package com.example.pickup.ui

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldDecorator
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import com.example.pickup.R
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.example.pickup.capture.ListenerHealth
import com.example.pickup.data.AppSettings
import com.example.pickup.data.WidgetThemeStyle
import com.example.pickup.ui.theme.pickupColors
import com.example.pickup.util.TimeText

fun Context.toast(message: String) {
    Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
}

@Composable
fun PageColumn(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding(),
        content = content
    )
}

@Composable
fun PickupTopBar(
    title: String,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {}
) {
    val ink = MaterialTheme.colorScheme.onSurface
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
    ) {
        if (onBack != null) {
            IconButton(
                onClick = onBack,
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 4.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "返回",
                    tint = ink
                )
            }
        }
        Text(
            text = title,
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
            color = ink,
            modifier = Modifier.align(Alignment.Center)
        )
        Row(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = actions
        )
    }
}

@Composable
fun PrimaryButton(
    text: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    bgColor: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.primary,
    textColor: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onPrimary,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(50),
        color = if (enabled) bgColor else bgColor.copy(alpha = 0.4f),
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 50.dp)
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 12.dp)) {
            Text(text, color = textColor, fontSize = 17.sp, fontWeight = FontWeight.Medium)
        }
    }
}

/** 破坏性操作按钮：错误色实心，与主操作（蓝）明显区分 */
@Composable
fun DangerButton(
    text: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.error,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 50.dp)
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 12.dp)) {
            // 使用 onError：浅色错误底上为白字，深色提亮后的错误底上为深字，均满足 4.5:1（P1-6）
            Text(text, color = MaterialTheme.colorScheme.onError, fontSize = 17.sp, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
fun OutlineButton(
    text: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val brandBlue = MaterialTheme.colorScheme.primary
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = Color.Transparent,
        border = androidx.compose.foundation.BorderStroke(1.dp, brandBlue.copy(alpha = 0.55f)),
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 50.dp)
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 12.dp)) {
            Text(text, color = brandBlue, fontSize = 17.sp, fontWeight = FontWeight.Medium)
        }
    }
}

/** 卡片内胶囊操作按钮：视觉高度 32dp，点击热区扩到 48dp 满足触摸目标要求 */
@Composable
fun CapsuleActionButton(
    text: String,
    textColor: Color,
    modifier: Modifier = Modifier,
    containerColor: Color = Color.Transparent,
    borderColor: Color? = null,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(50)
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .widthIn(min = 48.dp)
            .clip(shape)
            .clickable(onClickLabel = text, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .heightIn(min = 32.dp)
                .clip(shape)
                .background(containerColor)
                .then(if (borderColor != null) Modifier.border(1.5.dp, borderColor, shape) else Modifier)
                .padding(horizontal = 14.dp, vertical = 4.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(text, fontSize = 14.sp, color = textColor, fontWeight = FontWeight.Medium, maxLines = 1)
        }
    }
}

/** 弹窗右上角关闭按钮：视觉 32dp 圆形，点击热区 48dp */
@Composable
fun DialogCloseButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    contentDescription: String = "关闭"
) {
    Box(
        modifier = modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(onClickLabel = contentDescription, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerLow),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Filled.Close,
                contentDescription = contentDescription,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        fontSize = 13.sp,
        fontWeight = FontWeight.Medium,
        color = pickupColors().inkTertiary,
        modifier = modifier.padding(horizontal = 4.dp, vertical = 8.dp)
    )
}

@Composable
fun CardSurface(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(content = content)
    }
}

@Composable
fun FormField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    keyboardType: KeyboardType = KeyboardType.Text,
    placeholder: String = "",
    imeAction: ImeAction = ImeAction.Next
) {
    val ink = MaterialTheme.colorScheme.onSurface
    val inkTertiary = pickupColors().inkTertiary
    val brandBlue = MaterialTheme.colorScheme.primary
    val focusManager = LocalFocusManager.current
    // 使用基于 TextFieldState 的新版输入框：其光标手柄拖拽按全文坐标计算，不会被可视区边界夹住
    val state = rememberTextFieldState(value)
    val currentOnValueChange by rememberUpdatedState(onValueChange)
    // 本输入框最后一次上报/同步的值，用于区分“自身回显”与“外部程序化赋值”
    val lastSynced = remember(state) { mutableStateOf(value) }

    // 内部输入变化回传给外部
    LaunchedEffect(state) {
        snapshotFlow { state.text.toString() }.collect { text ->
            if (text != lastSynced.value) {
                lastSynced.value = text
                currentOnValueChange(text)
            }
        }
    }
    // 仅当外部值不是本输入框刚上报的回显、且与当前内容不同时，才写入内部状态
    LaunchedEffect(value) {
        if (value != lastSynced.value && value != state.text.toString()) {
            lastSynced.value = value
            state.setTextAndPlaceCursorAtEnd(value)
        }
    }

    BasicTextField(
        state = state,
        textStyle = TextStyle(fontSize = 18.sp, color = ink, fontWeight = FontWeight.Medium),
        cursorBrush = SolidColor(brandBlue),
        keyboardOptions = KeyboardOptions(
            keyboardType = keyboardType,
            imeAction = imeAction
        ),
        // 最后一个字段使用「完成」动作：接管默认行为并收起键盘
        onKeyboardAction = if (imeAction == ImeAction.Done) {
            androidx.compose.foundation.text.input.KeyboardActionHandler { focusManager.clearFocus() }
        } else {
            null
        },
        lineLimits = TextFieldLineLimits.SingleLine,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 12.dp),
        decorator = TextFieldDecorator { inner ->
            Column {
                Text(label, fontSize = 13.sp, color = inkTertiary)
                Spacer(Modifier.height(6.dp))
                Box {
                    if (state.text.isEmpty() && placeholder.isNotEmpty()) {
                        Text(placeholder, fontSize = 18.sp, color = inkTertiary.copy(alpha = 0.7f))
                    }
                    inner()
                }
            }
        }
    )
}

@Composable
fun SettingRow(
    title: String,
    subtitle: String? = null,
    painter: androidx.compose.ui.graphics.painter.Painter? = null,
    iconTint: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.primary,
    onClick: (() -> Unit)? = null,
    trailing: @Composable () -> Unit = {}
) {
    val ink = MaterialTheme.colorScheme.onSurface
    val inkTertiary = pickupColors().inkTertiary
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier)
            .padding(horizontal = 18.dp, vertical = 15.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (painter != null) {
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .clip(androidx.compose.foundation.shape.CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                androidx.compose.material3.Icon(
                    painter = painter, contentDescription = null,
                    tint = iconTint, modifier = Modifier.size(15.dp)
                )
            }
            Spacer(Modifier.size(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 16.sp, color = ink)
            if (subtitle != null) {
                Text(subtitle, fontSize = 13.sp, color = inkTertiary, modifier = Modifier.padding(top = 3.dp))
            }
        }
        trailing()
    }
}

@Composable
fun SwitchRow(
    title: String,
    subtitle: String? = null,
    painter: androidx.compose.ui.graphics.painter.Painter? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val brandBlue = MaterialTheme.colorScheme.primary
    // 关闭态轨道与白卡片区分 + 可见描边，保证 3:1 边界可辨
    val uncheckedTrack = MaterialTheme.colorScheme.surfaceContainerHighest
    val uncheckedBorder = pickupColors().inkTertiary
    SettingRow(title = title, subtitle = subtitle, painter = painter) {
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = brandBlue,
                uncheckedThumbColor = Color.White,
                uncheckedTrackColor = uncheckedTrack,
                uncheckedBorderColor = uncheckedBorder
            )
        )
    }
}

@Composable
fun ValueRow(
    title: String,
    value: String,
    painter: androidx.compose.ui.graphics.painter.Painter? = null,
    onClick: () -> Unit
) {
    val inkTertiary = pickupColors().inkTertiary
    SettingRow(title = title, painter = painter, onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(value, fontSize = 15.sp, color = inkTertiary)
            Spacer(Modifier.width(4.dp))
            Text("›", fontSize = 18.sp, color = inkTertiary)
        }
    }
}

@Composable
fun DangerRow(
    title: String,
    painter: androidx.compose.ui.graphics.painter.Painter? = null,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 18.dp, vertical = 15.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (painter != null) {
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .clip(androidx.compose.foundation.shape.CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                androidx.compose.material3.Icon(
                    painter = painter, contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(15.dp)
                )
            }
            Spacer(Modifier.size(12.dp))
        }
        Text(title, fontSize = 16.sp, color = MaterialTheme.colorScheme.error)
    }
}

@Composable
fun RowDivider(startPadding: Int = 18) {
    HorizontalDivider(
        color = MaterialTheme.colorScheme.outline,
        thickness = 1.dp,
        modifier = Modifier.padding(start = startPadding.dp)
    )
}

/** 圆形小图标 + 文案，用于引导页与设置页 */
@Composable
fun IconBullet(text: String, icon: ImageVector, modifier: Modifier = Modifier) {
    val brandBlue = MaterialTheme.colorScheme.primary
    val surfaceVariant = MaterialTheme.colorScheme.surfaceVariant
    val ink = MaterialTheme.colorScheme.onSurface
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(surfaceVariant.copy(alpha = 0.65f))
            .padding(horizontal = 18.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(brandBlue.copy(alpha = 0.13f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = brandBlue, modifier = Modifier.size(17.dp))
        }
        Spacer(Modifier.width(12.dp))
        Text(text, fontSize = 15.sp, color = ink)
    }
}

@Composable
fun EmptyHint(text: String, modifier: Modifier = Modifier) {
    val inkTertiary = pickupColors().inkTertiary
    Box(
        modifier = modifier
            .fillMaxWidth()
            .fillMaxHeight(),
        contentAlignment = Alignment.Center
    ) {
        Text(text, fontSize = 14.sp, color = inkTertiary, textAlign = TextAlign.Center)
    }
}

@Composable
fun UiDialog(
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 620.dp)
        ) {
            Column(
                modifier = Modifier
                    .padding(22.dp)
                    .verticalScroll(rememberScrollState()),
                content = content
            )
        }
    }
}

@Composable
fun PrivacyPolicyDialog(onDismiss: () -> Unit) {
    val ink = MaterialTheme.colorScheme.onSurface
    val inkSecondary = MaterialTheme.colorScheme.onSurfaceVariant
    UiDialog(onDismiss = onDismiss) {
        Text("隐私政策", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = ink)
        Spacer(Modifier.height(12.dp))
        Text(PrivacyPolicy.TEXT, fontSize = 13.sp, color = inkSecondary, lineHeight = 22.sp)
        Spacer(Modifier.height(18.dp))
        PrimaryButton(text = "我知道了", onClick = onDismiss)
    }
}

@Composable
fun LicenseDialog(onDismiss: () -> Unit) {
    val ink = MaterialTheme.colorScheme.onSurface
    val inkSecondary = MaterialTheme.colorScheme.onSurfaceVariant
    UiDialog(onDismiss = onDismiss) {
        Text("开源许可证", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = ink)
        Spacer(Modifier.height(6.dp))
        Text("Apache License 2.0", fontSize = 13.sp, color = pickupColors().inkTertiary)
        Spacer(Modifier.height(12.dp))
        Text(
            License.TEXT,
            fontSize = 12.sp,
            color = inkSecondary,
            lineHeight = 19.sp
        )
        Spacer(Modifier.height(18.dp))
        PrimaryButton(text = "我知道了", onClick = onDismiss)
    }
}

@Composable
fun ListenerStatusDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    // 每次 Activity ON_RESUME 就 tick++，强制重新检测 4 项权限状态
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
    // 弹窗首次组合时主动刷新一次监听状态，避免 Activity 已 RESUMED 时拿到陈旧状态（P2-10）
    LaunchedEffect(Unit) { ListenerHealth.refresh(context) }
    val enabled = remember(refreshTick) { ListenerHealth.isEnabled(context) }
    val settings = remember(refreshTick) { AppSettings.get(context) }
    val battery = remember(refreshTick) { ListenerHealth.isBatteryUnrestricted(context) }
    val autoStart = remember(refreshTick) { ListenerHealth.checkAutoStart(context) }
    val listenerState by ListenerHealth.state.collectAsStateWithLifecycle()
    // 未授权时监听绑定必然未生效：强制显示「未开启」，避免与「已连接」同时出现的矛盾状态
    val effectiveState = if (!enabled) ListenerHealth.ListenerState.NotGranted else listenerState
    val waitingConnect = remember(refreshTick, effectiveState) { ListenerHealth.isWaitingForConnect(context) }
    UiDialog(onDismiss = onDismiss) {
        val ink = MaterialTheme.colorScheme.onSurface
        val inkSecondary = MaterialTheme.colorScheme.onSurfaceVariant
        val inkTertiary = pickupColors().inkTertiary
        val brandBlue = MaterialTheme.colorScheme.primary
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("运行状态自检", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = ink)
                Spacer(Modifier.height(4.dp))
                Text("以下状态均在本机检测，不会上传", fontSize = 12.sp, color = inkTertiary)
            }
            androidx.compose.material3.IconButton(onClick = {
                // 刷新按钮同时刷新监听绑定状态与其余检测项（P2-10）
                ListenerHealth.refresh(context)
                refreshTick++
            }) {
                Icon(
                    painter = painterResource(R.drawable.ic_refresh),
                    contentDescription = "刷新",
                    tint = inkSecondary,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        StatusRow("通知使用权", if (enabled) "已开启" else "未开启", if (enabled) StatusPos.POS else StatusPos.NEG, "去设置") { ListenerHealth.openSettings(context) }
        // 监听绑定三态：已连接 / 断开或等待连接（可重新绑定）/ 未授权
        val bindText = when (val s = effectiveState) {
            is ListenerHealth.ListenerState.Connected -> "已连接"
            is ListenerHealth.ListenerState.NotGranted -> "未开启"
            is ListenerHealth.ListenerState.Disconnected -> when {
                waitingConnect -> "等待连接（最近连接 ${TimeText.relative(s.lastConnectedAt)}）"
                s.lastConnectedAt <= 0L -> "尚未连接"
                else -> "已断开（最近连接 ${TimeText.relative(s.lastConnectedAt)}）"
            }
        }
        val bindPos = when (val s = effectiveState) {
            is ListenerHealth.ListenerState.Connected -> StatusPos.POS
            is ListenerHealth.ListenerState.NotGranted -> StatusPos.NEG
            is ListenerHealth.ListenerState.Disconnected ->
                if (waitingConnect) StatusPos.NEUTRAL else StatusPos.NEG
        }
        val bindActionLabel = when (effectiveState) {
            is ListenerHealth.ListenerState.Disconnected -> "重新绑定"
            is ListenerHealth.ListenerState.NotGranted -> "去设置"
            else -> null
        }
        val bindAction: (() -> Unit)? = when (effectiveState) {
            is ListenerHealth.ListenerState.Disconnected -> {
                {
                    ListenerHealth.manualRebind(context)
                    ListenerHealth.refresh(context)
                    refreshTick++
                }
            }
            is ListenerHealth.ListenerState.NotGranted -> {
                { ListenerHealth.openSettings(context) }
            }
            else -> null
        }
        StatusRow("监听绑定", bindText, bindPos, bindActionLabel, bindAction)
        StatusRow("电池策略", if (battery) "无限制" else "可能受系统限制", if (battery) StatusPos.POS else StatusPos.NEG, "去设置") {
            // 改用无需特殊权限的系统电池优化列表（P1-8）：
            // 原 ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS 需要声明 REQUEST_IGNORE_BATTERY_OPTIMIZATIONS，
            // 未声明时 startActivity 抛 SecurityException 被 runCatching 静默吞掉，点击无任何反馈。
            val opened = runCatching {
                context.startActivity(
                    android.content.Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }.isSuccess
            if (!opened) {
                context.toast("无法打开电池优化设置，请手动前往系统设置")
            }
        }
        StatusRow(
            "自启动权限",
            when (autoStart) {
                ListenerHealth.AutoStart.ENABLED -> "已允许"
                ListenerHealth.AutoStart.DISABLED -> "已禁止"
                ListenerHealth.AutoStart.UNKNOWN -> "无法检测，请手动确认"
            },
            when (autoStart) {
                ListenerHealth.AutoStart.ENABLED -> StatusPos.POS
                ListenerHealth.AutoStart.DISABLED -> StatusPos.NEG
                ListenerHealth.AutoStart.UNKNOWN -> StatusPos.NEUTRAL
            },
            "去设置"
        ) { ListenerHealth.openAutoStartSettings(context) }
        StatusRow("最近采集", if (settings.lastCollectAt > 0) TimeText.relative(settings.lastCollectAt) else "暂无记录", if (settings.lastCollectAt > 0) StatusPos.POS else StatusPos.NEG)
        Spacer(Modifier.height(8.dp))
        Text(
            "若显示已允许但未绑定，可在系统设置中把「通知使用权」关闭再开启一次；国产 ROM 还需允许自启动并关闭省电限制。",
            fontSize = 12.sp,
            color = inkSecondary,
            lineHeight = 19.sp
        )
    }
}

@Composable
fun ChoiceDialog(
    title: String,
    options: List<Pair<Int, String>>,
    selected: Int,
    onDismiss: () -> Unit,
    onSelect: (Int) -> Unit,
    description: String? = null
) {
    val brandBlue = MaterialTheme.colorScheme.primary
    val ink = MaterialTheme.colorScheme.onSurface
    val inkTertiary = pickupColors().inkTertiary
    val lineGray = MaterialTheme.colorScheme.outline
    UiDialog(onDismiss = onDismiss) {
        Text(title, fontSize = 19.sp, fontWeight = FontWeight.Bold, color = ink)
        if (!description.isNullOrBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(description, fontSize = 12.sp, color = inkTertiary, lineHeight = 19.sp)
        }
        Spacer(Modifier.height(10.dp))
        options.forEach { (value, label) ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSelect(value) }
                    .padding(vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    label,
                    fontSize = 16.sp,
                    color = if (value == selected) brandBlue else ink,
                    modifier = Modifier.weight(1f)
                )
                if (value == selected) {
                    Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = brandBlue, modifier = Modifier.size(20.dp))
                }
            }
            HorizontalDivider(color = lineGray)
        }
        Spacer(Modifier.height(14.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClickLabel = "取消", onClick = onDismiss),
            contentAlignment = Alignment.Center
        ) {
            Text(
                "取消",
                fontSize = 15.sp,
                color = inkTertiary,
                textAlign = TextAlign.Center
            )
        }
    }
}

/** 小组件主题样式选项文案 */
fun widgetThemeStyleLabel(style: Int): String = when (style) {
    WidgetThemeStyle.LIGHT -> "浅色"
    WidgetThemeStyle.DARK -> "深色"
    else -> "跟随系统"
}

private enum class StatusPos { POS, NEG, NEUTRAL }

@Composable
private fun StatusRow(
    label: String,
    value: String,
    pos: StatusPos,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null
) {
    val inkSecondary = MaterialTheme.colorScheme.onSurfaceVariant
    val brandBlue = MaterialTheme.colorScheme.primary
    val dangerRed = MaterialTheme.colorScheme.error
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, fontSize = 14.sp, color = inkSecondary, modifier = Modifier.width(92.dp))
        Text(
            value,
            fontSize = 14.sp,
            color = when (pos) {
                StatusPos.POS -> brandBlue
                StatusPos.NEG -> dangerRed
                StatusPos.NEUTRAL -> inkSecondary
            },
            modifier = Modifier.weight(1f)
        )
        if (actionLabel != null && onAction != null) {
            Box(
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(onClickLabel = actionLabel, onClick = onAction)
                    .padding(horizontal = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(actionLabel, fontSize = 14.sp, color = brandBlue)
            }
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outline)
}

object PrivacyPolicy {    val TEXT = """
        取件码待办（以下简称"本应用"）只做一件事：把本机收到的快递取件通知，在本机解析成取件码待办。本应用不联网、没有账号体系、不接入任何第三方统计或推送 SDK。

        一、收集的信息种类
        仅限通知标题、通知正文（且必须命中快递取件关键词）、通知来源包名与通知时间。

        二、收集目的
        生成取件码待办条目，并展示在应用内列表与桌面小组件中。

        三、收集方式
        通过系统"通知使用权"（NotificationListenerService）在本机回调读取，使用本机正则规则解析；不读取短信、不读取聊天内容、不读取验证码。

        四、存储
        结构化结果保存在本机应用私有目录的数据库中；通知原文不保存，只保存规范化文本的 SHA-256 哈希用于去重。所有数据不上传服务器。

        五、保存期限
        已取条目默认 7 天后自动归档；已取/已归档条目默认 30 天后自动清除，用户可在设置中调整为更长期限或永不自动清除。待取条目不会因到期被静默删除。

        六、权限调用频度
        仅在系统推送新通知时触发，无定时轮询、无后台常驻前台服务。

        七、用户权利
        可在应用内查阅、修改、删除任意条目；可在设置页分别"清空取件记录"与"清空自定义解析规则"；可在系统设置中关闭通知使用权以撤回授权；卸载应用即销毁全部数据。

        八、第三方 SDK
        无。

        九、未成年人
        本应用不面向未成年人单独提供服务，不收集任何身份信息。

        十、GitHub 联系方式与生效日期
        本应用是开源项目，源码托管于 GitHub：https://github.com/Saucerman-6617/Pickup-Code-To-Do
        欢迎提交 Issue 反馈问题、提交 Pull Request 参与二次开发。本政策自应用发布之日起生效。
    """.trimIndent()
}

object License {
    val TEXT = """
        Copyright 2025 Saucerman-6617

        Licensed under the Apache License, Version 2.0 (the "License");
        you may not use this file except in compliance with the License.
        You may obtain a copy of the License at

            http://www.apache.org/licenses/LICENSE-2.0

        Unless required by applicable law or agreed to in writing, software
        distributed under the License is distributed on an "AS IS" BASIS,
        WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
        See the License for the specific language governing permissions and
        limitations under the License.

        ---

        本应用包含以下第三方开源组件：

        • Jetpack Compose（UI / Runtime / Foundation）— Apache 2.0
        • Jetpack Compose Material3 — Apache 2.0
        • Compose Material Icons — Apache 2.0
        • AndroidX Core / AppCompat / Activity — Apache 2.0
        • AndroidX Lifecycle / WorkManager — Apache 2.0
        • Room（SQLite + ORM）— Apache 2.0
        • DataStore Preferences — Apache 2.0
        • Google Material Components — Apache 2.0
        • Kotlin Standard Library — Apache 2.0
        • IconPark 图标库（bytedance）— Apache 2.0

        包裹类型图标来自 IconPark（https://github.com/bytedance/IconPark），Apache License 2.0。
    """.trimIndent()
}
