package com.example.pickup.ui

import android.content.ClipboardManager
import android.content.Context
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.pickup.capture.NotificationText
import com.example.pickup.data.AppSettings
import com.example.pickup.data.PickupItem
import com.example.pickup.data.PickupRepository
import com.example.pickup.parse.ParseResult
import com.example.pickup.parse.PickupParser
import com.example.pickup.parse.UserRuleStore
import com.example.pickup.ui.theme.pickupColors
import com.example.pickup.ui.theme.PickupTheme
import com.example.pickup.ui.theme.applyThemeMode
import com.example.pickup.ui.theme.configureEdgeToEdge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ManualAddActivity : ComponentActivity() {
    companion object {
        /** 从首页空状态「从剪贴板导入」进入时，自动读取剪贴板并进入核对模式 */
        const val EXTRA_IMPORT_CLIPBOARD = "extra_import_clipboard"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val settings = AppSettings.get(this)
        applyThemeMode(settings.themeMode)
        configureEdgeToEdge(window, this, settings.themeMode)
        val autoImport = intent.getBooleanExtra(EXTRA_IMPORT_CLIPBOARD, false)
        setContent {
            PickupTheme { ManualAddScreen(onFinish = { finish() }, autoImportClipboard = autoImport) }
        }
    }
}

private fun ParseResult.toFields(): Fields = Fields(
    code = code,
    station = station,
    cabinet = cabinet.orEmpty(),
    tail = trackingTail.orEmpty(),
    courier = courier.orEmpty(),
    deadlineMillis = deadlineMillis,
    pickupHintMillis = pickupHintMillis
)

data class Fields(
    val code: String = "",
    val station: String = "",
    val cabinet: String = "",
    val tail: String = "",
    val courier: String = "",
    /** 手动录入的截止时间毫秒；null 或空表示未设 */
    val deadlineMillis: Long? = null,
    /** 解析得到的软提示时间毫秒（门店营业/建议取件时间）；有硬截止时不生效 */
    val pickupHintMillis: Long? = null
) : java.io.Serializable

/**
 * 手动新增/剪贴板核对页状态：通过 SavedStateHandle 持久化，旋转、分屏与进程重建后不丢输入。
 */
class ManualAddViewModel(private val handle: SavedStateHandle) : ViewModel() {

    var reviewMode by mutableStateOf(handle.get<Boolean>(KEY_REVIEW) ?: false)
        private set
    var rawText by mutableStateOf(handle.get<String>(KEY_RAW) ?: "")
        private set
    var manualFields by mutableStateOf(handle.get<Fields>(KEY_MANUAL) ?: Fields())
        private set

    /** 多条取件码解析结果；列表长度 > 1 才开启 pager */
    val parsedFields: MutableList<Fields> = mutableStateListOf<Fields>().also { list ->
        handle.get<ArrayList<Fields>>(KEY_PARSED)?.let { list.addAll(it) }
    }

    fun updateManualFields(value: Fields) {
        manualFields = value
        handle[KEY_MANUAL] = value
    }

    fun updateParsedField(index: Int, value: Fields) {
        if (index !in parsedFields.indices) return
        parsedFields[index] = value
        handle[KEY_PARSED] = ArrayList(parsedFields)
    }

    fun applyParsedResults(text: String, results: List<ParseResult>) {
        parsedFields.clear()
        results.forEach { parsedFields.add(it.toFields()) }
        rawText = text
        reviewMode = true
        handle[KEY_RAW] = text
        handle[KEY_REVIEW] = true
        handle[KEY_PARSED] = ArrayList(parsedFields)
    }

    fun updateReviewMode(value: Boolean) {
        reviewMode = value
        handle[KEY_REVIEW] = value
    }

    private companion object {
        const val KEY_REVIEW = "manual_review_mode"
        const val KEY_RAW = "manual_raw_text"
        const val KEY_MANUAL = "manual_fields"
        const val KEY_PARSED = "manual_parsed_fields"
    }
}

/** 剪贴板导入最大处理长度：超过部分直接截断，防止超长文本拖慢解析（P1-2） */
private const val MAX_CLIPBOARD_LENGTH = 2000

@Composable
private fun ManualAddScreen(onFinish: () -> Unit, autoImportClipboard: Boolean = false) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val brandBlue = MaterialTheme.colorScheme.primary
    val ink = MaterialTheme.colorScheme.onSurface
    val inkTertiary = pickupColors().inkTertiary
    val lineGray = MaterialTheme.colorScheme.outline

    val vm: ManualAddViewModel = viewModel()
    val parsedFields = vm.parsedFields
    val reviewMode = vm.reviewMode
    val rawText = vm.rawText
    val manualFields = vm.manualFields

    val importFromClipboard: () -> Unit = {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val rawClipboard = clipboard.primaryClip
            ?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)
            ?.coerceToText(context)
            ?.toString()
            .orEmpty()
        // 限制输入长度：任意长度剪贴板文本可能放大正则回溯开销（P1-2）
        val text = rawClipboard.take(MAX_CLIPBOARD_LENGTH)
        if (text.isBlank()) {
            context.toast("剪贴板为空")
        } else {
            scope.launch {
                // 解析放到后台线程，避免长文本/复杂规则卡死主线程（P1-2）
                val results = withContext(Dispatchers.Default) {
                    val rules = runCatching { UserRuleStore(context).current() }
                        .getOrDefault(emptyList())
                    PickupParser.parseAll(NotificationText(text, ""), rules)
                }
                if (results.isEmpty()) {
                    // parseAll 为空时 parse 必然为空，直接提示手动填写
                    context.toast("未能识别，请手动填写")
                } else {
                    vm.applyParsedResults(text, results)
                }
            }
        }
    }

    // 从首页空状态进入时自动导入一次，配置重建不重复触发覆盖用户编辑
    var autoImportHandled by rememberSaveable { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(autoImportHandled) {
        if (autoImportClipboard && !autoImportHandled) {
            autoImportHandled = true
            importFromClipboard()
        }
    }

    val doSaveAll: suspend () -> Unit = saveAll@{
        if (parsedFields.isEmpty()) return@saveAll
        val valid = parsedFields.filter { it.code.isNotBlank() }
        val skipped = parsedFields.size - valid.size
        if (valid.isEmpty()) {
            context.toast("请填写取件码")
            return@saveAll
        }
        var inserted = 0
        var updated = 0
        var duplicate = 0
        var failed = 0
        var handled = 0
        val failedReasons = LinkedHashSet<String>()
        for (f in valid) {
            // 单条隔离：某条保存异常不影响后续条目（addManual 内部已捕获并返回 Failed(reason)）
            val result = PickupRepository.addManual(
                context.applicationContext,
                f.code,
                f.station,
                f.cabinet,
                f.tail,
                f.courier,
                deadline = f.deadlineMillis,
                pickupHintMillis = f.pickupHintMillis
            )
            when (result) {
                PickupRepository.AddResult.Inserted -> inserted++
                PickupRepository.AddResult.Updated -> updated++
                PickupRepository.AddResult.Duplicate -> duplicate++
                is PickupRepository.AddResult.AlreadyHandled -> handled++
                is PickupRepository.AddResult.Failed -> {
                    failed++
                    failedReasons.add(result.reason)
                }
            }
        }
        // 区分新增 / 更新 / 已处理 / 失败，成功与失败提示均包含成功条数、重复条数与具体错误类型
        val parts = buildList {
            if (inserted > 0) add("已保存 $inserted 条")
            if (updated > 0) add("已更新 $updated 条")
            if (duplicate > 0) add("$duplicate 条已存在")
            if (handled > 0) add("$handled 条已取/已归档，未改回待取")
            if (failed > 0) add("$failed 条保存失败（${failedReasons.joinToString("、")}）")
            if (skipped > 0) add("$skipped 条缺少取件码未保存")
        }
        if (failed == 0 && duplicate == 0 && skipped == 0 && handled == 0) {
            // 全部成功：区分"已保存"还是"已更新"
            if (updated > 0 && inserted == 0) {
                context.toast("已更新 $updated 条")
            } else if (inserted > 0 && updated == 0) {
                context.toast("已保存 $inserted 条")
            } else {
                context.toast(parts.joinToString("，"))
            }
            onFinish()
        } else {
            context.toast(parts.joinToString("，").ifEmpty { "保存失败" })
        }
    }

    val title = when {
        reviewMode -> "剪贴板导入"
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
                Text(hint, fontSize = 14.sp, color = MaterialTheme.colorScheme.onPrimary, fontWeight = FontWeight.Medium)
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
                        vm.updateParsedField(index, newFields)
                    }
                )
            } else {
                CardSurface {
                    Column(Modifier.padding(horizontal = 18.dp, vertical = 6.dp)) {
                        FormField("取件码", manualFields.code, { vm.updateManualFields(manualFields.copy(code = it)) }, placeholder = "如 883726 或 16-4-0831")
                        HorizontalDivider(color = lineGray)
                        FormField("驿站/代收点名称", manualFields.station, { vm.updateManualFields(manualFields.copy(station = it)) }, placeholder = "如 望京SOHO菜鸟驿站")
                        HorizontalDivider(color = lineGray)
                        FormField("柜号/货架号", manualFields.cabinet, { vm.updateManualFields(manualFields.copy(cabinet = it)) }, placeholder = "如 1区、A123号柜")
                        HorizontalDivider(color = lineGray)
                        FormField(
                            "运单尾号",
                            manualFields.tail,
                            { vm.updateManualFields(manualFields.copy(tail = it)) },
                            keyboardType = KeyboardType.Number,
                            placeholder = "如 0831",
                            imeAction = androidx.compose.ui.text.input.ImeAction.Done
                        )
                        HorizontalDivider(color = lineGray)
                        CourierField(manualFields.courier) { vm.updateManualFields(manualFields.copy(courier = it)) }
                        HorizontalDivider(color = lineGray)
                        DeadlineField(manualFields.deadlineMillis) {
                            vm.updateManualFields(manualFields.copy(deadlineMillis = it))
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
                    Box(
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clip(androidx.compose.foundation.shape.RoundedCornerShape(10.dp))
                            .clickable(onClickLabel = "从剪贴板粘贴") { importFromClipboard() }
                            .padding(horizontal = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            "从剪贴板粘贴",
                            fontSize = 12.sp,
                            color = brandBlue
                        )
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
        }

        Column(Modifier.padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 16.dp)) {
            if (reviewMode) {
                if (parsedFields.isNotEmpty() && parsedFields.none { it.code.isNotBlank() }) {
                    Text(
                        "请填写取件码",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(start = 4.dp, bottom = 8.dp)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlineButton("返回", modifier = Modifier.weight(1f), onClick = {
                        vm.updateReviewMode(false)
                    })
                    PrimaryButton(
                        "确认保存(${parsedFields.size})",
                        modifier = Modifier.weight(1f),
                        enabled = parsedFields.any { it.code.isNotBlank() },
                        onClick = {
                            scope.launch { doSaveAll() }
                        }
                    )
                }
            } else {
                if (manualFields.code.isBlank()) {
                    Text(
                        "请填写取件码",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(start = 4.dp, bottom = 8.dp)
                    )
                }
                PrimaryButton(
                    "保存",
                    enabled = manualFields.code.isNotBlank(),
                    onClick = {
                        scope.launch {
                            val result = PickupRepository.addManual(
                                context.applicationContext,
                                manualFields.code,
                                manualFields.station,
                                manualFields.cabinet,
                                manualFields.tail,
                                manualFields.courier,
                                deadline = manualFields.deadlineMillis,
                                pickupHintMillis = manualFields.pickupHintMillis
                            )
                            when (result) {
                                PickupRepository.AddResult.Inserted -> {
                                    context.toast("已保存")
                                    onFinish()
                                }
                                PickupRepository.AddResult.Updated -> {
                                    context.toast("已更新已有取件码")
                                    onFinish()
                                }
                                PickupRepository.AddResult.Duplicate ->
                                    context.toast("保存失败：已存在相同取件码，当天内不重复保存")
                                is PickupRepository.AddResult.AlreadyHandled -> {
                                    val label = if (result.status == PickupItem.STATUS_TAKEN) "已取" else "已归档"
                                    context.toast("该取件码已标记为$label，已补充信息，不会改回待取")
                                    onFinish()
                                }
                                is PickupRepository.AddResult.Failed ->
                                    context.toast("保存失败：${result.reason}")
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
            FormField(
                "运单尾号",
                fields.tail,
                { onFieldsChange(fields.copy(tail = it)) },
                keyboardType = KeyboardType.Number,
                placeholder = "如 0831",
                imeAction = androidx.compose.ui.text.input.ImeAction.Done
            )
            HorizontalDivider(color = lineGray)
            CourierField(fields.courier) { onFieldsChange(fields.copy(courier = it)) }
            HorizontalDivider(color = lineGray)
            DeadlineField(fields.deadlineMillis) {
                onFieldsChange(fields.copy(deadlineMillis = it))
            }
        }
    }
}

/** 导入页展示剪贴板得到的原始文本，便于核对解析来源 */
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
            com.example.pickup.parse.RuleSet.COURIERS.forEach { courier ->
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

private val DEADLINE_DISPLAY_FORMAT: java.time.format.DateTimeFormatter =
    java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

/**
 * 取件截止时间选择：点击先选日期再选时间，避免手动输入格式出错。
 * 值为毫秒时间戳；null 表示未设置截止时间。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DeadlineField(value: Long?, onValueChange: (Long?) -> Unit) {
    val zone = java.time.ZoneId.systemDefault()
    val ink = MaterialTheme.colorScheme.onSurface
    val inkTertiary = pickupColors().inkTertiary

    var showDatePicker by remember { mutableStateOf(false) }
    var showTimePicker by remember { mutableStateOf(false) }
    var pickedDateMillis by remember { mutableStateOf<Long?>(null) }

    val display = value?.let {
        java.time.Instant.ofEpochMilli(it).atZone(zone).format(DEADLINE_DISPLAY_FORMAT)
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
            // 触摸目标 ≥ 48dp（P1-7）
            Box(
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .widthIn(min = 48.dp)
                    .clickable { onValueChange(null) },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "清除",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.error
                )
            }
            Spacer(Modifier.width(4.dp))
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
