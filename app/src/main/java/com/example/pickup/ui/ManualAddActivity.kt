package com.example.pickup.ui

import android.content.ClipboardManager
import android.content.Context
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDialog
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.pickup.capture.NotificationText
import com.example.pickup.data.AppSettings
import com.example.pickup.data.PickupRepository
import com.example.pickup.parse.ParseResult
import com.example.pickup.parse.PickupParser
import com.example.pickup.parse.UserRuleStore
import com.example.pickup.ui.theme.pickupColors
import com.example.pickup.ui.theme.PickupTheme
import com.example.pickup.ui.theme.applyThemeMode
import com.example.pickup.ui.theme.configureEdgeToEdge
import kotlinx.coroutines.launch

class ManualAddActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val settings = AppSettings.get(this)
        applyThemeMode(settings.themeMode)
        configureEdgeToEdge(window, this, settings.themeMode)
        val sharedText = if (intent?.action == Intent.ACTION_SEND) {
            intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
        } else {
            ""
        }
        setContent {
            PickupTheme { ManualAddScreen(sharedText = sharedText, onFinish = { finish() }) }
        }
    }
}

private val COURIERS = listOf(
    "顺丰", "中通", "圆通", "韵达", "申通", "百世", "极兔", "京东", "邮政", "EMS", "丰巢", "菜鸟"
)

private fun ParseResult.toFields(): Fields = Fields(
    code = code,
    station = station,
    cabinet = cabinet.orEmpty(),
    tail = trackingTail.orEmpty(),
    courier = courier.orEmpty(),
    deadlineMillis = deadlineMillis
)

private data class Fields(
    val code: String = "",
    val station: String = "",
    val cabinet: String = "",
    val tail: String = "",
    val courier: String = "",
    /** 手动录入的截止时间毫秒；null 或空表示未设 */
    val deadlineMillis: Long? = null
)

@Composable
private fun ManualAddScreen(sharedText: String, onFinish: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val brandBlue = MaterialTheme.colorScheme.primary
    val ink = MaterialTheme.colorScheme.onSurface
    val inkTertiary = pickupColors().inkTertiary
    val lineGray = MaterialTheme.colorScheme.outline

    // 多条取件码解析结果；列表长度 > 1 才开启 pager
    val parsedFields = remember { mutableStateListOf<Fields>() }
    var reviewMode by remember { mutableStateOf(false) }
    /** 导入的原始文本（剪贴板 / 分享），用于在导入页展示 */
    var rawText by remember { mutableStateOf("") }

    LaunchedEffect(sharedText) {
        if (sharedText.isBlank()) return@LaunchedEffect
        val text = NotificationText(sharedText, "")
        val rules = runCatching { UserRuleStore(context).current() }.getOrDefault(emptyList())
        val results = PickupParser.parseAll(text, rules)
        if (results.isEmpty()) {
            context.toast("未能识别取件信息，请手动填写")
            return@LaunchedEffect
        }
        parsedFields.clear()
        results.forEach { parsedFields.add(it.toFields()) }
        rawText = sharedText
        reviewMode = true
    }

    /** 单个 Fields 解析结果，用于剪贴板粘贴等场景 */
    var manualFields by remember { mutableStateOf(Fields()) }

    val doSaveAll: suspend () -> Unit = saveAll@{
        if (parsedFields.isEmpty()) return@saveAll
        val valid = parsedFields.filter { it.code.isNotBlank() && it.station.isNotBlank() }
        if (valid.isEmpty()) {
            context.toast("请填写取件码与驿站名称")
            return@saveAll
        }
        var saved = 0
        var duplicate = 0
        var failed = 0
        for (f in valid) {
            when (PickupRepository.addManual(
                context.applicationContext,
                f.code,
                f.station,
                f.cabinet,
                f.tail,
                f.courier,
                deadline = f.deadlineMillis
            )) {
                PickupRepository.AddResult.Inserted,
                PickupRepository.AddResult.Updated -> saved++
                PickupRepository.AddResult.Duplicate -> duplicate++
                PickupRepository.AddResult.Failed -> failed++
            }
        }
        if (saved == valid.size) {
            context.toast("已保存 $saved 条")
            onFinish()
        } else {
            val parts = buildList {
                if (saved > 0) add("成功 $saved 条")
                if (duplicate > 0) add("$duplicate 条已存在")
                if (failed > 0) add("$failed 条保存失败")
            }
            context.toast(parts.joinToString("，").ifEmpty { "保存失败" })
        }
    }

    val title = when {
        reviewMode -> "分享导入"
        else -> "新增取件码"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .imePadding()
    ) {
        PickupTopBar(title = title, onBack = onFinish)
        if (reviewMode) {
            Column(Modifier.fillMaxWidth().background(brandBlue).padding(horizontal = 24.dp, vertical = 2.dp)) {
                val total = parsedFields.size
                val hint = if (total > 1) "已识别到 $total 条取件信息，左右滑动卡片核验" else "已识别到取件信息，请核对"
                Text(hint, fontSize = 14.sp, color = Color.White, fontWeight = FontWeight.Medium)
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
        ) {
            Spacer(Modifier.height(if (reviewMode) 16.dp else 8.dp))

            if (reviewMode && parsedFields.isNotEmpty()) {
                if (rawText.isNotBlank()) {
                    RawTextCard(rawText)
                    Spacer(Modifier.height(14.dp))
                }
                MultiCardPager(
                    fields = parsedFields,
                    onFieldsChange = { index, newFields ->
                        parsedFields[index] = newFields
                    }
                )
            } else {
                CardSurface {
                    Column(Modifier.padding(horizontal = 18.dp, vertical = 6.dp)) {
                        FormField("取件码", manualFields.code, { manualFields = manualFields.copy(code = it) }, placeholder = "如 883726 或 16-4-0831")
                        HorizontalDivider(color = lineGray)
                        FormField("驿站/代收点名称", manualFields.station, { manualFields = manualFields.copy(station = it) }, placeholder = "如 望京SOHO菜鸟驿站")
                        HorizontalDivider(color = lineGray)
                        FormField("柜号/货架号", manualFields.cabinet, { manualFields = manualFields.copy(cabinet = it) }, placeholder = "如 1区、A123号柜")
                        HorizontalDivider(color = lineGray)
                        FormField("运单尾号", manualFields.tail, { manualFields = manualFields.copy(tail = it) }, keyboardType = KeyboardType.Number, placeholder = "如 0831")
                        HorizontalDivider(color = lineGray)
                        CourierField(manualFields.courier) { manualFields = manualFields.copy(courier = it) }
                        HorizontalDivider(color = lineGray)
                        DeadlineField(manualFields.deadlineMillis) {
                            manualFields = manualFields.copy(deadlineMillis = it)
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "手动录入仅保存在本机",
                        fontSize = 12.sp,
                        color = inkTertiary
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(
                        "从剪贴板粘贴",
                        fontSize = 12.sp,
                        color = brandBlue,
                        modifier = Modifier
                            .clickable {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                val text = clipboard.primaryClip
                                    ?.takeIf { it.itemCount > 0 }
                                    ?.getItemAt(0)
                                    ?.coerceToText(context)
                                    ?.toString()
                                    .orEmpty()
                                if (text.isBlank()) {
                                    context.toast("剪贴板为空")
                                } else {
                                    scope.launch {
                                        val rules = runCatching { UserRuleStore(context).current() }
                                            .getOrDefault(emptyList())
                                        val results = PickupParser.parseAll(NotificationText(text, ""), rules)
                                        if (results.isEmpty()) {
                                            val single = PickupParser.parse(NotificationText(text, ""), rules)
                                            if (single != null) {
                                                manualFields = single.toFields()
                                                context.toast("已从剪贴板填入")
                                            } else {
                                                context.toast("未能识别，请手动填写")
                                            }
                                        } else {
                                            parsedFields.clear()
                                            results.forEach { parsedFields.add(it.toFields()) }
                                            rawText = text
                                            reviewMode = true
                                        }
                                    }
                                }
                            }
                            .padding(4.dp)
                    )
                }
            }
            Spacer(Modifier.height(20.dp))
        }

        Column(Modifier.padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 16.dp)) {
            if (reviewMode) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlineButton("返回", modifier = Modifier.weight(1f), onClick = {
                        reviewMode = false
                    })
                    PrimaryButton(
                        "确认保存(${parsedFields.size})",
                        modifier = Modifier.weight(1f),
                        enabled = parsedFields.any { it.code.isNotBlank() && it.station.isNotBlank() },
                        onClick = {
                            scope.launch { doSaveAll() }
                        }
                    )
                }
            } else {
                PrimaryButton(
                    "保存",
                    enabled = manualFields.code.isNotBlank() && manualFields.station.isNotBlank(),
                    onClick = {
                        scope.launch {
                            when (PickupRepository.addManual(
                                context.applicationContext,
                                manualFields.code,
                                manualFields.station,
                                manualFields.cabinet,
                                manualFields.tail,
                                manualFields.courier,
                                deadline = manualFields.deadlineMillis
                            )) {
                                PickupRepository.AddResult.Inserted -> {
                                    context.toast("已保存")
                                    onFinish()
                                }
                                PickupRepository.AddResult.Updated -> {
                                    context.toast("已更新已有取件码")
                                    onFinish()
                                }
                                PickupRepository.AddResult.Duplicate ->
                                    context.toast("保存失败：已存在相同取件码，同一天内不重复保存")
                                PickupRepository.AddResult.Failed ->
                                    context.toast("保存失败，请稍后重试")
                            }
                        }
                    }
                )
            }
        }
    }
}

/** 多取件码滑动卡片组：单条时不用 pager，直接显示；多条时启用左右滑动 + 小圆点指示器 */
@Composable
private fun MultiCardPager(
    fields: List<Fields>,
    onFieldsChange: (index: Int, newFields: Fields) -> Unit
) {
    val brandBlue = MaterialTheme.colorScheme.primary

    if (fields.size <= 1) {
        SingleCardEditor(
            fields = fields.firstOrNull() ?: Fields(),
            onFieldsChange = { onFieldsChange(0, it) }
        )
        return
    }

    val pagerState = rememberPagerState(pageCount = { fields.size })

    Column {
        HorizontalPager(state = pagerState) { page ->
            SingleCardEditor(
                fields = fields[page],
                onFieldsChange = { onFieldsChange(page, it) }
            )
        }
        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center
        ) {
            fields.indices.forEach { index ->
                val isCurrent = pagerState.currentPage == index
                Box(
                    modifier = Modifier
                        .padding(horizontal = 4.dp)
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(
                            if (isCurrent) brandBlue
                            else brandBlue.copy(alpha = 0.3f)
                        )
                )
            }
        }
    }
}

/** 单个取件码的编辑卡片 —— 与手动新增界面完全一致，所有字段可直接编辑 */
@Composable
private fun SingleCardEditor(
    fields: Fields,
    onFieldsChange: (Fields) -> Unit
) {
    val lineGray = MaterialTheme.colorScheme.outline
    CardSurface {
        Column(Modifier.padding(horizontal = 18.dp, vertical = 6.dp)) {
            FormField("取件码", fields.code, { onFieldsChange(fields.copy(code = it)) }, placeholder = "如 883726 或 16-4-0831")
            HorizontalDivider(color = lineGray)
            FormField("驿站/代收点名称", fields.station, { onFieldsChange(fields.copy(station = it)) }, placeholder = "如 望京SOHO菜鸟驿站")
            HorizontalDivider(color = lineGray)
            FormField("柜号/货架号", fields.cabinet, { onFieldsChange(fields.copy(cabinet = it)) }, placeholder = "如 1区、A123号柜")
            HorizontalDivider(color = lineGray)
            FormField("运单尾号", fields.tail, { onFieldsChange(fields.copy(tail = it)) }, keyboardType = KeyboardType.Number, placeholder = "如 0831")
            HorizontalDivider(color = lineGray)
            CourierField(fields.courier) { onFieldsChange(fields.copy(courier = it)) }
            HorizontalDivider(color = lineGray)
            DeadlineField(fields.deadlineMillis) {
                onFieldsChange(fields.copy(deadlineMillis = it))
            }
        }
    }
}

/** 导入页展示剪贴板/分享得到的原始文本，便于核对解析来源 */
@Composable
private fun RawTextCard(text: String) {
    val ink = MaterialTheme.colorScheme.onSurface
    val inkTertiary = pickupColors().inkTertiary
    CardSurface {
        Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp)) {
            Text("原始信息", fontSize = 13.sp, color = inkTertiary)
            Spacer(Modifier.height(6.dp))
            Text(text, fontSize = 14.sp, color = ink, lineHeight = 21.sp)
        }
    }
}

@Composable
private fun CourierField(value: String, onSelect: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val ink = MaterialTheme.colorScheme.onSurface
    val inkTertiary = pickupColors().inkTertiary
    Box {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = true }
                .padding(horizontal = 18.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text("快递公司", fontSize = 13.sp, color = inkTertiary)
                Spacer(Modifier.height(6.dp))
                Text(
                    value.ifBlank { "未选择" },
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (value.isBlank()) inkTertiary.copy(alpha = 0.7f) else ink
                )
            }
            Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null, tint = inkTertiary, modifier = Modifier.size(22.dp))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            COURIERS.forEach { courier ->
                DropdownMenuItem(
                    text = { Text(courier) },
                    onClick = {
                        onSelect(courier)
                        expanded = false
                    }
                )
            }
        }
    }
}

/**
 * 取件截止时间选择：点击先选日期再选时间，避免手动输入格式出错。
 * 值为毫秒时间戳；null 表示未设置截止时间。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DeadlineField(value: Long?, onValueChange: (Long?) -> Unit) {
    val zone = java.time.ZoneId.systemDefault()
    val ink = MaterialTheme.colorScheme.onSurface
    val inkTertiary = pickupColors().inkTertiary

    var showDatePicker by remember { mutableStateOf(false) }
    var showTimePicker by remember { mutableStateOf(false) }
    var pickedDateMillis by remember { mutableStateOf<Long?>(null) }

    val display = value?.let {
        java.time.Instant.ofEpochMilli(it).atZone(zone)
            .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { showDatePicker = true }
            .padding(start = 18.dp, end = 10.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text("取件截止时间", fontSize = 13.sp, color = inkTertiary)
            Spacer(Modifier.height(6.dp))
            Text(
                display ?: "点击选择日期和时间（选填）",
                fontSize = 18.sp,
                fontWeight = FontWeight.Medium,
                color = if (display == null) inkTertiary.copy(alpha = 0.7f) else ink
            )
        }
        if (value != null) {
            Text(
                "清除",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier
                    .clickable { onValueChange(null) }
                    .padding(horizontal = 8.dp, vertical = 6.dp)
            )
            Spacer(Modifier.width(8.dp))
        }
        Icon(
            Icons.Filled.KeyboardArrowDown,
            contentDescription = "选择取件截止时间",
            tint = inkTertiary,
            modifier = Modifier.size(22.dp)
        )
    }

    if (showDatePicker) {
        // DatePicker 使用 UTC 零点表示日期，需要先换算
        val initialDateMillis = value?.let {
            java.time.Instant.ofEpochMilli(it).atZone(zone).toLocalDate()
                .atStartOfDay(java.time.ZoneOffset.UTC)
                .toInstant().toEpochMilli()
        }
        val dateState = rememberDatePickerState(initialSelectedDateMillis = initialDateMillis)
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(
                    enabled = dateState.selectedDateMillis != null,
                    onClick = {
                        dateState.selectedDateMillis?.let {
                            pickedDateMillis = it
                            showDatePicker = false
                            showTimePicker = true
                        }
                    }
                ) { Text("下一步") }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) { Text("取消") }
            }
        ) {
            DatePicker(state = dateState)
        }
    }

    if (showTimePicker) {
        // 已有时间则沿用，否则默认当前时间
        val existingTime = value?.let {
            java.time.Instant.ofEpochMilli(it).atZone(zone).toLocalTime()
        }
        val nowTime = java.time.LocalTime.now()
        val timeState = rememberTimePickerState(
            initialHour = existingTime?.hour ?: nowTime.hour,
            initialMinute = existingTime?.minute ?: nowTime.minute,
            is24Hour = true
        )
        TimePickerDialog(
            onDismissRequest = { showTimePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        val date = pickedDateMillis?.let {
                            java.time.Instant.ofEpochMilli(it)
                                .atZone(java.time.ZoneOffset.UTC)
                                .toLocalDate()
                        }
                        if (date != null) {
                            onValueChange(
                                date.atTime(timeState.hour, timeState.minute)
                                    .atZone(zone)
                                    .toInstant()
                                    .toEpochMilli()
                            )
                        }
                        showTimePicker = false
                    }
                ) { Text("确定") }
            },
            dismissButton = {
                TextButton(onClick = { showTimePicker = false }) { Text("取消") }
            },
            title = { Text("选择截止时间") }
        ) {
            TimePicker(state = timeState)
        }
    }
}
