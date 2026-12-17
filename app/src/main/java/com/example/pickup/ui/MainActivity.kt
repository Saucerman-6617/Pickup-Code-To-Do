package com.example.pickup.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.Animatable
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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Settings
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.pickup.R
import com.example.pickup.capture.ListenerHealth
import com.example.pickup.data.AppSettings
import com.example.pickup.data.PickupDatabase
import com.example.pickup.data.PickupItem
import com.example.pickup.data.PickupRepository
import com.example.pickup.ui.theme.pickupColors
import com.example.pickup.ui.theme.PickupTheme
import com.example.pickup.ui.theme.applyThemeMode
import com.example.pickup.ui.theme.configureEdgeToEdge
import com.example.pickup.util.TimeText
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val themeModeState = mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
            PickupTheme(themeMode = themeMode) { MainScreen() }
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

private fun PickupItem.metaLine(): String =
    com.example.pickup.util.DisplayText.meta(station, cabinet, trackingTail, courier)

/**
 * 列表辅助信息：快递公司 / 柜号 / 运单尾号。
 * 排序按「快递公司 → 柜号 → 尾号」，宽度不足时优先截断尾号，保住来源与位置信息。
 * 相对时间与截止徽章各自固定在行右侧，不再混排，保证每张卡结构一致。
 */
private fun PickupItem.detailInfo(): String {
    val head = buildList {
        courier?.let { add(it) }
        cabinet?.let { if (!station.contains(it)) add(it) }
        trackingTail?.let { add("尾号 $it") }
    }
    return head.joinToString(" · ")
}

/** 待取排序权重：已逾期 0，24 小时内截止 1，其余 2 */
private fun deadlineUrgencyRank(item: PickupItem, now: Long = System.currentTimeMillis()): Int {
    val deadline = item.deadline ?: return 2
    return when {
        deadline <= now -> 0
        deadline <= now + 24 * 60 * 60 * 1000L -> 1
        else -> 2
    }
}

/** 列表分节：标题 + 该节条目 */
private data class ItemSection(val title: String, val items: List<PickupItem>)

/** 按接收时间分「今天 / 昨天 / 更早」三组，组内保持传入顺序 */
private fun groupByDate(items: List<PickupItem>, now: Long = System.currentTimeMillis()): List<ItemSection> {
    if (items.isEmpty()) return emptyList()
    val zone = ZoneId.systemDefault()
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val labels = listOf("今天", "昨天", "更早")
    val buckets = List(3) { mutableListOf<PickupItem>() }
    items.forEach { item ->
        val date = Instant.ofEpochMilli(item.receivedAt).atZone(zone).toLocalDate()
        val index = when (date) {
            today -> 0
            today.minusDays(1) -> 1
            else -> 2
        }
        buckets[index].add(item)
    }
    return buckets.mapIndexedNotNull { index, list ->
        if (list.isEmpty()) null else ItemSection(labels[index], list)
    }
}

/** 待取列表分节：已逾期单独置顶，其余按日期分组（组内临期优先） */
private fun pendingSections(items: List<PickupItem>, now: Long = System.currentTimeMillis()): List<ItemSection> {
    val (overdue, rest) = items.partition { it.deadline != null && it.deadline <= now }
    val result = mutableListOf<ItemSection>()
    if (overdue.isNotEmpty()) {
        result += ItemSection("已逾期", overdue.sortedBy { it.deadline })
    }
    val sortedRest = rest.sortedWith(
        compareBy<PickupItem> { deadlineUrgencyRank(it, now) }.thenByDescending { it.receivedAt }
    )
    result += groupByDate(sortedRest, now)
    return result
}

/** 分节标题：仅在存在多个分节时展示，避免单节列表出现多余标题 */
@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        color = pickupColors().inkTertiary,
        modifier = Modifier.padding(start = 6.dp, top = 4.dp, bottom = 2.dp)
    )
}

/** 截止时间徽章：已逾期红色，未逾期橙色；未设截止时不显示 */
@Composable
private fun DeadlineBadge(deadline: Long?) {
    val display = TimeText.deadline(deadline) ?: return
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
    Surface(shape = RoundedCornerShape(50), color = colors.orangeSoft) {
        Text(
            // 当天截止只显示时刻，跨天保留日期，缩短文案避免挤压左侧信息
            text = if (deadline != null && isToday(deadline)) {
                "截止 ${TimeText.clock(deadline)}"
            } else {
                display.fullText
            },
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            color = colors.brandOrange,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}

/** 判断时间戳是否落在本地时间的当天 */
private fun isToday(millis: Long): Boolean {
    val zone = ZoneId.systemDefault()
    return Instant.ofEpochMilli(millis).atZone(zone).toLocalDate() == LocalDate.now(zone)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MainScreen() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val dao = remember { PickupDatabase.get(context).pickupDao() }
    val items by dao.observeAll().collectAsStateWithLifecycle(initialValue = emptyList())
    val scope = rememberCoroutineScope()

    var tab by rememberSaveable { mutableIntStateOf(0) }
    var menuItemId by remember { mutableStateOf<Long?>(null) }
    var editing by remember { mutableStateOf<PickupItem?>(null) }
    var confirming by remember { mutableStateOf<PickupItem?>(null) }
    var deleting by remember { mutableStateOf<PickupItem?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }

    // 三项权限联合跟踪，每次 ON_RESUME 重新检测
    var refreshTick by remember { mutableLongStateOf(0L) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refreshTick++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val listenerEnabled = remember(refreshTick) { ListenerHealth.isEnabled(context) }
    val batteryUnrestricted = remember(refreshTick) { ListenerHealth.isBatteryUnrestricted(context) }
    val everBound = remember(refreshTick) { AppSettings.get(context).lastConnectedAt > 0 }

    val pending = items.filter { it.status == PickupItem.STATUS_PENDING }
    val pendingGroups = pendingSections(pending)
    val uncertain = items.filter { it.status == PickupItem.STATUS_UNCERTAIN }
    val taken = items.filter { it.status == PickupItem.STATUS_TAKEN }
    val archived = items.filter { it.status == PickupItem.STATUS_ARCHIVED }

    val colors = pickupColors()
    val ink = MaterialTheme.colorScheme.onSurface
    val brandBlue = MaterialTheme.colorScheme.primary
    val brandOrange = colors.brandOrange
    val cardBg = MaterialTheme.colorScheme.surface
    val pageBg = MaterialTheme.colorScheme.background
    val inkTertiary = colors.inkTertiary
    val inkSecondary = MaterialTheme.colorScheme.onSurfaceVariant
    val blueSoft = MaterialTheme.colorScheme.surfaceVariant
    val lineGray = MaterialTheme.colorScheme.outline
    val uncertainBg = colors.uncertainBg
    val orangeSoft = colors.orangeSoft

    /** 执行状态操作，完成后展示可撤销 Snackbar，撤销时按操作前快照精确还原 */
    fun performOp(item: PickupItem, op: ItemOp) {
        menuItemId = null
        scope.launch {
            when (op) {
                ItemOp.MARK_TAKEN -> PickupRepository.markTaken(context, item.id)
                ItemOp.ARCHIVE -> PickupRepository.archive(context, item.id)
                ItemOp.RESTORE_PENDING -> PickupRepository.markPending(context, item.id)
            }
            snackbarHostState.currentSnackbarData?.dismiss()
            val result = snackbarHostState.showSnackbar(
                message = op.message,
                actionLabel = "撤销",
                duration = SnackbarDuration.Short
            )
            if (result == SnackbarResult.ActionPerformed) {
                PickupRepository.restoreSnapshot(context, item)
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
                .height(64.dp)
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
            Surface(
                onClick = {
                    context.startActivity(Intent(context, ManualAddActivity::class.java))
                },
                shape = CircleShape,
                color = brandBlue,
                modifier = Modifier.size(34.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Add, contentDescription = "新增取件码", tint = Color.White, modifier = Modifier.size(20.dp))
                }
            }
            IconButton(onClick = { context.startActivity(Intent(context, SettingsActivity::class.java)) }) {
                Icon(Icons.Filled.Settings, contentDescription = "设置", tint = ink, modifier = Modifier.size(23.dp))
            }
        }

        // 三项权限都齐了 → 隐藏提示；否则显示最紧迫的那一条
        val hintText = when {
            !listenerEnabled -> "通知读取未生效，点击授予权限"
            !everBound -> "通知监听未连接，请重新进入应用"
            !batteryUnrestricted -> "电池优化可能限制后台运行"
            else -> null  // 全齐 → 不显示
        }
        if (hintText != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        context.startActivity(Intent(context, PermissionGuideActivity::class.java))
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
                Text(hintText, fontSize = 14.sp, color = brandOrange, fontWeight = FontWeight.Medium)
                Spacer(Modifier.width(4.dp))
                Text("›", fontSize = 15.sp, color = brandOrange)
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
                    dao.latestReceivedAt()
                    kotlinx.coroutines.delay(350)
                    refreshing = false
                }
            },
            modifier = Modifier.weight(1f)
        ) {
            when (tab) {
            0 -> {
                if (pending.isEmpty() && uncertain.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            "暂无待取包裹\n收到快递通知后会自动出现在这里",
                            fontSize = 14.sp,
                            color = inkTertiary,
                            textAlign = TextAlign.Center,
                            lineHeight = 22.sp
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
                                    onAction = { action -> action.op?.let { performOp(item, it) } }
                                ) {
                                    PickupCard(
                                        item = item,
                                        menuExpanded = menuItemId == item.id,
                                        onMenuOpen = { menuItemId = item.id },
                                        onMenuDismiss = { menuItemId = null },
                                        onMarkTaken = { performOp(item, ItemOp.MARK_TAKEN) },
                                        onArchive = { performOp(item, ItemOp.ARCHIVE) },
                                        onEdit = {
                                            menuItemId = null
                                            editing = item
                                        },
                                        onDelete = {
                                            menuItemId = null
                                            deleting = item
                                        }
                                    )
                                }
                            }
                        }
                        if (uncertain.isNotEmpty()) {
                            item(key = "uncertain-group") {
                                UncertainGroup(
                                    items = uncertain,
                                    onConfirm = { confirming = it }
                                )
                            }
                        }
                    }
                }
            }

            1 -> {
                HistoryList(
                    items = taken,
                    emptyText = "还没有已取的包裹",
                    primaryLabel = "归档",
                    onPrimary = { item -> performOp(item, ItemOp.ARCHIVE) },
                    startSwipe = SwipeAction.RESTORE_PENDING,
                    endSwipe = SwipeAction.ARCHIVE,
                    onOp = { item, op -> performOp(item, op) },
                    onEdit = { item ->
                        menuItemId = null
                        editing = item
                    },
                    onDelete = { item ->
                        menuItemId = null
                        deleting = item
                    },
                    menuItemId = menuItemId,
                    onMenuOpen = { menuItemId = it },
                    onMenuDismiss = { menuItemId = null }
                )
            }

            else -> {
                HistoryList(
                    items = archived,
                    emptyText = "归档中没有条目",
                    primaryLabel = null,
                    onPrimary = null,
                    startSwipe = SwipeAction.RESTORE_PENDING,
                    endSwipe = SwipeAction.NONE,
                    onOp = { item, op -> performOp(item, op) },
                    onEdit = { item ->
                        menuItemId = null
                        editing = item
                    },
                    onDelete = { item ->
                        menuItemId = null
                        deleting = item
                    },
                    menuItemId = menuItemId,
                    onMenuOpen = { menuItemId = it },
                    onMenuDismiss = { menuItemId = null }
                )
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
            onDismiss = { editing = null },
            onSave = { updated ->
                editing = null
                scope.launch {
                    PickupRepository.update(context, updated)
                    context.toast("已保存")
                }
            }
        )
    }

    confirming?.let { item ->
        UncertainDialog(
            item = item,
            onDismiss = { confirming = null },
            onIgnore = {
                confirming = null
                scope.launch { PickupRepository.ignoreUncertain(context, item.id) }
            },
            onEdit = {
                confirming = null
                editing = item
            },
            onConfirm = {
                confirming = null
                scope.launch {
                    PickupRepository.confirmUncertain(context, item.id)
                    context.toast("已加入待取")
                }
            }
        )
    }

    deleting?.let { item ->
        UiDialog(onDismiss = { deleting = null }) {
            Text("删除取件码", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.height(10.dp))
            Text(
                "确定删除取件码「${item.code}」吗？删除后不可恢复。",
                fontSize = 14.sp,
                color = inkTertiary,
                lineHeight = 21.sp
            )
            Spacer(Modifier.height(18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlineButton("取消", modifier = Modifier.weight(1f), onClick = { deleting = null })
                PrimaryButton("删除", modifier = Modifier.weight(1f), onClick = {
                    deleting = null
                    scope.launch {
                        PickupRepository.delete(context, item.id)
                        context.toast("已删除")
                    }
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
    Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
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
                    .clip(RoundedCornerShape(10.dp))
                    .background(
                        if (isSelected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent
                    )
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = ripple(color = brandBlue.copy(alpha = 0.12f))
                    ) { onSelect(index) }
                    .padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // 文字 + 横线严格居中于按钮；数字圆圈脱离布局流，叠加在文字右侧
                var labelWidthPx by remember { mutableIntStateOf(0) }
                val density = LocalDensity.current
                val circleOffsetX = with(density) {
                    (labelWidthPx / 2 + 5.dp.roundToPx() + 9.dp.roundToPx()).toDp()
                }
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = label,
                            // 字号与右侧 18dp 圆圈对齐，避免文字视觉上比圆圈矮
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
                        // 数量正圆：直径与文字同高，数字几何居中；叠在文字右侧不占布局宽度
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .offset(x = circleOffsetX, y = 1.dp)
                                .size(18.dp)
                                .clip(CircleShape)
                                .background(
                                    if (isSelected) {
                                        brandBlue.copy(alpha = 0.12f)
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerHighest
                                    }
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (count > 99) "99+" else count.toString(),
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
    MARK_TAKEN("已取", R.drawable.ic_check, ItemOp.MARK_TAKEN),
    ARCHIVE("归档", R.drawable.ic_archive, ItemOp.ARCHIVE),
    RESTORE_PENDING("恢复待取", R.drawable.ic_refresh, ItemOp.RESTORE_PENDING)
}

/**
 * 统一滑动容器：左滑 = 推进（已取/归档），右滑 = 回退（恢复待取）。
 * 触发规则只看拖动距离（≥ 卡片宽度 35% 且 ≥ 96dp），忽略甩动速度，避免轻扫误触；
 * 未达阈值松手自动回弹，不执行任何操作。
 */
@Composable
private fun SwipeableItemCard(
    startAction: SwipeAction,
    endAction: SwipeAction,
    onAction: (SwipeAction) -> Unit,
    content: @Composable () -> Unit
) {
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    var offsetX by remember { mutableFloatStateOf(0f) }
    val bounce = remember { Animatable(0f) }
    var resetJob by remember { mutableStateOf<Job?>(null) }
    var cardWidthPx by remember { mutableIntStateOf(0) }

    val thresholdPx = with(density) {
        val byWidth = cardWidthPx * 0.30f
        val byDp = 96.dp.toPx()
        if (byWidth > byDp) byWidth else byDp
    }
    // 未配置对应方向的滑动动作时，该方向不产生位移
    val maxOffset = if (startAction != SwipeAction.NONE) cardWidthPx.toFloat() else 0f
    val minOffset = if (endAction != SwipeAction.NONE) -cardWidthPx.toFloat() else 0f
    val draggingRight = offsetX > 0f
    val currentAction = when {
        draggingRight && startAction != SwipeAction.NONE -> startAction
        !draggingRight && endAction != SwipeAction.NONE -> endAction
        else -> SwipeAction.NONE
    }
    val progress = if (thresholdPx == 0f) 0f else (abs(offsetX) / thresholdPx).coerceIn(0f, 1f)
    val swipeBg = when (currentAction) {
        SwipeAction.MARK_TAKEN -> MaterialTheme.colorScheme.primaryContainer
        else -> MaterialTheme.colorScheme.surfaceContainerHighest
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .onSizeChanged { cardWidthPx = it.width }
    ) {
        // 滑动背景：随拖动进度渐显，越过阈值后完全不透明
        if (currentAction != SwipeAction.NONE && progress > 0.02f) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .clip(RoundedCornerShape(20.dp))
                    .background(swipeBg.copy(alpha = 0.35f + 0.65f * progress))
            ) {
                if (draggingRight) {
                    Box(Modifier.align(Alignment.CenterStart).padding(start = 22.dp)) {
                        SwipeActionHint(startAction, iconFirst = true)
                    }
                } else {
                    Box(Modifier.align(Alignment.CenterEnd).padding(end = 22.dp)) {
                        SwipeActionHint(endAction, iconFirst = false)
                    }
                }
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .offset { IntOffset(offsetX.roundToInt(), 0) }
                .draggable(
                    orientation = Orientation.Horizontal,
                    state = rememberDraggableState { delta ->
                        resetJob?.cancel()
                        offsetX = (offsetX + delta).coerceIn(minOffset, maxOffset)
                    },
                    onDragStopped = {
                        // 仅按距离判定，速度不参与，避免轻扫误触
                        val action = when {
                            offsetX >= thresholdPx && startAction != SwipeAction.NONE -> startAction
                            offsetX <= -thresholdPx && endAction != SwipeAction.NONE -> endAction
                            else -> SwipeAction.NONE
                        }
                        if (action != SwipeAction.NONE) {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            onAction(action)
                        }
                        // 松手后统一回弹到原位，不回弹会卡在中间
                        val from = offsetX
                        resetJob = scope.launch {
                            bounce.snapTo(from)
                            bounce.animateTo(0f, tween(durationMillis = 180)) {
                                offsetX = value
                            }
                        }
                    }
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
    menuExpanded: Boolean,
    onMenuOpen: () -> Unit,
    onMenuDismiss: () -> Unit,
    onMarkTaken: () -> Unit,
    onArchive: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val colors = pickupColors()
    val brandBlue = MaterialTheme.colorScheme.primary
    val inkTertiary = colors.inkTertiary
    val overdue = item.deadline != null && item.deadline <= System.currentTimeMillis()
    // 快递公司缺失时用占位文案补齐，保证底部信息条内容结构一致
    val info = item.detailInfo().let { text ->
        when {
            !item.courier.isNullOrBlank() -> text
            text.isBlank() -> "未知快递公司"
            else -> "$text · 未知快递公司"
        }
    }
    val timeLabel = TimeText.compact(item.receivedAt)
    val shape = RoundedCornerShape(20.dp)
    // 强调色：逾期暖橙（加深版，保证浅橙底上对比）、普通冷蓝，结构一致只换色相
    val accent = if (overdue) colors.overdueAccent else brandBlue
    val dividerColor = if (overdue) colors.overdueBorder else colors.cardDivider
    Box {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(
                    if (overdue) {
                        Brush.linearGradient(listOf(colors.overdueBgStart, colors.overdueBgEnd))
                    } else {
                        Brush.linearGradient(listOf(colors.cardBgStart, colors.cardBgEnd))
                    }
                )
                .border(
                    width = 1.dp,
                    color = if (overdue) colors.overdueBorder else colors.cardBorder,
                    shape = shape
                )
                .combinedClickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                    onLongClick = onMenuOpen
                )
        ) {
            Column(Modifier.fillMaxWidth()) {
                // 主信息区：取件码 + 已取 + 更多菜单，以及驿站行
                Column(Modifier.padding(start = 18.dp, end = 6.dp, top = 12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = item.code,
                            fontSize = 26.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (overdue) colors.overdueInk else brandBlue,
                            letterSpacing = 0.3.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(6.dp))
                        // 「已取」统一为描边胶囊，颜色随卡片状态（逾期橙 / 普通蓝）
                        Surface(
                            onClick = onMarkTaken,
                            shape = RoundedCornerShape(50),
                            color = Color.Transparent,
                            border = BorderStroke(1.5.dp, accent),
                            modifier = Modifier.height(32.dp)
                        ) {
                            Box(Modifier.padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
                                Text("已取", fontSize = 14.sp, color = accent, fontWeight = FontWeight.Medium)
                            }
                        }
                        Box {
                            IconButton(onClick = onMenuOpen, modifier = Modifier.size(40.dp)) {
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
                                showArchive = true,
                                onRestore = {},
                                onArchive = onArchive,
                                onEdit = onEdit,
                                onDelete = onDelete
                            )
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
                        .padding(horizontal = 18.dp)
                        .height(46.dp)
                ) {
                    Text(
                        text = info,
                        fontSize = 12.sp,
                        color = inkTertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (item.deadline != null) {
                        Spacer(Modifier.width(8.dp))
                        DeadlineBadge(item.deadline)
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
    emptyText: String,
    primaryLabel: String?,
    onPrimary: ((PickupItem) -> Unit)?,
    startSwipe: SwipeAction,
    endSwipe: SwipeAction,
    onOp: (PickupItem, ItemOp) -> Unit,
    onEdit: (PickupItem) -> Unit,
    onDelete: (PickupItem) -> Unit,
    menuItemId: Long?,
    onMenuOpen: (Long) -> Unit,
    onMenuDismiss: () -> Unit
) {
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
    val sections = groupByDate(items)
    val showHeaders = sections.size > 1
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
                    onAction = { action -> action.op?.let { onOp(item, it) } }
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
                                    onClick = {},
                                    onLongClick = { onMenuOpen(item.id) }
                                )
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 18.dp, end = 6.dp, top = 10.dp, bottom = 12.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        item.code,
                                        fontSize = 20.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = inkSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    if (primaryLabel != null && onPrimary != null) {
                                        Surface(
                                            onClick = { onPrimary(item) },
                                            shape = RoundedCornerShape(50),
                                            color = MaterialTheme.colorScheme.primaryContainer,
                                            modifier = Modifier.height(32.dp)
                                        ) {
                                            Box(Modifier.padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
                                                Text(primaryLabel, fontSize = 14.sp, color = brandBlue, fontWeight = FontWeight.Medium)
                                            }
                                        }
                                    }
                                    Box {
                                        IconButton(onClick = { onMenuOpen(item.id) }, modifier = Modifier.size(40.dp)) {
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
                                            onRestore = { onOp(item, ItemOp.RESTORE_PENDING) },
                                            onArchive = {},
                                            onEdit = { onEdit(item) },
                                            onDelete = { onDelete(item) }
                                        )
                                    }
                                }
                                Spacer(Modifier.height(2.dp))
                                val info = item.detailInfo()
                                val timeLabel = TimeText.compact(item.receivedAt)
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
                                    if (info.isNotBlank() || item.deadline != null) {
                                        Spacer(Modifier.height(4.dp))
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            if (info.isNotBlank()) {
                                                Text(
                                                    text = info,
                                                    fontSize = 11.sp,
                                                    color = inkTertiary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f)
                                                )
                                            } else {
                                                Spacer(Modifier.weight(1f))
                                            }
                                            if (item.deadline != null) {
                                                Spacer(Modifier.width(8.dp))
                                                DeadlineBadge(item.deadline)
                                            }
                                            if (info.isNotBlank()) {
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

/** 下拉菜单固定宽度，右边缘与 40dp 的「⋯」按钮右缘对齐 */
private val MenuWidth = 172.dp
private val MenuAnchorWidth = 40.dp

@Composable
private fun ItemMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    showRestore: Boolean,
    showArchive: Boolean,
    onRestore: () -> Unit,
    onArchive: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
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

@Composable
private fun UncertainGroup(
    items: List<PickupItem>,
    onConfirm: (PickupItem) -> Unit
) {
    val brandOrange = pickupColors().brandOrange
    val uncertainBg = pickupColors().uncertainBg
    val inkSecondary = MaterialTheme.colorScheme.onSurfaceVariant
    val ink = MaterialTheme.colorScheme.onSurface
    val brandBlue = MaterialTheme.colorScheme.primary
    val lineGray = MaterialTheme.colorScheme.outline
    Surface(shape = RoundedCornerShape(20.dp), color = uncertainBg) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 14.dp)) {
            Surface(shape = RoundedCornerShape(8.dp), color = brandOrange) {
                Text(
                    "疑似",
                    fontSize = 11.sp,
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
            Spacer(Modifier.height(4.dp))
            items.forEachIndexed { index, item ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { onConfirm(item) }
                        .padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(brandBlue),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_package),
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            item.code,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                            color = brandBlue
                        )
                        Text(item.station, fontSize = 13.sp, color = inkSecondary)
                    }
                    // 与上方待取卡片「已取 ›」的右缘对齐：卡片内边距 18+6=24dp，本组仅 14dp，补 10dp
                    Text("确认 ›", fontSize = 14.sp, color = brandBlue, modifier = Modifier.padding(end = 10.dp))
                }
                if (index != items.lastIndex) {
                    HorizontalDivider(color = lineGray)
                }
            }
        }
    }
}

@Composable
private fun UncertainDialog(
    item: PickupItem,
    onDismiss: () -> Unit,
    onIgnore: () -> Unit,
    onEdit: () -> Unit,
    onConfirm: () -> Unit
) {
    val cardBg = MaterialTheme.colorScheme.surface
    val ink = MaterialTheme.colorScheme.onSurface
    val inkTertiary = pickupColors().inkTertiary
    val brandBlue = MaterialTheme.colorScheme.primary
    val brandOrange = pickupColors().brandOrange
    val orangeSoft = pickupColors().orangeSoft
    val lineGray = MaterialTheme.colorScheme.outline
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(24.dp), color = cardBg, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("疑似，请确认", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = ink)
                Spacer(Modifier.height(14.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(orangeSoft)
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("低置信度，请核对后再保存", fontSize = 13.sp, color = brandOrange)
                }
                Spacer(Modifier.height(16.dp))
                Text(
                    item.code,
                    fontSize = 34.sp,
                    fontWeight = FontWeight.Bold,
                    color = brandBlue,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(14.dp))
                DetailRow("驿站", item.station)
                if (!item.cabinet.isNullOrBlank()) DetailRow("柜号", item.cabinet)
                if (!item.trackingTail.isNullOrBlank()) DetailRow("尾号", item.trackingTail)
                if (!item.courier.isNullOrBlank()) DetailRow("快递公司", item.courier)
                Spacer(Modifier.height(18.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "忽略",
                        fontSize = 15.sp,
                        color = inkTertiary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onIgnore() }
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                    )
                    Spacer(Modifier.weight(1f))
                    Surface(
                        onClick = onEdit,
                        shape = RoundedCornerShape(50),
                        color = Color.Transparent,
                        border = androidx.compose.foundation.BorderStroke(1.dp, brandBlue.copy(alpha = 0.55f)),
                        modifier = Modifier.height(40.dp)
                    ) {
                        Box(Modifier.padding(horizontal = 20.dp), contentAlignment = Alignment.Center) {
                            Text("修改", fontSize = 15.sp, color = brandBlue)
                        }
                    }
                    Spacer(Modifier.width(10.dp))
                    Surface(
                        onClick = onConfirm,
                        shape = RoundedCornerShape(50),
                        color = brandBlue,
                        modifier = Modifier.height(40.dp)
                    ) {
                        Box(Modifier.padding(horizontal = 18.dp), contentAlignment = Alignment.Center) {
                            Text("确认有效", fontSize = 15.sp, color = Color.White, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    val ink = MaterialTheme.colorScheme.onSurface
    val inkTertiary = pickupColors().inkTertiary
    val lineGray = MaterialTheme.colorScheme.outline
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, fontSize = 14.sp, color = inkTertiary, modifier = Modifier.width(76.dp))
        Text(value, fontSize = 15.sp, color = ink)
    }
    HorizontalDivider(color = lineGray)
}

@Composable
private fun EditItemDialog(
    item: PickupItem,
    onDismiss: () -> Unit,
    onSave: (PickupItem) -> Unit
) {
    var code by remember { mutableStateOf(item.code) }
    var station by remember { mutableStateOf(item.station) }
    var cabinet by remember { mutableStateOf(item.cabinet.orEmpty()) }
    var tail by remember { mutableStateOf(item.trackingTail.orEmpty()) }
    var courier by remember { mutableStateOf(item.courier.orEmpty()) }
    var deadline by remember { mutableStateOf(item.deadline) }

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
        FormField("快递公司", courier, { courier = it })
        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
        DeadlineField(deadline, { deadline = it })
        Spacer(Modifier.height(18.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlineButton("取消", modifier = Modifier.weight(1f), onClick = onDismiss)
            PrimaryButton(
                "保存",
                modifier = Modifier.weight(1f),
                enabled = code.isNotBlank() && station.isNotBlank(),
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
