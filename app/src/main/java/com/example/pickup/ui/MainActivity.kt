package com.example.pickup.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.example.pickup.R
import com.example.pickup.capture.ListenerHealth
import com.example.pickup.data.AppSettings
import com.example.pickup.data.OpMode
import com.example.pickup.data.ParcelIcon
import com.example.pickup.data.PickupDatabase
import com.example.pickup.data.PickupItem
import com.example.pickup.data.PickupRepository
import com.example.pickup.data.deadlineBadgeText
import com.example.pickup.data.groupByReceivedDate
import com.example.pickup.data.pendingSections
import com.example.pickup.parse.PickupParser
import com.example.pickup.ui.theme.pickupColors
import com.example.pickup.ui.theme.PickupTheme
import com.example.pickup.ui.theme.applyThemeMode
import com.example.pickup.ui.theme.configureEdgeToEdge
import com.example.pickup.util.TimeText
import com.example.pickup.util.runCatchingCancellable
import com.example.pickup.widget.WidgetRefresher
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    companion object {
        /** 桌面小组件点击疑似条目时传入：直接打开该条目的「待确认包裹」弹窗 */
        const val EXTRA_CONFIRM_ITEM_ID = "extra_confirm_item_id"
        /** 仅本应用组件发出的打开确认弹窗 action，避免外部 Intent 随意触发 */
        const val ACTION_OPEN_CONFIRM = "com.example.pickup.action.OPEN_CONFIRM"
        private const val KEY_OPEN_CONFIRM_ID = "state_open_confirm_item_id"
    }

    private val themeModeState = mutableIntStateOf(0)
    private val openConfirmIdState = mutableStateOf<Long?>(null)

    /** 仅接受本应用约定 action 携带的条目 id；外部应用无法伪造确认请求 */
    private fun confirmIdFromIntent(intent: Intent?): Long? {
        if (intent == null || intent.action != ACTION_OPEN_CONFIRM) return null
        return intent.getLongExtra(EXTRA_CONFIRM_ITEM_ID, -1L).takeIf { it > 0 }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        openConfirmIdState.value = confirmIdFromIntent(intent)
            ?: savedInstanceState?.getLong(KEY_OPEN_CONFIRM_ID, -1L)?.takeIf { it > 0 }
        val settings = com.example.pickup.data.AppSettings.get(this)
        applyThemeMode(settings.themeMode)
        themeModeState.intValue = settings.themeMode
        configureEdgeToEdge(window, this, settings.themeMode)
        if (!settings.introShown && savedInstanceState == null) {
            settings.introShown = true
            startActivity(
                Intent(this, PermissionGuideActivity::class.java)
                    .putExtra(PermissionGuideActivity.EXTRA_INTRO, true)
            )
        }
        setContent {
            val themeMode by themeModeState
            PickupTheme(themeMode = themeMode) {
                MainScreen(
                    openConfirmId = openConfirmIdState.value,
                    onOpenConfirmConsumed = { openConfirmIdState.value = null }
                )
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        // 配置变更/后台重建时保留待打开的确认弹窗请求，避免重建后丢失
        openConfirmIdState.value?.let { outState.putLong(KEY_OPEN_CONFIRM_ID, it) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        confirmIdFromIntent(intent)?.let {
            openConfirmIdState.value = it
        }
    }

    override fun onResume() {
        super.onResume()
        val current = com.example.pickup.data.AppSettings.get(this).themeMode
        if (themeModeState.intValue != current) {
            themeModeState.intValue = current
            applyThemeMode(current)
            configureEdgeToEdge(window, this, current)
        }
    }
}

/**
 * 列表辅助信息：快递公司 / 柜号 / 运单尾号，统一走 DisplayText，保证与小组件一致。
 * 存在软提示时间（门店营业/建议取件）且无硬截止时，以中性样式追加「… 前可取」。
 */
private fun PickupItem.metaLine(now: Long = System.currentTimeMillis()): String {
    val base = com.example.pickup.util.DisplayText.meta(station, cabinet, trackingTail, courier)
    val hint = if (deadline == null &&
        status != PickupItem.STATUS_TAKEN && status != PickupItem.STATUS_ARCHIVED
    ) {
        com.example.pickup.util.TimeText.pickupHint(pickupHint, now)
    } else null
    return if (hint != null) "$base · $hint" else base
}

/** 分节标题：仅在存在多个分节时展示，避免单节列表出现多余标题 */
@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        fontSize = 13.sp,
        fontWeight = FontWeight.Medium,
        // 与「疑似待确认」标题统一使用次级正文色，比 inkTertiary 更清晰
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 6.dp, top = 4.dp, bottom = 2.dp)
    )
}

/** 截止时间徽章：已逾期红色，未逾期橙色；未设截止时不显示 */
@Composable
private fun DeadlineBadge(
    deadline: Long?,
    now: Long = System.currentTimeMillis(),
    uncertain: Boolean = false
) {
    if (deadline == null) return
    val display = TimeText.deadline(deadline, now) ?: return
    val colors = pickupColors()
    if (display.isOverdue) {
        // 逾期徽章：橙色渐变胶囊 + 深棕文字
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(
                    Brush.linearGradient(
                        listOf(colors.overdueBadgeStart, colors.overdueBadgeEnd)
                    )
                )
                .padding(horizontal = 9.dp, vertical = 3.dp)
        ) {
            Text(
                text = display.fullText,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                color = colors.overdueBadgeText,
                maxLines = 1
            )
        }
        return
    }
    // 疑似卡片使用紫罗兰徽章，与卡片色系统一
    if (uncertain) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(
                    Brush.linearGradient(
                        listOf(colors.uncertainBadgeStart, colors.uncertainBadgeEnd)
                    )
                )
                .padding(horizontal = 9.dp, vertical = 3.dp)
        ) {
            Text(
                text = deadlineBadgeText(deadline, now),
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                color = colors.uncertainBadgeText,
                maxLines = 1
            )
        }
        return
    }
    Surface(shape = RoundedCornerShape(50), color = colors.orangeSoft) {
        Text(
            text = deadlineBadgeText(deadline, now),
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            // 橙色文字专用色：浅色橙底 5.46:1、深色橙底 6.91:1（P1-6）
            color = colors.orangeText,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}

/** 列表数据三态：加载中不渲染空态，异常提供重试入口（P2-7） */
private sealed interface ItemsUiState {
    data object Loading : ItemsUiState
    data class Success(val items: List<PickupItem>) : ItemsUiState
    data object Error : ItemsUiState
}

@Composable
private fun ItemsLoadingState() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun ItemsErrorState(onRetry: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            "加载失败，请重试",
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(Modifier.height(14.dp))
        PrimaryButton(text = "重试", modifier = Modifier.width(160.dp), onClick = onRetry)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MainScreen(
    openConfirmId: Long? = null,
    onOpenConfirmConsumed: () -> Unit = {}
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val dao = remember { PickupDatabase.get(context).pickupDao() }
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    // 显式三态：Loading 不渲染空态，Error 提供重试入口（P2-7）
    var retryTick by remember { mutableIntStateOf(0) }
    val itemsState by produceState<ItemsUiState>(ItemsUiState.Loading, dao, retryTick) {
        value = ItemsUiState.Loading
        dao.observeAll()
            .catch { value = ItemsUiState.Error }
            .collect { value = ItemsUiState.Success(it) }
    }
    val items = (itemsState as? ItemsUiState.Success)?.items.orEmpty()
    // 时间流：每 30 秒推进一次，仅在生命周期 STARTED 期间运行，避免后台空转（P2-8）
    val now by produceState(initialValue = System.currentTimeMillis(), lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                delay(30_000)
                value = System.currentTimeMillis()
            }
        }
    }

    var tab by rememberSaveable { mutableIntStateOf(0) }
    // 弹窗状态用 id 持久化（P2-8）：旋转/字体缩放/进程重建后重新从数据中解析条目，弹窗不丢失
    var menuItemId by rememberSaveable { mutableStateOf<Long?>(null) }
    var editingId by rememberSaveable { mutableStateOf<Long?>(null) }
    // 标记本次编辑来自「待确认包裹」弹窗：保存后回到确认弹窗继续核对，而不是直接回主界面
    var editFromConfirm by rememberSaveable { mutableStateOf(false) }
    var confirmingId by rememberSaveable { mutableStateOf<Long?>(null) }
    var deletingId by rememberSaveable { mutableStateOf<Long?>(null) }
    var iconPickerItemId by rememberSaveable { mutableStateOf<Long?>(null) }
    var iconSaving by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }
    // 按 Tab 保存各自分支的可保存状态（搜索词、时间筛选、LazyColumn 滚动位置），切换 Tab 不丢失（P1-5）
    val tabStateHolder = rememberSaveableStateHolder()

    val editing = editingId?.let { id -> items.firstOrNull { it.id == id } }
    val confirming = confirmingId?.let { id ->
        items.firstOrNull { it.id == id && it.status == PickupItem.STATUS_UNCERTAIN }
    }
    val deleting = deletingId?.let { id -> items.firstOrNull { it.id == id } }

    // 条目随 Room Flow 实时解析，保证高亮与最新落库值一致
    val iconPickerItem = iconPickerItemId?.let { id -> items.firstOrNull { it.id == id } }
    LaunchedEffect(iconPickerItemId, itemsState) {
        val id = iconPickerItemId
        if (id != null && itemsState is ItemsUiState.Success && items.none { it.id == id }) {
            iconPickerItemId = null
            iconSaving = false
        }
    }
    // 目标条目被删除或状态变化后自动关闭陈旧弹窗（P0-2 / P2-8）
    LaunchedEffect(itemsState, confirmingId) {
        val id = confirmingId ?: return@LaunchedEffect
        if (itemsState !is ItemsUiState.Success) return@LaunchedEffect
        val target = items.firstOrNull { it.id == id }
        if (target == null || target.status != PickupItem.STATUS_UNCERTAIN) confirmingId = null
    }
    LaunchedEffect(itemsState, deletingId) {
        val id = deletingId ?: return@LaunchedEffect
        if (itemsState !is ItemsUiState.Success) return@LaunchedEffect
        if (items.none { it.id == id }) deletingId = null
    }
    val openIconPicker: (PickupItem) -> Unit = { item ->
        menuItemId = null
        iconSaving = false
        iconPickerItemId = item.id
    }

    // 桌面小组件点击疑似条目 → 首次数据加载完成后再打开确认弹窗；
    // 仅当条目仍处于「疑似待确认」才弹出，已取/归档/已删除条目不弹窗、不修改状态（P0-2）
    LaunchedEffect(openConfirmId, itemsState) {
        val id = openConfirmId ?: return@LaunchedEffect
        if (itemsState !is ItemsUiState.Success) return@LaunchedEffect
        val target = items.firstOrNull { it.id == id }
        when {
            target == null -> Unit
            target.status == PickupItem.STATUS_UNCERTAIN -> {
                tab = 0
                confirmingId = target.id
            }
            else -> context.toast("该包裹已处理，无需确认")
        }
        onOpenConfirmConsumed()
    }

    // 三项权限联合跟踪，每次 ON_RESUME 重新检测
    var refreshTick by remember { mutableLongStateOf(0L) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                ListenerHealth.refresh(context)
                refreshTick++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val listenerEnabled = remember(refreshTick) { ListenerHealth.isEnabled(context) }
    val batteryUnrestricted = remember(refreshTick) { ListenerHealth.isBatteryUnrestricted(context) }
    val listenerState by ListenerHealth.state.collectAsStateWithLifecycle()
    // 操作模式：从设置页返回时随 refreshTick 重新读取
    val opMode = remember(refreshTick) { AppSettings.get(context).opMode }
    val swipeEnabled = opMode != OpMode.BUTTON_ONLY
    val showActionButton = opMode != OpMode.SWIPE_ONLY

    val pending = remember(items) { items.filter { it.status == PickupItem.STATUS_PENDING } }
    val pendingGroups = remember(pending, now) { pendingSections(pending, now) }
    val uncertain = remember(items) { items.filter { it.status == PickupItem.STATUS_UNCERTAIN } }
    val taken = remember(items) { items.filter { it.status == PickupItem.STATUS_TAKEN } }
    val archived = remember(items) { items.filter { it.status == PickupItem.STATUS_ARCHIVED } }

    val colors = pickupColors()
    val ink = MaterialTheme.colorScheme.onSurface
    val brandBlue = MaterialTheme.colorScheme.primary
    val brandOrange = colors.brandOrange
    val pageBg = MaterialTheme.colorScheme.background
    val inkTertiary = colors.inkTertiary

    /** 撤销失败时的统一提示：条件更新未命中说明条目期间已变化 */
    suspend fun undoOrExplain(expectedStatus: Int, item: PickupItem) {
        val restored = runCatchingCancellable {
            PickupRepository.restoreSnapshot(context, item, expectedStatus)
        }
        when {
            restored.isFailure -> context.toast("撤销失败，请重试")
            restored.getOrNull() == false ->
                snackbarHostState.showSnackbar(message = "条目已变化，无法撤销", duration = SnackbarDuration.Short)
        }
    }

    /** 执行状态操作，完成后展示可撤销 Snackbar，撤销时按操作前快照精确还原（异常不崩溃） */
    fun performOp(item: PickupItem, op: ItemOp) {
        menuItemId = null
        scope.launch {
            val done = runCatchingCancellable {
                when (op) {
                    ItemOp.MARK_TAKEN -> PickupRepository.markTaken(context, item.id)
                    ItemOp.ARCHIVE -> PickupRepository.archive(context, item.id)
                    ItemOp.RESTORE_PENDING -> PickupRepository.markPending(context, item.id)
                }
            }
            if (done.isFailure) {
                context.toast("操作失败，请重试")
                return@launch
            }
            snackbarHostState.currentSnackbarData?.dismiss()
            val result = snackbarHostState.showSnackbar(
                message = op.message,
                actionLabel = "撤销",
                duration = SnackbarDuration.Short
            )
            if (result == SnackbarResult.ActionPerformed) {
                val expectedStatus = when (op) {
                    ItemOp.MARK_TAKEN -> PickupItem.STATUS_TAKEN
                    ItemOp.ARCHIVE -> PickupItem.STATUS_ARCHIVED
                    ItemOp.RESTORE_PENDING -> PickupItem.STATUS_PENDING
                }
                undoOrExplain(expectedStatus, item)
            }
        }
    }

    /** 忽略疑似条目：卡片菜单与确认弹窗共用同一套「可在提示条中撤销」行为 */
    fun ignoreWithUndo(item: PickupItem) {
        menuItemId = null
        scope.launch {
            val done = runCatchingCancellable { PickupRepository.ignoreUncertain(context, item.id) }
            if (done.isFailure) {
                context.toast("操作失败，请重试")
                return@launch
            }
            snackbarHostState.currentSnackbarData?.dismiss()
            val result = snackbarHostState.showSnackbar(
                message = "已忽略该包裹",
                actionLabel = "撤销",
                duration = SnackbarDuration.Short
            )
            if (result == SnackbarResult.ActionPerformed) {
                undoOrExplain(PickupItem.STATUS_ARCHIVED, item)
            }
        }
    }

    /** 复制取件码到剪贴板，并用 Snackbar 明确反馈 */
    fun copyCode(item: PickupItem) {
        val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText("取件码", item.code))
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(
                message = "已复制 ${item.code}",
                duration = SnackbarDuration.Short
            )
        }
    }

    /** 删除条目并统一走 Snackbar 提供撤销（按删除前快照回插） */
    fun deleteWithUndo(item: PickupItem) {
        menuItemId = null
        scope.launch {
            val done = runCatchingCancellable { PickupRepository.delete(context, item.id) }
            if (done.isFailure) {
                snackbarHostState.currentSnackbarData?.dismiss()
                snackbarHostState.showSnackbar(message = "删除失败，请重试", duration = SnackbarDuration.Short)
                return@launch
            }
            snackbarHostState.currentSnackbarData?.dismiss()
            val result = snackbarHostState.showSnackbar(
                message = "已删除取件码",
                actionLabel = "撤销",
                duration = SnackbarDuration.Short
            )
            if (result == SnackbarResult.ActionPerformed) {
                val restored = runCatchingCancellable { PickupRepository.restoreDeleted(context, item) }
                when {
                    restored.isFailure -> context.toast("恢复失败，请重试")
                    restored.getOrNull() == false ->
                        snackbarHostState.showSnackbar(
                            message = "同取件码已重新入库，无法恢复原条目",
                            duration = SnackbarDuration.Short
                        )
                }
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(pageBg)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 64.dp)
                .padding(start = 20.dp, end = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "取件码待办",
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                color = ink,
                modifier = Modifier.weight(1f)
            )
            // 视觉仍是 36dp 圆形「+」，外层 48dp 热区满足最小触摸目标
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = ripple(color = Color.White.copy(alpha = 0.25f))
                    ) { context.startActivity(Intent(context, ManualAddActivity::class.java)) },
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(brandBlue),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Filled.Add,
                        contentDescription = "新增取件码",
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(21.dp)
                    )
                }
            }
            IconButton(
                onClick = { context.startActivity(Intent(context, SettingsActivity::class.java)) },
                modifier = Modifier.size(48.dp)
            ) {
                Icon(Icons.Filled.Settings, contentDescription = "设置", tint = ink, modifier = Modifier.size(23.dp))
            }
        }

        // 三项权限都齐了 → 隐藏提示；否则显示最紧迫的那一条
        // 进程刚启动尚未绑定且最近连接正常时视为「等待连接」，不误报断开
        val listenerDisconnected = listenerState is ListenerHealth.ListenerState.Disconnected &&
            !ListenerHealth.isWaitingForConnect(context)
        val hintText = when {
            !listenerEnabled -> "通知读取未生效，点击授予权限"
            listenerDisconnected -> "通知监听已断开，点击重新绑定"
            !batteryUnrestricted -> "电池优化可能限制后台运行，点击处理"
            else -> null  // 全齐 → 不显示
        }
        if (hintText != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)  // 触摸目标 ≥ 48dp（P1-7）
                    .clickable {
                        when {
                            !listenerEnabled ->
                                context.startActivity(Intent(context, PermissionGuideActivity::class.java))
                            listenerDisconnected -> {
                                ListenerHealth.manualRebind(context)
                                context.toast("正在尝试重新绑定通知监听")
                            }
                            else ->
                                context.startActivity(Intent(context, PermissionGuideActivity::class.java))
                        }
                    }
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(brandOrange)
                )
                Spacer(Modifier.width(8.dp))
                // 橙色文字专用色：浅色页底 5.57:1、深色页底 9.09:1（P1-6）
                Text(hintText, fontSize = 14.sp, color = colors.orangeText, fontWeight = FontWeight.Medium)
                Spacer(Modifier.width(4.dp))
                Text("›", fontSize = 15.sp, color = colors.orangeText)
            }
        }

        TabBar(
            selected = tab,
            pendingCount = pending.size + uncertain.size,
            takenCount = taken.size,
            archivedCount = archived.size,
            onSelect = { tab = it }
        )

        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = {
                refreshing = true
                scope.launch {
                    // 真实刷新动作：重跑归档/清理并刷新桌面小组件（数据列表本身由 Room Flow 自动更新）
                    runCatching { PickupRepository.runCleanup(context) }
                    runCatching { WidgetRefresher.refresh(context) }
                    refreshing = false
                }
            },
            modifier = Modifier.weight(1f)
        ) {
            // 按 Tab 保存各自分支的可保存状态（搜索词、时间筛选、滚动位置），切换 Tab 不丢失（P1-5）
            tabStateHolder.SaveableStateProvider(tab) {
            when (itemsState) {
            ItemsUiState.Loading -> ItemsLoadingState()
            ItemsUiState.Error -> ItemsErrorState(onRetry = { retryTick++ })
            is ItemsUiState.Success -> when (tab) {
            0 -> {
                if (pending.isEmpty() && uncertain.isEmpty()) {
                    val emptyReason = when {
                        !listenerEnabled -> "尚未授予通知读取权限，收到快递通知后不会自动出现在这里"
                        listenerDisconnected -> "通知监听已断开，点击顶部提示可重新绑定"
                        else -> "收到快递通知后会自动出现在这里"
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(
                            "暂无待取包裹",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Medium,
                            color = ink
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            emptyReason + if (!showActionButton) "\n左滑卡片即可标记已取" else "",
                            fontSize = 13.sp,
                            color = inkTertiary,
                            textAlign = TextAlign.Center,
                            lineHeight = 20.sp
                        )
                        Spacer(Modifier.height(22.dp))
                        PrimaryButton(
                            text = "手动新增",
                            modifier = Modifier.width(200.dp),
                            onClick = { context.startActivity(Intent(context, ManualAddActivity::class.java)) }
                        )
                        Spacer(Modifier.height(10.dp))
                        OutlineButton(
                            text = "从剪贴板导入",
                            modifier = Modifier.width(200.dp),
                            onClick = {
                                context.startActivity(
                                    Intent(context, ManualAddActivity::class.java)
                                        .putExtra(ManualAddActivity.EXTRA_IMPORT_CLIPBOARD, true)
                                )
                            }
                        )
                    }
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        val showPendingHeaders = pendingGroups.size > 1
                        pendingGroups.forEach { section ->
                            if (showPendingHeaders) {
                                item(key = "pending-${section.title}") { SectionHeader(section.title) }
                            }
                            items(section.items, key = { it.id }) { item ->
                                SwipeableItemCard(
                                    startAction = SwipeAction.NONE,
                                    endAction = SwipeAction.MARK_TAKEN,
                                    onAction = { action -> action.op?.let { performOp(item, it) } },
                                    enabled = swipeEnabled
                                ) {
                                    PickupCard(
                                        item = item,
                                        now = now,
                                        menuExpanded = menuItemId == item.id,
                                        onMenuOpen = { menuItemId = item.id },
                                        onMenuDismiss = { menuItemId = null },
                                        onMarkTaken = { performOp(item, ItemOp.MARK_TAKEN) },
                                        onArchive = { performOp(item, ItemOp.ARCHIVE) },
                                        onEdit = {
                                            menuItemId = null
                                            editingId = item.id
                                        },
                                        onDelete = {
                                            menuItemId = null
                                            deletingId = item.id
                                        },
                                        onPickIcon = { openIconPicker(item) },
                                        onCopy = { copyCode(item) },
                                        showActionButton = showActionButton
                                    )
                                }
                            }
                        }
                        if (uncertain.isNotEmpty()) {
                            item(key = "uncertain-header") { UncertainSectionHeader(uncertain.size) }
                            items(uncertain, key = { "uncertain-${it.id}" }) { item ->
                                PickupCard(
                                    item = item,
                                    now = now,
                                    menuExpanded = menuItemId == item.id,
                                    onMenuOpen = { menuItemId = item.id },
                                    onMenuDismiss = { menuItemId = null },
                                    onMarkTaken = {},
                                    onArchive = {},
                                    onEdit = {
                                        menuItemId = null
                                        editingId = item.id
                                    },
                                    onDelete = {
                                        menuItemId = null
                                        deletingId = item.id
                                    },
                                    onPickIcon = { openIconPicker(item) },
                                    onCopy = { copyCode(item) },
                                    // 疑似条目没有滑动操作，确认按钮始终显示
                                    showActionButton = true,
                                    uncertain = true,
                                    onConfirm = { confirmingId = item.id },
                                    onIgnore = { ignoreWithUndo(item) }
                                )
                            }
                        }
                    }
                }
            }

            1 -> {
                HistoryList(
                    items = taken,
                    now = now,
                    emptyText = "还没有已取的包裹",
                    primaryLabel = "归档",
                    onPrimary = { item -> performOp(item, ItemOp.ARCHIVE) },
                    startSwipe = SwipeAction.RESTORE_PENDING,
                    endSwipe = SwipeAction.ARCHIVE,
                    onOp = { item, op -> performOp(item, op) },
                    onEdit = { item ->
                        menuItemId = null
                        editingId = item.id
                    },
                    onDelete = { item ->
                        menuItemId = null
                        deletingId = item.id
                    },
                    onPickIcon = openIconPicker,
                    onCopy = { copyCode(it) },
                    menuItemId = menuItemId,
                    onMenuOpen = { menuItemId = it },
                    onMenuDismiss = { menuItemId = null },
                    swipeEnabled = swipeEnabled,
                    showActionButton = showActionButton
                )
            }

            else -> {
                HistoryList(
                    items = archived,
                    now = now,
                    emptyText = "归档中没有条目",
                    primaryLabel = null,
                    onPrimary = null,
                    startSwipe = SwipeAction.RESTORE_PENDING,
                    endSwipe = SwipeAction.NONE,
                    onOp = { item, op -> performOp(item, op) },
                    onEdit = { item ->
                        menuItemId = null
                        editingId = item.id
                    },
                    onDelete = { item ->
                        menuItemId = null
                        deletingId = item.id
                    },
                    onPickIcon = openIconPicker,
                    onCopy = { copyCode(it) },
                    menuItemId = menuItemId,
                    onMenuOpen = { menuItemId = it },
                    onMenuDismiss = { menuItemId = null },
                    swipeEnabled = swipeEnabled,
                    showActionButton = showActionButton
                )
            }
            }
            }
            }
        }
    }

    SnackbarHost(
        hostState = snackbarHostState,
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) { data ->
        Snackbar(
            snackbarData = data,
            shape = RoundedCornerShape(14.dp),
            containerColor = MaterialTheme.colorScheme.inverseSurface,
            contentColor = MaterialTheme.colorScheme.inverseOnSurface,
            actionColor = MaterialTheme.colorScheme.inversePrimary
        )
    }
    }

    editing?.let { item ->
        EditItemDialog(
            item = item,
            onDismiss = {
                editingId = null
                editFromConfirm = false
            },
            onSave = { updated ->
                val backToConfirm = editFromConfirm
                scope.launch {
                    val result = runCatchingCancellable { PickupRepository.update(context, updated) }
                    if (result.isFailure) {
                        context.toast("保存失败，请重试")
                        return@launch
                    }
                    editFromConfirm = false
                    // 先写入再关闭编辑框，避免中间闪回主列表
                    editingId = null
                    context.toast("已保存")
                    // 从确认弹窗进来编辑：保存成功后回到确认弹窗，展示最新字段继续核对
                    val saved = result.getOrNull()
                    if (backToConfirm && saved != null && saved.status == PickupItem.STATUS_UNCERTAIN) {
                        confirmingId = saved.id
                    }
                }
            }
        )
    }

    confirming?.let { item ->
        UncertainDialog(
            item = item,
            now = now,
            onDismiss = { confirmingId = null },
            onIgnore = {
                confirmingId = null
                ignoreWithUndo(item)
            },
            onEdit = {
                confirmingId = null
                editFromConfirm = true
                editingId = item.id
            },
            onConfirm = {
                confirmingId = null
                scope.launch {
                    // 条件更新：仅 STATUS_UNCERTAIN 才可加入待取，防止已取/归档条目被复活（P0-2）
                    val done = runCatchingCancellable { PickupRepository.confirmUncertain(context, item.id) }
                    when {
                        done.isFailure -> context.toast("操作失败，请重试")
                        done.getOrNull() == true -> context.toast("已加入待取")
                        else -> context.toast("条目状态已变化，未修改")
                    }
                }
            }
        )
    }

    iconPickerItem?.let { item ->
        ParcelIconDialog(
            selected = ParcelIcon.byKey(item.iconId),
            saving = iconSaving,
            onDismiss = { if (!iconSaving) iconPickerItemId = null },
            onPick = { picked ->
                if (!iconSaving) {
                    iconSaving = true
                    scope.launch {   // MainScreen 级 scope：不随弹窗关闭而取消
                        val done = runCatchingCancellable {
                            PickupRepository.setIcon(context, item.id, ParcelIcon.persistKey(picked))
                        }
                        iconSaving = false
                        if (done.isFailure) {
                            context.toast("保存失败，请重试")
                        } else {
                            iconPickerItemId = null   // 成功或条目已不存在：关闭弹窗
                        }
                    }
                }
            }
        )
    }

    deleting?.let { item ->
        UiDialog(onDismiss = { deletingId = null }) {
            Text("删除取件码", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.height(10.dp))
            Text(
                "确定删除取件码「${item.code}」吗？删除后可在提示条中撤销。",
                fontSize = 14.sp,
                color = inkTertiary,
                lineHeight = 21.sp
            )
            Spacer(Modifier.height(18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlineButton("取消", modifier = Modifier.weight(1f), onClick = { deletingId = null })
                DangerButton("删除", modifier = Modifier.weight(1f), onClick = {
                    deletingId = null
                    deleteWithUndo(item)
                })
            }
        }
    }
}

@Composable
private fun TabBar(
    selected: Int,
    pendingCount: Int,
    takenCount: Int,
    archivedCount: Int,
    onSelect: (Int) -> Unit
) {
    val ink = MaterialTheme.colorScheme.onSurface
    val brandBlue = MaterialTheme.colorScheme.primary
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectableGroup()
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        val tabs = listOf(
            "待取" to pendingCount,
            "已取" to takenCount,
            "归档" to archivedCount
        )
        tabs.forEachIndexed { index, (label, count) ->
            val isSelected = selected == index
            Column(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(
                        if (isSelected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent
                    )
                    .selectable(
                        selected = isSelected,
                        interactionSource = remember { MutableInteractionSource() },
                        indication = ripple(color = brandBlue.copy(alpha = 0.12f)),
                        role = Role.Tab,
                        onClick = { onSelect(index) }
                    )
                    .padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                // 文字 + 横线严格居中于按钮；数字徽章脱离布局流，按实测文字宽度与徽章宽度动态叠加
                var labelWidthPx by remember { mutableIntStateOf(0) }
                var badgeWidthPx by remember { mutableIntStateOf(0) }
                val density = LocalDensity.current
                val badgeOffsetX = with(density) {
                    (labelWidthPx / 2 + 5.dp.roundToPx() + badgeWidthPx / 2).toDp()
                }
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = label,
                            // 字号与右侧徽章对齐，避免文字视觉上比徽章矮
                            fontSize = 17.sp,
                            lineHeight = 20.sp,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (isSelected) ink else MaterialTheme.colorScheme.onSurfaceVariant,
                            onTextLayout = { labelWidthPx = it.size.width }
                        )
                        Spacer(Modifier.height(2.dp))
                        Box(
                            modifier = Modifier
                                .width(22.dp)
                                .height(3.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(if (isSelected) brandBlue else Color.Transparent)
                        )
                    }
                    if (count > 0) {
                        val badgeText = if (count > 99) "99+" else count.toString()
                        // 徽章最小 18dp 正圆，超过 99 或字体放大时自动撑宽为胶囊，不裁切数字
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .offset(x = badgeOffsetX, y = 1.dp)
                                .heightIn(min = 18.dp)
                                .widthIn(min = 18.dp)
                                .clip(CircleShape)
                                .background(
                                    if (isSelected) {
                                        brandBlue.copy(alpha = 0.12f)
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerHighest
                                    }
                                )
                                .padding(horizontal = if (count > 99) 4.dp else 0.dp)
                                .onSizeChanged { badgeWidthPx = it.width },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = badgeText,
                                fontSize = 10.sp,
                                lineHeight = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (isSelected) brandBlue else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    }
}

private enum class ItemOp(val message: String) {
    MARK_TAKEN("已标记为已取"),
    ARCHIVE("已归档"),
    RESTORE_PENDING("已恢复待取")
}

private enum class SwipeAction(val label: String, val iconRes: Int, val op: ItemOp?) {
    NONE("", 0, null),
    MARK_TAKEN("标记已取", R.drawable.ic_check, ItemOp.MARK_TAKEN),
    ARCHIVE("归档", R.drawable.ic_archive, ItemOp.ARCHIVE),
    RESTORE_PENDING("恢复待取", R.drawable.ic_refresh, ItemOp.RESTORE_PENDING)
}

/**
 * 统一滑动容器：左滑 = 推进（已取/归档），右滑 = 回退（恢复待取）。
 * 触发规则只看拖动距离（≥ max(卡片宽度 30%, 96dp)），忽略甩动速度，避免轻扫误触；
 * 未达阈值松手自动回弹，不执行任何操作。
 *
 * 性能：位移/背景透明度全部在 graphicsLayer（绘制阶段）读取 offsetX，
 * 拖动过程中不触发组合阶段重组；方向仅在越过 0 时通过 derivedStateOf 通知一次。
 */
@Composable
private fun SwipeableItemCard(
    startAction: SwipeAction,
    endAction: SwipeAction,
    onAction: (SwipeAction) -> Unit,
    enabled: Boolean = true,
    content: @Composable () -> Unit
) {
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val offsetX = remember { mutableFloatStateOf(0f) }
    val bounce = remember { Animatable(0f) }
    // 用普通数组持有 Job，避免放入 State 引起额外重组
    val resetJobHolder = remember { arrayOfNulls<Job>(1) }
    var cardWidthPx by remember { mutableIntStateOf(0) }

    val thresholdPx = with(density) {
        val byWidth = cardWidthPx * 0.30f
        val byDp = 96.dp.toPx()
        if (byWidth > byDp) byWidth else byDp
    }
    // 未配置对应方向的滑动动作时，该方向不产生位移
    val maxOffset = if (startAction != SwipeAction.NONE) cardWidthPx.toFloat() else 0f
    val minOffset = if (endAction != SwipeAction.NONE) -cardWidthPx.toFloat() else 0f
    // 仅在方向变化（越过 0）时变化，不随每帧位移重组
    val currentAction by remember {
        derivedStateOf {
            when {
                offsetX.floatValue > 0f && startAction != SwipeAction.NONE -> startAction
                offsetX.floatValue < 0f && endAction != SwipeAction.NONE -> endAction
                else -> SwipeAction.NONE
            }
        }
    }
    val swipeBg = when (currentAction) {
        SwipeAction.MARK_TAKEN -> MaterialTheme.colorScheme.primaryContainer
        else -> MaterialTheme.colorScheme.surfaceContainerHighest
    }
    // 背景方向：startAction/endAction 互不相同，无需读取 offsetX 即可判定
    val hintIsRight = currentAction != SwipeAction.NONE && currentAction == startAction
    val hintAction = if (hintIsRight) startAction else endAction

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .onSizeChanged { cardWidthPx = it.width }
    ) {
        // 滑动背景：仅在方向确定时组合；透明度在绘制阶段随拖动进度渐显
        if (currentAction != SwipeAction.NONE) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .clip(RoundedCornerShape(20.dp))
                    .background(swipeBg)
                    .graphicsLayer {
                        val progress = if (thresholdPx <= 0f) 0f else (abs(offsetX.floatValue) / thresholdPx).coerceIn(0f, 1f)
                        alpha = (0.35f + 0.65f * progress).coerceIn(0f, 1f)
                    }
            ) {
                if (hintIsRight) {
                    Box(Modifier.align(Alignment.CenterStart).padding(start = 22.dp)) {
                        SwipeActionHint(hintAction, iconFirst = true)
                    }
                } else {
                    Box(Modifier.align(Alignment.CenterEnd).padding(end = 22.dp)) {
                        SwipeActionHint(hintAction, iconFirst = false)
                    }
                }
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer { translationX = offsetX.floatValue }
                .then(
                    // 仅按钮模式下关闭拖动手势
                    if (!enabled) Modifier else Modifier.draggable(
                        orientation = Orientation.Horizontal,
                        state = rememberDraggableState { delta ->
                            resetJobHolder[0]?.cancel()
                            offsetX.floatValue = (offsetX.floatValue + delta).coerceIn(minOffset, maxOffset)
                        },
                        onDragStopped = {
                            // 仅按距离判定，速度不参与，避免轻扫误触
                            val cur = offsetX.floatValue
                            val action = when {
                                cur >= thresholdPx && startAction != SwipeAction.NONE -> startAction
                                cur <= -thresholdPx && endAction != SwipeAction.NONE -> endAction
                                else -> SwipeAction.NONE
                            }
                            if (action != SwipeAction.NONE) {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                onAction(action)
                            }
                            // 松手后统一回弹到原位，不回弹会卡在中间
                            resetJobHolder[0] = scope.launch {
                                bounce.snapTo(cur)
                                bounce.animateTo(0f, tween(durationMillis = 180)) {
                                    offsetX.floatValue = value
                                }
                            }
                        }
                    )
                )
        ) {
            content()
        }
    }
}

@Composable
private fun SwipeActionHint(action: SwipeAction, iconFirst: Boolean) {
    val tint = MaterialTheme.colorScheme.primary
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (iconFirst) {
            Icon(
                painter = painterResource(action.iconRes),
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(18.dp)
            )
            Text(action.label, color = tint, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        } else {
            Text(action.label, color = tint, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Icon(
                painter = painterResource(action.iconRes),
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PickupCard(
    item: PickupItem,
    now: Long = System.currentTimeMillis(),
    menuExpanded: Boolean,
    onMenuOpen: () -> Unit,
    onMenuDismiss: () -> Unit,
    onMarkTaken: () -> Unit,
    onArchive: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onPickIcon: () -> Unit,
    onCopy: () -> Unit,
    showActionButton: Boolean = true,
    uncertain: Boolean = false,
    onConfirm: () -> Unit = {},
    onIgnore: () -> Unit = {}
) {
    val haptics = LocalHapticFeedback.current
    val colors = pickupColors()
    val brandBlue = MaterialTheme.colorScheme.primary
    val inkTertiary = colors.inkTertiary
    // 疑似卡片始终使用紫罗兰色系，不参与逾期卡片配色
    val overdue = !uncertain && item.deadline != null && item.deadline <= now
    // 快递公司缺失时的「未知快递公司」占位已下沉到 DisplayText.meta 首项，与小组件共用同一文案与顺序
    val info = item.metaLine(now)
    val timeLabel = TimeText.compact(item.receivedAt, now)
    val shape = RoundedCornerShape(20.dp)
    // 三套色相共用同一副骨架：普通冷蓝 / 逾期暖橙 / 疑似紫罗兰，只切换颜色与按钮文案
    val gradient = when {
        uncertain -> listOf(colors.uncertainBgStart, colors.uncertainBgEnd)
        overdue -> listOf(colors.overdueBgStart, colors.overdueBgEnd)
        else -> listOf(colors.cardBgStart, colors.cardBgEnd)
    }
    val borderColor = when {
        uncertain -> colors.uncertainBorder
        overdue -> colors.overdueBorder
        else -> colors.cardBorder
    }
    val accent = when {
        uncertain -> colors.uncertainAccent
        overdue -> colors.overdueAccent
        else -> brandBlue
    }
    val codeColor = when {
        uncertain -> colors.uncertainInk
        overdue -> colors.overdueInk
        else -> colors.codeBlue
    }
    val dividerColor = when {
        uncertain -> colors.uncertainDivider
        overdue -> colors.overdueBorder
        else -> colors.cardDivider
    }
    Box {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(Brush.linearGradient(gradient))
                .border(
                    width = 1.dp,
                    color = borderColor,
                    shape = shape
                )
                .combinedClickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    // 短按卡片复制取件码（不改变状态、不打开疑似确认弹窗）；长按打开更多菜单
                    onClickLabel = "复制取件码",
                    onLongClickLabel = "更多操作",
                    onClick = onCopy,
                    onLongClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        onMenuOpen()
                    }
                )
        ) {
            Column(Modifier.fillMaxWidth()) {
                // 主信息区：取件码 + 已取 + 更多菜单，以及驿站行
                Column(Modifier.padding(start = 18.dp, end = 6.dp, top = 12.dp)) {
                    // 大字体（≥1.15×）时操作按钮换到下一行，取件码独占整行并可换行，避免被省略号截断（P1-3）
                    val largeFont = LocalDensity.current.fontScale > 1.15f
                    val parcelIcon = ParcelIcon.byKey(item.iconId)
                    val parcelIconSlot: @Composable () -> Unit = {
                        Icon(
                            painter = painterResource(parcelIcon.iconRes),
                            contentDescription = if (parcelIcon == ParcelIcon.DEFAULT) null else "包裹类型：${parcelIcon.label}",
                            tint = parcelIcon.tint(),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    val codeSlot: @Composable (Modifier) -> Unit = { modifier ->
                        Text(
                            text = item.code,
                            fontSize = 26.sp,
                            fontWeight = FontWeight.Bold,
                            color = codeColor,
                            letterSpacing = 0.3.sp,
                            maxLines = if (largeFont) 2 else 1,
                            softWrap = largeFont,
                            overflow = TextOverflow.Ellipsis,
                            modifier = modifier
                        )
                    }
                    // 描边胶囊：普通卡「标记已取」/ 疑似卡「确认」，颜色随卡片色系；仅滑动手势模式下隐藏
                    val actionButtonSlot: @Composable () -> Unit = {
                        if (showActionButton) {
                            CapsuleActionButton(
                                text = if (uncertain) "确认" else "标记已取",
                                textColor = accent,
                                borderColor = accent,
                                onClick = if (uncertain) onConfirm else onMarkTaken
                            )
                        }
                    }
                    val menuSlot: @Composable () -> Unit = {
                        Box {
                            IconButton(onClick = onMenuOpen, modifier = Modifier.size(48.dp)) {
                                Icon(
                                    Icons.Filled.MoreVert,
                                    contentDescription = "更多操作",
                                    tint = inkTertiary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            ItemMenu(
                                expanded = menuExpanded,
                                onDismiss = onMenuDismiss,
                                showRestore = false,
                                showArchive = !uncertain,
                                showIgnore = uncertain,
                                iconMenuLabel = "更换图标",
                                onPickIcon = onPickIcon,
                                onRestore = {},
                                onArchive = onArchive,
                                onIgnore = onIgnore,
                                onEdit = onEdit,
                                onDelete = onDelete,
                                onCopy = onCopy
                            )
                        }
                    }
                    if (largeFont) {
                        Column(Modifier.fillMaxWidth()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                parcelIconSlot()
                                Spacer(Modifier.width(9.dp))
                                codeSlot(Modifier.weight(1f))
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                actionButtonSlot()
                                menuSlot()
                            }
                        }
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            parcelIconSlot()
                            Spacer(Modifier.width(9.dp))
                            codeSlot(Modifier.weight(1f))
                            Spacer(Modifier.width(6.dp))
                            actionButtonSlot()
                            menuSlot()
                        }
                    }
                    Spacer(Modifier.height(3.dp))
                    // 驿站名（时间统一放在底部信息条右侧）
                    Text(
                        text = item.station,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        // 逾期与正常卡片统一使用深色驿站名
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .padding(end = 12.dp)
                            .fillMaxWidth()
                    )
                }
                // 辅助信息区：常驻「分隔线 + 固定高度信息条」，保证所有卡片高度一致
                HorizontalDivider(
                    thickness = 1.dp,
                    color = dividerColor,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp)
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .heightIn(min = 46.dp)
                        .padding(horizontal = 18.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = info,
                        fontSize = 12.sp,
                        color = inkTertiary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (item.deadline != null) {
                        Spacer(Modifier.width(8.dp))
                        DeadlineBadge(item.deadline, now, uncertain)
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = timeLabel,
                        fontSize = 12.sp,
                        color = inkTertiary,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HistoryList(
    items: List<PickupItem>,
    now: Long = System.currentTimeMillis(),
    emptyText: String,
    primaryLabel: String?,
    onPrimary: ((PickupItem) -> Unit)?,
    startSwipe: SwipeAction,
    endSwipe: SwipeAction,
    onOp: (PickupItem, ItemOp) -> Unit,
    onEdit: (PickupItem) -> Unit,
    onDelete: (PickupItem) -> Unit,
    onPickIcon: (PickupItem) -> Unit,
    onCopy: (PickupItem) -> Unit,
    menuItemId: Long?,
    onMenuOpen: (Long) -> Unit,
    onMenuDismiss: () -> Unit,
    swipeEnabled: Boolean = true,
    showActionButton: Boolean = true
) {
    val haptics = LocalHapticFeedback.current
    val inkTertiary = pickupColors().inkTertiary
    val inkSecondary = MaterialTheme.colorScheme.onSurfaceVariant
    val cardBg = MaterialTheme.colorScheme.surface
    val brandBlue = MaterialTheme.colorScheme.primary
    if (items.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(emptyText, fontSize = 14.sp, color = inkTertiary)
        }
        return
    }
    // 历史列表搜索 + 时间筛选（P2-1）：按取件码/驿站关键字与本周/本月过滤
    var query by rememberSaveable { mutableStateOf("") }
    var timeRange by rememberSaveable { mutableIntStateOf(0) }
    val filtered = remember(items, query, timeRange, now) {
        val q = query.trim()
        // 取件码搜索忽略大小写、空白与横线：输「5634320」可命中「5-6-3-4320」
        val qNorm = normalizeSearchText(q)
        val rangeStart = when (timeRange) {
            1 -> startOfWeekMillis(now)
            2 -> startOfMonthMillis(now)
            else -> null
        }
        items.filter { item ->
            (rangeStart == null || item.receivedAt >= rangeStart) &&
                (q.isEmpty() ||
                    (qNorm.isNotEmpty() && normalizeSearchText(item.code).contains(qNorm)) ||
                    item.station.contains(q, ignoreCase = true) ||
                    (!item.trackingTail.isNullOrBlank() && item.trackingTail.contains(q, ignoreCase = true)))
        }
    }
    val sections = groupByReceivedDate(filtered, now)
    val showHeaders = sections.size > 1
    Column(Modifier.fillMaxSize()) {
        HistorySearchBar(
            query = query,
            onQueryChange = { query = it },
            timeRange = timeRange,
            onTimeRangeChange = { timeRange = it }
        )
        if (filtered.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    if (query.isNotBlank() || timeRange != 0) "没有匹配的条目" else emptyText,
                    fontSize = 14.sp,
                    color = inkTertiary
                )
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                sections.forEach { section ->
                    if (showHeaders) {
                        item(key = "history-${section.title}") { SectionHeader(section.title) }
                    }
                    items(section.items, key = { it.id }) { item ->
                        SwipeableItemCard(
                            startAction = startSwipe,
                            endAction = endSwipe,
                            onAction = { action -> action.op?.let { onOp(item, it) } },
                            enabled = swipeEnabled
                        ) {
                            Box {
                                Surface(
                                    shape = RoundedCornerShape(20.dp),
                                    color = cardBg,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .combinedClickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = null,
                                            onClickLabel = "复制取件码",
                                            onLongClickLabel = "更多操作",
                                            onClick = { onCopy(item) },
                                            onLongClick = {
                                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                onMenuOpen(item.id)
                                            }
                                        )
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(start = 18.dp, end = 6.dp, top = 10.dp, bottom = 12.dp)
                                    ) {
                                        // 大字体时操作按钮换到下一行，取件码可换行，避免被省略号截断（P1-3）
                                        val largeFont = LocalDensity.current.fontScale > 1.15f
                                        val parcelIcon = ParcelIcon.byKey(item.iconId)
                                        val iconSlot: @Composable () -> Unit = {
                                            Icon(
                                                painter = painterResource(parcelIcon.iconRes),
                                                contentDescription = if (parcelIcon == ParcelIcon.DEFAULT) null else "包裹类型：${parcelIcon.label}",
                                                tint = parcelIcon.tint(),
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                        val codeSlot: @Composable (Modifier) -> Unit = { modifier ->
                                            Text(
                                                item.code,
                                                fontSize = 20.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = inkSecondary,
                                                maxLines = if (largeFont) 2 else 1,
                                                softWrap = largeFont,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = modifier
                                            )
                                        }
                                        val primarySlot: @Composable () -> Unit = {
                                            if (primaryLabel != null && onPrimary != null && showActionButton) {
                                                CapsuleActionButton(
                                                    text = primaryLabel,
                                                    textColor = brandBlue,
                                                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                                                    onClick = { onPrimary(item) }
                                                )
                                            }
                                        }
                                        val menuSlot: @Composable () -> Unit = {
                                            Box {
                                                IconButton(onClick = { onMenuOpen(item.id) }, modifier = Modifier.size(48.dp)) {
                                                    Icon(
                                                        Icons.Filled.MoreVert,
                                                        contentDescription = "更多操作",
                                                        tint = inkTertiary,
                                                        modifier = Modifier.size(20.dp)
                                                    )
                                                }
                                                ItemMenu(
                                                    expanded = menuItemId == item.id,
                                                    onDismiss = onMenuDismiss,
                                                    showRestore = true,
                                                    showArchive = false,
                                                    iconMenuLabel = "更换图标",
                                                    onPickIcon = { onPickIcon(item) },
                                                    onRestore = { onOp(item, ItemOp.RESTORE_PENDING) },
                                                    onArchive = {},
                                                    onEdit = { onEdit(item) },
                                                    onDelete = { onDelete(item) },
                                                    onCopy = { onCopy(item) }
                                                )
                                            }
                                        }
                                        if (largeFont) {
                                            Column(Modifier.fillMaxWidth()) {
                                                Row(verticalAlignment = Alignment.CenterVertically) {
                                                    iconSlot()
                                                    Spacer(Modifier.width(7.dp))
                                                    codeSlot(Modifier.weight(1f))
                                                }
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.End,
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    primarySlot()
                                                    menuSlot()
                                                }
                                            }
                                        } else {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                iconSlot()
                                                Spacer(Modifier.width(7.dp))
                                                codeSlot(Modifier.weight(1f))
                                                Spacer(Modifier.width(6.dp))
                                                primarySlot()
                                                menuSlot()
                                            }
                                        }
                                        Spacer(Modifier.height(2.dp))
                                        val info = item.metaLine()
                                        val timeLabel = TimeText.compact(item.receivedAt, now)
                                        Column(Modifier.padding(end = 12.dp)) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Text(
                                                    item.station,
                                                    fontSize = 13.sp,
                                                    color = inkSecondary,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f)
                                                )
                                                if (info.isBlank()) {
                                                    Spacer(Modifier.width(8.dp))
                                                    Text(timeLabel, fontSize = 11.sp, color = inkTertiary, maxLines = 1)
                                                }
                                            }
                                            if (info.isNotBlank()) {
                                                Spacer(Modifier.height(4.dp))
                                                Row(verticalAlignment = Alignment.CenterVertically) {
                                                    Text(
                                                        text = info,
                                                        fontSize = 11.sp,
                                                        color = inkTertiary,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                        modifier = Modifier.weight(1f)
                                                    )
                                                    Spacer(Modifier.width(8.dp))
                                                    Text(timeLabel, fontSize = 11.sp, color = inkTertiary, maxLines = 1)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 搜索用归一化：忽略大小写、空白与各类横线（- – — － −），便于不含横杠的取件码查询 */
private fun normalizeSearchText(text: String): String {
    val sb = StringBuilder(text.length)
    for (ch in text) {
        if (ch.isWhitespace() || ch == '-' || ch == '–' || ch == '—' || ch == '－' || ch == '−') continue
        sb.append(ch.lowercaseChar())
    }
    return sb.toString()
}

private fun startOfWeekMillis(now: Long): Long {
    val zone = java.time.ZoneId.systemDefault()
    val date = java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        .with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY))
    return date.atStartOfDay(zone).toInstant().toEpochMilli()
}

private fun startOfMonthMillis(now: Long): Long {
    val zone = java.time.ZoneId.systemDefault()
    val date = java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate().withDayOfMonth(1)
    return date.atStartOfDay(zone).toInstant().toEpochMilli()
}

/** 已取/归档列表顶部的搜索框与时间筛选（白底描边搜索框 + 分段筛选控件） */
@Composable
private fun HistorySearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    timeRange: Int,
    onTimeRangeChange: (Int) -> Unit
) {
    val colors = pickupColors()
    val inkTertiary = colors.inkTertiary
    val inkSecondary = MaterialTheme.colorScheme.onSurfaceVariant
    val brandBlue = MaterialTheme.colorScheme.primary
    val lineColor = colors.cardBorder
    val fieldInteraction = remember { MutableInteractionSource() }
    val focused by fieldInteraction.collectIsFocusedAsState()
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        // 搜索框：白底 + 淡描边，聚焦时描边变为品牌蓝
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, if (focused) brandBlue.copy(alpha = 0.6f) else lineColor),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 50.dp)
                    .padding(start = 14.dp, end = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Filled.Search,
                    contentDescription = null,
                    tint = if (focused) brandBlue else inkTertiary,
                    modifier = Modifier.size(19.dp)
                )
                Spacer(Modifier.width(10.dp))
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) {
                        Text("搜索取件码、驿站或尾号", fontSize = 15.sp, color = inkTertiary)
                    }
                    androidx.compose.foundation.text.BasicTextField(
                        value = query,
                        onValueChange = onQueryChange,
                        singleLine = true,
                        textStyle = androidx.compose.ui.text.TextStyle(
                            fontSize = 15.sp,
                            color = MaterialTheme.colorScheme.onSurface
                        ),
                        cursorBrush = androidx.compose.ui.graphics.SolidColor(brandBlue),
                        interactionSource = fieldInteraction,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (query.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)  // 触摸目标 ≥ 48dp（P1-7）
                            .clip(CircleShape)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = ripple(color = brandBlue.copy(alpha = 0.12f)),
                                onClickLabel = "清空搜索"
                            ) { onQueryChange("") },
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(22.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Filled.Close,
                                contentDescription = "清空搜索",
                                tint = inkSecondary,
                                modifier = Modifier.size(12.dp)
                            )
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        // 时间筛选：统一分段控件，外层 48dp 触摸高度，选中段浅蓝胶囊
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, lineColor),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
        ) {
            // 选中态使用单一滑块做平移动画，文字颜色同步渐变，避免逐段定格变色显得生硬
            var trackWidthPx by remember { mutableIntStateOf(0) }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(4.dp)
                    .onSizeChanged { trackWidthPx = it.width }
            ) {
                val indicatorFraction by animateFloatAsState(
                    targetValue = timeRange.toFloat(),
                    animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing),
                    label = "filterIndicator"
                )
                // 滑块宽度为轨道 1/3，位移 = 选中索引 × 单段宽度（px）
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .fillMaxWidth(1f / 3f)
                        .heightIn(min = 48.dp)  // 触摸目标 ≥ 48dp（P1-7）
                        .graphicsLayer { translationX = indicatorFraction * (trackWidthPx / 3f) }
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer)
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectableGroup(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    listOf("全部", "本周", "本月").forEachIndexed { index, label ->
                        val selected = timeRange == index
                        val textColor by animateColorAsState(
                            targetValue = if (selected) brandBlue else inkSecondary,
                            animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing),
                            label = "filterText"
                        )
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)  // 触摸目标 ≥ 48dp（P1-7）
                                .clip(RoundedCornerShape(10.dp))
                                .selectable(
                                    selected = selected,
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = ripple(color = brandBlue.copy(alpha = 0.12f)),
                                    role = Role.Tab,
                                    onClick = { onTimeRangeChange(index) }
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                label,
                                fontSize = 14.sp,
                                fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                                color = textColor
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 下拉菜单固定宽度，右边缘与 48dp 的「⋯」按钮右缘对齐 */
private val MenuWidth = 172.dp
private val MenuAnchorWidth = 48.dp

@Composable
private fun ItemMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    showRestore: Boolean,
    showArchive: Boolean,
    showIgnore: Boolean = false,
    iconMenuLabel: String,
    onPickIcon: () -> Unit,
    onRestore: () -> Unit,
    onArchive: () -> Unit,
    onIgnore: () -> Unit = {},
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onCopy: () -> Unit
) {
    val ink = MaterialTheme.colorScheme.onSurface
    val brandBlue = MaterialTheme.colorScheme.primary
    val dangerRed = MaterialTheme.colorScheme.error
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        modifier = Modifier.width(MenuWidth),
        offset = DpOffset(x = MenuAnchorWidth - MenuWidth, y = 2.dp),
        shape = RoundedCornerShape(16.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 0.dp,
        shadowElevation = 8.dp
    ) {
        MenuActionItem(
            label = "复制取件码",
            textColor = ink,
            icon = {
                Icon(
                    painter = painterResource(R.drawable.ic_copy),
                    contentDescription = null,
                    tint = brandBlue,
                    modifier = Modifier.size(18.dp)
                )
            },
            onClick = {
                onDismiss()
                onCopy()
            }
        )
        if (showRestore) {
            MenuActionItem(
                label = "恢复待取",
                textColor = ink,
                icon = {
                    Icon(
                        painter = painterResource(R.drawable.ic_refresh),
                        contentDescription = null,
                        tint = brandBlue,
                        modifier = Modifier.size(18.dp)
                    )
                },
                onClick = onRestore
            )
        }
        if (showArchive) {
            MenuActionItem(
                label = "归档",
                textColor = ink,
                icon = {
                    Icon(
                        painter = painterResource(R.drawable.ic_archive),
                        contentDescription = null,
                        tint = brandBlue,
                        modifier = Modifier.size(18.dp)
                    )
                },
                onClick = onArchive
            )
        }
        if (showIgnore) {
            MenuActionItem(
                label = "忽略",
                textColor = ink,
                icon = {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = null,
                        tint = brandBlue,
                        modifier = Modifier.size(18.dp)
                    )
                },
                onClick = onIgnore
            )
        }
        MenuActionItem(
            label = iconMenuLabel,
            textColor = ink,
            icon = {
                Icon(
                    painter = painterResource(R.drawable.ic_parcel_default),
                    contentDescription = null,
                    tint = brandBlue,
                    modifier = Modifier.size(18.dp)
                )
            },
            onClick = onPickIcon
        )
        MenuActionItem(
            label = "编辑",
            textColor = ink,
            icon = {
                Icon(
                    imageVector = Icons.Filled.Edit,
                    contentDescription = null,
                    tint = brandBlue,
                    modifier = Modifier.size(18.dp)
                )
            },
            onClick = onEdit
        )
        HorizontalDivider(
            color = MaterialTheme.colorScheme.outline,
            modifier = Modifier.padding(vertical = 4.dp)
        )
        MenuActionItem(
            label = "删除",
            textColor = dangerRed,
            icon = {
                Icon(
                    imageVector = Icons.Filled.Delete,
                    contentDescription = null,
                    tint = dangerRed,
                    modifier = Modifier.size(18.dp)
                )
            },
            onClick = onDelete
        )
    }
}

@Composable
private fun MenuActionItem(
    label: String,
    textColor: Color,
    icon: @Composable () -> Unit,
    onClick: () -> Unit
) {
    DropdownMenuItem(
        text = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) { icon() }
                Spacer(Modifier.width(10.dp))
                Text(label, fontSize = 14.sp, color = textColor)
            }
        },
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 14.dp)
    )
}

/** 疑似待确认分节标题：与「今天 / 昨天 / 更早」同级，取代旧版大色块分组 */
@Composable
private fun UncertainSectionHeader(count: Int) {
    val largeFont = LocalDensity.current.fontScale > 1.15f
    val hintColor = pickupColors().inkTertiary
    val modifier = Modifier
        .fillMaxWidth()
        .padding(start = 6.dp, end = 6.dp, top = 4.dp, bottom = 2.dp)
    if (largeFont) {
        // 大字体下标题与提示分两行，避免互相挤压/截断（P1-3）
        Column(modifier) {
            Text(
                text = "疑似待确认 · $count",
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = "点「确认」核对后加入待取",
                fontSize = 11.sp,
                color = hintColor
            )
        }
    } else {
        Row(modifier, verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "疑似待确认 · $count",
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = "点「确认」核对后加入待取",
                fontSize = 11.sp,
                color = hintColor
            )
        }
    }
}

/** 来源包名 → 可读来源标签，帮助用户判断疑似条目的可信度 */
private fun uncertainSourceLabel(sourcePkg: String): String = when {
    sourcePkg.isBlank() || sourcePkg == "manual" -> "来自手动录入"
    sourcePkg.contains("mms", ignoreCase = true) ||
        sourcePkg.contains("messaging", ignoreCase = true) ||
        sourcePkg.contains("sms", ignoreCase = true) ||
        sourcePkg.contains("telephony", ignoreCase = true) -> "来自短信"
    else -> "来自通知"
}

/** 疑似待确认弹窗（方案 A）：紫罗兰色系信息卡片 + 明确主次操作 */
@Composable
private fun UncertainDialog(
    item: PickupItem,
    now: Long = System.currentTimeMillis(),
    onDismiss: () -> Unit,
    onIgnore: () -> Unit,
    onEdit: () -> Unit,
    onConfirm: () -> Unit
) {
    val colors = pickupColors()
    val ink = MaterialTheme.colorScheme.onSurface
    val inkSecondary = MaterialTheme.colorScheme.onSurfaceVariant
    val inkTertiary = colors.inkTertiary
    val accent = colors.uncertainAccent
    val onAccent = colors.uncertainOnAccent
    val unknownStation = item.station.isBlank() || item.station == PickupParser.UNKNOWN_STATION
    // 原因文案精简，确保与来源合并后仍保持单行完整显示
    val reason = if (unknownStation) "未识别到驿站，请核对" else "置信度较低，请核对"
    val deadlineDisplay = TimeText.deadline(item.deadline, now)
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        // 与 UiDialog 一致：限制最大高度并支持纵向滚动，2.0× 大字体 / 小屏下底部按钮仍可达（P1-4）
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 620.dp)
        ) {
            Column(
                Modifier
                    .padding(22.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                // 标题行：图标 + 标题 + 关闭按钮垂直居中，关闭按钮带浅灰圆底
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(colors.uncertainBadgeStart),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_package),
                            contentDescription = null,
                            tint = accent,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = "待确认包裹",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = ink,
                        modifier = Modifier.weight(1f)
                    )
                    DialogCloseButton(onClick = onDismiss)
                }
                Spacer(Modifier.height(4.dp))
                // 说明行：原因 + 来源（来源弱化为灰色文字，不再使用胶囊），与标题左对齐
                Text(
                    text = "$reason · ${uncertainSourceLabel(item.sourcePkg)}",
                    fontSize = 12.sp,
                    color = inkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(14.dp))
                // 取件码信息条：加深浅紫渐变；内边距 14dp 与下方详情标签同列对齐
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Brush.linearGradient(listOf(colors.uncertainCodeBgStart, colors.uncertainCodeBgEnd)))
                        .border(1.dp, colors.uncertainBorder, RoundedCornerShape(14.dp))
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                ) {
                    Text("取件码", fontSize = 12.sp, color = inkTertiary)
                    Spacer(Modifier.height(2.dp))
                    Text(item.code, fontSize = 28.sp, fontWeight = FontWeight.Bold, color = colors.uncertainInk)
                }
                Spacer(Modifier.height(12.dp))
                // 淡紫分隔线：区分取件码块与下方详情
                HorizontalDivider(thickness = 1.dp, color = colors.uncertainDivider)
                Spacer(Modifier.height(6.dp))
                UncertainDetailRow(
                    label = "驿站",
                    value = item.station,
                    valueColor = if (unknownStation) colors.unknownWarn else ink,
                    suffix = if (unknownStation) "建议补充" else null
                )
                if (!item.cabinet.isNullOrBlank()) UncertainDetailRow("柜号", item.cabinet)
                if (!item.trackingTail.isNullOrBlank()) UncertainDetailRow("尾号", item.trackingTail)
                UncertainDetailRow(
                    label = "快递公司",
                    value = item.courier?.takeIf { it.isNotBlank() } ?: "—",
                    valueColor = if (item.courier.isNullOrBlank()) inkTertiary else ink
                )
                if (deadlineDisplay != null) {
                    UncertainDetailRow(
                        label = "截止",
                        value = deadlineDisplay.timeText + if (deadlineDisplay.isOverdue) "（已逾期）" else "",
                        valueColor = if (deadlineDisplay.isOverdue) colors.overdueAccent else ink
                    )
                } else {
                    TimeText.pickupHintTime(item.pickupHint, now)?.let { hintTime ->
                        UncertainDetailRow(
                            label = "可取",
                            value = "$hintTime 前",
                            valueColor = ink
                        )
                    }
                }
                UncertainDetailRow("接收", TimeText.relative(item.receivedAt, now))
                Spacer(Modifier.height(16.dp))
                // 次级操作：忽略（中性线框，边框加深为可见浅灰）/ 修改（紫罗兰线框）等宽
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Surface(
                        onClick = onIgnore,
                        shape = RoundedCornerShape(50),
                        color = Color.Transparent,
                        border = BorderStroke(1.dp, colors.mutedBorder),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)  // 触摸目标 ≥ 48dp（P1-7）
                    ) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 10.dp)) {
                            Text("忽略", fontSize = 15.sp, color = inkSecondary)
                        }
                    }
                    Surface(
                        onClick = onEdit,
                        shape = RoundedCornerShape(50),
                        color = Color.Transparent,
                        border = BorderStroke(1.dp, accent.copy(alpha = 0.6f)),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)  // 触摸目标 ≥ 48dp（P1-7）
                    ) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 10.dp)) {
                            Text("修改", fontSize = 15.sp, color = accent, fontWeight = FontWeight.Medium)
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                // 主操作：确认加入待取（紫罗兰填充，与卡片色系统一）
                Surface(
                    onClick = onConfirm,
                    shape = RoundedCornerShape(50),
                    color = accent,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 12.dp)) {
                        Text("确认加入待取", fontSize = 16.sp, color = onAccent, fontWeight = FontWeight.Medium)
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "忽略后可在「归档」中找回",
                    fontSize = 11.sp,
                    color = inkTertiary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

/** 详情行：标签固定 64dp + 值撑满，start 14dp 与取件码块左内边距同列对齐，行间无分割线 */
@Composable
private fun UncertainDetailRow(
    label: String,
    value: String,
    valueColor: Color = MaterialTheme.colorScheme.onSurface,
    suffix: String? = null
) {
    val inkSecondary = MaterialTheme.colorScheme.onSurfaceVariant
    val inkTertiary = pickupColors().inkTertiary
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 14.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            color = inkSecondary,
            modifier = Modifier.width(64.dp)
        )
        // 值 + 后缀同组排列，后缀紧跟值而不是被推到行尾
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = value,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                color = valueColor,
                lineHeight = 21.sp,
                modifier = Modifier.weight(1f, fill = false)
            )
            if (suffix != null) {
                Spacer(Modifier.width(6.dp))
                Text(text = suffix, fontSize = 11.sp, color = inkTertiary, maxLines = 1)
            }
        }
    }
}

@Composable
private fun EditItemDialog(
    item: PickupItem,
    onDismiss: () -> Unit,
    onSave: (PickupItem) -> Unit
) {
    // 以条目 id 为 key 保存输入，旋转/后台重建后不丢失；切换编辑对象时重置
    var code by rememberSaveable(item.id) { mutableStateOf(item.code) }
    var station by rememberSaveable(item.id) { mutableStateOf(item.station) }
    var cabinet by rememberSaveable(item.id) { mutableStateOf(item.cabinet.orEmpty()) }
    var tail by rememberSaveable(item.id) { mutableStateOf(item.trackingTail.orEmpty()) }
    var courier by rememberSaveable(item.id) { mutableStateOf(item.courier.orEmpty()) }
    var deadline by rememberSaveable(item.id) { mutableStateOf(item.deadline) }

    UiDialog(onDismiss = onDismiss) {
        Text("编辑取件码", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
        Spacer(Modifier.height(8.dp))
        FormField("取件码", code, { code = it })
        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
        FormField("驿站/代收点名称", station, { station = it })
        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
        FormField("柜号/货架号", cabinet, { cabinet = it })
        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
        FormField("运单尾号", tail, { tail = it }, keyboardType = KeyboardType.Number)
        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
        FormField("快递公司", courier, { courier = it }, imeAction = androidx.compose.ui.text.input.ImeAction.Done)
        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
        DeadlineField(deadline, { deadline = it })
        if (code.isBlank()) {
            Spacer(Modifier.height(8.dp))
            Text("请填写取件码", fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
        }
        Spacer(Modifier.height(18.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlineButton("取消", modifier = Modifier.weight(1f), onClick = onDismiss)
            PrimaryButton(
                "保存",
                modifier = Modifier.weight(1f),
                enabled = code.isNotBlank(),
                onClick = {
                    onSave(
                        item.copy(
                            code = code.trim(),
                            station = station.trim(),
                            cabinet = cabinet.trim().ifBlank { null },
                            trackingTail = tail.trim().ifBlank { null },
                            courier = courier.trim().ifBlank { null },
                            deadline = deadline
                        )
                    )
                }
            )
        }
    }
}
