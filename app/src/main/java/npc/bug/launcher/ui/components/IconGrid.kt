package npc.bug.launcher.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.design.PageControl
import com.pico.spatial.ui.design.PageControlDefaults
import npc.bug.launcher.data.AppEntity
import npc.bug.launcher.data.FolderEntity
import npc.bug.launcher.ui.viewmodel.LauncherViewModel
import kotlinx.coroutines.launch

/**
 * 响应式图标网格 + 翻页。
 *
 * 当前版本不提供图标拖拽：长按弹出菜单，短按启动，横向滑动翻页。
 */
@Composable
fun IconGridWithPager(
    apps: List<AppEntity>,
    folders: List<FolderEntity>,
    onAppClick: (AppEntity) -> Unit,
    onAppLongClick: (AppEntity) -> Unit,
    onFolderLongClick: (FolderEntity) -> Unit,
    viewModel: LauncherViewModel,
    modifier: Modifier = Modifier,
    rows: Int = 3,
    maxIconSize: Dp = 72.dp,
    appMenuContent: @Composable (app: AppEntity, positionAbove: Boolean) -> Unit = { _, _ -> },
    folderMenuContent: @Composable (folder: FolderEntity, positionAbove: Boolean) -> Unit = { _, _ -> }
) {
    val folderIds = remember(folders) { folders.map { it.id }.toSet() }

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val density = LocalDensity.current
        val viewConfiguration = LocalViewConfiguration.current
        val widthDp = maxWidth

        val minCellDp: Dp = 76.dp
        val minCellPx = with(density) { minCellDp.toPx() }
        val totalPx = with(density) { widthDp.toPx() }
        val columns: Int = (totalPx / minCellPx).toInt().coerceIn(3, 6)
        val perPage = columns * rows
        val iconSizeDp = ((widthDp / columns) * 0.85f).coerceAtMost(maxIconSize)

        val displayList = remember(apps, folders, folderIds) {
            val list = mutableListOf<Pair<AppEntity, Boolean>>()
            folders.forEach { folder ->
                val rep = apps.firstOrNull { it.folderId == folder.id }
                if (rep != null) list.add(rep to true)
            }
            apps.filter { it.folderId == null || it.folderId !in folderIds }
                .forEach { list.add(it to false) }
            list.toList()
        }

        val pages = remember(displayList, perPage) {
            if (displayList.isEmpty()) listOf(emptyList())
            else displayList.chunked(perPage)
        }

        val pagerState = rememberPagerState(pageCount = { pages.size.coerceAtLeast(1) })
        val scope = rememberCoroutineScope()

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxSize()
        ) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(horizontal = 12.dp)
            ) { pageIndex ->
                val pageItems = pages.getOrElse(pageIndex) { emptyList() }
                IconGridPage(
                    pageItems = pageItems,
                    allApps = apps,
                    folders = folders,
                    folderIds = folderIds,
                    columns = columns,
                    rows = rows,
                    iconSizeDp = iconSizeDp,
                    onAppClick = onAppClick,
                    onAppLongClick = onAppLongClick,
                    onFolderLongClick = onFolderLongClick,
                    viewModel = viewModel,
                    appMenuContent = appMenuContent,
                    folderMenuContent = folderMenuContent
                )
            }
            Spacer(Modifier.height(10.dp))
            // 翻页指示 — Spatial UI PageControl（点击圆点可跳页，自带 hover / 触感反馈）
            PageControl(
                currentIndex = pagerState.currentPage,
                totalDots = pages.size.coerceAtLeast(1),
                onClickAction = { targetPage ->
                    scope.launch {
                        pagerState.animateScrollToPage(targetPage)
                    }
                },
                colors = PageControlDefaults.pageControlColors(
                    highLightColor = Color.White,
                    normalColor = Color.White.copy(alpha = 0.35f)
                ),
                modifier = Modifier.padding(bottom = 6.dp)
            )
        }
    }
}

/**
 * 单页图标网格。
 */
@Composable
private fun IconGridPage(
    pageItems: List<Pair<AppEntity, Boolean>>,
    allApps: List<AppEntity>,
    folders: List<FolderEntity>,
    folderIds: Set<Long>,
    columns: Int,
    rows: Int,
    iconSizeDp: Dp,
    onAppClick: (AppEntity) -> Unit,
    onAppLongClick: (AppEntity) -> Unit,
    onFolderLongClick: (FolderEntity) -> Unit,
    viewModel: LauncherViewModel,
    appMenuContent: @Composable (app: AppEntity, positionAbove: Boolean) -> Unit,
    folderMenuContent: @Composable (folder: FolderEntity, positionAbove: Boolean) -> Unit
) {
    // 长按菜单状态（Spatial Menu 锚定在图标单元格内弹出）
    val uiState by viewModel.uiState.collectAsState()
    val totalSlots = columns * rows
    val baseDisplay = remember(pageItems, totalSlots) {
        val list = pageItems.toMutableList()
        val emptyApp = AppEntity(packageName = "", appName = "", icon = byteArrayOf())
        while (list.size < totalSlots) list.add(emptyApp to false)
        list.toList()
    }

    var pressedAppId by remember { mutableStateOf(0L) }

    // pointerInput(Unit) 使用稳定 key，但 baseDisplay 会随扫描/刷新变化。
    // 手势协程必须通过 updatedState 读最新列表，否则刷新后新装应用
    // 在视觉上出现，命中索引也对得上，取出的却是旧列表里的空占位 → 点击无反应。
    val latestBaseDisplay by rememberUpdatedState(baseDisplay)
    val latestFolders by rememberUpdatedState(folders)

    val visualDisplay = baseDisplay

    // 单元格位置追踪 — 非状态引用，不触发重组
    val cellPositions = remember { mutableStateMapOf<Int, Rect>() }
    val pageOffsetRef = remember { Array<Offset?>(1) { null } }

    fun findCellIndex(localPos: Offset): Int {
        val offset = pageOffsetRef[0] ?: Offset.Zero
        val worldPos = offset + localPos
        for ((idx, rect) in cellPositions) {
            if (rect.contains(worldPos)) return idx
        }
        return -1
    }

    // 关键：pointerInput(Unit) — 稳定 key，不会因 visualDisplay 变化而重启手势
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .onGloballyPositioned { coordinates ->
                pageOffsetRef[0] = coordinates.positionInRoot()
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val pointerId = down.id
                    val downPos = down.position.copy()
                    val startTime = System.currentTimeMillis()
                    var longPressed = false

                    // 记录按下位置的应用（读最新列表，见 latestBaseDisplay 说明）
                    val downIdx = findCellIndex(downPos)
                    if (downIdx >= 0 && downIdx < latestBaseDisplay.size) {
                        val (downApp, _) = latestBaseDisplay[downIdx]
                        if (downApp.packageName.isNotEmpty()) {
                            pressedAppId = downApp.id
                        }
                    }

                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.find { it.id == pointerId }

                        // 指针丢失 → 清理退出
                        if (change == null) {
                            pressedAppId = 0L
                            break
                        }

                        val elapsed = System.currentTimeMillis() - startTime
                        val dist = (change.position - downPos).getDistance()

                        // 移动超过 touchSlop → 用户在滑动翻页，放弃跟踪
                        if (!longPressed && dist > viewConfiguration.touchSlop) {
                            pressedAppId = 0L
                            break
                        }

                        // 长按检测（500ms）
                        if (elapsed >= 500 && !longPressed) {
                            longPressed = true
                        }

                        // 松手处理
                        if (change.changedToUp()) {
                            if (longPressed) {
                                // 长按未移动 → 弹出菜单
                                val idx = findCellIndex(downPos)
                                if (idx >= 0 && idx < latestBaseDisplay.size) {
                                    val (app, isFolder) = latestBaseDisplay[idx]
                                    if (app.packageName.isNotEmpty()) {
                                        if (isFolder && app.folderId != null) {
                                            latestFolders.find { it.id == app.folderId }?.let { folder ->
                                                onFolderLongClick(folder)
                                            }
                                        } else {
                                            // 记录图标位置，空间模式的内联菜单用它做锚点
                                            cellPositions[idx]?.let { viewModel.setAppMenuAnchor(it) }
                                            onAppLongClick(app)
                                        }
                                    }
                                }
                            } else {
                                // 短按 → 点击
                                val idx = findCellIndex(downPos)
                                if (idx >= 0 && idx < latestBaseDisplay.size) {
                                    val (app, _) = latestBaseDisplay[idx]
                                    if (app.packageName.isNotEmpty()) {
                                        onAppClick(app)
                                    }
                                }
                            }
                            pressedAppId = 0L
                            break
                        }
                    }
                }
            }
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.SpaceEvenly
        ) {
            for (row in 0 until rows) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    for (col in 0 until columns) {
                        val idx = row * columns + col
                        if (idx < visualDisplay.size) {
                            val (app, isFolder) = visualDisplay[idx]
                            val isPressed = app.id == pressedAppId
                            if (app.packageName.isNotEmpty()) {
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .onGloballyPositioned { coordinates ->
                                            cellPositions[idx] = coordinates.boundsInRoot()
                                        }
                                        .semantics {
                                            onLongClick(label = "应用菜单") {
                                                if (isFolder && app.folderId != null) {
                                                    folders.find { it.id == app.folderId }
                                                        ?.let(onFolderLongClick)
                                                } else {
                                                    // 记录图标位置，空间模式的内联菜单用它做锚点
                                                    viewModel.setAppMenuAnchor(cellPositions[idx])
                                                    onAppLongClick(app)
                                                }
                                                true
                                            }
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    val folderCount = if (isFolder) {
                                        allApps.count { it.folderId == app.folderId }
                                    } else 0
                                    val folderIcons = if (isFolder) {
                                        allApps.filter { it.folderId == app.folderId }
                                            .mapNotNull { viewModel.getAppIcon(it.packageName) }
                                    } else emptyList()
                                    val displayApp = if (isFolder) {
                                        val folderName = folders.find { it.id == app.folderId }?.name ?: app.appName
                                        app.copy(appName = folderName)
                                    } else app
                                    AppIconItem(
                                        app = displayApp,
                                        icon = viewModel.getAppIcon(app.packageName),
                                        onClick = { onAppClick(app) },
                                        isPressed = isPressed,
                                        dragOffset = Offset.Zero,
                                        iconSize = iconSizeDp,
                                        showFolderBadge = isFolder,
                                        folderCount = folderCount,
                                        folderIcons = folderIcons
                                    )

                                    // Spatial Menu 锚点：与图标同尺寸、居中的 Box，
                                    // 长按菜单（Menu 浮窗）相对它弹出；无菜单时为空不拦截事件
                                    Box(modifier = Modifier.size(iconSizeDp)) {
                                        val menuFolder =
                                            if (isFolder) folders.find { it.id == app.folderId } else null
                                        when {
                                            menuFolder != null &&
                                                    uiState.contextMenuFolder?.id == menuFolder.id ->
                                                folderMenuContent(menuFolder, row >= rows - 1)
                                            !isFolder && uiState.contextMenuApp?.id == app.id ->
                                                appMenuContent(app, row >= rows - 1)
                                        }
                                    }
                                }
                            } else {
                                Spacer(
                                    Modifier
                                        .weight(1f)
                                        .onGloballyPositioned { coordinates ->
                                            cellPositions[idx] = coordinates.boundsInRoot()
                                        }
                                )
                            }
                        } else {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
                if (row < rows - 1) Spacer(Modifier.height(12.dp))
            }
        }
    }
}
