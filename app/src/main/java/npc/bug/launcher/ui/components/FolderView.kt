package npc.bug.launcher.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.pico.spatial.ui.foundation.layout.zOffset
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import npc.bug.launcher.data.AppEntity
import npc.bug.launcher.data.FolderEntity
import npc.bug.launcher.ui.viewmodel.LauncherViewModel

/**
 * 文件夹内容弹窗。
 * 宽度 70%、居中、白色半透明 + 白色描边 + 空间抬升。
 * 支持拖拽排序（不可创建子文件夹）、可拖出文件夹。
 */
@Composable
fun FolderView(
    folder: FolderEntity,
    apps: List<AppEntity>,
    viewModel: LauncherViewModel,
    onDismiss: () -> Unit,
    onAppClick: (AppEntity) -> Unit,
    onAppLongClick: (AppEntity) -> Unit,
    onRenameFolder: (String) -> Unit,
    modifier: Modifier = Modifier,
    appMenuContent: @Composable (app: AppEntity, positionAbove: Boolean) -> Unit = { _, _ -> }
) {
    // 长按菜单状态（Spatial Menu 锚定在文件夹内图标上弹出）
    val uiState by viewModel.uiState.collectAsState()
    var isEditingName by remember { mutableStateOf(false) }
    var editName by remember { mutableStateOf(folder.name) }
    var draggedApp by remember { mutableStateOf<AppEntity?>(null) }
    var dragPreviewPos by remember { mutableStateOf(Offset.Zero) }
    var dropTargetIndex by remember { mutableStateOf(-1) }
    var pressedApp by remember { mutableStateOf<AppEntity?>(null) }
    var cardBounds by remember { mutableStateOf(Rect.Zero) }
    val cellBounds = remember { mutableMapOf<Int, Rect>() }
    var gridPosInRoot by remember { mutableStateOf(Offset.Zero) }
    val viewConfiguration = LocalViewConfiguration.current

    AnimatedVisibility(
        visible = true,
        enter = fadeIn() + scaleIn(),
        exit = fadeOut() + scaleOut(),
        modifier = modifier
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            // Dismiss 背景层：点击空白区域关闭
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { onDismiss() }
            )

            // 3D 空间文件夹卡片：多层嵌套厚度 + 阴影 + 空间视角（与 dismiss 层为兄弟节点，不受 clickable 拦截）
            Box(
                modifier = Modifier.fillMaxWidth(0.7f)
            ) {
                // 底部厚度层（模拟3D深度）
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .zOffset { 6.dp.toPx() }
                        .offset(x = 0.dp, y = 4.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .background(Color.White.copy(alpha = 0.06f))
                ) {
                    // 中间厚度层
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .zOffset { 2.dp.toPx() }
                            .offset(x = 0.dp, y = (-2).dp)
                            .clip(RoundedCornerShape(22.dp))
                            .background(Color.White.copy(alpha = 0.1f))
                            .border(0.5.dp, Color.White.copy(alpha = 0.15f), RoundedCornerShape(22.dp))
                    ) {
                        // 顶部主层（空间浮起）
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .zOffset { 64.dp.toPx() }
                                .offset(x = 0.dp, y = (-4).dp)
                                .shadow(
                                    elevation = 16.dp,
                                    shape = RoundedCornerShape(22.dp),
                                    spotColor = Color.Black.copy(alpha = 0.3f),
                                    ambientColor = Color.Black.copy(alpha = 0.2f)
                                )
                                .graphicsLayer {
                                    cameraDistance = 12f
                                }
                                .clip(RoundedCornerShape(22.dp))
                                .background(color = Color.White.copy(alpha = 0.2f))
                                .border(1.5.dp, Color.White.copy(alpha = 0.6f), RoundedCornerShape(22.dp))
                                .padding(18.dp)
                                .onGloballyPositioned { coords ->
                                    cardBounds = coords.boundsInRoot()
                                }
                        ) {
                            // Header — 文件夹名字可点击编辑
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (isEditingName) {
                                    TextField(
                                        value = editName,
                                        onValueChange = { editName = it },
                                        singleLine = true,
                                        textStyle = TextStyle(
                                            color = Color.White,
                                            fontSize = 18.sp,
                                            fontWeight = FontWeight.Bold,
                                            lineHeight = 20.sp
                                        ),
                                        colors = TextFieldDefaults.colors(
                                            focusedContainerColor = Color.Transparent,
                                            unfocusedContainerColor = Color.Transparent,
                                            cursorColor = Color.White,
                                            focusedIndicatorColor = Color.Transparent,
                                            unfocusedIndicatorColor = Color.Transparent
                                        ),
                                        modifier = Modifier
                                            .weight(1f)
                                            .padding(0.dp),
                                        keyboardActions = KeyboardActions(onDone = {
                                            if (editName.isNotBlank()) onRenameFolder(editName)
                                            isEditingName = false
                                        })
                                    )
                                } else {
                                    Text(
                                        text = folder.name,
                                        color = Color.White,
                                        fontSize = 18.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier
                                            .weight(1f)
                                            .clickable { isEditingName = true }
                                    )
                                }
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Close",
                                    tint = Color.White.copy(alpha = 0.75f),
                                    modifier = Modifier
                                        .size(24.dp)
                                        .clickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = null
                                        ) { onDismiss() }
                                )
                            }

                            Spacer(modifier = Modifier.height(16.dp))

                            // 固定网格（4列），支持拖拽排序
                            val columns = 4
                            val rows = (apps.size + columns - 1) / columns
                            val iconSize = 56.dp

                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 120.dp, max = 240.dp)
                                    .onGloballyPositioned { coords ->
                                        gridPosInRoot = coords.positionInRoot()
                                    }
                                    .pointerInput(apps.map { it.id }) {
                                        awaitEachGesture {
                                            val down = awaitFirstDown()
                                            val pointerId = down.id
                                            val downPos = down.position.copy()
                                            val startTime = System.currentTimeMillis()
                                            var longPressed = false
                                            val worldDownPos = gridPosInRoot + downPos
                                            for ((idx, rect) in cellBounds) {
                                                if (rect.contains(worldDownPos) && idx < apps.size) {
                                                    pressedApp = apps[idx]
                                                    break
                                                }
                                            }

                                            while (true) {
                                                val event = awaitPointerEvent()
                                                val change = event.changes.find { it.id == pointerId } ?: continue
                                                val elapsed = System.currentTimeMillis() - startTime

                                                if (elapsed >= 500 && !longPressed) {
                                                    longPressed = true
                                                }

                                                if (change.changedToUp()) {
                                                    if (longPressed) {
                                                        val worldPos = gridPosInRoot + downPos
                                                        for ((idx, rect) in cellBounds) {
                                                            if (rect.contains(worldPos) && idx < apps.size) {
                                                                onAppLongClick(apps[idx])
                                                                break
                                                            }
                                                        }
                                                    } else {
                                                        val worldPos = gridPosInRoot + downPos
                                                        for ((idx, rect) in cellBounds) {
                                                            if (rect.contains(worldPos) && idx < apps.size) {
                                                                onAppClick(apps[idx])
                                                                break
                                                            }
                                                        }
                                                    }
                                                    pressedApp = null
                                                    break
                                                }
                                            }
                                        }
                                    }
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    for (row in 0 until rows.coerceAtLeast(1)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally)
                                        ) {
                                            for (col in 0 until columns) {
                                                val idx = row * columns + col
                                                if (idx < apps.size) {
                                                    val app = apps[idx]
                                                    val isDragged = draggedApp?.id == app.id
                                                    val isDropTarget = dropTargetIndex == idx && draggedApp?.id != app.id
                                                    val isPressed = pressedApp?.id == app.id
                                                    Box(
                                                        modifier = Modifier
                                                            .size(iconSize)
                                                            .onGloballyPositioned { coords ->
                                                                cellBounds[idx] = coords.boundsInRoot()
                                                            },
                                                        contentAlignment = Alignment.Center
                                                    ) {
                                                        AppIconItem(
                                                            app = app,
                                                            icon = viewModel.getAppIcon(app.packageName),
                                                            onClick = { onAppClick(app) },
                                                            isDragging = isDragged,
                                                            isDragTarget = isDropTarget,
                                                            isPressed = isPressed,
                                                            dragOffset = Offset.Zero,
                                                            iconSize = iconSize
                                                        )

                                                        // Spatial Menu 锚点：单元格 Box 与图标同尺寸，
                                                        // 长按菜单相对它弹出（菜单为高层级空间浮窗，浮在文件夹卡片之上）
                                                        if (uiState.contextMenuApp?.id == app.id) {
                                                            appMenuContent(app, row >= (rows.coerceAtLeast(1)) - 1)
                                                        }
                                                    }
                                                } else {
                                                    Spacer(Modifier.size(iconSize))
                                                }
                                            }
                                        }
                                    }
                                }

                                // 拖拽预览浮层
                                if (draggedApp != null) {
                                    val density = LocalDensity.current
                                    val iconHalfPx = with(density) { (iconSize / 2).toPx() }
                                    val localX = dragPreviewPos.x - gridPosInRoot.x - iconHalfPx
                                    val localY = dragPreviewPos.y - gridPosInRoot.y - iconHalfPx
                                    Box(
                                        modifier = Modifier
                                            .offset { IntOffset(localX.toInt(), localY.toInt()) }
                                            .graphicsLayer {
                                                scaleX = 1.15f
                                                scaleY = 1.15f
                                                alpha = 0.85f
                                            }
                                            .zOffset { 40.dp.toPx() }
                                    ) {
                                        AppIconItem(
                                            app = draggedApp!!,
                                            icon = viewModel.getAppIcon(draggedApp!!.packageName),
                                            onClick = { },
                                            iconSize = iconSize
                                        )
                                    }
                                }
                            } // Box(grid) 内容 lambda 闭合
                        } // 顶部主层 Column 闭合
                    } // 中间厚度层 Box 闭合
                } // 底部厚度层 Box 闭合
            } // 外层 Box(fillMaxWidth 0.7f) 闭合
        } // Box(fillMaxSize) 闭合
    } // AnimatedVisibility 闭合
} // FolderView 函数闭合

