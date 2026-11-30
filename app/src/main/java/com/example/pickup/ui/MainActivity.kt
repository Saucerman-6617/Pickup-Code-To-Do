package com.example.pickup.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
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

/** 列表小字行：尾号/快递/柜号 · (截止时间逾期) · 添加时间；整行始终显示，deadline 存在时才追加逾期段 */
private fun PickupItem.detailLine(): String {
    val head = buildList {
        trackingTail?.let { add("尾号 $it") }
        courier?.let { add(it) }
        cabinet?.let { if (!station.contains(it)) add(it) }
    }
    val deadlinePart = deadline?.let {
        java.time.Instant.ofEpochMilli(it)
            .atZone(java.time.ZoneId.systemDefault())
            .format(java.time.format.DateTimeFormatter.ofPattern("MM-dd HH:mm", java.util.Locale.CHINA)) + "逾期"
    }
    val relative = com.example.pickup.util.TimeText.relative(receivedAt)
    val all = buildList {
        if (head.isNotEmpty()) add(head.joinToString(" · "))
        deadlinePart?.let { add(it) }
        add(relative)
    }
    return all.joinToString(" · ")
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
    var refreshing by remember { mutableStateOf(false) }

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
                        items(pending, key = { it.id }) { item ->
                            SwipeablePendingCard(
                                onArchive = {
                                    menuItemId = null
                                    scope.launch {
                                        PickupRepository.archive(context, item.id)
                                        context.toast("已归档")
                                    }
                                }
                            ) {
                            PickupCard(
                                item = item,
                                menuExpanded = menuItemId == item.id,
                                onMenuOpen = { menuItemId = item.id },
                                onMenuDismiss = { menuItemId = null },
                                onMarkTaken = {
                                    menuItemId = null
                                    scope.launch { PickupRepository.markTaken(context, item.id) }
                                },
                                onArchive = {
                                    menuItemId = null
                                    scope.launch {
                                        PickupRepository.archive(context, item.id)
                                        context.toast("已归档")
                                    }
                                },
                                onEdit = {
                                    menuItemId = null
                                    editing = item
                                },
                                onDelete = {
                                    menuItemId = null
                                    scope.launch {
                                        PickupRepository.delete(context, item.id)
                                        context.toast("已删除")
                                    }
                                }
                            )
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
                    trailingText = "已取",
                    onMenuAction = { item, action ->
                        menuItemId = null
                        scope.launch {
                            when (action) {
                                MenuAction.RESTORE -> PickupRepository.markPending(context, item.id)
                                MenuAction.ARCHIVE -> PickupRepository.archive(context, item.id)
                                MenuAction.EDIT -> editing = item
                                MenuAction.DELETE -> PickupRepository.delete(context, item.id)
                            }
                        }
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
                    trailingText = "归档",
                    onMenuAction = { item, action ->
                        menuItemId = null
                        scope.launch {
                            when (action) {
                                MenuAction.RESTORE -> PickupRepository.markPending(context, item.id)
                                MenuAction.DELETE -> PickupRepository.delete(context, item.id)
                                else -> Unit
                            }
                        }
                    },
                    menuItemId = menuItemId,
                    onMenuOpen = { menuItemId = it },
                    onMenuDismiss = { menuItemId = null }
                )
            }
            }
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
        val labels = listOf(
            if (pendingCount > 0) "待取 $pendingCount" else "待取",
            if (takenCount > 0) "已取 $takenCount" else "已取",
            "归档"
        )
        labels.forEachIndexed { index, label ->
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { onSelect(index) }
                    .padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = label,
                    fontSize = 15.sp,
                    fontWeight = if (selected == index) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (selected == index) ink else MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(6.dp))
                Box(
                    modifier = Modifier
                        .width(22.dp)
                        .height(3.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(if (selected == index) brandBlue else Color.Transparent)
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SwipeablePendingCard(
    onArchive: () -> Unit,
    content: @Composable () -> Unit
) {
    val state = rememberSwipeToDismissBoxState(
        confirmValueChange = { value ->
            if (value == SwipeToDismissBoxValue.EndToStart) {
                onArchive()
            }
            false
        }
    )
    SwipeToDismissBox(
        state = state,
        enableDismissFromStartToEnd = false,
        backgroundContent = {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(20.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.CenterEnd
            ) {
                Text(
                    "归档",
                    color = MaterialTheme.colorScheme.primary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(end = 22.dp)
                )
            }
        }
    ) {
        content()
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
    val ink = MaterialTheme.colorScheme.onSurface
    val brandBlue = MaterialTheme.colorScheme.primary
    val cardBg = MaterialTheme.colorScheme.surface
    val inkTertiary = pickupColors().inkTertiary
    Box {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = cardBg,
            modifier = Modifier
                .fillMaxWidth()
                .combinedClickable(onClick = onMarkTaken, onLongClick = onMenuOpen)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = item.code,
                        fontSize = 28.sp,
                        fontWeight = FontWeight.Bold,
                        color = brandBlue,
                        letterSpacing = 0.3.sp
                    )
                    Spacer(Modifier.height(5.dp))
                    Text(item.station, fontSize = 14.sp, color = ink)
                    item.detailLine().takeIf { it.isNotBlank() }?.let { detail ->
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = detail,
                            fontSize = 12.sp,
                            color = inkTertiary
                        )
                    }
                }
                Text(
                    text = "已取 ›",
                    fontSize = 14.sp,
                    color = brandBlue,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onMarkTaken() }
                        .padding(horizontal = 6.dp, vertical = 8.dp)
                )
            }
        }
        ItemMenu(
            expanded = menuExpanded,
            onDismiss = onMenuDismiss,
            showTaken = true,
            onMarkTaken = onMarkTaken,
            onArchive = onArchive,
            onEdit = onEdit,
            onDelete = onDelete
        )
    }
}

private enum class MenuAction { RESTORE, ARCHIVE, EDIT, DELETE }

@Composable
private fun HistoryList(
    items: List<PickupItem>,
    emptyText: String,
    trailingText: String,
    onMenuAction: (PickupItem, MenuAction) -> Unit,
    menuItemId: Long?,
    onMenuOpen: (Long) -> Unit,
    onMenuDismiss: () -> Unit
) {
    val inkTertiary = pickupColors().inkTertiary
    val inkSecondary = MaterialTheme.colorScheme.onSurfaceVariant
    val cardBg = MaterialTheme.colorScheme.surface
    val lineGray = MaterialTheme.colorScheme.outline
    if (items.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(emptyText, fontSize = 14.sp, color = inkTertiary)
        }
        return
    }
    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        items(items, key = { it.id }) { item ->
            Box {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = cardBg,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onMenuOpen(item.id) }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 15.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                item.code,
                                fontSize = 20.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = inkSecondary
                            )
                            Spacer(Modifier.height(3.dp))
                            Text(item.station, fontSize = 13.sp, color = inkSecondary)
                            item.detailLine().takeIf { it.isNotBlank() }?.let { detail ->
                                Spacer(Modifier.height(3.dp))
                                Text(detail, fontSize = 11.sp, color = inkTertiary)
                            }
                        }
                        Text(trailingText, fontSize = 12.sp, color = inkTertiary)
                    }
                }
                ItemMenu(
                    expanded = menuItemId == item.id,
                    onDismiss = onMenuDismiss,
                    showTaken = false,
                    onMarkTaken = { onMenuAction(item, MenuAction.RESTORE) },
                    onArchive = { onMenuAction(item, MenuAction.ARCHIVE) },
                    onEdit = { onMenuAction(item, MenuAction.EDIT) },
                    onDelete = { onMenuAction(item, MenuAction.DELETE) }
                )
            }
        }
    }
}

@Composable
private fun ItemMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    showTaken: Boolean,
    onMarkTaken: () -> Unit,
    onArchive: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val dangerRed = MaterialTheme.colorScheme.error
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        DropdownMenuItem(text = { Text(if (showTaken) "标记已取" else "恢复待取") }, onClick = onMarkTaken)
        if (showTaken) {
            DropdownMenuItem(text = { Text("归档") }, onClick = onArchive)
        }
        DropdownMenuItem(text = { Text("编辑") }, onClick = onEdit)
        DropdownMenuItem(
            text = { Text("删除", color = dangerRed) },
            onClick = onDelete
        )
    }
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
                    Text("确认 ›", fontSize = 14.sp, color = brandBlue)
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
    var deadlineText by remember {
        val v = item.deadline?.let {
            java.time.Instant.ofEpochMilli(it)
                .atZone(java.time.ZoneId.systemDefault())
                .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
        }.orEmpty()
        mutableStateOf(v)
    }

    fun parseDeadline(txt: String): Long? {
        val s = txt.trim()
        if (s.isBlank()) return null
        val z = java.time.ZoneId.systemDefault()
        val norm = s.replace('/', '-')
        return runCatching {
            java.time.LocalDateTime.parse(norm, java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
                .atZone(z).toInstant().toEpochMilli()
        }.getOrElse {
            runCatching {
                java.time.LocalDate.parse(norm, java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd"))
                    .atTime(java.time.LocalTime.of(23, 59)).atZone(z).toInstant().toEpochMilli()
            }.getOrNull()
        }
    }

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
        FormField(
            "取件截止时间",
            deadlineText,
            { deadlineText = it },
            placeholder = "选填，如 2026-12-02 18:00，留空不设截止"
        )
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
                            deadline = parseDeadline(deadlineText)
                        )
                    )
                }
            )
        }
    }
}
