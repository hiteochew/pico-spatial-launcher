package npc.bug.launcher.ui.viewmodel

import android.content.Context
import android.graphics.drawable.Drawable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import npc.bug.launcher.data.AppEntity
import npc.bug.launcher.data.FolderEntity
import npc.bug.launcher.data.LauncherRepository
import npc.bug.launcher.data.TabEntity
import npc.bug.launcher.manager.AppInfo
import npc.bug.launcher.manager.AppManager
import npc.bug.launcher.manager.EmbeddedAppManager
import npc.bug.launcher.manager.FloatingWindowManager
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * 启动台内嵌窗口状态 —— 每个 2D 应用窗口在启动台内独立维护 XYZ 位置与尺寸
 */
data class EmbeddedWindowState(
    val packageName: String,
    val appName: String,
    val x: Float = 0f,       // X 轴偏移 (dp)
    val y: Float = 0f,       // Y 轴偏移 (dp)
    val z: Float = Z_DEFAULT, // Z 轴偏移 (dp)，空间浮起深度
    val width: Float = 900f,
    val height: Float = 600f
) {
    companion object {
        const val Z_MIN = 0f
        /** 空间浮起最大深度 (dp)：可推到很远 / 拉到贴脸很近 */
        const val Z_MAX = 600f
        const val Z_DEFAULT = 48f
        /** Z 拖拽灵敏度（每 px 手势对应的 dp 深度变化） */
        const val Z_DRAG_FACTOR = 1.6f

        // ===== 大厅与可绘制表面尺寸 =====
        // 大厅内容（图标/时间栏）保持 1080x720，居中放在 1920x1440 的透明表面内，
        // 四周多出的透明边距让内嵌窗口溢出时依然可见、可交互（由 Manifest 的
        // pico.spatial.windowcontainer.defaultsize=1920x1440 提供实际像素面）。
        const val HALL_WIDTH = 1080f
        const val HALL_HEIGHT = 720f
        const val SURFACE_WIDTH = 1920f
        const val SURFACE_HEIGHT = 1440f

        /** 窗口与表面边缘至少保留的距离，保证四角手柄/工具栏不会掉出可操作区 */
        const val EDGE_MARGIN = 24f

        const val MIN_WIDTH = 160f
        const val MIN_HEIGHT = 120f
        val MAX_WIDTH get() = SURFACE_WIDTH - EDGE_MARGIN * 2f
        val MAX_HEIGHT get() = SURFACE_HEIGHT - EDGE_MARGIN * 2f
    }
}

data class LauncherUiState(
    val apps: List<AppEntity> = emptyList(),
    val folders: List<FolderEntity> = emptyList(),
    val tabs: List<TabEntity> = emptyList(),
    val selectedTabId: Long = 0,
    val isLoading: Boolean = true,
    val isEditing: Boolean = false,
    val searchQuery: String = "",
    val searchResults: List<AppInfo> = emptyList(),
    val searchApps: List<AppEntity> = emptyList(),
    val showSearch: Boolean = false,
    val showControlCenter: Boolean = false,
    val showTaskCenter: Boolean = false,
    val showNotificationCenter: Boolean = false,
    val timeString: String = "",
    val dateString: String = "",
    val showAddTabDialog: Boolean = false,
    val showRenameDialog: Boolean = false,
    val renameValue: String = "",
    val contextMenuApp: AppEntity? = null,
    val contextMenuFolder: FolderEntity? = null,
    // 空间模式下内联应用菜单的锚点（长按图标在窗口根坐标中的位置）
    val appMenuAnchor: androidx.compose.ui.geometry.Rect? = null,
    val showFolderDialog: Boolean = false,
    val folderName: String = "",
    val openedFolderId: Long? = null,
    val _pendingRenameTabId: Long? = null,
    val _pendingRenameFolderId: Long? = null,
    val pendingMoveAppId: Long? = null,
    val pendingMoveFolderId: Long? = null,
    val showMoveToTabDialog: Boolean = false,
    val showSettings: Boolean = false,
    /** 空间模式：每个标签页以 3D 纸皮箱展示（默认关闭，使用传统列表模式） */
    val spaceMode: Boolean = false,
    /** 启动台内维护的 2D 应用窗口列表（支持多窗口同屏显示） */
    val embeddedWindows: List<EmbeddedWindowState> = emptyList()
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class LauncherViewModel @Inject constructor(
    private val repository: LauncherRepository,
    private val appManager: AppManager,
    private val embeddedAppManager: EmbeddedAppManager,
    private val floatingWindowManager: FloatingWindowManager,
    @ApplicationContext private val context: Context
) : ViewModel() {

    /** 任务中心里用户手动点 × 关闭的包 → 关闭时间戳，用于抑制宽限期内的重复出现 */
    private val dismissedTasks = java.util.concurrent.ConcurrentHashMap<String, Long>()

    // 实际窗口表面尺寸（dp），由 LauncherScreen 的 onSizeChanged 动态更新。
    // 用户拖拽 PICO 窗口容器边缘缩放后，这些值会同步变化，
    // 内嵌窗口的位移/缩放钳制范围始终跟随当前真实可用区域。
    private var surfaceWidthDp: Float = EmbeddedWindowState.SURFACE_WIDTH
    private var surfaceHeightDp: Float = EmbeddedWindowState.SURFACE_HEIGHT

    private val _uiState = MutableStateFlow(LauncherUiState())
    val uiState: StateFlow<LauncherUiState> = _uiState.asStateFlow()

    // 按标签页缓存应用/文件夹，避免每次切换纸箱都等待数据库查询
    private val appsCache = java.util.concurrent.ConcurrentHashMap<Long, List<AppEntity>>()
    private val foldersCache = java.util.concurrent.ConcurrentHashMap<Long, List<FolderEntity>>()
    private var appsJob: kotlinx.coroutines.Job? = null
    private var foldersJob: kotlinx.coroutines.Job? = null

    init {
        initTime()
        initSpaceMode()
        loadTabs()
        observeRemoteCaptureEnd()
        // scanApps 在 loadTabs 的 collect 回调中触发，确保 selectedTabId 已就绪
    }

    /** 远端捕获被动结束（应用崩溃/容器销毁）→ 自动移除嵌入卡片，解除启动去重 */
    private fun observeRemoteCaptureEnd() {
        viewModelScope.launch {
            embeddedAppManager.endedPackages.collect { pkg ->
                _uiState.update { state ->
                    state.copy(
                        embeddedWindows = state.embeddedWindows.filter { it.packageName != pkg }
                    )
                }
            }
        }
    }

    private fun initTime() {
        viewModelScope.launch {
            while (true) {
                val calendar = java.util.Calendar.getInstance()
                val timeStr = String.format("%02d:%02d", 
                    calendar.get(java.util.Calendar.HOUR_OF_DAY), 
                    calendar.get(java.util.Calendar.MINUTE))
                val dateStr = String.format("%d月%d日 %s", 
                    calendar.get(java.util.Calendar.MONTH) + 1,
                    calendar.get(java.util.Calendar.DAY_OF_MONTH),
                    getDayOfWeek(calendar.get(java.util.Calendar.DAY_OF_WEEK))
                )
                _uiState.update { it.copy(timeString = timeStr, dateString = dateStr) }
                kotlinx.coroutines.delay(1000 * 30)
            }
        }
    }

    private fun getDayOfWeek(day: Int): String {
        return when (day) {
            java.util.Calendar.MONDAY -> "周一"
            java.util.Calendar.TUESDAY -> "周二"
            java.util.Calendar.WEDNESDAY -> "周三"
            java.util.Calendar.THURSDAY -> "周四"
            java.util.Calendar.FRIDAY -> "周五"
            java.util.Calendar.SATURDAY -> "周六"
            java.util.Calendar.SUNDAY -> "周日"
            else -> ""
        }
    }

    private var tabsLoaded = false

    private fun loadTabs() {
        viewModelScope.launch {
            repository.getAllTabs().collect { tabs ->
                val selectedTabId = _uiState.value.selectedTabId
                    .takeIf { it != 0L }
                    ?: tabs.firstOrNull()?.id ?: 0L
                _uiState.update { it.copy(tabs = tabs, selectedTabId = selectedTabId) }
                // 后台预热各标签页缓存，空间模式下开箱即时显示
                preloadTabCaches(tabs)
                if (selectedTabId != 0L) {
                    loadAppsForTab(selectedTabId)
                    loadFoldersForTab(selectedTabId)
                    // 首次加载：DB 有数据就直接用，DB 空才扫描系统安装应用
                    if (!tabsLoaded) {
                        tabsLoaded = true
                        val count = repository.countApps()
                        if (count == 0) {
                            // 首次安装/清空数据后：扫描安装应用并写入 DB
                            scanApps()
                        }
                    }
                }
            }
        }
    }

    private fun loadAppsForTab(tabId: Long) {
        appsJob?.cancel()
        appsJob = viewModelScope.launch {
            repository.getAppsByTab(tabId).collect { apps ->
                appsCache[tabId] = apps
                if (_uiState.value.selectedTabId == tabId) {
                    _uiState.update { it.copy(apps = apps, isLoading = false) }
                }
            }
        }
    }

    private fun loadFoldersForTab(tabId: Long) {
        foldersJob?.cancel()
        foldersJob = viewModelScope.launch {
            repository.getFoldersByTab(tabId).collect { folders ->
                foldersCache[tabId] = folders
                if (_uiState.value.selectedTabId == tabId) {
                    _uiState.update { it.copy(folders = folders) }
                }
            }
        }
    }

    /** 后台预加载所有标签页的应用/文件夹，首次打开任意纸箱即可立刻展示 */
    private fun preloadTabCaches(tabs: List<TabEntity>) {
        viewModelScope.launch {
            tabs.forEach { tab ->
                if (!appsCache.containsKey(tab.id)) {
                    runCatching { appsCache[tab.id] = repository.getAppsByTab(tab.id).first() }
                }
                if (!foldersCache.containsKey(tab.id)) {
                    runCatching { foldersCache[tab.id] = repository.getFoldersByTab(tab.id).first() }
                }
            }
        }
    }

    /**
     * 增量同步系统应用到数据库。
     * - 新安装的应用 → 添加到当前标签页
     * - 已卸载的应用 → 从数据库删除
     * - 应用名/图标变化 → 更新
     * - 软删除的应用重新安装 → 恢复
     */
    private suspend fun scanApps() {
        appManager.scanInstalledApps()
        val installedApps = appManager.getInstalledAppsList()
        val installedPackages = installedApps.map { it.packageName }.toSet()
        val tabId = _uiState.value.selectedTabId

        // 1. 数据库中已有应用 → 检查是否需要更新
        val dbApps = repository.getAllAppsOnce()
        val dbPackageMap = dbApps.associateBy { it.packageName }

        for (appInfo in installedApps) {
            val existing = dbPackageMap[appInfo.packageName]
            if (existing != null) {
                // 应用名或图标变了 → 更新
                if (existing.appName != appInfo.appName) {
                    repository.updateApp(
                        existing.copy(
                            appName = appInfo.appName,
                            icon = appManager.getAppIconByteArray(appInfo.packageName)
                        )
                    )
                }
            } else {
                // 不在数据库 → 检查是否有软删除记录
                val softDeleted = repository.getAppByPackageIncludeSoftDeleted(appInfo.packageName)
                if (softDeleted != null) {
                    repository.restoreSoftDeletedApp(softDeleted.id)
                    repository.updateApp(
                        softDeleted.copy(
                            appName = appInfo.appName,
                            icon = appManager.getAppIconByteArray(appInfo.packageName)
                        )
                    )
                } else {
                    // 全新应用 → 插入
                    val maxPos = repository.getMaxPositionForTab(tabId) ?: 0
                    repository.insertApp(
                        AppEntity(
                            packageName = appInfo.packageName,
                            appName = appInfo.appName,
                            icon = appManager.getAppIconByteArray(appInfo.packageName),
                            tabId = tabId,
                            position = maxPos + 1
                        )
                    )
                }
            }
        }

        // 2. 数据库中存在但系统已卸载的应用 → 删除
        for (dbApp in dbApps) {
            if (dbApp.packageName !in installedPackages && dbApp.packageName.isNotEmpty()) {
                repository.deleteApp(dbApp)
            }
        }
    }

    /** 列表模式 / 空间模式（纸皮箱）切换，并记住用户选择 */
    fun toggleSpaceMode() {
        val next = !_uiState.value.spaceMode
        _uiState.update { it.copy(spaceMode = next) }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_SPACE_MODE, next)
            .apply()
    }

    /** 恢复上次的模式选择 */
    private fun initSpaceMode() {
        val saved = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_SPACE_MODE, false)
        if (saved) _uiState.update { it.copy(spaceMode = true) }
    }

    private companion object {
        const val PREFS_NAME = "launcher_prefs"
        const val KEY_SPACE_MODE = "space_mode"
    }

    // Tab management
    fun selectTab(tabId: Long) {
        // 命中缓存立即切换，避免打开纸箱后等待数据库查询
        val cachedApps = appsCache[tabId]
        val cachedFolders = foldersCache[tabId]
        _uiState.update {
            it.copy(
                selectedTabId = tabId,
                isLoading = cachedApps == null,
                apps = cachedApps ?: it.apps,
                folders = cachedFolders ?: it.folders
            )
        }
        loadAppsForTab(tabId)
        loadFoldersForTab(tabId)
    }

    /**
     * 手动刷新应用列表：重新扫描已安装应用并合并到当前标签页。
     * 由右下角刷新按钮触发。
     */
    fun refreshApps() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            clearIconCache()
            appsCache.clear()
            foldersCache.clear()
            scanApps()
            loadAppsForTab(_uiState.value.selectedTabId)
            loadFoldersForTab(_uiState.value.selectedTabId)
            _uiState.update { it.copy(isLoading = false) }
        }
    }

    fun setEditing(editing: Boolean) {
        _uiState.update { it.copy(isEditing = editing) }
    }

    // App launching
    fun launchApp(packageName: String) {
        appManager.launchApp(packageName)
    }

    /**
     * 直接启动（系统管理窗口）— 现有的启动方式
     */
    fun directLaunch(app: AppEntity) {
        appManager.launchApp(app.packageName)
        _uiState.update { it.copy(contextMenuApp = null) }
    }

    /**
     * 悬浮窗启动：系统 Freeform 模式，由系统窗口管理器管理
     */
    fun floatingWindowLaunch(app: AppEntity) {
        appManager.launchInFloatingWindow(app.packageName)
        _uiState.update { it.copy(contextMenuApp = null) }
    }

    /**
     * 独立窗口启动（旧架构）：启动独立的 EmbeddedAppActivity，
     * 每个应用在一个系统级 PICO Spatial 窗口中运行，位置/缩放由系统窗口管理。
     * 作为"启动台内启动"（Compose 多窗口）之外的备选打开方式。
     */
    fun standaloneWindowLaunch(app: AppEntity) {
        _uiState.update { it.copy(contextMenuApp = null) }
        floatingWindowManager.show(app.packageName, app.appName, embeddedAppManager)
    }

    /**
     * 启动台内启动：在虚拟屏中运行应用，完全在启动台内显示。
     * 类似 VoyageOS —— 窗口由启动台自身维护，不走独立 Activity 渠道。
     * 支持多窗口同屏显示，每个窗口独立的 XYZ 空间位置。
     */
    fun launchInLauncher(app: AppEntity) {
        _uiState.update { it.copy(contextMenuApp = null) }

        // 防止重复打开同一个包（含独立窗口模式已在跑的情况，避免抢占 VirtualDisplay）
        val existing = _uiState.value.embeddedWindows.find { it.packageName == app.packageName }
        if (existing != null || embeddedAppManager.isRunning(app.packageName)) return

        // 新窗口居中叠加，微偏移避免完全重叠
        val offset = _uiState.value.embeddedWindows.size * 40f
        val newWindow = EmbeddedWindowState(
            packageName = app.packageName,
            appName = app.appName,
            x = offset,
            y = offset,
            width = 900f,
            height = 600f
        )
        _uiState.update { it.copy(embeddedWindows = it.embeddedWindows + newWindow) }
    }

    /**
     * debug 入口：按包名触发"启动台内启动"（供 adb 广播 DebugBridge 使用）。
     * 不在应用列表里的包也会直接构造实体启动。
     */
    fun debugLaunchEmbedded(packageName: String) {
        val app = _uiState.value.apps.firstOrNull { it.packageName == packageName }
            ?: AppEntity(packageName = packageName, appName = packageName, icon = ByteArray(0))
        launchInLauncher(app)
    }

    /** debug 入口：向已嵌入窗口注入一次点击（内容坐标，1080x1920） */
    fun debugTap(packageName: String, x: Float, y: Float) {
        if (x < 0f || y < 0f) return
        embeddedAppManager.forwardTouch(packageName, android.view.MotionEvent.ACTION_DOWN, x, y)
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            embeddedAppManager.forwardTouch(packageName, android.view.MotionEvent.ACTION_UP, x, y)
        }, 80)
    }

    /** debug 入口：向嵌入窗口发按键（默认 BACK=4） */
    fun sendEmbeddedKey(packageName: String, keyCode: Int) {
        embeddedAppManager.sendKeyCode(packageName, keyCode)
    }

    /** debug 入口：调整空间容器尺寸 */
    fun debugResize(packageName: String, w: Int, h: Int, d: Int) {
        if (w <= 0 || h <= 0) return
        embeddedAppManager.resizeSpatial(packageName, w, h, d)
    }

    /** debug 入口：设置嵌入应用真窗可见性（捕获冻结时恢复用） */
    fun debugSetVisible(packageName: String, visible: Boolean) {
        embeddedAppManager.setContainerVisible(packageName, visible)
    }

    /**
     * 按容器真实宽高比重排嵌入窗口（保持窗口面积）。
     *
     * 空间捕获的画面比例 = 应用窗口真实 bounds 比例（常见为手机竖屏比例），
     * 而嵌入窗口默认 900x600 横向，fit 显示时画面缩得很小、四周大片黑边。
     * 拿到容器几何后把窗口调成同比例，画面即可大幅铺满窗口；
     * 用户仍可用四角手柄自由缩放（之后比例由用户决定）。
     */
    fun fitEmbeddedWindowToContent(packageName: String, contentW: Int, contentH: Int) {
        if (contentW <= 0 || contentH <= 0) return
        _uiState.update { state ->
            state.copy(
                embeddedWindows = state.embeddedWindows.map { w ->
                    if (w.packageName == packageName) {
                        val aspect = contentW.toFloat() / contentH
                        val area = w.width * w.height
                        val newW = kotlin.math.sqrt(area * aspect)
                            .coerceIn(EmbeddedWindowState.MIN_WIDTH, maxW())
                        val newH = kotlin.math.sqrt(area / aspect)
                            .coerceIn(EmbeddedWindowState.MIN_HEIGHT, maxH())
                        w.copy(width = newW, height = newH)
                    } else w
                }
            )
        }
    }

    /** 关闭启动台内的某个窗口 */
    fun closeEmbeddedWindow(packageName: String) {
        embeddedAppManager.removeDisplay(packageName)
        embeddedAppManager.killEmbeddedApp(packageName)
        _uiState.update { it.copy(
            embeddedWindows = it.embeddedWindows.filter { w -> w.packageName != packageName }
        )}
    }

    /** 更新窗口的空间位置（XY 拖拽），钳制在透明表面内保证手柄/按钮始终可操作 */
    fun updateWindowOffset(packageName: String, dx: Float, dy: Float) {
        _uiState.update { state ->
            state.copy(
                embeddedWindows = state.embeddedWindows.map { w ->
                    if (w.packageName == packageName) {
                        w.copy(
                            x = (w.x + dx).coerceIn(clampMinX(w.width), clampMaxX(w.width)),
                            y = (w.y + dy).coerceIn(clampMinY(w.height), clampMaxY(w.height))
                        )
                    } else w
                }
            )
        }
    }

    /**
     * 任务中心：本地结束系统任务（killBackgroundProcesses，立即 + 3s 补杀）。
     * 不走 Shizuku——特权服务在部分固件上绑定必超时，不能让一次关闭卡 20 多秒。
     * 同时记录"用户已关闭"时间戳，配合 UsageEvents 抑制宽限期内的重新出现；
     * 当该应用之后再次真正回到前台（resume 时间戳更新）时自动解除抑制。
     */
    fun killRunningApp(packageName: String) {
        dismissedTasks[packageName] = System.currentTimeMillis()
        embeddedAppManager.killAppLocally(packageName)
    }

    /** 用户手动关闭的时间戳；null 表示未关闭过 */
    fun dismissedAt(packageName: String): Long? = dismissedTasks[packageName]

    /** 应用已重新启动（出现晚于关闭时间的 resume 事件），解除抑制 */
    fun forgetDismissed(packageName: String) {
        dismissedTasks.remove(packageName)
    }

    /** 将窗口提到最前（任务中心点击时聚焦） */
    fun focusEmbeddedWindow(packageName: String) {
        _uiState.update { state ->
            val wins = state.embeddedWindows
            val target = wins.find { it.packageName == packageName }
            if (target == null) state
            else state.copy(embeddedWindows = wins.filter { it.packageName != packageName } + target)
        }
    }

    /** 由 LauncherScreen 调用：窗口容器尺寸变化时更新可用区域 */
    fun updateSurfaceSize(widthDp: Float, heightDp: Float) {
        if (surfaceWidthDp != widthDp || surfaceHeightDp != heightDp) {
            surfaceWidthDp = widthDp
            surfaceHeightDp = heightDp
            // 重新钳制所有已存在窗口的位置，确保不超出新边界
            _uiState.update { state ->
                state.copy(
                    embeddedWindows = state.embeddedWindows.map { w ->
                        val cw = w.width.coerceIn(EmbeddedWindowState.MIN_WIDTH, maxW())
                        val ch = w.height.coerceIn(EmbeddedWindowState.MIN_HEIGHT, maxH())
                        w.copy(
                            width = cw,
                            height = ch,
                            x = w.x.coerceIn(clampMinX(cw), clampMaxX(cw)),
                            y = w.y.coerceIn(clampMinY(ch), clampMaxY(ch))
                        )
                    }
                )
            }
        }
    }

    private fun maxW() = surfaceWidthDp - EmbeddedWindowState.EDGE_MARGIN * 2f
    private fun maxH() = surfaceHeightDp - EmbeddedWindowState.EDGE_MARGIN * 2f
    private fun clampMinX(width: Float) =
        -(surfaceWidthDp - width) / 2f + EmbeddedWindowState.EDGE_MARGIN
    private fun clampMaxX(width: Float) =
        (surfaceWidthDp - width) / 2f - EmbeddedWindowState.EDGE_MARGIN
    private fun clampMinY(height: Float) =
        -(surfaceHeightDp - height) / 2f + EmbeddedWindowState.EDGE_MARGIN
    private fun clampMaxY(height: Float) =
        (surfaceHeightDp - height) / 2f - EmbeddedWindowState.EDGE_MARGIN

    /** 更新窗口的 Z 轴深度 */
    fun updateWindowZ(packageName: String, newZ: Float) {
        _uiState.update { state ->
            state.copy(
                embeddedWindows = state.embeddedWindows.map { w ->
                    if (w.packageName == packageName) {
                        w.copy(z = newZ.coerceIn(EmbeddedWindowState.Z_MIN, EmbeddedWindowState.Z_MAX))
                    } else w
                }
            )
        }
    }

    /**
     * Z 轴增量调整 —— 在 ViewModel 内部读当前 state，
     * 避免 Compose closure 闭包陈旧值导致快速拖拽跳变。
     * deltaY > 0 时窗口靠近用户（z 减小），deltaY < 0 时远离。
     */
    fun adjustWindowZ(packageName: String, deltaY: Float) {
        _uiState.update { state ->
            state.copy(
                embeddedWindows = state.embeddedWindows.map { w ->
                    if (w.packageName == packageName) {
                        val newZ = (w.z - deltaY * EmbeddedWindowState.Z_DRAG_FACTOR)
                            .coerceIn(EmbeddedWindowState.Z_MIN, EmbeddedWindowState.Z_MAX)
                        w.copy(z = newZ)
                    } else w
                }
            )
        }
    }

    /**
     * 应用窗口矩形（尺寸 + 位置），统一做边界钳制：
     * 尺寸 160x120 ~ 接近整个透明表面；位置保证窗口不超出表面边缘，
     * 四角手柄与底部工具栏始终可见可操作。
     */
    fun updateWindowSize(packageName: String, newW: Float, newH: Float, newX: Float? = null, newY: Float? = null) {
        _uiState.update { state ->
            state.copy(
                embeddedWindows = state.embeddedWindows.map { w ->
                    if (w.packageName == packageName) {
                        val clampedW = newW.coerceIn(EmbeddedWindowState.MIN_WIDTH, maxW())
                        val clampedH = newH.coerceIn(EmbeddedWindowState.MIN_HEIGHT, maxH())
                        w.copy(
                            width = clampedW,
                            height = clampedH,
                            x = (newX ?: w.x).coerceIn(clampMinX(clampedW), clampMaxX(clampedW)),
                            y = (newY ?: w.y).coerceIn(clampMinY(clampedH), clampMaxY(clampedH))
                        )
                    } else w
                }
            )
        }
    }

    /**
     * 根据四角手柄拖拽增量更新窗口尺寸与位置。
     * 不同角点的拖拽方向决定了宽高与偏移的调整方式，
     * 最终矩形统一交给 updateWindowSize 钳制边界。
     */
    fun handleCornerResize(
        packageName: String,
        dx: Float,
        dy: Float,
        corner: npc.bug.launcher.ui.components.ResizeCorner
    ) {
        val current = _uiState.value.embeddedWindows.find { it.packageName == packageName } ?: return
        when (corner) {
            npc.bug.launcher.ui.components.ResizeCorner.TopLeft ->
                updateWindowSize(
                    packageName,
                    newW = current.width - dx,
                    newH = current.height - dy,
                    newX = current.x + dx,
                    newY = current.y + dy
                )
            npc.bug.launcher.ui.components.ResizeCorner.TopRight ->
                updateWindowSize(
                    packageName,
                    newW = current.width + dx,
                    newH = current.height - dy,
                    newX = current.x,
                    newY = current.y + dy
                )
            npc.bug.launcher.ui.components.ResizeCorner.BottomLeft ->
                updateWindowSize(
                    packageName,
                    newW = current.width - dx,
                    newH = current.height + dy,
                    newX = current.x + dx,
                    newY = current.y
                )
            npc.bug.launcher.ui.components.ResizeCorner.BottomRight ->
                updateWindowSize(
                    packageName,
                    newW = current.width + dx,
                    newH = current.height + dy,
                    newX = current.x,
                    newY = current.y
                )
        }
    }

    // App icon retrieval — 优先从 DB 缓存读（已含图标 byte[]），
    // 避免每次渲染翻页都调 PackageManager.getApplicationIcon()（很慢）。
    private val iconCache = java.util.concurrent.ConcurrentHashMap<String, Drawable>()

    fun getAppIcon(packageName: String): Drawable? {
        // 1. 内存缓存
        iconCache[packageName]?.let { return it }

        // 2. 从 DB 的 AppEntity.icon ByteArray 解码
        val app = _uiState.value.apps.find { it.packageName == packageName }
        val bytes = app?.icon
        if (bytes != null && bytes.isNotEmpty()) {
            val drawable = bytesToDrawable(bytes)
            if (drawable != null) {
                iconCache[packageName] = drawable
                return drawable
            }
        }

        // 3. fallback：PackageManager（慢路径，只在 DB 没有时走）
        val pm = appManager.let { context.packageManager }
        val drawable = try {
            pm.getApplicationIcon(packageName)
        } catch (_: Exception) { null }
        if (drawable != null) iconCache[packageName] = drawable
        return drawable
    }

    private fun bytesToDrawable(bytes: ByteArray): Drawable? {
        return try {
            val bitmap = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            bitmap?.let { android.graphics.drawable.BitmapDrawable(context.resources, it) }
        } catch (_: Exception) { null }
    }

    /** 清除图标缓存（刷新按钮调用） */
    fun clearIconCache() { iconCache.clear() }

    // Search
    fun showSearch(show: Boolean) {
        _uiState.update { it.copy(showSearch = show, searchQuery = "", searchApps = emptyList()) }
        if (!show) {
            _uiState.update { it.copy(searchResults = emptyList()) }
        }
    }

    fun updateSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
        viewModelScope.launch {
            if (query.isNotEmpty()) {
                val results = repository.searchAllApps(query)
                _uiState.update { it.copy(searchApps = results) }
            } else {
                _uiState.update { it.copy(searchApps = emptyList()) }
            }
        }
        val results = if (query.isBlank()) {
            emptyList()
        } else {
            appManager.getInstalledAppsList().filter { 
                it.appName.contains(query, ignoreCase = true) 
            }
        }
        _uiState.update { it.copy(searchResults = results) }
    }

    // Control centers
    fun showControlCenter(show: Boolean) {
        _uiState.update { 
            it.copy(
                showControlCenter = show,
                showTaskCenter = false,
                showNotificationCenter = false
            ) 
        }
    }

    fun showTaskCenter(show: Boolean) {
        _uiState.update { 
            it.copy(
                showTaskCenter = show,
                showControlCenter = false,
                showNotificationCenter = false
            ) 
        }
    }

    fun showNotificationCenter(show: Boolean) {
        _uiState.update { 
            it.copy(
                showNotificationCenter = show,
                showControlCenter = false,
                showTaskCenter = false
            ) 
        }
    }

    // Tab CRUD
    fun showAddTabDialog(show: Boolean) {
        _uiState.update { it.copy(showAddTabDialog = show) }
    }

    fun showSettings(show: Boolean) {
        _uiState.update { it.copy(showSettings = show) }
    }

    fun getEmbeddedAppManager(): EmbeddedAppManager = embeddedAppManager

    fun addTab(name: String) {
        viewModelScope.launch {
            val maxPos = (_uiState.value.tabs.maxOfOrNull { it.position } ?: 0) + 1
            repository.insertTab(TabEntity(name = name, position = maxPos))
            _uiState.update { it.copy(showAddTabDialog = false) }
        }
    }

    fun showRenameDialog(show: Boolean, tabId: Long? = null, currentName: String = "") {
        val tab = tabId?.let { id -> _uiState.value.tabs.find { it.id == id } }
        _uiState.update {
            it.copy(
                showRenameDialog = show,
                renameValue = if (currentName.isNotEmpty()) currentName else tab?.name ?: "",
                _pendingRenameTabId = tabId,
                _pendingRenameFolderId = null
            )
        }
    }

    fun showFolderRenameDialog(show: Boolean, folderId: Long?, currentName: String = "") {
        _uiState.update {
            it.copy(
                showRenameDialog = show,
                renameValue = currentName,
                _pendingRenameTabId = null,
                _pendingRenameFolderId = folderId
            )
        }
    }

    fun renameTab(name: String) {
        viewModelScope.launch {
            val tabId = _uiState.value._pendingRenameTabId
            val folderId = _uiState.value._pendingRenameFolderId
            if (tabId != null) {
                val tab = repository.getTabById(tabId)
                if (tab != null) {
                    repository.updateTab(tab.copy(name = name))
                }
            } else if (folderId != null) {
                updateFolderName(folderId, name)
            }
            _uiState.update { it.copy(showRenameDialog = false, renameValue = "", _pendingRenameFolderId = null) }
        }
    }

    fun reorderTabs(fromIndex: Int, toIndex: Int) {
        viewModelScope.launch {
            val tabs = uiState.value.tabs.toMutableList()
            if (fromIndex in tabs.indices && toIndex in tabs.indices) {
                val item = tabs.removeAt(fromIndex)
                tabs.add(toIndex, item)
                repository.reorderTabs(tabs)
            }
        }
    }

    fun deleteTab(tabId: Long) {
        viewModelScope.launch {
            val tab = repository.getTabById(tabId)
            if (tab != null) {
                // 将所有应用（含文件夹内的）和文件夹挪到默认标签页
                val tabs = _uiState.value.tabs
                val defaultTab = tabs.firstOrNull()
                if (defaultTab != null && defaultTab.id != tabId) {
                    // 移动该标签页的直接应用
                    repository.moveTabAppsToTab(tabId, defaultTab.id)
                    // 移动该标签页文件夹内的应用
                    repository.moveAppsWithFolderToTab(tabId, defaultTab.id)
                    // 移动文件夹本身
                    repository.moveFoldersToTab(tabId, defaultTab.id)
                }
                repository.deleteTab(tab)
                if (_uiState.value.selectedTabId == tabId) {
                    _uiState.update { it.copy(selectedTabId = 0L) }
                }
            }
        }
    }

    // Context menu
    fun showContextMenu(app: AppEntity?) {
        _uiState.update { it.copy(contextMenuApp = app) }
    }

    fun setAppMenuAnchor(anchor: androidx.compose.ui.geometry.Rect?) {
        _uiState.update { it.copy(appMenuAnchor = anchor) }
    }

    fun showFolderContextMenu(folder: FolderEntity?) {
        _uiState.update { it.copy(contextMenuFolder = folder) }
    }

    fun hideApp(id: Long) {
        viewModelScope.launch {
            repository.hideApp(id)
            _uiState.update { it.copy(contextMenuApp = null) }
        }
    }

    fun removeApp(id: Long) {
        viewModelScope.launch {
            repository.removeApp(id)
            _uiState.update { it.copy(contextMenuApp = null) }
        }
    }

    // Navigation actions
    fun openAppInfo(packageName: String) {
        appManager.openAppSettings(packageName)
    }

    fun openPermissionSettings(packageName: String) {
        appManager.openPermissionSettings(packageName)
    }

    fun openStorePage(packageName: String) {
        appManager.openStorePage(packageName)
    }

    fun uninstallApp(packageName: String) {
        appManager.uninstallApp(packageName)
    }

    // Folder operations
    fun showFolderDialog(show: Boolean) {
        _uiState.update { it.copy(showFolderDialog = show, folderName = "") }
    }

    fun createFolder(app1: AppEntity, app2: AppEntity) {
        viewModelScope.launch {
            if (app1.id == app2.id) return@launch
            val tabId = _uiState.value.selectedTabId
            // 文件夹放在目标 app 的位置，不放在最前面
            val folderPos = app2.position
            val folderId = repository.insertFolder(
                FolderEntity(name = "新建文件夹", tabId = tabId, position = folderPos)
            )
            repository.moveToFolder(app1.id, folderId, 0)
            repository.moveToFolder(app2.id, folderId, 1)
        }
    }

    fun openFolder(folderId: Long?) {
        _uiState.update { it.copy(openedFolderId = folderId) }
    }

    fun updateFolderName(folderId: Long, name: String) {
        viewModelScope.launch {
            val folder = repository.getFolderById(folderId)
            if (folder != null) {
                repository.updateFolder(folder.copy(name = name))
            }
        }
    }

    fun renameFolderFromMenu(folderId: Long, name: String) {
        viewModelScope.launch {
            updateFolderName(folderId, name)
            _uiState.update { it.copy(contextMenuFolder = null) }
        }
    }

    fun deleteFolderFromMenu(folderId: Long) {
        viewModelScope.launch {
            val folder = repository.getFolderById(folderId)
            if (folder != null) {
                val tabs = _uiState.value.tabs
                val defaultTab = tabs.firstOrNull()
                if (defaultTab != null && defaultTab.id != folderId) {
                    repository.moveFolderAppsToTab(folderId, defaultTab.id)
                }
                repository.deleteFolder(folder)
            }
            _uiState.update { it.copy(contextMenuFolder = null) }
        }
    }

    fun showFolderMoveToTabDialog(folderId: Long) {
        _uiState.update { it.copy(pendingMoveFolderId = folderId, showMoveToTabDialog = true) }
    }

    fun moveFolderToTab(folderId: Long, tabId: Long) {
        viewModelScope.launch {
            repository.moveFolderToTab(folderId, tabId)
            _uiState.update { it.copy(pendingMoveFolderId = null, showMoveToTabDialog = false, contextMenuFolder = null) }
        }
    }

    // Drag and drop
    fun moveAppToPosition(appId: Long, newPosition: Int) {
        viewModelScope.launch {
            repository.updatePosition(appId, newPosition)
        }
    }

    fun moveAppToFolder(appId: Long, folderId: Long, position: Int) {
        viewModelScope.launch {
            repository.moveToFolder(appId, folderId, position)
        }
    }

    fun moveAppOutOfFolder(appId: Long, tabId: Long, position: Int) {
        viewModelScope.launch {
            repository.moveOutOfFolder(appId, tabId, position)
        }
    }

    fun showMoveToTabDialog(appId: Long) {
        _uiState.update { it.copy(pendingMoveAppId = appId, showMoveToTabDialog = true) }
    }

    fun hideMoveToTabDialog() {
        _uiState.update { it.copy(pendingMoveAppId = null, pendingMoveFolderId = null, showMoveToTabDialog = false) }
    }

    fun moveAppToTab(appId: Long, tabId: Long) {
        viewModelScope.launch {
            repository.moveAppToTab(appId, tabId)
            _uiState.update { it.copy(pendingMoveAppId = null, showMoveToTabDialog = false) }
        }
    }

    override fun onCleared() {
        super.onCleared()
        embeddedAppManager.cleanup()
    }
}
