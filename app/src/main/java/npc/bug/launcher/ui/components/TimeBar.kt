package npc.bug.launcher.ui.components

import android.annotation.SuppressLint
import android.content.Context
import android.os.BatteryManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.SignalWifi4Bar
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.pico.spatial.ui.foundation.layout.zOffset
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import npc.bug.launcher.ui.viewmodel.EmbeddedWindowState

/**
 * 统一胶囊的顶部时间栏（2D 空间启动台 UX 截图对齐）。
 *
 * 结构（一条半透明圆角长胶囊）：
 *   [任务中心按钮] [日期 + 时间 + WiFi 图标 + 电量 100%]
 *
 * 点击任务中心按钮时，下拉小面板会挂在按钮 Column 的正下方（由按钮 Column 内 if(showPanel){...} 承载，
 * Row 整体 Alignment=Top，下拉面板不会把胶囊本体顶高，而是向胶囊外延伸 — 正好是 2D 空间弹窗效果。
 */
@Composable
fun TimeBar(
    timeString: String,
    dateString: String,
    onTaskCenterClick: () -> Unit,
    showTaskPanel: Boolean = false,
    onDismissTaskPanel: () -> Unit = {},
    embeddedWindows: List<EmbeddedWindowState> = emptyList(),
    onEmbeddedWindowClick: (String) -> Unit = {},
    onEmbeddedWindowClose: (String) -> Unit = {},
    /** 本地结束系统任务，透传给任务中心面板（不走 Shizuku） */
    onSystemTaskClose: (String) -> Unit = {},
    /** 查询手动关闭时间戳，透传给任务中心面板 */
    dismissedAt: (String) -> Long? = { null },
    /** 应用重新启动后解除关闭抑制，透传 */
    onForgetDismissed: (String) -> Unit = {},
    /** 空间模式下隐藏顶部胶囊，只保留任务中心面板 */
    showBar: Boolean = true,
    modifier: Modifier = Modifier
) {
    val ctx = LocalContext.current

    // 电量百分比 & WiFi 连接状态（随时间被动刷新，10s 一次）
    var battery by remember { mutableStateOf(100) }
    var isCharging by remember { mutableStateOf(false) }
    var hasWifi by remember { mutableStateOf(true) }

    LaunchedEffect(Unit) {
        while (true) {
            battery = queryBatteryPct(ctx)
            isCharging = queryIsCharging(ctx)
            hasWifi = queryHasWifi(ctx)
            delay(10_000L)
        }
    }

    // 外层 Box：固定高度，面板用 offset 浮在下方（不参与父级测量，不会挤位）
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(52.dp)
    ) {
        // 1) 统一胶囊 — 居中显示，白色 80% 半透明 + 白色描边（空间模式隐藏）
        if (showBar) {
        Row(
            modifier = Modifier
                .align(Alignment.Center)
                .height(IntrinsicSize.Min)
                .clip(RoundedCornerShape(100))
                .background(Color.White.copy(alpha = 0.2f))
                .border(1.dp, Color.White, RoundedCornerShape(100))
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // ========= 左侧：任务中心按钮 =========
            CapsuleIcon(
                icon = Icons.Default.Dashboard,
                contentDescription = "Task Center",
                onClick = onTaskCenterClick
            )

            // 分隔
            Box(
                Modifier
                    .width(0.5.dp)
                    .fillMaxHeight()
                    .padding(vertical = 4.dp)
                    .background(Color.Black.copy(alpha = 0.12f))
            )

            // ========= 中间：日期 / 时间 / WiFi / 电量（仅 hover 视觉反馈，无点击动作） =========
            var timeHovered by remember { mutableStateOf(false) }
            val timeZ by animateDpAsState(
                targetValue = if (timeHovered) 8.dp else 0.dp,
                label = "timeZ"
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .height(36.dp)
                    .zOffset { timeZ.toPx() }
                    .clip(RoundedCornerShape(100))
                    .background(Color.Black.copy(alpha = if (timeHovered) 0.15f else 0.08f))
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent()
                                when (event.type) {
                                    PointerEventType.Enter -> timeHovered = true
                                    PointerEventType.Exit -> timeHovered = false
                                    else -> {}
                                }
                            }
                        }
                    }
                    .padding(horizontal = 12.dp)
            ) {
                Text(
                    text = dateString,
                    color = Color.White.copy(alpha = 0.82f),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = timeString,
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Icon(
                    imageVector = Icons.Default.SignalWifi4Bar,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = if (hasWifi) 0.85f else 0.35f),
                    modifier = Modifier.size(15.dp)
                )
                Text(
                    text = "${if (isCharging) "⚡" else ""}$battery%",
                    color = Color.White.copy(alpha = 0.82f),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
        }

        // 2) 任务中心面板 — 浮在胶囊下方偏左
        // 面板 zOffset 仅 24dp（见 TaskCenterPanel）：空间透视下 z 越大视觉上越往上飘，
        // 抬高过多会把顶部关闭按钮顶出窗口上边缘被裁掉。
        if (showTaskPanel) {
            TaskCenterPanel(
                onDismiss = onDismissTaskPanel,
                embeddedWindows = embeddedWindows,
                onEmbeddedWindowClick = onEmbeddedWindowClick,
                onEmbeddedWindowClose = onEmbeddedWindowClose,
                onSystemTaskClose = onSystemTaskClose,
                dismissedAt = dismissedAt,
                onForgetDismissed = onForgetDismissed,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    // 必须显式指定 TopCenter：wrapContentSize 默认 Center，
                    // 面板高于父容器（52dp）时会被垂直居中，顶部标题/关闭按钮溢出到窗口上方被裁掉。
                    .wrapContentSize(align = Alignment.TopCenter, unbounded = true)
                    .offset(x = (-140).dp, y = 70.dp)
            )
        }

    }
}

// ---------------------------------------------------------------
// 胶囊内的"小按钮"（40dp 圆形，半透明底 hover 浮起）
// ---------------------------------------------------------------
@Composable
private fun CapsuleIcon(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val z by animateDpAsState(
        targetValue = if (hovered) 8.dp else 0.dp,
        label = "capZ"
    )
    val scale by animateFloatAsState(if (hovered) 1.08f else 1f, label = "capScale")
    Box(
        modifier = Modifier
            .size(36.dp)
            .zOffset { z.toPx() }
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = if (hovered) 0.15f else 0.08f))
            .hoverable(interaction)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick
            )
            .padding(7.dp),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = Color.White.copy(alpha = 0.88f),
            modifier = Modifier.size(22.dp)
        )
    }
}

// ---------------------------------------------------------------
// 状态查询：电量 / 充电 / WiFi
// ---------------------------------------------------------------
@SuppressLint("ObsoleteSdkInt", "BatteryLife")
private fun queryBatteryPct(ctx: Context): Int {
    return try {
        val bm = ctx.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).coerceIn(0, 100)
        } else {
            @Suppress("DEPRECATION")
            100
        }
    } catch (_: Throwable) {
        100
    }
}

private fun queryIsCharging(ctx: Context): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
        try {
            val bm = ctx.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
            val plugged = bm.isCharging
            plugged
        } catch (_: Throwable) {
            false
        }
    } else {
        false
    }
}

private fun queryHasWifi(ctx: Context): Boolean {
    return try {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
    } catch (_: Throwable) {
        true
    }
}
