package npc.bug.launcher.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.TextField
import com.pico.spatial.ui.design.windows.AlertDialog
import npc.bug.launcher.data.TabEntity

/**
 * 添加标签页弹框 — Spatial UI [AlertDialog]（系统材质空间浮窗）。
 * 点击外部 / 返回键由 [AlertDialog] 自动处理并回调 onDismiss。
 */
@Composable
fun AddTabDialog(
    show: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
    modifier: Modifier = Modifier,
    inline: Boolean = false
) {
    if (!show) return
    var text by remember { mutableStateOf("") }
    val labelColor = PicoTheme.colorScheme.labelPrimary
    val subColor = PicoTheme.colorScheme.labelTertiary

    val titleSlot: @Composable () -> Unit = {
        Text(
            text = "添加标签页",
            color = if (inline) Color.White else labelColor,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold
        )
    }
    val contentSlot: @Composable () -> Unit = {
        TextField(
            value = text,
            onValueChange = { text = it },
            placeholder = {
                Text("标签页名称", color = if (inline) Color.Black.copy(alpha = 0.45f) else subColor)
            },
            singleLine = true,
            textStyle = if (inline) TextStyle(color = Color.Black, fontSize = 16.sp) else TextStyle.Default,
            modifier = Modifier.fillMaxWidth()
        )
    }
    val buttonsSlot: @Composable () -> Unit = {
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Button(
                onClick = onDismiss,
                colors = if (inline) {
                    ButtonDefaults.buttonColors(
                        containerColor = Color.White.copy(alpha = 0.12f),
                        contentColor = Color.White
                    )
                } else {
                    ButtonDefaults.buttonColors(contentColor = Color.White)
                }
            ) {
                Text("取消", color = Color.White)
            }
            Button(
                onClick = {
                    if (text.isNotBlank()) {
                        onConfirm(text)
                        text = ""
                    }
                },
                colors = if (inline) {
                    ButtonDefaults.buttonColors(
                        containerColor = Color.White.copy(alpha = 0.20f),
                        contentColor = Color.White
                    )
                } else {
                    ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF007AFF),
                        contentColor = Color.White
                    )
                }
            ) {
                Text("确定", color = Color.White, fontWeight = FontWeight.Bold)
            }
        }
    }

    if (inline) {
        InlineDialogScaffold(onDismiss, modifier, titleSlot, contentSlot, buttonsSlot)
    } else {
        AlertDialog(
            modifier = modifier.glassPanel(),
            cornerRadius = 24.dp,
            onDismissRequest = onDismiss,
            title = titleSlot,
            content = contentSlot,
            buttons = buttonsSlot
        )
    }
}

/**
 * 内联弹框：直接绘制在窗口内容层，配合 zOffset 前移不会产生浮窗底影。
 */
@Composable
private fun InlineDialogScaffold(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    title: @Composable () -> Unit,
    content: @Composable () -> Unit,
    buttons: @Composable () -> Unit,
    fillAlpha: Float = 0.18f,
    borderAlpha: Float = 0.30f
) {
    Box(modifier = modifier.fillMaxSize()) {
        // 透明点击层：点击弹窗外部关闭，不显示蒙层
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss
                )
        )
        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .width(460.dp)
                .glassPanel(24.dp, fillAlpha = fillAlpha, borderAlpha = borderAlpha)
                .padding(20.dp)
        ) {
            title()
            Spacer(Modifier.height(12.dp))
            content()
            Spacer(Modifier.height(16.dp))
            buttons()
        }
    }
}

@Composable
fun RenameDialog(
    show: Boolean,
    currentName: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
    modifier: Modifier = Modifier,
    inline: Boolean = false
) {
    if (!show) return
    var text by remember(show, currentName) { mutableStateOf(currentName) }
    val labelColor = PicoTheme.colorScheme.labelPrimary

    val titleSlot: @Composable () -> Unit = {
        Text(
            text = "重命名",
            color = if (inline) Color.White else labelColor,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold
        )
    }
    val contentSlot: @Composable () -> Unit = {
        TextField(
            value = text,
            onValueChange = { text = it },
            singleLine = true,
            textStyle = if (inline) TextStyle(color = Color.Black, fontSize = 16.sp) else TextStyle.Default,
            modifier = Modifier.fillMaxWidth()
        )
    }
    val buttonsSlot: @Composable () -> Unit = {
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Button(
                onClick = onDismiss,
                colors = if (inline) {
                    ButtonDefaults.buttonColors(
                        containerColor = Color.White.copy(alpha = 0.12f),
                        contentColor = Color.White
                    )
                } else {
                    ButtonDefaults.buttonColors(contentColor = Color.White)
                }
            ) {
                Text("取消", color = Color.White)
            }
            Button(
                onClick = {
                    if (text.isNotBlank()) {
                        onConfirm(text)
                    }
                },
                colors = if (inline) {
                    ButtonDefaults.buttonColors(
                        containerColor = Color.White.copy(alpha = 0.20f),
                        contentColor = Color.White
                    )
                } else {
                    ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF007AFF),
                        contentColor = Color.White
                    )
                }
            ) {
                Text("确定", color = Color.White, fontWeight = FontWeight.Bold)
            }
        }
    }

    if (inline) {
        InlineDialogScaffold(onDismiss, modifier, titleSlot, contentSlot, buttonsSlot)
    } else {
        AlertDialog(
            modifier = modifier.glassPanel(),
            cornerRadius = 24.dp,
            onDismissRequest = onDismiss,
            title = titleSlot,
            content = contentSlot,
            buttons = buttonsSlot
        )
    }
}

/**
 * 移到标签页选择弹框 — Spatial UI [AlertDialog]，内容为标签页列表。
 * 右上角固定有关闭按钮；inline 模式下绘制在窗口内容层，点击任意空白处同样会关闭。
 */
@Composable
fun MoveToTabDialog(
    tabs: List<TabEntity>,
    onTabSelected: (Long) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    inline: Boolean = false
) {
    val labelColor = PicoTheme.colorScheme.labelPrimary
    val subColor = PicoTheme.colorScheme.labelTertiary

    val titleSlot: @Composable () -> Unit = {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "移到标签页",
                color = labelColor,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            // 没有其他标签页时也能关闭：右上角显式关闭按钮
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = "关闭",
                tint = labelColor,
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .clickable { onDismiss() }
                    .padding(5.dp)
            )
        }
    }

    val contentSlot: @Composable () -> Unit = {
        Column(modifier = Modifier.fillMaxWidth()) {
            if (tabs.isEmpty()) {
                Text(
                    text = "没有其他标签页",
                    color = subColor,
                    fontSize = 14.sp
                )
            } else {
                tabs.forEach { tab ->
                    Text(
                        text = tab.name,
                        color = labelColor,
                        fontSize = 15.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onTabSelected(tab.id) }
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                    )
                }
            }
        }
    }

    if (inline) {
        InlineDialogScaffold(
            onDismiss = onDismiss,
            modifier = modifier,
            title = titleSlot,
            content = contentSlot,
            buttons = {},
            fillAlpha = 0.32f,
            borderAlpha = 0.45f
        )
    } else {
        AlertDialog(
            modifier = modifier.glassPanel(),
            cornerRadius = 24.dp,
            onDismissRequest = onDismiss,
            title = titleSlot,
            content = contentSlot
        )
    }
}
