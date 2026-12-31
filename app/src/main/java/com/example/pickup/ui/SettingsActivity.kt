package com.example.pickup.ui

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.pickup.BuildConfig
import com.example.pickup.R
import com.example.pickup.data.AppSettings
import com.example.pickup.data.OpMode
import com.example.pickup.data.PickupRepository
import com.example.pickup.data.WidgetThemeStyle
import com.example.pickup.parse.UserRuleStore
import com.example.pickup.ui.theme.pickupColors
import com.example.pickup.ui.theme.PickupTheme
import com.example.pickup.ui.theme.ThemeMode
import com.example.pickup.ui.theme.applyThemeMode
import com.example.pickup.ui.theme.configureEdgeToEdge
import com.example.pickup.widget.PickupWidgetProvider
import com.example.pickup.widget.WidgetRefresher
import kotlinx.coroutines.launch

class SettingsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val settings = AppSettings.get(this)
        applyThemeMode(settings.themeMode)
        configureEdgeToEdge(window, this, settings.themeMode)
        setContent { PickupTheme { SettingsScreen(onBack = { finish() }) } }
    }
}

@Composable
private fun SettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings = remember { AppSettings.get(context) }

    var autoArchive by remember { mutableStateOf(settings.autoArchiveTaken) }
    var purgeDays by remember { mutableIntStateOf(settings.autoPurgeDays) }
    var themeMode by remember { mutableIntStateOf(settings.themeMode) }
    var opMode by remember { mutableIntStateOf(settings.opMode) }
    var showTaken by remember { mutableStateOf(settings.widgetShowTaken) }
    var showUncertain by remember { mutableStateOf(settings.widgetShowUncertain) }
    var widgetThemeStyle by remember { mutableIntStateOf(settings.widgetThemeStyle) }

    var showPurgeDialog by remember { mutableStateOf(false) }
    var showThemeDialog by remember { mutableStateOf(false) }
    var showOpModeDialog by remember { mutableStateOf(false) }
    var showWidgetThemeDialog by remember { mutableStateOf(false) }
    var showClearItemsDialog by remember { mutableStateOf(false) }
    var showClearRulesDialog by remember { mutableStateOf(false) }
    var clearItemCount by remember { mutableIntStateOf(0) }
    var clearRuleCount by remember { mutableIntStateOf(0) }
    var showPrivacy by remember { mutableStateOf(false) }
    var showLicense by remember { mutableStateOf(false) }
    var showStatus by remember { mutableStateOf(false) }

    // 每次回到前台时重读设置：从桌面长按小组件进入「小组件设置」修改配置后返回本页，
    // 内存里的状态需要与 SharedPreferences 重新对齐，否则显示旧值
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                autoArchive = settings.autoArchiveTaken
                purgeDays = settings.autoPurgeDays
                themeMode = settings.themeMode
                opMode = settings.opMode
                showTaken = settings.widgetShowTaken
                showUncertain = settings.widgetShowUncertain
                widgetThemeStyle = settings.widgetThemeStyle
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
    ) {
        PickupTopBar(title = "设置", onBack = onBack)

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
        ) {
            SectionLabel("外观", Modifier.padding(start = 4.dp))
            CardSurface {
                ValueRow(
                    title = "主题风格",
                    value = themeModeLabel(themeMode),
                    painter = painterResource(R.drawable.ic_theme),
                    onClick = { showThemeDialog = true }
                )
                RowDivider()
                ValueRow(
                    title = "操作模式",
                    value = opModeLabel(opMode),
                    painter = painterResource(R.drawable.ic_hand_drag),
                    onClick = { showOpModeDialog = true }
                )
            }

            SectionLabel("数据管理", Modifier.padding(start = 4.dp, top = 18.dp))
            CardSurface {
                SwitchRow(
                    title = "自动归档已取包裹",
                    subtitle = "7天后自动归档",
                    painter = painterResource(R.drawable.ic_archive),
                    checked = autoArchive,
                    onCheckedChange = {
                        autoArchive = it
                        settings.autoArchiveTaken = it
                    }
                )
                RowDivider()
                ValueRow(
                    title = "自动清理归档数据",
                    value = if (purgeDays <= 0) "永不" else "${purgeDays}天",
                    painter = painterResource(R.drawable.ic_purge),
                    onClick = { showPurgeDialog = true }
                )
                RowDivider()
                DangerRow(
                    title = "清空取件记录",
                    painter = painterResource(R.drawable.ic_clear),
                    onClick = {
                        scope.launch {
                            clearItemCount = PickupRepository.countAll(context)
                            showClearItemsDialog = true
                        }
                    }
                )
                RowDivider()
                DangerRow(
                    title = "清空自定义解析规则",
                    painter = painterResource(R.drawable.ic_clear),
                    onClick = {
                        scope.launch {
                            clearRuleCount = UserRuleStore(context).current().size
                            showClearRulesDialog = true
                        }
                    }
                )
            }

            SectionLabel("小组件", Modifier.padding(start = 4.dp, top = 18.dp))
            CardSurface {
                IconSettingRow(painterResource(R.drawable.ic_widget), "创建桌面小组件", trailingChevron = true) {
                    requestPinWidget(context)
                }
                RowDivider()
                ValueRow(
                    title = "小组件主题样式",
                    value = widgetThemeStyleLabel(widgetThemeStyle),
                    painter = painterResource(R.drawable.ic_theme),
                    onClick = { showWidgetThemeDialog = true }
                )
                RowDivider()
                SwitchRow(
                    title = "显示疑似待确认",
                    painter = painterResource(R.drawable.ic_question),
                    checked = showUncertain,
                    onCheckedChange = {
                        showUncertain = it
                        settings.widgetShowUncertain = it
                        WidgetRefresher.refresh(context)
                    }
                )
                RowDivider()
                SwitchRow(
                    title = "显示已取包裹",
                    painter = painterResource(R.drawable.ic_check),
                    checked = showTaken,
                    onCheckedChange = {
                        showTaken = it
                        settings.widgetShowTaken = it
                        WidgetRefresher.refresh(context)
                    }
                )
            }

            SectionLabel("工具", Modifier.padding(start = 4.dp, top = 18.dp))
            CardSurface {
                IconSettingRow(painterResource(R.drawable.ic_scan_setting), "权限运行自检") { showStatus = true }
                RowDivider()
                IconSettingRow(painterResource(R.drawable.ic_config), "解析规则管理") {
                    context.startActivity(android.content.Intent(context, RuleManageActivity::class.java))
                }
            }

            SectionLabel("关于", Modifier.padding(start = 4.dp, top = 18.dp))
            CardSurface {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 15.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconCircle(painterResource(R.drawable.ic_certificate))
                    Spacer(Modifier.size(12.dp))
                    Text("版本号", fontSize = 16.sp, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
                    Text(BuildConfig.VERSION_NAME, fontSize = 15.sp, color = pickupColors().inkTertiary)
                }
                RowDivider()
                IconSettingRow(painterResource(R.drawable.ic_shield), "隐私政策", trailingChevron = true) { showPrivacy = true }
                RowDivider()
                IconSettingRow(painterResource(R.drawable.ic_code), "源代码", trailingChevron = true) {
                    val url = "https://github.com/Saucerman-6617/Pickup-Code-To-Do"
                    runCatching {
                        context.startActivity(
                            android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))
                        )
                    }.onFailure { context.toast("未找到可打开链接的应用") }
                }
                RowDivider()
                IconSettingRow(painterResource(R.drawable.ic_agreement), "开源许可证", trailingChevron = true) { showLicense = true }
            }
            Spacer(Modifier.height(28.dp))
        }
    }

    if (showThemeDialog) {
        ChoiceDialog(
            title = "主题风格",
            options = listOf(
                ThemeMode.FOLLOW_SYSTEM to "跟随系统",
                ThemeMode.LIGHT to "浅色",
                ThemeMode.DARK to "深色"
            ),
            selected = themeMode,
            onDismiss = { showThemeDialog = false },
            onSelect = {
                themeMode = it
                settings.themeMode = it
                showThemeDialog = false
                applyThemeMode(it)
                (context as? SettingsActivity)?.recreate()
            }
        )
    }

    if (showOpModeDialog) {
        ChoiceDialog(
            title = "操作模式",
            options = listOf(
                OpMode.BOTH to "按钮 + 滑动",
                OpMode.BUTTON_ONLY to "仅按钮",
                OpMode.SWIPE_ONLY to "仅滑动"
            ),
            selected = opMode,
            onDismiss = { showOpModeDialog = false },
            onSelect = {
                opMode = it
                settings.opMode = it
                showOpModeDialog = false
            }
        )
    }

    if (showWidgetThemeDialog) {
        ChoiceDialog(
            title = "小组件主题样式",
            options = listOf(
                WidgetThemeStyle.FOLLOW_SYSTEM to "跟随系统",
                WidgetThemeStyle.LIGHT to "浅色",
                WidgetThemeStyle.DARK to "深色"
            ),
            selected = widgetThemeStyle,
            onDismiss = { showWidgetThemeDialog = false },
            onSelect = {
                widgetThemeStyle = it
                settings.widgetThemeStyle = it
                showWidgetThemeDialog = false
                WidgetRefresher.refresh(context)
            }
        )
    }

    if (showPurgeDialog) {
        ChoiceDialog(
            title = "自动清理归档数据",
            options = listOf(30 to "30天", 90 to "90天", 0 to "永不自动清理"),
            selected = purgeDays,
            description = "超过期限的已归档记录会被永久删除且不可恢复；仅影响归档，不影响待取与已取记录。",
            onDismiss = { showPurgeDialog = false },
            onSelect = {
                purgeDays = it
                settings.autoPurgeDays = it
                showPurgeDialog = false
            }
        )
    }

    if (showClearItemsDialog) {
        UiDialog(onDismiss = { showClearItemsDialog = false }) {
            Text("清空取件记录", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.height(10.dp))
            Text(
                "将删除全部 $clearItemCount 条取件记录（含待取、疑似待确认、已取、已归档），自定义解析规则与设置不受影响，操作不可撤销。",
                fontSize = 14.sp,
                color = pickupColors().inkTertiary,
                lineHeight = 21.sp
            )
            Spacer(Modifier.height(18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlineButton("取消", modifier = Modifier.weight(1f), onClick = { showClearItemsDialog = false })
                DangerButton("清空记录", modifier = Modifier.weight(1f), onClick = {
                    showClearItemsDialog = false
                    scope.launch {
                        PickupRepository.clearAll(context)
                        // 清空记录后同步重置「最近采集」，避免自检页仍显示旧的采集时间
                        AppSettings.get(context).lastCollectAt = 0L
                        context.toast("已清空取件记录")
                    }
                })
            }
        }
    }

    if (showClearRulesDialog) {
        UiDialog(onDismiss = { showClearRulesDialog = false }) {
            Text("清空自定义解析规则", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.height(10.dp))
            Text(
                "将删除全部 $clearRuleCount 条自定义规则，内置规则不受影响，操作不可撤销。",
                fontSize = 14.sp,
                color = pickupColors().inkTertiary,
                lineHeight = 21.sp
            )
            Spacer(Modifier.height(18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlineButton("取消", modifier = Modifier.weight(1f), onClick = { showClearRulesDialog = false })
                DangerButton("清空规则", modifier = Modifier.weight(1f), onClick = {
                    showClearRulesDialog = false
                    scope.launch {
                        UserRuleStore(context).save(emptyList())
                        context.toast("已清空自定义解析规则")
                    }
                })
            }
        }
    }

    if (showPrivacy) PrivacyPolicyDialog { showPrivacy = false }
    if (showLicense) LicenseDialog { showLicense = false }
    if (showStatus) ListenerStatusDialog { showStatus = false }
}

private fun themeModeLabel(mode: Int): String = when (mode) {
    ThemeMode.LIGHT -> "浅色"
    ThemeMode.DARK -> "深色"
    else -> "跟随系统"
}

private fun opModeLabel(mode: Int): String = when (mode) {
    OpMode.BUTTON_ONLY -> "仅按钮"
    OpMode.SWIPE_ONLY -> "仅滑动"
    else -> "按钮 + 滑动"
}

@Composable
private fun IconSettingRow(
    painter: Painter,
    title: String,
    trailingChevron: Boolean = false,
    onClick: () -> Unit
) {
    val ink = MaterialTheme.colorScheme.onSurface
    val inkTertiary = pickupColors().inkTertiary
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 18.dp, vertical = 15.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconCircle(painter)
        Spacer(Modifier.size(12.dp))
        Text(title, fontSize = 16.sp, color = ink, modifier = Modifier.weight(1f))
        if (trailingChevron) {
            Text("›", fontSize = 18.sp, color = inkTertiary)
        }
    }
}

@Composable
private fun IconCircle(painter: Painter) {
    Box(
        modifier = Modifier
            .size(24.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center
    ) {
        Icon(painter = painter, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(15.dp))
    }
}

/**
 * 请求桌面启动器在主屏幕上固定一个取件码小组件。
 * 流程：
 *  1. 检查是否支持 PIN_WIDGET 能力（部分启动器不支持，返回 false）
 *  2. 调用 requestPinAppWidget，系统会弹出确认对话框
 *  3. 无论结果如何都 toast 提示：如果没弹出确认 → 权限/启动器问题
 */
private fun requestPinWidget(context: android.content.Context) {
    val am = AppWidgetManager.getInstance(context)
    val provider = ComponentName(context, PickupWidgetProvider::class.java)
    val supported = runCatching { am.isRequestPinAppWidgetSupported }.getOrDefault(false)
    if (!supported) {
        context.toast("当前桌面启动器不支持自动添加小组件")
        return
    }
    // requestPinAppWidget 返回 Boolean 表示是否成功发起（false = 启动器拒绝/不支持），需一并判断
    val ok = runCatching {
        am.requestPinAppWidget(provider, null, null)
    }.getOrDefault(false)
    if (ok) {
        context.toast("已请求添加小组件，请在系统弹窗中确认")
    } else {
        context.toast("创建失败，请检查是否授予创建桌面快捷方式的权限")
    }
}
