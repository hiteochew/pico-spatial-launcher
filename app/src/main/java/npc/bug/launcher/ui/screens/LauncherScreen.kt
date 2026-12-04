package npc.bug.launcher.ui.screens

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.ViewInAr
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.pico.spatial.ui.foundation.layout.zOffset
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import npc.bug.launcher.ui.components.*
import npc.bug.launcher.ui.viewmodel.LauncherUiState
import npc.bug.launcher.ui.viewmodel.LauncherViewModel

@Composable
fun LauncherScreen(
    viewModel: LauncherViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    // debug：adb 广播触发嵌入流程 / 模拟触摸（DEBUG_EMBED / DEBUG_TAP）
    androidx.compose.runtime.LaunchedEffect(Unit) {
        npc.bug.launcher.debug.DebugBridge.embeddedRequests.collect { pkg ->
            viewModel.debugLaunchEmbedded(pkg)
        }
    }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        npc.bug.launcher.debug.DebugBridge.tapRequests.collect { tap ->
            viewModel.debugTap(tap.pkg, tap.x, tap.y)
        }
    }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        npc.bug.launcher.debug.DebugBridge.resizeRequests.collect { r ->
            viewModel.debugResize(r.pkg, r.w, r.h, r.d)
        }
    }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        npc.bug.launcher.debug.DebugBridge.keyRequests.collect { k ->
            viewModel.sendEmbeddedKey(k.pkg, k.keyCode)
        }
    }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        npc.bug.launcher.debug.DebugBridge.visibilityRequests.collect { v ->
            viewModel.debugSetVisible(v.pkg, v.visible)
        }
    }

    LauncherContent(
        uiState = uiState,
        viewModel = viewModel
    )
}

@Composable
private fun LauncherContent(
    uiState: LauncherUiState,
    viewModel: LauncherViewModel
) {
    // 标签页长按菜单：记录被长按的标签页与锚点，由窗口最上层悬浮绘制
    var tabMenu by remember {
        mutableStateOf<Pair<npc.bug.launcher.data.TabEntity, androidx.compose.ui.geometry.Rect>?>(null)
    }
    // 切换模式或标签页列表变化时收起菜单
    LaunchedEffect(uiState.spaceMode, uiState.tabs.map { it.id }) { tabMenu = null }

    // 应用图标长按菜单（Spatial UI Menu 浮窗）— 网格与文件夹内共用同一份内容
    val appMenu: @Composable (npc.bug.launcher.data.AppEntity, Boolean) -> Unit = { app, positionAbove ->
        AppContextMenu(
            app = app,
            positionAbove = positionAbove,
            onDismiss = { viewModel.showContextMenu(null) },
            onOpen = {
                viewModel.launchApp(app.packageName)
                viewModel.showContextMenu(null)
            },
            onAppInfo = {
                viewModel.openAppInfo(app.packageName)
                viewModel.showContextMenu(null)
            },
            onPermissions = {
                viewModel.openPermissionSettings(app.packageName)
                viewModel.showContextMenu(null)
            },
            onStoreDetails = {
                viewModel.openStorePage(app.packageName)
                viewModel.showContextMenu(null)
            },
            onUninstall = {
                viewModel.uninstallApp(app.packageName)
                viewModel.showContextMenu(null)
            },
            onMoveToTab = {
                viewModel.showContextMenu(null)
                viewModel.showMoveToTabDialog(app.id)
            }
        )
    }

    // 文件夹图标长按菜单
    val folderMenu: @Composable (npc.bug.launcher.data.FolderEntity, Boolean) -> Unit = { folder, positionAbove ->
        FolderContextMenu(
            folder = folder,
            positionAbove = positionAbove,
            onDismiss = { viewModel.showFolderContextMenu(null) },
            onRename = {
                viewModel.showFolderRenameDialog(true, folder.id, folder.name)
                viewModel.showFolderContextMenu(null)
            },
            onDelete = {
                viewModel.deleteFolderFromMenu(folder.id)
            },
            onMoveToTab = {
                viewModel.showFolderContextMenu(null)
                viewModel.showFolderMoveToTabDialog(folder.id)
            }
        )
    }

    // 空间模式下任务中心面板由 SpaceModeContent 渲染在蓝色小纸箱上方
    val taskCenterPanel: @Composable () -> Unit = {
        TaskCenterPanel(
            onDismiss = { viewModel.showTaskCenter(false) },
            embeddedWindows = uiState.embeddedWindows,
            onEmbeddedWindowClick = { pkg ->
                viewModel.focusEmbeddedWindow(pkg)
                viewModel.showTaskCenter(false)
            },
            onEmbeddedWindowClose = { pkg -> viewModel.closeEmbeddedWindow(pkg) },
            onSystemTaskClose = { pkg -> viewModel.killRunningApp(pkg) },
            dismissedAt = { pkg -> viewModel.dismissedAt(pkg) },
            onForgetDismissed = { pkg -> viewModel.forgetDismissed(pkg) },
            // 空间模式左侧空间更窄，收窄面板避免遮挡过多箱子
            panelWidth = if (uiState.spaceMode) 260.dp else 300.dp,
            // 空间模式下固定在 3D 贴片里，高度固定
            modifier = if (uiState.spaceMode) Modifier.fillMaxSize() else Modifier
        )
    }

    // 窗口被用户拖拽缩放时，内容跟随实际可用区域自适应（两种模式共用）。
    val density = LocalDensity.current

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { size ->
                // 用户拖拽 PICO 窗口容器边缘缩放后，实际像素尺寸会变化，
                // 同步到 ViewModel，让内嵌窗口的边界钳制跟随真实可用区域。
                viewModel.updateSurfaceSize(
                    with(density) { size.width.toDp().value },
                    with(density) { size.height.toDp().value }
                )
            }
    ) {
        // ===== 大厅内容：自适应窗口大小 =====
        Box(modifier = Modifier.fillMaxSize()) {
        // Main Content
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = 40.dp)
        ) {
            // Top Time Bar
            TimeBar(
                timeString = uiState.timeString,
                dateString = uiState.dateString,
                onTaskCenterClick = { viewModel.showTaskCenter(!uiState.showTaskCenter) },
                showTaskPanel = uiState.showTaskCenter && !uiState.spaceMode,
                onDismissTaskPanel = { viewModel.showTaskCenter(false) },
                embeddedWindows = uiState.embeddedWindows,
                onEmbeddedWindowClick = { pkg ->
                    viewModel.focusEmbeddedWindow(pkg)
                    viewModel.showTaskCenter(false)
                },
                onEmbeddedWindowClose = { pkg -> viewModel.closeEmbeddedWindow(pkg) },
                onSystemTaskClose = { pkg -> viewModel.killRunningApp(pkg) },
                dismissedAt = { pkg -> viewModel.dismissedAt(pkg) },
                onForgetDismissed = { pkg -> viewModel.forgetDismissed(pkg) },
                showBar = !uiState.spaceMode
            )
            
            if (uiState.spaceMode) {
                // ===== 空间模式：标签页 = 3D 纸皮箱 =====
                SpaceModeContent(
                    tabs = uiState.tabs,
                    selectedTabId = uiState.selectedTabId,
                    apps = uiState.apps,
                    folders = uiState.folders,
                    viewModel = viewModel,
                    onSelectTab = { viewModel.selectTab(it) },
                    timeString = uiState.timeString,
                    dateString = uiState.dateString,
                    showTaskCenter = uiState.showTaskCenter,
                    onTaskCenterClick = { viewModel.showTaskCenter(!uiState.showTaskCenter) },
                    taskCenterPanel = taskCenterPanel,
                    appMenuContent = appMenu,
                    folderMenuContent = folderMenu,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                )
            } else {
                // ===== 列表模式：搜索框 + 标签栏 + 图标网格 =====
                Spacer(modifier = Modifier.height(8.dp))
                SearchBar(
                    query = uiState.searchQuery,
                    onQueryChange = { viewModel.updateSearchQuery(it) },
                    onClose = { viewModel.updateSearchQuery("") }
                )

                Spacer(modifier = Modifier.height(16.dp))

                TabBar(
                    tabs = uiState.tabs,
                    selectedTabId = uiState.selectedTabId,
                    isEditing = false,
                    onTabClick = { viewModel.selectTab(it) },
                    onAddTabClick = { viewModel.showAddTabDialog(true) },
                    onTabLongPress = { tab, anchor -> tabMenu = tab to anchor },
                    onReorderTabs = { from, to -> viewModel.reorderTabs(from, to) }
                )

                Spacer(modifier = Modifier.height(8.dp))

                // 搜索时筛选应用，否则正常显示
                val displayApps = if (uiState.searchQuery.isNotEmpty()) {
                    uiState.searchApps
                } else {
                    uiState.apps
                }
                val displayFolders = if (uiState.searchQuery.isNotEmpty()) {
                    emptyList()
                } else {
                    uiState.folders
                }

                // Icon Grid with Pager
                IconGridWithPager(
                    apps = displayApps,
                    folders = displayFolders,
                    onAppClick = { app ->
                        // 普通 app：启动；folder 代表：打开 folder
                        if (app.folderId != null) {
                            viewModel.openFolder(app.folderId)
                        } else {
                            viewModel.launchApp(app.packageName)
                        }
                    },
                    onAppLongClick = { app ->
                        viewModel.showContextMenu(app)
                    },
                    onFolderLongClick = { folder ->
                        viewModel.showFolderContextMenu(folder)
                    },
                    viewModel = viewModel,
                    // 长按菜单：Spatial UI Menu 浮窗，锚定在被长按的图标上弹出
                    appMenuContent = appMenu,
                    folderMenuContent = folderMenu
                )
            }
        }
        
        // 右下角操作按钮（空间模式下浮到箱子之前，与左侧仪表盘同一深度层）
        Row(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(20.dp)
                .zOffset { if (uiState.spaceMode) 320.dp.toPx() else 0f },
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // 新建标签页（= 新增一个纸皮箱）
            var addHovered by remember { mutableStateOf(false) }
            val addHoverZ by animateDpAsState(
                targetValue = if (addHovered) 12.dp else 0.dp,
                label = "addHoverZ"
            )
            FloatingActionButton(
                onClick = { viewModel.showAddTabDialog(true) },
                shape = CircleShape,
                elevation = FloatingActionButtonDefaults.elevation(
                    defaultElevation = 0.dp,
                    pressedElevation = 0.dp,
                    hoveredElevation = 0.dp,
                    focusedElevation = 0.dp
                ),
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .zOffset { addHoverZ.toPx() }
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
                    },
                containerColor = Color.White.copy(alpha = 0.35f),
                contentColor = Color.White
            ) {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = "新建标签页",
                    tint = Color.Black
                )
            }

            // 切换列表模式 / 空间模式（纸皮箱）
            var modeHovered by remember { mutableStateOf(false) }
            val modeHoverZ by animateDpAsState(
                targetValue = if (modeHovered) 12.dp else 0.dp,
                label = "modeHoverZ"
            )
            FloatingActionButton(
                onClick = { viewModel.toggleSpaceMode() },
                shape = CircleShape,
                elevation = FloatingActionButtonDefaults.elevation(
                    defaultElevation = 0.dp,
                    pressedElevation = 0.dp,
                    hoveredElevation = 0.dp,
                    focusedElevation = 0.dp
                ),
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .zOffset { modeHoverZ.toPx() }
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent()
                                when (event.type) {
                                    PointerEventType.Enter -> modeHovered = true
                                    PointerEventType.Exit -> modeHovered = false
                                    else -> {}
                                }
                            }
                        }
                    },
                containerColor = Color.White.copy(alpha = 0.35f),
                contentColor = Color.White
            ) {
                Icon(
                    imageVector = if (uiState.spaceMode) {
                        Icons.Default.GridView
                    } else {
                        Icons.Default.ViewInAr
                    },
                    contentDescription = if (uiState.spaceMode) "切换到列表模式" else "切换到空间模式",
                    tint = Color.Black
                )
            }

            // 刷新应用列表按钮
            var refreshHovered by remember { mutableStateOf(false) }
            val refreshHoverZ by animateDpAsState(
                targetValue = if (refreshHovered) 12.dp else 0.dp,
                label = "refreshHoverZ"
            )
            FloatingActionButton(
                onClick = { viewModel.refreshApps() },
                shape = CircleShape,
                elevation = FloatingActionButtonDefaults.elevation(
                    defaultElevation = 0.dp,
                    pressedElevation = 0.dp,
                    hoveredElevation = 0.dp,
                    focusedElevation = 0.dp
                ),
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .zOffset { refreshHoverZ.toPx() }
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent()
                                when (event.type) {
                                    PointerEventType.Enter -> refreshHovered = true
                                    PointerEventType.Exit -> refreshHovered = false
                                    else -> {}
                                }
                            }
                        }
                    },
                containerColor = Color.White.copy(alpha = 0.35f),
                contentColor = Color.White
            ) {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = "Refresh apps",
                    tint = Color.Black
                )
            }
        }
        
        // Task Center / Notification 面板挂在 TimeBar 下方（大厅盒内）。
        // 内嵌窗口层、ControlCenter、Settings 三个层级统一放在大厅盒之后
        // （见本函数末尾），保证控制中心/设置永远盖在窗口黑色画面之上。

        // 长按菜单（App / Folder）已改为 Spatial UI Menu 浮窗，
        // 锚定在图标网格中被长按的图标上弹出（见 IconGridWithPager 的 appMenuContent / folderMenuContent）

        // 空间模式：应用长按菜单在窗口内容层内联绘制，既能和列表面板同层又不会产生浮窗底影
        if (uiState.spaceMode) {
            val menuApp = uiState.contextMenuApp
            val anchor = uiState.appMenuAnchor
            if (menuApp != null && anchor != null) {
                InlineAppContextMenu(
                    app = menuApp,
                    anchor = anchor,
                    // 比应用列表面板（200dp）更靠前，避免 z 轴重叠
                    modifier = Modifier.zOffset { 340.dp.toPx() },
                    onDismiss = { viewModel.showContextMenu(null) },
                    onOpen = {
                        viewModel.launchApp(menuApp.packageName)
                        viewModel.showContextMenu(null)
                    },
                    onAppInfo = {
                        viewModel.openAppInfo(menuApp.packageName)
                        viewModel.showContextMenu(null)
                    },
                    onPermissions = {
                        viewModel.openPermissionSettings(menuApp.packageName)
                        viewModel.showContextMenu(null)
                    },
                    onStoreDetails = {
                        viewModel.openStorePage(menuApp.packageName)
                        viewModel.showContextMenu(null)
                    },
                    onUninstall = {
                        viewModel.uninstallApp(menuApp.packageName)
                        viewModel.showContextMenu(null)
                    },
                    onMoveToTab = {
                        viewModel.showContextMenu(null)
                        viewModel.showMoveToTabDialog(menuApp.id)
                    }
                )
            }
        }

        // ===== 列表模式：标签页长按菜单（悬浮层，不挤压应用网格）=====
        val tabMenuState = tabMenu
        if (tabMenuState != null && !uiState.spaceMode) {
            val (menuTab, anchor) = tabMenuState
            InlineTabContextMenu(
                tabName = menuTab.name,
                isDefaultTab = uiState.tabs.firstOrNull()?.id == menuTab.id,
                anchor = anchor,
                onRename = {
                    tabMenu = null
                    viewModel.showRenameDialog(true, menuTab.id)
                },
                onDelete = {
                    tabMenu = null
                    viewModel.deleteTab(menuTab.id)
                },
                onDismiss = { tabMenu = null }
            )
        }

        // Add Tab Dialog
        AddTabDialog(
            show = uiState.showAddTabDialog,
            onDismiss = { viewModel.showAddTabDialog(false) },
            onConfirm = { name -> viewModel.addTab(name) },
            // 空间模式改为窗口内容层内联绘制，既能前移又不产生浮窗底影
            modifier = if (uiState.spaceMode) Modifier.zOffset { 220.dp.toPx() } else Modifier,
            inline = uiState.spaceMode
        )
        
        // Rename Dialog
        RenameDialog(
            show = uiState.showRenameDialog,
            currentName = uiState.renameValue,
            onDismiss = { viewModel.showRenameDialog(false) },
            onConfirm = { name -> viewModel.renameTab(name) },
            // 空间模式改为窗口内容层内联绘制，既能前移又不产生浮窗底影
            modifier = if (uiState.spaceMode) Modifier.zOffset { 220.dp.toPx() } else Modifier,
            inline = uiState.spaceMode
        )

        // Move to Tab Dialog
        if (uiState.showMoveToTabDialog) {
            val pendingAppId = uiState.pendingMoveAppId
            val pendingFolderId = uiState.pendingMoveFolderId
            if (pendingAppId != null || pendingFolderId != null) {
                MoveToTabDialog(
                    tabs = uiState.tabs.filter { it.id != uiState.selectedTabId },
                    onTabSelected = { tabId ->
                        if (pendingAppId != null) {
                            viewModel.moveAppToTab(pendingAppId, tabId)
                        } else if (pendingFolderId != null) {
                            viewModel.moveFolderToTab(pendingFolderId, tabId)
                        }
                    },
                    onDismiss = { viewModel.hideMoveToTabDialog() },
                    // 空间模式改为窗口内容层内联绘制：可点击任意空白处关闭，且不会产生浮窗底影
                    modifier = if (uiState.spaceMode) Modifier.zOffset { 360.dp.toPx() } else Modifier,
                    inline = uiState.spaceMode
                )
            }
        }

        // Folder View（文件夹内容弹窗 — 宽度 70% 居中、白色半透明空间弹窗）
        uiState.openedFolderId?.let { folderId ->
            val folder = uiState.folders.find { it.id == folderId }
            val folderApps = uiState.apps.filter { it.folderId == folderId }
            if (folder != null) {
                FolderView(
                    folder = folder,
                    apps = folderApps,
                    viewModel = viewModel,
                    onDismiss = { viewModel.openFolder(null) },
                    onAppClick = { app ->
                        viewModel.launchApp(app.packageName)
                        viewModel.openFolder(null)
                    },
                    onAppLongClick = { app ->
                        // 菜单锚定在文件夹内图标上弹出（Menu 为高层级空间浮窗），不关闭文件夹
                        viewModel.showContextMenu(app)
                    },
                    onRenameFolder = { name ->
                        viewModel.updateFolderName(folderId, name)
                    },
                    appMenuContent = appMenu
                )
            }
        }
        } // ===== 大厅盒（1080x720）结束 =====

        // ===== 启动台内维护的 2D 应用窗口层（多窗口同屏显示）=====
        // 挂在 1920x1440 外层表面上：窗口溢出大厅边缘后仍在表面内，
        // 不会被合成器裁剪、手柄/按钮射线仍可命中；位置与尺寸由 ViewModel 钳制。
        uiState.embeddedWindows.forEach { window ->
            key(window.packageName) {
                EmbeddedAppWindow(
                    window = window,
                    manager = viewModel.getEmbeddedAppManager(),
                    onClose = { viewModel.closeEmbeddedWindow(window.packageName) },
                    onOffsetDrag = { dx, dy ->
                        viewModel.updateWindowOffset(window.packageName, dx, dy)
                    },
                    onZDrag = { deltaY ->
                        viewModel.adjustWindowZ(window.packageName, deltaY)
                    },
                    onZDragEnd = { finalZ ->
                        viewModel.updateWindowZ(window.packageName, finalZ)
                    },
                    onResize = { dx, dy, corner ->
                        viewModel.handleCornerResize(window.packageName, dx, dy, corner)
                    },
                    onFitToContent = { pkg, cw, ch ->
                        viewModel.fitEmbeddedWindowToContent(pkg, cw, ch)
                    }
                )
            }
        }
    }
}

