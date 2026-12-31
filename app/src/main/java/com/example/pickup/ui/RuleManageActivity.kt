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
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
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

/** 规则编辑弹窗草稿：存入 SavedStateHandle，旋转/进程重建后不丢失输入 */
data class RuleEditorDraft(
    val editingRuleId: String? = null,
    val name: String = "",
    val pattern: String = "",
    val codeGroup: String = "1",
    val stationGroup: String = "",
    val deadlineRegex: String = "",
    val deadlineGroup: String = "",
    val error: String? = null
) : java.io.Serializable

/** 规则管理页状态：持有当前打开的新增/编辑草稿（SavedStateHandle 持久化） */
class RuleManageViewModel(private val handle: SavedStateHandle) : ViewModel() {

    var draft by mutableStateOf(handle.get<RuleEditorDraft>(KEY_DRAFT))
        private set

    fun openAdd() {
        updateDraft(RuleEditorDraft())
    }

    fun openEdit(rule: UserRule) {
        updateDraft(
            RuleEditorDraft(
                editingRuleId = rule.id,
                name = rule.name,
                pattern = rule.pattern,
                codeGroup = rule.codeGroup.toString(),
                stationGroup = rule.stationGroup?.toString().orEmpty(),
                deadlineRegex = rule.deadlineRegex.orEmpty(),
                deadlineGroup = rule.deadlineGroup?.toString().orEmpty()
            )
        )
    }

    fun updateDraft(value: RuleEditorDraft) {
        draft = value
        handle[KEY_DRAFT] = value
    }

    fun closeEditor() {
        draft = null
        handle.remove<RuleEditorDraft>(KEY_DRAFT)
    }

    private companion object {
        const val KEY_DRAFT = "rule_editor_draft"
    }
}

@Composable
private fun RuleManageScreen(onBack: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { UserRuleStore(context) }
    val rules by store.rules.collectAsStateWithLifecycle(initialValue = emptyList())
    val vm: RuleManageViewModel = viewModel()
    val draft = vm.draft
    var deleting by remember { mutableStateOf<UserRule?>(null) }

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
            IconButton(onClick = { vm.openAdd() }) {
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
                            // 图标保持 21dp 视觉大小，点击容器扩大到 48dp（P1-7）
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .clickable { vm.openEdit(rule) },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    Icons.Filled.Edit,
                                    contentDescription = "编辑",
                                    tint = brandBlue,
                                    modifier = Modifier.size(21.dp)
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .clickable { deleting = rule },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    Icons.Filled.Delete,
                                    contentDescription = "删除",
                                    tint = brandBlue,
                                    modifier = Modifier.size(21.dp)
                                )
                            }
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

    draft?.let { currentDraft ->
        RuleEditorDialog(
            draft = currentDraft,
            onDraftChange = { vm.updateDraft(it) },
            onDismiss = { vm.closeEditor() },
            onSave = { rule ->
                val editingId = currentDraft.editingRuleId
                vm.closeEditor()
                // 以 DataStore 最新列表为准，避免组合期捕获的旧 rules 覆盖并发修改
                scope.launch {
                    if (editingId == null) {
                        store.save(store.current() + rule)
                    } else {
                        store.save(store.current().map { if (it.id == editingId) rule else it })
                    }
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
                DangerButton("删除", modifier = Modifier.weight(1f), onClick = {
                    deleting = null
                    scope.launch { store.save(store.current().filterNot { it.id == rule.id }) }
                })
            }
        }
    }
}

@Composable
private fun RuleEditorDialog(
    draft: RuleEditorDraft,
    onDraftChange: (RuleEditorDraft) -> Unit,
    onDismiss: () -> Unit,
    onSave: (UserRule) -> Unit
) {
    val name = draft.name
    val pattern = draft.pattern
    val codeGroup = draft.codeGroup
    val stationGroup = draft.stationGroup
    val deadlineRegex = draft.deadlineRegex
    val deadlineGroup = draft.deadlineGroup
    val error = draft.error

    UiDialog(onDismiss = onDismiss) {
        Text(if (draft.editingRuleId == null) "新增规则" else "编辑规则", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
        Spacer(Modifier.height(8.dp))
        FormField("规则名称", name, { onDraftChange(draft.copy(name = it, error = null)) }, placeholder = "如 菜鸟自定义格式")
        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
        FormField("匹配正则", pattern, { onDraftChange(draft.copy(pattern = it, error = null)) }, placeholder = "包含取件码捕获组，如 取件码\\s*(\\d{4,8})")
        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
        FormField("取件码捕获组", codeGroup, { onDraftChange(draft.copy(codeGroup = it, error = null)) }, keyboardType = KeyboardType.Number)
        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
        FormField("驿站捕获组（可留空）", stationGroup, { onDraftChange(draft.copy(stationGroup = it, error = null)) }, keyboardType = KeyboardType.Number)
        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
        FormField(
            "截止时间正则（可留空）", deadlineRegex, { onDraftChange(draft.copy(deadlineRegex = it, error = null)) },
            placeholder = "如 (\\d{1,2}小时内) 或 (明晚8点前)"
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
        FormField(
            "截止时间捕获组（可留空）", deadlineGroup, { onDraftChange(draft.copy(deadlineGroup = it, error = null)) },
            placeholder = "主 pattern 中的组号；或留空由上方正则单独捕获",
            keyboardType = KeyboardType.Number,
            imeAction = androidx.compose.ui.text.input.ImeAction.Done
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
                    fun fail(message: String) = onDraftChange(draft.copy(error = message))
                    when {
                        name.isBlank() -> fail("请填写规则名称")
                        trimmedPattern.isBlank() -> fail("请填写匹配正则")
                        groupCount == null -> fail("正则表达式不合法")
                        UserRuleCompiler.isPotentiallyDangerous(trimmedPattern) ->
                            fail("正则过于复杂或包含嵌套量词（如 (a+)+），可能导致卡顿，请简化")
                        dRegex != null && runCatching { Regex(dRegex) }.isFailure -> fail("截止时间正则不合法")
                        dRegex != null && UserRuleCompiler.isPotentiallyDangerous(dRegex) ->
                            fail("截止时间正则过于复杂或包含嵌套量词，请简化")
                        cg == null || cg < 1 -> fail("取件码捕获组需为大于 0 的数字")
                        cg > groupCount -> fail("取件码捕获组超出正则分组数（共 $groupCount 组）")
                        stationGroup.isNotBlank() && sg == null -> fail("驿站捕获组需为数字")
                        sg != null && sg !in 1..groupCount -> fail("驿站捕获组超出正则分组数（共 $groupCount 组）")
                        deadlineGroup.isNotBlank() && drg == null -> fail("截止时间捕获组需为数字")
                        drg != null && drg !in 1..groupCount -> fail("截止时间捕获组超出正则分组数（共 $groupCount 组）")
                        else -> onSave(
                            UserRule(
                                id = draft.editingRuleId ?: "U-${System.currentTimeMillis()}",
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
