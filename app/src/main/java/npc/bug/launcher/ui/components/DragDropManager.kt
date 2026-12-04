package npc.bug.launcher.ui.components

import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import npc.bug.launcher.data.AppEntity

/**
 * 拖拽状态管理器。
 *
 * 优化：使用 MutableState 直接驱动 UI，dragPreviewPos 通过 Modifier.offset { } lambda
 * 在 placement 阶段读取，避免 composition 阶段的帧延迟。
 */
class DragDropManager {
    private val _draggedApp = mutableStateOf<AppEntity?>(null)
    val draggedApp: State<AppEntity?> = _draggedApp

    /** 拖拽预览位置（屏幕坐标，跟随手指） */
    private val _dragPreviewPos = mutableStateOf(Offset.Zero)
    val dragPreviewPos: State<Offset> = _dragPreviewPos

    private val _isDragging = mutableStateOf(false)
    val isDragging: State<Boolean> = _isDragging

    private val _pendingDropIndex = mutableStateOf(-1)
    val pendingDropIndex: State<Int> = _pendingDropIndex

    private val _dragSourceIndex = mutableStateOf(-1)
    val dragSourceIndex: State<Int> = _dragSourceIndex

    private val _dropTargetApp = mutableStateOf<AppEntity?>(null)
    val dropTargetApp: State<AppEntity?> = _dropTargetApp

    private val _dropTargetIsFolder = mutableStateOf(false)
    val dropTargetIsFolder: State<Boolean> = _dropTargetIsFolder

    /** 浮层根坐标（由外层 Box 的 onGloballyPositioned 设置） */
    var overlayRootPos: Offset = Offset.Zero

    fun startDrag(app: AppEntity, sourceIndex: Int, startPos: Offset) {
        _draggedApp.value = app
        _dragSourceIndex.value = sourceIndex
        _dragPreviewPos.value = startPos
        _isDragging.value = true
        _pendingDropIndex.value = sourceIndex
        _dropTargetApp.value = null
        _dropTargetIsFolder.value = false
    }

    fun updateDragPreview(currentPos: Offset) {
        _dragPreviewPos.value = currentPos
    }

    fun updateDropTarget(index: Int, targetApp: AppEntity?, isFolder: Boolean) {
        _pendingDropIndex.value = index
        _dropTargetApp.value = targetApp
        _dropTargetIsFolder.value = isFolder
    }

    fun endDrag() {
        _draggedApp.value = null
        _dragPreviewPos.value = Offset.Zero
        _isDragging.value = false
        _pendingDropIndex.value = -1
        _dragSourceIndex.value = -1
        _dropTargetApp.value = null
        _dropTargetIsFolder.value = false
    }
}

@Composable
fun rememberDragDropManager(): DragDropManager {
    return remember { DragDropManager() }
}
