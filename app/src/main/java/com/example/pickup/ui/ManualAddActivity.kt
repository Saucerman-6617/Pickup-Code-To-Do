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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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

    var fields by remember { mutableStateOf(Fields()) }
    var reviewMode by remember { mutableStateOf(false) }
    var parsed by remember { mutableStateOf<ParseResult?>(null) }

    LaunchedEffect(sharedText) {
        if (sharedText.isBlank()) return@LaunchedEffect
        val text = NotificationText(sharedText, "")
        val rules = runCatching { UserRuleStore(context).current() }.getOrDefault(emptyList())
        val result = PickupParser.parse(text, rules)
        parsed = result
        if (result != null) {
            fields = result.toFields()
            reviewMode = true
        } else {
            context.toast("未能识别取件信息，请手动填写")
        }
    }

    val doSave: () -> Unit = {
        if (fields.code.isBlank() || fields.station.isBlank()) {
            context.toast("请填写取件码与驿站名称")
        } else {
            scope.launch {
                val ok = PickupRepository.addManual(
                    context.applicationContext,
                    fields.code,
                    fields.station,
                    fields.cabinet,
                    fields.tail,
                    fields.courier,
                    deadline = fields.deadlineMillis
                )
                if (ok) {
                    context.toast("已保存")
                    onFinish()
                } else {
                    context.toast("已存在相同取件码")
                }
            }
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
    ) {
        PickupTopBar(title = title, onBack = onFinish)
        if (reviewMode) {
            Column(Modifier.fillMaxWidth().background(brandBlue).padding(horizontal = 24.dp, vertical = 24.dp)) {
                Text("已识别到取件信息，请核对", fontSize = 15.sp, color = Color.White, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(4.dp))
                Text("结果可能有误，请确认字段", fontSize = 13.sp, color = Color(0xFFFFC48B))
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
        ) {
            Spacer(Modifier.height(if (reviewMode) 16.dp else 8.dp))
            if (reviewMode) {
                CardSurface {
                    Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp)) {
                        Text("取件码", fontSize = 13.sp, color = inkTertiary)
                        Spacer(Modifier.height(4.dp))
                        Text(fields.code, fontSize = 26.sp, fontWeight = FontWeight.Bold, color = brandBlue)
                        Spacer(Modifier.height(10.dp))
                        HorizontalDivider(color = lineGray)
                        Spacer(Modifier.height(10.dp))
                        Row {
                            Text("驿站", fontSize = 13.sp, color = inkTertiary, modifier = Modifier.width(56.dp))
                            Text(fields.station, fontSize = 15.sp, color = ink)
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                CardSurface {
                    Column(Modifier.padding(horizontal = 18.dp, vertical = 6.dp)) {
                        FormField("尾号", fields.tail, { fields = fields.copy(tail = it) }, keyboardType = KeyboardType.Number)
                        HorizontalDivider(color = lineGray)
                        CourierField(fields.courier) { fields = fields.copy(courier = it) }
                        if (fields.cabinet.isNotBlank()) {
                            HorizontalDivider(color = lineGray)
                            FormField("柜号/货架号", fields.cabinet, { fields = fields.copy(cabinet = it) })
                        }
                        HorizontalDivider(color = lineGray)
                        FormField(
                            "取件截止时间",
                            fields.deadlineMillis?.let {
                                java.time.Instant.ofEpochMilli(it)
                                    .atZone(java.time.ZoneId.systemDefault())
                                    .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
                            }.orEmpty(),
                            { txt -> fields = fields.copy(deadlineMillis = parseDeadline(txt)) },
                            placeholder = "可修改或删除，格式 yyyy-MM-dd HH:mm"
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                Text(
                    "识别结果仅保存在本机，可返回修改后再保存",
                    fontSize = 12.sp,
                    color = inkTertiary,
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                CardSurface {
                    Column(Modifier.padding(horizontal = 18.dp, vertical = 6.dp)) {
                        FormField("取件码", fields.code, { fields = fields.copy(code = it) }, placeholder = "如 883726 或 16-4-0831")
                        HorizontalDivider(color = lineGray)
                        FormField("驿站/代收点名称", fields.station, { fields = fields.copy(station = it) }, placeholder = "如 望京SOHO菜鸟驿站")
                        HorizontalDivider(color = lineGray)
                        FormField("柜号/货架号", fields.cabinet, { fields = fields.copy(cabinet = it) }, placeholder = "如 1区、A123号柜")
                        HorizontalDivider(color = lineGray)
                        FormField("运单尾号", fields.tail, { fields = fields.copy(tail = it) }, keyboardType = KeyboardType.Number, placeholder = "如 0831")
                        HorizontalDivider(color = lineGray)
                        CourierField(fields.courier) { fields = fields.copy(courier = it) }
                        HorizontalDivider(color = lineGray)
                        FormField(
                            "取件截止时间",
                            fields.deadlineMillis?.let {
                                java.time.Instant.ofEpochMilli(it)
                                    .atZone(java.time.ZoneId.systemDefault())
                                    .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
                            }.orEmpty(),
                            { txt -> fields = fields.copy(deadlineMillis = parseDeadline(txt)) },
                            placeholder = "选填，如 2026-12-02 18:00，留空不设截止"
                        )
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
                                        val result = PickupParser.parse(NotificationText(text, ""), rules)
                                        if (result != null) {
                                            fields = result.toFields()
                                            context.toast("已从剪贴板填入")
                                        } else {
                                            context.toast("未能识别，请手动填写")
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
                    OutlineButton("返回修改", modifier = Modifier.weight(1f), onClick = {
                        reviewMode = false
                    })
                    PrimaryButton("确认保存", modifier = Modifier.weight(1f), onClick = {
                        if (fields.code.isBlank() || fields.station.isBlank()) {
                            context.toast("请填写取件码与驿站名称")
                        } else {
                            scope.launch {
                                val ok = PickupRepository.addManual(
                                    context.applicationContext,
                                    fields.code,
                                    fields.station,
                                    fields.cabinet,
                                    fields.tail,
                                    fields.courier,
                                    deadline = fields.deadlineMillis
                                )
                                if (ok) {
                                    context.toast("已保存")
                                    onFinish()
                                } else {
                                    context.toast("已存在相同取件码")
                                }
                            }
                        }
                    })
                }
            } else {
                PrimaryButton(
                    "保存",
                    enabled = fields.code.isNotBlank() && fields.station.isNotBlank(),
                    onClick = doSave
                )
            }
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

/** 解析截止时间文本为毫秒。接受 yyyy-MM-dd HH:mm / yyyy/MM/dd HH:mm / yyyy-MM-dd / 空；非法或空返回 null */
private fun parseDeadline(txt: String): Long? {
    val s = txt.trim()
    if (s.isBlank()) return null
    val z = java.time.ZoneId.systemDefault()
    val normalized = s.replace('/', '-')
    return try {
        java.time.LocalDateTime.parse(
            normalized,
            java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
        ).atZone(z).toInstant().toEpochMilli()
    } catch (_: Exception) {
        try {
            java.time.LocalDate.parse(
                normalized,
                java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd")
            ).atTime(java.time.LocalTime.of(23, 59)).atZone(z).toInstant().toEpochMilli()
        } catch (_: Exception) { null }
    }
}
