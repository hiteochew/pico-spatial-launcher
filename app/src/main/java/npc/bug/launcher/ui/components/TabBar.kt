package npc.bug.launcher.ui.components

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import kotlin.math.roundToInt
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.foundation.layout.zOffset
import npc.bug.launcher.data.TabEntity

@Composable
fun TabBar(
    tabs: List<TabEntity>,
    selectedTabId: Long,
    isEditing: Boolean,
    onTabClick: (Long) -> Unit,
    onAddTabClick: () -> Unit,
    // 长按标签页：把标签页与它在窗口根坐标中的位置抛给调用方，
    // 由窗口最上层绘制悬浮菜单（不参与布局测量，不会挤压下方应用网格）
    onTabLongPress: (TabEntity, Rect) -> Unit = { _, _ -> },
    onReorderTabs: (fromIndex: Int, toIndex: Int) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier
) {
    var draggedIndex by remember { mutableStateOf<Int?>(null) }
    var longPressIndex by remember { mutableStateOf<Int?>(null) }
    var dragPreviewOffset by remember { mutableStateOf(Offset.Zero) }
    var dropTargetIndex by remember { mutableStateOf<Int?>(null) }
    val tabPositions = remember { mutableMapOf<Int, Offset>() }
    val tabRects = remember { mutableMapOf<Int, Rect>() }
    val viewConfiguration = LocalViewConfiguration.current

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Row(
            horizontalArrangement = Arrangement.Start,
            verticalAlignment = Alignment.CenterVertically
        ) {
            tabs.forEachIndexed { index, tab ->
                val isDefault = index == 0
                val isDragged = draggedIndex == index
                val isDropTarget = dropTargetIndex == index

                TabItem(
                    tab = tab,
                    isSelected = tab.id == selectedTabId,
                    isDragged = isDragged,
                    isDropTarget = isDropTarget,
                    isLongPressing = longPressIndex == index,
                    onClick = { onTabClick(tab.id) },
                    onLongPress = {
                        onTabLongPress(
                            tab,
                            tabRects[index] ?: Rect(Offset.Zero, Size.Zero)
                        )
                    },
                    modifier = Modifier
                        .onGloballyPositioned { coords ->
                            tabPositions[index] = coords.positionInRoot()
                            val pos = coords.positionInRoot()
                            tabRects[index] = Rect(
                                offset = pos,
                                size = Size(
                                    coords.size.width.toFloat(),
                                    coords.size.height.toFloat()
                                )
                            )
                        }
                        .pointerInput(tabs.map { it.id }) {
                            awaitEachGesture {
                                val down = awaitFirstDown()
                                val pointerId = down.id
                                val downPos = down.position.copy()
                                val startTime = System.currentTimeMillis()
                                var longPressed = false
                                var dragging = false

                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.find { it.id == pointerId } ?: continue
                                    val elapsed = System.currentTimeMillis() - startTime
                                    val dist = (change.position - downPos).getDistance()

                                    if (elapsed >= 500 && !longPressed && !dragging) {
                                        longPressed = true
                                        longPressIndex = index
                                    }

                                    if (longPressed && dist > viewConfiguration.touchSlop && !dragging) {
                                        dragging = true
                                        longPressIndex = null
                                        draggedIndex = index
                                        dragPreviewOffset = Offset.Zero
                                    }

                                    if (dragging) {
                                        change.consume()
                                        dragPreviewOffset = Offset(
                                            change.position.x - downPos.x,
                                            change.position.y - downPos.y
                                        )
                                        // 查找落点
                                        val worldPos = tabPositions[index]!! + Offset(
                                            change.position.x - downPos.x,
                                            change.position.y - downPos.y
                                        )
                                        var found: Int? = null
                                        for ((idx, pos) in tabPositions) {
                                            if (idx != index && pos.x <= worldPos.x + 40.dp.toPx()) {
                                                found = idx
                                            }
                                        }
                                        dropTargetIndex = found
                                    }

                                    if (change.changedToUp()) {
                                        longPressIndex = null
                                        if (dragging) {
                                            val target = dropTargetIndex
                                            if (target != null && target != index) {
                                                onReorderTabs(index, target)
                                            }
                                            draggedIndex = null
                                            dropTargetIndex = null
                                        } else if (longPressed) {
                                            onTabLongPress(
                                                tab,
                                                tabRects[index] ?: Rect(Offset.Zero, Size.Zero)
                                            )
                                        } else {
                                            onTabClick(tab.id)
                                        }
                                        break
                                    }
                                }
                            }
                        }
                )
                Spacer(modifier = Modifier.width(8.dp))
            }

            // Add tab button
            var addHovered by remember { mutableStateOf(false) }
            val addHoverZ by animateDpAsState(
                targetValue = if (addHovered) 6.dp else 0.dp,
                label = "addTabHoverZ"
            )
            Icon(
                imageVector = Icons.Default.Add,
                contentDescription = "Add Tab",
                tint = Color.White.copy(alpha = 0.8f),
                modifier = Modifier
                    .size(28.dp)
                    .zOffset { addHoverZ.toPx() }
                    .graphicsLayer { scaleX = if (addHovered) 1.15f else 1f; scaleY = if (addHovered) 1.15f else 1f }
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { onAddTabClick() }
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent()
                                when (event.type) {
                                    PointerEventType.Enter -> addHovered = true
                                    PointerEventType.Exit -> addHovered = false
                                    else -> {}
                                }
                            }
                        }
                    }
                    .padding(4.dp)
            )
        }

        // 拖拽预览浮层
        if (draggedIndex != null && draggedIndex!! < tabs.size) {
            val tab = tabs[draggedIndex!!]
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .offset {
                        val srcPos = tabPositions[draggedIndex!!] ?: Offset.Zero
                        IntOffset(
                            (srcPos.x + dragPreviewOffset.x).roundToInt(),
                            (srcPos.y + dragPreviewOffset.y).roundToInt()
                        )
                    }
                    .zOffset { 40.dp.toPx() }
                    .graphicsLayer { alpha = 0.85f; scaleX = 1.1f; scaleY = 1.1f }
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.White.copy(alpha = 0.3f))
                    .padding(horizontal = 16.dp, vertical = 6.dp)
            ) {
                Text(
                    text = tab.name,
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

/**
 * 标签页长按菜单（悬浮层）。
 *
 * 由 LauncherScreen 直接画在窗口最上层，不参与 TabBar 的布局测量，
 * 因此既不会挤压下方应用网格，也能完整显示菜单内容。
 *
 * @param anchor 被长按标签页在窗口根坐标中的矩形
 */
@Composable
fun InlineTabContextMenu(
    tabName: String,
    isDefaultTab: Boolean,
    anchor: Rect,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val gap = with(density) { 8.dp.toPx() }
        val margin = with(density) { 12.dp.toPx() }
        val maxW = with(density) { maxWidth.toPx() }
        val maxH = with(density) { maxHeight.toPx() }
        val menuW = with(density) { 120.dp.toPx() }
        val menuH = with(density) { 108.dp.toPx() }

        val x = anchor.left.coerceIn(margin, (maxW - menuW - margin).coerceAtLeast(margin))
        var y = anchor.bottom + gap
        if (y + menuH > maxH - margin) y = anchor.top - menuH - gap
        y = y.coerceIn(margin, (maxH - menuH - margin).coerceAtLeast(margin))

        // 全屏透明点击层：点击菜单外任意位置关闭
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
                .offset { IntOffset(x.roundToInt(), y.roundToInt()) }
                // 保持原先菜单的 z 轴前移效果（浮在标签栏与应用网格之上）
                .zOffset { 72.dp.toPx() }
                .width(120.dp)
                .clip(RoundedCornerShape(16.dp))
                // 样式与之前一致：半透明白底 + 白色描边 + 白字
                .background(Color.White.copy(alpha = 0.2f))
                .border(1.dp, Color.White, RoundedCornerShape(16.dp))
                .padding(4.dp)
        ) {
            TabMenuAction(
                text = "重命名",
                icon = Icons.Default.Edit,
                color = Color.White,
                onClick = onRename
            )
            TabMenuAction(
                text = "删除",
                icon = Icons.Default.Delete,
                color = if (isDefaultTab) Color.White.copy(alpha = 0.3f) else Color.Red,
                enabled = !isDefaultTab,
                onClick = onDelete
            )
        }
    }
}

@Composable
private fun TabMenuAction(
    text: String,
    icon: ImageVector,
    color: Color,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                enabled = enabled,
                onClick = onClick
            )
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = color,
            modifier = Modifier.size(16.dp)
        )
        Spacer(Modifier.width(8.dp))
        Text(text = text, color = color, fontSize = 13.sp)
    }
}

@Composable
private fun TabItem(
    tab: TabEntity,
    isSelected: Boolean,
    isDragged: Boolean = false,
    isDropTarget: Boolean = false,
    isLongPressing: Boolean = false,
    onClick: () -> Unit,
    onLongPress: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    var isHovered by remember { mutableStateOf(false) }
    val hoverZ by animateDpAsState(
        targetValue = when {
            isDragged -> 20.dp
            isLongPressing -> 16.dp
            isDropTarget -> 12.dp
            isHovered -> 8.dp
            isSelected -> 4.dp
            else -> 0.dp
        },
        label = "tabHoverZ"
    )

    // 注意：hover / 长按不再使用 graphicsLayer 缩放，
    // 否则缩放层会让胶囊圆角在空间合成时溢出成直角矩形。
    Box(
        modifier = modifier
            .zOffset { hoverZ.toPx() }
            .clip(RoundedCornerShape(16.dp))
            .background(
                color = when {
                    isLongPressing -> Color.White.copy(alpha = 0.75f)
                    isSelected -> Color.White.copy(alpha = 0.3f)
                    else -> Color.White.copy(alpha = 0.15f)
                }
            )
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        when (event.type) {
                            PointerEventType.Enter -> isHovered = true
                            PointerEventType.Exit -> isHovered = false
                            else -> {}
                        }
                    }
                }
            }
            .semantics {
                // 无障碍长按：与手势长按一致，弹出重命名 / 删除菜单
                onLongClick(label = "重命名或删除标签页") {
                    onLongPress()
                    true
                }
            }
            .padding(horizontal = 16.dp, vertical = 6.dp)
    ) {
        Text(
            text = tab.name,
            color = Color.White,
            fontSize = 13.sp,
            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
        )
    }
}
