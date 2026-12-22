package com.example.pickup.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.pickup.data.ParcelIcon
import com.example.pickup.ui.theme.isPickupDark

@Composable
fun ParcelIcon.tint(): Color = Color(if (isPickupDark()) colorDark else colorLight)

@Composable
fun ParcelIconDialog(
    selected: ParcelIcon,
    saving: Boolean,
    onDismiss: () -> Unit,
    onPick: (ParcelIcon) -> Unit
) {
    val ink = MaterialTheme.colorScheme.onSurface
    UiDialog(onDismiss = onDismiss) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "包裹类型",
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                color = ink,
                modifier = Modifier.weight(1f)
            )
            Surface(
                onClick = onDismiss,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.size(32.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = "关闭",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        // 固定 12 项：用 Column + Row 手写 4×3，不要用 LazyVerticalGrid（外层 UiDialog 已有 verticalScroll）
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ParcelIcon.entries.toList().chunked(4).forEach { rowIcons ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    rowIcons.forEach { icon ->
                        IconCell(
                            icon = icon,
                            selected = icon == selected,
                            enabled = !saving,
                            modifier = Modifier.weight(1f),
                            onClick = { if (!saving) onPick(icon) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun IconCell(
    icon: ParcelIcon,
    selected: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val brandBlue = MaterialTheme.colorScheme.primary
    Box(modifier) {
        Surface(
            onClick = onClick,
            enabled = enabled,
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = if (selected) BorderStroke(1.5.dp, brandBlue) else null,
            modifier = Modifier
                .fillMaxWidth()
                .height(72.dp)
                .semantics { this.selected = selected }
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Icon(
                    painter = painterResource(icon.iconRes),
                    contentDescription = null,
                    tint = icon.tint(),
                    modifier = Modifier.size(26.dp)
                )
                Spacer(Modifier.height(5.dp))
                Text(
                    text = icon.label,
                    fontSize = 12.sp,
                    fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                    color = if (selected) brandBlue else MaterialTheme.colorScheme.onSurface
                )
            }
        }
        if (selected) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(5.dp)
                    .size(16.dp)
                    .clip(CircleShape)
                    .background(brandBlue),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Filled.Check,
                    contentDescription = "已选中",
                    tint = Color.White,
                    modifier = Modifier.size(11.dp)
                )
            }
        }
    }
}
