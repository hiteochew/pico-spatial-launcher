package npc.bug.launcher.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.foundation.layout.zOffset

/**
 * 设置页 — PICO Spatial 风格透明背景面板
 */
@Composable
fun SettingsPanel(
    show: Boolean,
    onDismiss: () -> Unit,
    embeddedAppManager: npc.bug.launcher.manager.EmbeddedAppManager? = null
) {
    if (!show) return

    val context = LocalContext.current
    val packageName = context.packageName
    val versionName = context.packageManager.getPackageInfo(packageName, 0).versionName

    Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.2f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { onDismiss() },
            contentAlignment = Alignment.Center
        ) {
            // 主面板 — 固定宽度，高度自适应内容，不占满屏
            var scaleAnim by remember { mutableStateOf(0.9f) }
            LaunchedEffect(Unit) { scaleAnim = 1f }
            val scale by animateFloatAsState(targetValue = scaleAnim, label = "settingsScale")

            Box(
                modifier = Modifier
                    .width(560.dp)
                    .heightIn(max = 600.dp)
                    .zOffset { 48.dp.toPx() }
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                    }
                    .shadow(
                        elevation = 16.dp,
                        shape = RoundedCornerShape(24.dp),
                        spotColor = Color.Black.copy(alpha = 0.3f),
                        ambientColor = Color.Black.copy(alpha = 0.2f)
                    )
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color.Black.copy(alpha = 0.85f))
                    .border(1.dp, Color.White.copy(alpha = 0.2f), RoundedCornerShape(24.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { /* 拦截点击，不关闭 */ }
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                // ===== 顶部标题栏 =====
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // 返回按钮
                    var backHovered by remember { mutableStateOf(false) }
                    val backZ by animateDpAsState(
                        targetValue = if (backHovered) 6.dp else 0.dp,
                        label = "backZ"
                    )
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .zOffset { backZ.toPx() }
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.15f))
                            .border(1.dp, Color.White.copy(alpha = 0.3f), CircleShape)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { onDismiss() }
                            .pointerInput(Unit) {
                                awaitPointerEventScope {
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        when (event.type) {
                                            PointerEventType.Enter -> backHovered = true
                                            PointerEventType.Exit -> backHovered = false
                                            else -> {}
                                        }
                                    }
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "返回",
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Text(
                        text = "设置",
                        color = Color.White,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                Spacer(Modifier.height(24.dp))

                // ===== Section 1: 内嵌应用权限 =====
                SettingSectionHeader(icon = Icons.Default.Terminal, title = "内嵌应用权限")
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "Android 14+ 上 CREATE_VIRTUAL_DISPLAY 是签名权限，pm grant 无效。启动台通过 shell uid (2000) 创建 VirtualDisplay，有三种途径：",
                    color = Color.White.copy(alpha = 0.6f),
                    fontSize = 12.sp,
                    lineHeight = 18.sp
                )
                Spacer(Modifier.height(10.dp))

                // —— 方式 A：Shizuku（推荐，无需电脑） ——
                Text(
                    text = "A. Shizuku（推荐，无需电脑）",
                    color = Color.White.copy(alpha = 0.85f),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(4.dp))
                val shizukuRunning = embeddedAppManager?.isShizukuRunning() == true
                val shizukuReady = embeddedAppManager?.isShizukuAvailable() == true
                Text(
                    text = when {
                        shizukuReady -> "● Shizuku 已就绪（运行中 + 已授权）"
                        shizukuRunning -> "● Shizuku 运行中，未授权 → 点击下方按钮请求权限"
                        else -> "● Shizuku 未运行，请先安装 Shizuku App 并启动服务"
                    },
                    color = when {
                        shizukuReady -> Color(0xFF00E676)
                        shizukuRunning -> Color(0xFFFFB300)
                        else -> Color(0xFFFF5252)
                    },
                    fontSize = 11.sp
                )
                Spacer(Modifier.height(6.dp))
                SettingActionButton(
                    text = if (shizukuReady) "Shizuku 已就绪" else "请求 Shizuku 权限",
                    onClick = {
                        embeddedAppManager?.requestShizukuPermission()
                    }
                )
                Spacer(Modifier.height(6.dp))
                ShizukuDownloadLink(context = context)

                Spacer(Modifier.height(14.dp))

                // —— 方式 B：ADB 启动 Shell 服务（持久后台） ——
                Text(
                    text = "B. ADB 启动 Shell 服务（持久后台，需电脑）",
                    color = Color.White.copy(alpha = 0.85f),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(6.dp))

                Text(
                    text = "1. 启动 Shell 服务（开机后执行一次）：",
                    color = Color.White.copy(alpha = 0.6f),
                    fontSize = 11.sp
                )
                Spacer(Modifier.height(4.dp))
                CommandCopyRow(
                    command = embeddedAppManager?.getAdbStartCommand() ?: "",
                    context = context
                )

                Spacer(Modifier.height(8.dp))

                Text(
                    text = "2. 授权投影媒体权限：",
                    color = Color.White.copy(alpha = 0.6f),
                    fontSize = 11.sp
                )
                Spacer(Modifier.height(4.dp))
                CommandCopyRow(
                    command = "adb shell appops set $packageName PROJECT_MEDIA allow",
                    context = context
                )

                Spacer(Modifier.height(8.dp))

                // 检查服务是否运行
                Text(
                    text = "3. 检查 Shell 服务进程：",
                    color = Color.White.copy(alpha = 0.6f),
                    fontSize = 11.sp
                )
                Spacer(Modifier.height(4.dp))
                CommandCopyRow(
                    command = "adb shell ps -A | grep launcher_shell",
                    context = context
                )

                Spacer(Modifier.height(12.dp))

                // 一键测试 Shell 服务连接
                SettingActionButton(
                    text = "测试 Shell 服务连接",
                    onClick = {
                        embeddedAppManager?.testShellHelper()
                    }
                )

                Spacer(Modifier.height(28.dp))

                // ===== Section 2: 设为默认启动器 =====
                SettingSectionHeader(icon = Icons.Default.Devices, title = "设为默认启动器")
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "将本应用注册为系统启动台选项。注册后可在系统设置的「默认应用」中选择本启动台。",
                    color = Color.White.copy(alpha = 0.6f),
                    fontSize = 12.sp,
                    lineHeight = 18.sp
                )
                Spacer(Modifier.height(12.dp))
                SettingActionButton(
                    text = "注册为默认启动器选项",
                    onClick = {
                        val success = registerAsHomeOption(context)
                        if (!success) {
                            // 如果 RoleManager 不可用，直接弹 Home 选择器
                            try {
                                val homeIntent = Intent(Intent.ACTION_MAIN).apply {
                                    addCategory(Intent.CATEGORY_HOME)
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    putExtra("pico.vr.position", "near")
                                }
                                context.startActivity(Intent.createChooser(homeIntent, "选择启动台"))
                            } catch (_: Exception) {
                                try {
                                    val intent = Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)
                                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    intent.putExtra("pico.vr.position", "near")
                                    context.startActivity(intent)
                                } catch (_: Exception) {}
                            }
                        }
                    }
                )
                Spacer(Modifier.height(8.dp))
                SettingActionButton(
                    text = "打开系统默认应用设置",
                    onClick = {
                        try {
                            val intent = Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)
                            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            intent.putExtra("pico.vr.position", "near")
                            context.startActivity(intent)
                        } catch (_: Exception) {
                            // 降级打开设置主页
                            val intent = Intent(Settings.ACTION_SETTINGS)
                            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            intent.putExtra("pico.vr.position", "near")
                            context.startActivity(intent)
                        }
                    }
                )

                Spacer(Modifier.height(28.dp))

                // ===== Section 4: 应用信息 =====
                SettingSectionHeader(icon = Icons.Default.Info, title = "关于")
                Spacer(Modifier.height(8.dp))
                SettingInfoRow(label = "版本号", value = "$versionName")
                SettingInfoRow(
                    label = "数据存储",
                    value = "/sdcard/Android/data/$packageName/files/launcher.db"
                )

                Spacer(Modifier.height(20.dp))
            }
        }
    }
}

/**
 * 注册为 Home 选项。
 * 返回 true 表示成功启动了 RoleManager 请求界面，
 * 返回 false 表示 RoleManager 不可用，调用方应使用降级方案。
 */
private fun registerAsHomeOption(context: Context): Boolean {
    return try {
        // Android 10+: 通过 RoleManager 请求 Home 角色
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            val rm = context.getSystemService(Context.ROLE_SERVICE) as android.app.role.RoleManager
            if (rm.isRoleAvailable(android.app.role.RoleManager.ROLE_HOME)) {
                val intent = rm.createRequestRoleIntent(android.app.role.RoleManager.ROLE_HOME)
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                intent.putExtra("pico.vr.position", "near")
                context.startActivity(intent)
                return true
            }
        }
        false
    } catch (e: Exception) {
        false
    }
}

@Composable
private fun SettingSectionHeader(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = Color.White.copy(alpha = 0.8f),
            modifier = Modifier.size(18.dp)
        )
        Text(
            text = title,
            color = Color.White,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun SettingActionButton(text: String, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val hoverZ by animateDpAsState(
        targetValue = if (hovered) 4.dp else 0.dp,
        label = "settingBtnZ"
    )
    val bgAlpha by animateFloatAsState(
        targetValue = if (hovered) 0.25f else 0.12f,
        label = "settingBtnBg"
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .zOffset { hoverZ.toPx() }
            .clip(RoundedCornerShape(12.dp))
            .background(Color.White.copy(alpha = bgAlpha))
            .border(1.dp, Color.White.copy(alpha = 0.2f), RoundedCornerShape(12.dp))
            .hoverable(interaction)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Text(
            text = text,
            color = Color.White,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium
        )
    }
}

/**
 * Shizuku 官网下载超链接：hover 时上浮高亮，点击用浏览器打开官网。
 */
@Composable
private fun ShizukuDownloadLink(context: Context) {
    var hovered by remember { mutableStateOf(false) }
    val hoverZ by animateDpAsState(
        targetValue = if (hovered) 4.dp else 0.dp,
        label = "shizukuLinkZ"
    )
    val linkColor = if (hovered) Color(0xFF82B1FF) else Color(0xFF64B5F6)

    Row(
        modifier = Modifier
            .zOffset { hoverZ.toPx() }
            .clip(RoundedCornerShape(8.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {
                    try {
                        val intent = Intent(
                            Intent.ACTION_VIEW,
                            Uri.parse("https://shizuku.rikka.app/zh-hans/")
                        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        context.startActivity(intent)
                    } catch (_: Exception) {
                        Toast.makeText(context, "未找到浏览器，无法打开下载页面", Toast.LENGTH_SHORT).show()
                    }
                }
            )
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        when (event.type) {
                            PointerEventType.Enter -> hovered = true
                            PointerEventType.Exit -> hovered = false
                            else -> {}
                        }
                    }
                }
            }
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = "还没安装？前往官网下载 Shizuku",
            color = linkColor,
            fontSize = 11.sp,
            textDecoration = TextDecoration.Underline
        )
        Icon(
            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
            contentDescription = "在浏览器中打开",
            tint = linkColor,
            modifier = Modifier.size(13.dp)
        )
    }
}

@Composable
private fun SettingInfoRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            color = Color.White.copy(alpha = 0.5f),
            fontSize = 12.sp
        )
        Text(
            text = value,
            color = Color.White.copy(alpha = 0.8f),
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            maxLines = 1
        )
    }
}

/**
 * 可点击复制的 ADB 命令行：hover 时上浮 + 显示复制图标提示。
 */
@Composable
private fun CommandCopyRow(command: String, context: Context) {
    var hovered by remember { mutableStateOf(false) }
    val hoverZ by animateDpAsState(
        targetValue = if (hovered) 4.dp else 0.dp,
        label = "cmdRowZ"
    )
    val bgAlpha by animateFloatAsState(
        targetValue = if (hovered) 0.7f else 0.5f,
        label = "cmdRowBg"
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
            .zOffset { hoverZ.toPx() }
            .clip(RoundedCornerShape(8.dp))
            .background(Color.Black.copy(alpha = bgAlpha))
            .border(
                1.dp,
                if (hovered) Color(0xFF00E676).copy(alpha = 0.5f) else Color.White.copy(alpha = 0.1f),
                RoundedCornerShape(8.dp)
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("ADB Command", command))
                    Toast.makeText(context, "已复制到剪贴板", Toast.LENGTH_SHORT).show()
                }
            )
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        when (event.type) {
                            PointerEventType.Enter -> hovered = true
                            PointerEventType.Exit -> hovered = false
                            else -> {}
                        }
                    }
                }
            }
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = command,
                color = Color(0xFF00E676),
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                lineHeight = 16.sp,
                modifier = Modifier.weight(1f)
            )
            Icon(
                imageVector = Icons.Default.ContentCopy,
                contentDescription = "复制",
                tint = Color.White.copy(alpha = if (hovered) 1f else 0.3f),
                modifier = Modifier.size(18.dp)
            )
        }
    }
}
