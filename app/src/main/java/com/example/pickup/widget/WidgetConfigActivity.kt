package com.example.pickup.widget

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.pickup.data.AppSettings
import com.example.pickup.data.WidgetConfig
import com.example.pickup.data.WidgetThemeStyle
import com.example.pickup.ui.CardSurface
import com.example.pickup.ui.ChoiceDialog
import com.example.pickup.ui.OutlineButton
import com.example.pickup.ui.PickupTopBar
import com.example.pickup.ui.PrimaryButton
import com.example.pickup.ui.RowDivider
import com.example.pickup.ui.SwitchRow
import com.example.pickup.ui.ValueRow
import com.example.pickup.ui.widgetThemeStyleLabel
import com.example.pickup.ui.theme.PickupTheme
import com.example.pickup.ui.theme.applyThemeMode
import com.example.pickup.ui.theme.configureEdgeToEdge

class WidgetConfigActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val settings = AppSettings.get(this)
        applyThemeMode(settings.themeMode)
        configureEdgeToEdge(window, this, settings.themeMode)
        val appWidgetId = intent?.getIntExtra(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID
        ) ?: AppWidgetManager.INVALID_APPWIDGET_ID
        // 仅接受系统配置小组件的标准 action，拒绝外部应用显式拉起
        if (intent?.action != AppWidgetManager.ACTION_APPWIDGET_CONFIGURE ||
            appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID
        ) {
            setResult(RESULT_CANCELED)
            finish()
            return
        }
        setContent {
            PickupTheme {
                WidgetConfigScreen(
                    initialShowTaken = WidgetConfig.showTaken(this),
                    initialShowUncertain = WidgetConfig.showUncertain(this),
                    initialThemeStyle = WidgetConfig.themeStyle(this),
                    onCancel = {
                        setResult(RESULT_CANCELED)
                        finish()
                    },
                    onDone = { showTaken, showUncertain, themeStyle ->
                        WidgetConfig.save(this, showTaken, showUncertain, themeStyle)
                        WidgetRefresher.refresh(this)
                        setResult(
                            RESULT_OK,
                            Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                        )
                        finish()
                    }
                )
            }
        }
    }
}

@Composable
private fun WidgetConfigScreen(
    initialShowTaken: Boolean,
    initialShowUncertain: Boolean,
    initialThemeStyle: Int,
    onCancel: () -> Unit,
    onDone: (Boolean, Boolean, Int) -> Unit
) {
    var showTaken by remember { mutableStateOf(initialShowTaken) }
    var showUncertain by remember { mutableStateOf(initialShowUncertain) }
    var themeStyle by remember { mutableIntStateOf(initialThemeStyle) }
    var showThemeDialog by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
    ) {
        PickupTopBar(title = "小组件设置", onBack = onCancel)

        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 16.dp)
        ) {
            Spacer(Modifier.height(8.dp))
            CardSurface {
                ValueRow(
                    title = "小组件主题样式",
                    value = widgetThemeStyleLabel(themeStyle),
                    onClick = { showThemeDialog = true }
                )
                RowDivider()
                SwitchRow(
                    title = "显示疑似待确认",
                    checked = showUncertain,
                    onCheckedChange = { showUncertain = it }
                )
                RowDivider()
                SwitchRow(
                    title = "显示已取包裹",
                    checked = showTaken,
                    onCheckedChange = { showTaken = it }
                )
            }
        }

        Column(
            modifier = Modifier
                .padding(horizontal = 16.dp)
                .navigationBarsPadding()
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            OutlineButton("取消", onClick = onCancel)
            PrimaryButton("完成", onClick = { onDone(showTaken, showUncertain, themeStyle) })
        }
    }

    if (showThemeDialog) {
        ChoiceDialog(
            title = "小组件主题样式",
            options = listOf(
                WidgetThemeStyle.FOLLOW_SYSTEM to "跟随系统",
                WidgetThemeStyle.LIGHT to "浅色",
                WidgetThemeStyle.DARK to "深色"
            ),
            selected = themeStyle,
            onDismiss = { showThemeDialog = false },
            onSelect = {
                themeStyle = it
                showThemeDialog = false
            }
        )
    }
}
