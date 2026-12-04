package npc.bug.launcher.ui.components

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.pico.spatial.ui.foundation.layout.zOffset
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 通知中心小面板（非全屏遮罩）。
 *
 * - 固定宽度 300dp，最大高度 420dp
 * - 顶部标题 + 右上角关闭 ×
 * - 暂未接入 NotificationListenerService（系统级权限），先显示空态
 * - Z 轴抬高 24dp 呈现空间浮起
 */
@Composable
fun NotificationCenterPanel(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .width(300.dp)
            .heightIn(min = 200.dp, max = 420.dp)
            .zOffset { 24.dp.toPx() }
            .clip(RoundedCornerShape(18.dp))
            .background(color = Color.White.copy(alpha = 0.2f))
            .border(1.dp, Color.White, RoundedCornerShape(18.dp))
            .padding(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "通知中心",
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold
            )
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = "Close",
                tint = Color.White.copy(alpha = 0.75f),
                modifier = Modifier
                    .size(22.dp)
                    .clickable(onClick = onDismiss)
            )
        }
        Spacer(Modifier.height(12.dp))

        // 未接入 NotificationListenerService 前的空态（占位）
        Column(
            Modifier
                .fillMaxWidth()
                .padding(vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = Icons.Default.Notifications,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.4f),
                modifier = Modifier.size(44.dp)
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = "暂无通知",
                color = Color.White.copy(alpha = 0.5f),
                fontSize = 13.sp
            )
        }
    }
}

// 占位（保留以备后续接入真实通知）
@Suppress("unused")
@Composable
private fun NotificationRow(
    title: String,
    body: String,
    onClick: () -> Unit
) {
    var hovered by remember { mutableStateOf(false) }
    val hoverZ by animateDpAsState(if (hovered) 6.dp else 0.dp, label = "notifZ")
    val bgAlpha by animateFloatAsState(if (hovered) 0.2f else 0.08f, label = "notifBg")
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .zOffset { hoverZ.toPx() }
            .clip(RoundedCornerShape(12.dp))
            .background(Color.Black.copy(alpha = bgAlpha))
            .clickable(onClick = onClick)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val evt = awaitPointerEvent()
                        when (evt.type) {
                            PointerEventType.Enter -> hovered = true
                            PointerEventType.Exit -> hovered = false
                            else -> {}
                        }
                    }
                }
            }
            .padding(12.dp)
    ) {
        Column {
            Text(text = title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(2.dp))
            Text(text = body, color = Color.White.copy(alpha = 0.7f), fontSize = 12.sp, maxLines = 2)
        }
    }
}
