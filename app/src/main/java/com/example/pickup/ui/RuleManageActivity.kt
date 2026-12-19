package com.example.pickup.ui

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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.pickup.data.AppSettings
import com.example.pickup.parse.RuleSet
import com.example.pickup.parse.UserRule
import com.example.pickup.parse.UserRuleCompiler
import com.example.pickup.parse.UserRuleStore
import com.example.pickup.ui.theme.pickupColors
import com.example.pickup.ui.theme.PickupTheme
import com.example.pickup.ui.theme.applyThemeMode
import com.example.pickup.ui.theme.configureEdgeToEdge
import kotlinx.coroutines.launch

class RuleManageActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val settings = AppSettings.get(this)
        applyThemeMode(settings.themeMode)
        configureEdgeToEdge(window, this, settings.themeMode)
        setContent { PickupTheme { RuleManageScreen(onBack = { finish() }) } }
    }
}

@Composable
private fun RuleManageScreen(onBack: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { UserRuleStore(context) }
    val rules by store.rules.collectAsStateWithLifecycle(initialValue = emptyList())
    var editing by remember { mutableStateOf<UserRule?>(null) }
    var deleting by remember { mutableStateOf<UserRule?>(null) }
    var showAdd by remember { mutableStateOf(false) }

    val ink = MaterialTheme.colorScheme.onSurface
    val inkSecondary = MaterialTheme.colorScheme.onSurfaceVariant
    val inkTertiary = pickupColors().inkTertiary
    val brandBlue = MaterialTheme.colorScheme.primary
    val lineGray = MaterialTheme.colorScheme.outline

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
    ) {
        PickupTopBar(title = "解析规则管理", onBack = onBack) {
            IconButton(onClick = { showAdd = true }) {
                Icon(Icons.Filled.Add, contentDescription = "新增规则", tint = brandBlue, modifier = Modifier.size(24.dp))
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
        ) {
            SectionLabel("我的规则", Modifier.padding(start = 22.dp, top = 4.dp))
            CardSurface(Modifier.padding(horizontal = 16.dp)) {
                if (rules.isEmpty()) {
                    Text(
                        "还没有自定义规则，点击右上角 + 添加",
                        fontSize = 13.sp,
                        color = inkTertiary,
                        modifier = Modifier.padding(18.dp)
                    )
                } else {
                    rules.forEachIndexed { index, rule ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 18.dp, vertical = 15.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(rule.name, fontSize = 16.sp, color = ink, modifier = Modifier.weight(1f))
                            Icon(
                                Icons.Filled.Edit,
                                contentDescription = "编辑",
                                tint = brandBlue,
                                modifier = Modifier
                                    .size(21.dp)
                                    .clickable { editing = rule }
                            )
                            Spacer(Modifier.width(18.dp))
                            Icon(
                                Icons.Filled.Delete,
                                contentDescription = "删除",
                                tint = brandBlue,
                                modifier = Modifier
                                    .size(21.dp)
                                    .clickable { deleting = rule }
                            )
                        }
                        if (index != rules.lastIndex) HorizontalDivider(color = lineGray)
                    }
                }
            }

            SectionLabel("内置规则", Modifier.padding(start = 22.dp, top = 18.dp))
            CardSurface(Modifier.padding(horizontal = 16.dp)) {
                val builtin = remember { RuleSet.builtinRules() }
        builtin.forEachIndexed { index, (id, title) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 15.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("$id $title", fontSize = 16.sp, color = ink, modifier = Modifier.weight(1f))
                        Icon(
                            Icons.Filled.Lock,
                            contentDescription = "内置规则不可编辑",
                            tint = brandBlue,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    if (index != builtin.lastIndex) HorizontalDivider(color = lineGray)
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (showAdd) {
        RuleEditorDialog(
            rule = null,
            onDismiss = { showAdd = false },
            onSave = { rule ->
                showAdd = false
                // 以 DataStore 最新列表为准，避免组合期捕获的旧 rules 覆盖并发修改
                scope.launch { store.save(store.current() + rule) }
            }
        )
    }

    editing?.let { rule ->
        RuleEditorDialog(
            rule = rule,
            onDismiss = { editing = null },
            onSave = { updated ->
                editing = null
                scope.launch {
                    store.save(store.current().map { if (it.id == rule.id) updated else it })
                }
            }
        )
    }

    deleting?.let { rule ->
        UiDialog(onDismiss = { deleting = null }) {
            Text("删除规则", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.height(10.dp))
            Text(
                "确定删除自定义规则「${rule.name}」吗？删除后不可恢复。",
                fontSize = 14.sp,
                color = inkTertiary,
                lineHeight = 21.sp
            )
            Spacer(Modifier.height(18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlineButton("取消", modifier = Modifier.weight(1f), onClick = { deleting = null })
                PrimaryButton("删除", modifier = Modifier.weight(1f), onClick = {
                    deleting = null
                    scope.launch { store.save(store.current().filterNot { it.id == rule.id }) }
                })
            }
        }
    }
}

@Composable
private fun RuleEditorDialog(
    rule: UserRule?,
    onDismiss: () -> Unit,
    onSave: (UserRule) -> Unit
) {
    var name by remember { mutableStateOf(rule?.name.orEmpty()) }
    var pattern by remember { mutableStateOf(rule?.pattern.orEmpty()) }
    var codeGroup by remember { mutableStateOf(rule?.codeGroup?.toString() ?: "1") }
    var stationGroup by remember { mutableStateOf(rule?.stationGroup?.toString().orEmpty()) }
    var deadlineRegex by remember { mutableStateOf(rule?.deadlineRegex.orEmpty()) }
    var deadlineGroup by remember { mutableStateOf(rule?.deadlineGroup?.toString().orEmpty()) }
    var error by remember { mutableStateOf<String?>(null) }

    UiDialog(onDismiss = onDismiss) {
        Text(if (rule == null) "新增规则" else "编辑规则", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
        Spacer(Modifier.height(8.dp))
        FormField("规则名称", name, { name = it }, placeholder = "如 菜鸟自定义格式")
        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
        FormField("匹配正则", pattern, { pattern = it }, placeholder = "包含取件码捕获组，如 取件码\\s*(\\d{4,8})")
        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
        FormField("取件码捕获组", codeGroup, { codeGroup = it }, keyboardType = KeyboardType.Number)
        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
        FormField("驿站捕获组（可留空）", stationGroup, { stationGroup = it }, keyboardType = KeyboardType.Number)
        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
        FormField(
            "截止时间正则（可留空）", deadlineRegex, { deadlineRegex = it },
            placeholder = "如 (\\d{1,2}小时内) 或 (明晚8点前)"
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
        FormField(
            "截止时间捕获组（可留空）", deadlineGroup, { deadlineGroup = it },
            placeholder = "主 pattern 中的组号；或留空由上方正则单独捕获",
            keyboardType = KeyboardType.Number
        )
        Spacer(Modifier.height(8.dp))
        if (error != null) {
            Text(error.orEmpty(), fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
        }
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlineButton("取消", modifier = Modifier.weight(1f), onClick = onDismiss)
            PrimaryButton(
                "保存",
                modifier = Modifier.weight(1f),
                onClick = {
                    val cg = codeGroup.toIntOrNull()
                    val sg = stationGroup.trim().ifBlank { null }?.toIntOrNull()
                    val drg = deadlineGroup.trim().ifBlank { null }?.toIntOrNull()
                    val dRegex = deadlineRegex.trim().ifBlank { null }
                    val trimmedPattern = pattern.trim()
                    val groupCount = UserRuleCompiler.groupCountOf(trimmedPattern)
                    when {
                        name.isBlank() -> error = "请填写规则名称"
                        trimmedPattern.isBlank() -> error = "请填写匹配正则"
                        groupCount == null -> error = "正则表达式不合法"
                        UserRuleCompiler.isPotentiallyDangerous(trimmedPattern) ->
                            error = "正则过于复杂或包含嵌套量词（如 (a+)+），可能导致卡顿，请简化"
                        dRegex != null && runCatching { Regex(dRegex) }.isFailure -> error = "截止时间正则不合法"
                        dRegex != null && UserRuleCompiler.isPotentiallyDangerous(dRegex) ->
                            error = "截止时间正则过于复杂或包含嵌套量词，请简化"
                        cg == null || cg < 1 -> error = "取件码捕获组需为大于 0 的数字"
                        cg > groupCount -> error = "取件码捕获组超出正则分组数（共 $groupCount 组）"
                        stationGroup.isNotBlank() && sg == null -> error = "驿站捕获组需为数字"
                        sg != null && sg !in 1..groupCount -> error = "驿站捕获组超出正则分组数（共 $groupCount 组）"
                        deadlineGroup.isNotBlank() && drg == null -> error = "截止时间捕获组需为数字"
                        drg != null && drg !in 1..groupCount -> error = "截止时间捕获组超出正则分组数（共 $groupCount 组）"
                        else -> onSave(
                            UserRule(
                                id = rule?.id ?: "U-${System.currentTimeMillis()}",
                                name = name.trim(),
                                pattern = trimmedPattern,
                                codeGroup = cg,
                                stationGroup = sg,
                                deadlineRegex = dRegex,
                                deadlineGroup = drg
                            )
                        )
                    }
                }
            )
        }
    }
}
