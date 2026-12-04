package npc.bug.launcher.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures as detectTapGestures2D
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.core.ecs.CollisionComponent
import com.pico.spatial.core.ecs.DirectionalLightComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.InteractableComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.PhysicallyBasedMaterial
import com.pico.spatial.core.ecs.resource.PhysicsMaterialResource
import com.pico.spatial.core.ecs.resource.ShapeResource
import com.pico.spatial.core.ecs.resource.TextureResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector2
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.ui.design.PageControl
import com.pico.spatial.ui.design.PageControlDefaults
import com.pico.spatial.ui.foundation.content.SpatialView
import com.pico.spatial.ui.foundation.gesture.TargetEntity
import com.pico.spatial.ui.foundation.gesture.detectTapGestures
import com.pico.spatial.ui.foundation.layout.DepthAlignment
import com.pico.spatial.ui.foundation.layout.alignDepth
import com.pico.spatial.ui.foundation.layout.depth
import com.pico.spatial.ui.foundation.layout.zOffset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import npc.bug.launcher.data.AppEntity
import npc.bug.launcher.data.FolderEntity
import npc.bug.launcher.data.TabEntity
import npc.bug.launcher.ui.viewmodel.LauncherViewModel

// ===== 纸皮箱尺寸（米）=====
private const val CARTON_W = 0.108f
private const val CARTON_H = 0.072f
private const val CARTON_D = 0.082f
private const val CARTON_T = 0.006f
// 纸箱中心到窗口后平面的距离（米）：关闭的展示箱 / 被点开的前置箱
private const val CLOSED_CARTON_FORWARD = 0.05f
private const val OPENED_CARTON_FORWARD = 0.17f

private val CARTON_TILE = 150.dp
private val CARTON_ROW_BOTTOM = 132.dp
private val CARTON_GAP = 22.dp
private val ROW_GAP = 12.dp
private const val PER_ROW = 5
// 同一平面 5 列 × 2 行 = 每页 10 个，超过 10 个左右翻页
private const val PER_PAGE = PER_ROW * 2

private val PANEL_MAX_WIDTH = 720.dp
private val PANEL_MAX_HEIGHT = 400.dp

// ===== 纸箱网格资源全局共享 =====
// 原先每个箱子都在 initial 里重新生成箱体/箱盖/胶带网格，翻页时一页 10 个箱子要生成几十次，
// 标签和箱体因此出现得慢。这里只生成一次并 toGlobal()，所有箱子、多次进出空间模式都复用。
private val cartonMeshMutex = Mutex()
private var sharedCartonBodyMesh: MeshResource? = null
private var sharedCartonLidMesh: MeshResource? = null
private var sharedCartonTapeMesh: MeshResource? = null
// 材质同理：同色箱子共用一份，避免每个箱子都新建并编译一遍材质
private val sharedCartonMaterials = HashMap<Color4, PhysicallyBasedMaterial>()

private fun sharedCartonMaterial(color: Color4): PhysicallyBasedMaterial =
    synchronized(sharedCartonMaterials) {
        // toGlobal：材质不随 SpatialView 场景销毁而释放，供多次进出空间模式复用
        val cached = sharedCartonMaterials[color]
        if (cached != null && cached.valid) {
            cached
        } else {
            cartonMaterial(color).also {
                it.toGlobal()
                sharedCartonMaterials[color] = it
            }
        }
    }

// 已生成且仍有效时直接同步返回，避免每个箱子都切一次 IO 线程 + 排队等锁，
// 否则翻回第一页时 10 个箱子会一个接一个地出现。
private fun cachedCartonMeshes(): Triple<MeshResource, MeshResource, MeshResource>? {
    val body = sharedCartonBodyMesh
    val lid = sharedCartonLidMesh
    val tape = sharedCartonTapeMesh
    return if (body?.valid == true && lid?.valid == true && tape?.valid == true) {
        Triple(body, lid, tape)
    } else {
        null
    }
}

private suspend fun sharedCartonMeshes(): Triple<MeshResource, MeshResource, MeshResource> {
    cachedCartonMeshes()?.let { return it }
    return cartonMeshMutex.withLock {
        cachedCartonMeshes() ?: withContext(Dispatchers.IO) {
            // toGlobal：共享网格转为全局资源，否则会在 SpatialView 场景销毁时被自动释放，
            // 再次进入空间模式复用时就会抛 “closed MeshResource” 崩溃
            val body = sharedCartonBodyMesh?.takeIf { it.valid }
                ?: MeshResource.createWithMeshModel(
                    model = cartonBodyMesh(),
                    name = "carton_body"
                ).also { it.toGlobal(); sharedCartonBodyMesh = it }
            val lid = sharedCartonLidMesh?.takeIf { it.valid }
                ?: MeshResource.createBox(Vector3(CARTON_W / 2f, 0.005f, CARTON_D))
                    .also { it.toGlobal(); sharedCartonLidMesh = it }
            val tape = sharedCartonTapeMesh?.takeIf { it.valid }
                ?: MeshResource.createBox(Vector3(CARTON_W * 0.10f, 0.0016f, CARTON_D * 1.02f))
                    .also { it.toGlobal(); sharedCartonTapeMesh = it }
            Triple(body, lid, tape)
        }
    }
}

/**
 * 空间模式：每个标签页 = 一个可点击的 3D 纸皮箱。
 * - 左下角是 3D 数字时钟仪表盘 + 任务中心入口
 * - 箱子每排 5 个，可多排
 * - 点击箱子任意位置 → 顶部沿中间胶带左右双开 → 正上方弹出应用列表
 */
@Composable
fun SpaceModeContent(
    tabs: List<TabEntity>,
    selectedTabId: Long,
    apps: List<AppEntity>,
    folders: List<FolderEntity>,
    viewModel: LauncherViewModel,
    onSelectTab: (Long) -> Unit,
    timeString: String = "",
    dateString: String = "",
    showTaskCenter: Boolean = false,
    onTaskCenterClick: () -> Unit = {},
    taskCenterPanel: @Composable () -> Unit = {},
    appMenuContent: @Composable (AppEntity, Boolean) -> Unit = { _, _ -> },
    folderMenuContent: @Composable (FolderEntity, Boolean) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier
) {
    var openTabId by remember { mutableStateOf<Long?>(null) }
    var menuTabId by remember { mutableStateOf<Long?>(null) }

    // 标签页被删除时收起对应的箱子 / 长按菜单
    LaunchedEffect(tabs) {
        if (openTabId != null && tabs.none { it.id == openTabId }) openTabId = null
        if (menuTabId != null && tabs.none { it.id == menuTabId }) menuTabId = null
    }

    // 打开任务中心时收起箱子，避免两个面板重叠
    LaunchedEffect(showTaskCenter) {
        if (showTaskCenter) {
            openTabId = null
            menuTabId = null
        }
    }

    val openedTab = tabs.find { it.id == openTabId }
    val menuTab = tabs.find { it.id == menuTabId }

    // 进入空间模式就先备好共享网格，箱子组合时直接复用，避免首次出现时排队生成
    LaunchedEffect(Unit) {
        runCatching { sharedCartonMeshes() }
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        // 每页最多 10 个（5 列 × 2 行，同一平面两排）；超过 10 个左右翻页
        val pages: List<List<TabEntity>> =
            if (tabs.isEmpty()) listOf(emptyList()) else tabs.chunked(PER_PAGE)
        val pageRows: List<List<List<TabEntity>>> = pages.map { it.chunked(PER_ROW) }
        val pagerState = rememberPagerState(pageCount = { pages.size.coerceAtLeast(1) })
        val scope = rememberCoroutineScope()

        // 翻页时收起箱子/菜单
        LaunchedEffect(pagerState.currentPage) {
            openTabId = null
            menuTabId = null
        }
        // 标签页减少导致页码越界时回退
        LaunchedEffect(pages.size) {
            if (pagerState.currentPage > pages.lastIndex) {
                pagerState.scrollToPage(pages.lastIndex.coerceAtLeast(0))
            }
        }

        fun gridHeightOf(pageIndex: Int): Dp {
            val rows = pageRows.getOrNull(pageIndex)?.size ?: 1
            return CARTON_TILE * rows.toFloat() + ROW_GAP * (rows - 1).coerceAtLeast(0).toFloat()
        }

        val panelWidth: Dp = minOf(PANEL_MAX_WIDTH, maxWidth - 48.dp).coerceAtLeast(240.dp)

        // 被打开的箱子从展示架移到前方“操作台”（居中），列表固定三行
        val openIndex = tabs.indexOfFirst { it.id == openTabId }
        val openPage = if (openIndex >= 0) openIndex / PER_PAGE else -1
        val panelOffset = 0.dp
        val panelBottom: Dp = CARTON_ROW_BOTTOM + CARTON_TILE + 16.dp
        val panelHeight: Dp = minOf(
            PANEL_MAX_HEIGHT,
            (maxHeight - panelBottom - 8.dp).coerceAtLeast(220.dp)
        )
        val gridRows: Int = 3
        val panelIconMax: Dp = 56.dp
        // 关闭的纸箱在 CartonModel 内做深度补偿贴回窗口后平面；打开后的纸箱保持默认深度
        val cartonZ = 0.dp
        val panelZ = 200.dp
        val openedCartonZ = 0.dp

        // 点击空白区域 → 收起箱子与菜单
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) {
                    openTabId = null
                    menuTabId = null
                }
        )

        // ===== 统一光源：整页共用一盏灯，避免灯数量随箱子数叠加 =====
        SpatialView(
            modifier = Modifier.size(1.dp),
            initial = { content, _ ->
                val light = Entity()
                light.components.set(
                    DirectionalLightComponent(Color4(1f, 0.97f, 0.92f, 1f), 5000f)
                )
                light.components[TransformComponent::class.java]
                    ?.setEulerAngles(EulerAngles(pitch = -55f, yaw = -20f, roll = 0f))
                content.addEntity(light)
            }
        )

        // ===== 纸皮箱：每页 5 列 × 2 行，同一平面；超过 10 个左右翻页 =====
        val pageWidth: Dp = CARTON_TILE * PER_ROW + CARTON_GAP * (PER_ROW - 1)
        val availableWidth = maxWidth
        HorizontalPager(
            state = pagerState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .offset(y = -CARTON_ROW_BOTTOM)
                .width(pageWidth)
                .height(gridHeightOf(pagerState.currentPage)),
            userScrollEnabled = pages.size > 1,
            // 预组合相邻页：翻页再翻回来时箱子已在，无需重新创建
            beyondViewportPageCount = 1
        ) { pageIndex ->
            val pageTabs = pageRows.getOrElse(pageIndex) { emptyList() }
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(ROW_GAP, Alignment.Bottom),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                pageTabs.forEachIndexed { rowIndex, rowTabs ->
                    val rowWidth = CARTON_TILE * rowTabs.size +
                        CARTON_GAP * (rowTabs.size - 1).coerceAtLeast(0)
                    val rowLeft = (availableWidth - pageWidth) / 2 + (pageWidth - rowWidth) / 2
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(CARTON_GAP),
                        verticalAlignment = Alignment.Bottom
                    ) {
                        rowTabs.forEach { tab ->
                            // 被拿上操作台的箱子，展示架上留空位
                            if (tab.id == openTabId) {
                                Spacer(Modifier.size(CARTON_TILE))
                            } else {
                                CartonTab(
                                    name = tab.name,
                                    open = false,
                                    selected = tab.id == selectedTabId,
                                    baseZ = cartonZ,
                                    onClick = {
                                        menuTabId = null
                                        if (openTabId == tab.id) {
                                            openTabId = null
                                        } else {
                                            onSelectTab(tab.id)
                                            openTabId = tab.id
                                        }
                                    },
                                    onLongClick = {
                                        openTabId = null
                                        menuTabId = tab.id
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }

        // ===== 前方操作台：被打开的箱子前移并开盖 =====
        if (openedTab != null && openPage == pagerState.currentPage) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = CARTON_ROW_BOTTOM)
                    .zOffset { openedCartonZ.toPx() }
            ) {
                CartonTab(
                    name = openedTab.name,
                    open = true,
                    selected = true,
                    onClick = { openTabId = null },
                    onLongClick = {
                        openTabId = null
                        menuTabId = openedTab.id
                    }
                )
            }
        }

        // ===== 纸箱长按菜单：编辑 / 删除 =====
        if (menuTab != null) {
            val menuIndex = tabs.indexOfFirst { it.id == menuTab.id }
            val menuPage = menuIndex / PER_PAGE
            val menuInPage = menuIndex % PER_PAGE
            val menuRow = menuInPage / PER_ROW
            val menuCol = menuInPage % PER_ROW
            val menuRowItems = pageRows.getOrNull(menuPage)?.getOrNull(menuRow)
            if (menuRowItems != null && menuPage == pagerState.currentPage) {
                val menuX =
                    (menuCol - (menuRowItems.size - 1) / 2f) * (CARTON_TILE.value + CARTON_GAP.value)
                // 菜单 XY 跟随被长按的纸箱：水平对准该箱，垂直贴在该箱顶部上方
                val menuRowCount = pageRows.getOrNull(menuPage)?.size ?: 1
                val menuBoxTop = CARTON_ROW_BOTTOM +
                    (CARTON_TILE + ROW_GAP) * (menuRowCount - 1 - menuRow) + CARTON_TILE
                val menuBottom = menuBoxTop + 6.dp
                CartonTagMenu(
                    onEdit = {
                        menuTabId = null
                        viewModel.showRenameDialog(true, menuTab.id)
                    },
                    onDelete = {
                        menuTabId = null
                        openTabId = null
                        viewModel.deleteTab(menuTab.id)
                    },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = menuBottom)
                        .offset(x = menuX.dp)
                        .zOffset { 60.dp.toPx() }
                )
            }
        }

        // ===== 翻页指示（仅超过一页时显示） =====
        if (pages.size > 1) {
            PageControl(
                currentIndex = pagerState.currentPage,
                totalDots = pages.size,
                onClickAction = { targetPage ->
                    scope.launch { pagerState.animateScrollToPage(targetPage) }
                },
                colors = PageControlDefaults.pageControlColors(
                    highLightColor = Color.White,
                    normalColor = Color.White.copy(alpha = 0.35f)
                ),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = CARTON_ROW_BOTTOM - 30.dp)
            )
        }

        // ===== 左下角：3D 数字时钟 + 任务中心入口 =====
        SpaceDashboard(
            timeString = timeString,
            dateString = dateString,
            onTaskCenterClick = onTaskCenterClick,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 26.dp, bottom = 30.dp)
        )

        // ===== 任务中心面板：3D 贴片常驻，关闭时移出视野（避免反复销毁导致无法再次点击） =====
        var taskPanelEntity by remember { mutableStateOf<Entity?>(null) }
        SpatialView(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 26.dp, bottom = 131.dp)
                .width(260.dp)
                .height(340.dp),
            attachments = {
                AttachmentPanel(id = "task_center_panel", size = IntSize(520, 680)) {
                    Box(Modifier.fillMaxSize()) { taskCenterPanel() }
                }
            },
            initial = { content, attachments ->
                attachments.entity("task_center_panel")?.apply {
                    components[TransformComponent::class.java]?.setPosition(
                        Vector3(0f, if (showTaskCenter) 0f else -5f, -0.021f)
                    )
                    content.addEntity(this)
                }.also { taskPanelEntity = it }
            }
        )
        LaunchedEffect(showTaskCenter) {
            taskPanelEntity?.components[TransformComponent::class.java]?.setPosition(
                Vector3(0f, if (showTaskCenter) 0f else -5f, -0.021f)
            )
        }

        // ===== 从箱子里"弹出"的应用列表 =====
        AnimatedVisibility(
            visible = openedTab != null,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = panelBottom)
                .offset(x = panelOffset)
                .zOffset { panelZ.toPx() },
            enter = fadeIn(tween(200)) +
                scaleIn(initialScale = 0.86f, animationSpec = tween(280)) +
                slideInVertically(
                    initialOffsetY = { it / 3 },
                    animationSpec = tween(280, easing = FastOutSlowInEasing)
                ),
            exit = fadeOut(tween(140)) + scaleOut(targetScale = 0.92f, animationSpec = tween(180))
        ) {
            CartonAppPanel(
                tabName = openedTab?.name ?: "",
                apps = apps,
                folders = folders,
                viewModel = viewModel,
                width = panelWidth,
                height = panelHeight,
                rows = gridRows,
                iconMax = panelIconMax,
                onAppClick = { app ->
                    viewModel.launchApp(app.packageName)
                    openTabId = null
                },
                onFolderClick = { folder -> viewModel.openFolder(folder.id) },
                onClose = { openTabId = null },
                // 空间模式下应用菜单改由 LauncherScreen 在窗口内容层内联绘制（避免浮窗重影）
                appMenuContent = { _, _ -> },
                folderMenuContent = { folder, _ -> folderMenuContent(folder, true) }
            )
        }
    }
}

/**
 * 单个纸皮箱：3D 模型 + 正面/顶面标签 + 射线点击。
 */
@Composable
private fun CartonTab(
    name: String,
    open: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    baseZ: Dp = 0.dp
) {
    val lift by animateDpAsState(
        targetValue = when {
            open -> 18.dp
            selected -> 6.dp
            else -> 0.dp
        },
        label = "cartonLift"
    )
    val scale by animateFloatAsState(
        targetValue = if (open) 1.06f else 1f,
        label = "cartonScale"
    )

    var lastTapAt by remember { mutableStateOf(0L) }
    var lastLongAt by remember { mutableStateOf(0L) }
    val handleTap: () -> Unit = {
        val now = System.currentTimeMillis()
        if (now - lastTapAt > 350 && now - lastLongAt > 600) {
            lastTapAt = now
            onClick()
        }
    }
    val handleLongPress: () -> Unit = {
        val now = System.currentTimeMillis()
        if (now - lastLongAt > 600) {
            lastLongAt = now
            onLongClick()
        }
    }

    Box(
        modifier = Modifier
            .size(CARTON_TILE)
            // 展示架上的纸箱锚定到窗口后平面；被点开的纸箱保留默认深度
            .then(if (open) Modifier else Modifier.alignDepth(DepthAlignment.DepthBack))
            .zOffset { (baseZ + lift).toPx() }
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .pointerInput(Unit) {
                detectTapGestures2D(
                    onTap = { handleTap() },
                    onLongPress = { handleLongPress() }
                )
            }
            .semantics {
                contentDescription = "打开纸箱：$name"
                onClick(label = "打开纸箱") {
                    handleTap()
                    true
                }
                onLongClick(label = "编辑或删除纸箱") {
                    handleLongPress()
                    true
                }
            }
    ) {
        Canvas(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .offset(y = 14.dp)
                .size(110.dp, 28.dp)
        ) {
            drawGroundShadow()
        }

        CartonModel(
            name = name,
            open = open,
            // 展示架上的纸箱贴回窗口平面；被拿到前方操作台的纸箱保留默认深度
            alignBack = !open,
            onTap = handleTap,
            onLongPress = handleLongPress,
            modifier = Modifier
                .align(Alignment.Center)
                .size(132.dp)
        )
    }
}

/**
 * 3D 纸皮箱：敞口箱体 + 左右双开箱盖 + 正面/顶面标签。
 */
@Composable
private fun CartonModel(
    name: String,
    open: Boolean,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
    alignBack: Boolean = true,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var rootEntity by remember { mutableStateOf<Entity?>(null) }
    // 箱体基准偏移（抵消 SpatialView 默认抬高）与当前前移量，用于开箱滑出动画
    var baseOffsetZ by remember { mutableFloatStateOf(0f) }
    var bodyEntity by remember { mutableStateOf<Entity?>(null) }
    var leftPivot by remember { mutableStateOf<Entity?>(null) }
    var rightPivot by remember { mutableStateOf<Entity?>(null) }

    val hitEntity = rootEntity
    SpatialView(
        // depth=0 取消 SpatialView 默认的“半个窗口深度”抬升
        modifier = (if (alignBack) modifier.depth(0.dp) else modifier).pointerInput(hitEntity) {
            val target = hitEntity ?: return@pointerInput
            detectTapGestures(
                context = context,
                targetedToEntity = TargetEntity.hit(target),
                onTap = { onTap() },
                onLongPress = { onLongPress() }
            )
        },
        // 标签改为预渲染纹理的 3D 面片（见 initial），不再创建 Compose 附件面板：
        // 附件面板每个箱子两块，切换模式/翻页时要逐个创建渲染表面，导致标签一个一个出现
        initial = { content, _ ->
            // 复用全局共享网格：首次生成后，翻页/新建箱子都不再重复生成
            val (bodyMesh, lidMesh, tapeMesh) = sharedCartonMeshes()
            val body = ModelEntity(bodyMesh, sharedCartonMaterial(Color4(0.60f, 0.40f, 0.22f, 1f)))
            body.components[TransformComponent::class.java]
                ?.setPosition(Vector3(0f, -0.004f, 0f))
            body.components.set(
                CollisionComponent(
                    collisionShape = listOf(
                        ShapeResource.createBox(Vector3(CARTON_W, CARTON_H, CARTON_D))
                    ),
                    physicsMaterial = PhysicsMaterialResource()
                )
            )
            body.components.set(InteractableComponent())
            content.addEntity(body)
            rootEntity = body

            // SpatialView 默认把 3D 内容抬高半个窗口深度，导致纸箱悬浮在窗口前方。
            // 打开状态的初始位置贴窗口平面，随后用动画滑出到 OPENED_CARTON_FORWARD。
            val containerZ = body.convertPositionTo(Vector3.ZERO, null).z
            val targetZ = if (alignBack) CLOSED_CARTON_FORWARD else CARTON_D / 2f + 0.002f
            baseOffsetZ = -containerZ
            bodyEntity = body
            body.components[TransformComponent::class.java]?.setPosition(
                Vector3(0f, -0.004f, baseOffsetZ + targetZ)
            )

            // ===== 标签：正面 + 顶面（纹理面片，随箱体一起出现） =====
            val labelMesh = sharedLabelQuadMesh()
            val labelMat = sharedLabelMaterial(name)
            val frontLabel = ModelEntity(labelMesh, labelMat)
            frontLabel.components[TransformComponent::class.java]
                ?.setPosition(Vector3(0f, -CARTON_H / 6f, CARTON_D / 2f + 0.0015f))
            body.addChild(frontLabel)

            val topLabel = ModelEntity(labelMesh, labelMat)
            topLabel.components[TransformComponent::class.java]?.apply {
                setPosition(Vector3(0f, CARTON_H / 2f + 0.012f, 0f))
                setEulerAngles(EulerAngles(pitch = -55f))
            }
            body.addChild(topLabel)

            // ===== 左右双开箱盖 =====
            val lp = Entity()
            lp.components[TransformComponent::class.java]
                ?.setPosition(Vector3(-CARTON_W / 2f, CARTON_H / 2f, 0f))
            body.addChild(lp)
            leftPivot = lp

            val leftLid = ModelEntity(lidMesh, sharedCartonMaterial(Color4(0.68f, 0.47f, 0.27f, 1f)))
            leftLid.components[TransformComponent::class.java]
                ?.setPosition(Vector3(CARTON_W / 4f, 0.0025f, 0f))
            leftLid.components.set(
                CollisionComponent(
                    collisionShape = listOf(
                        ShapeResource.createBox(Vector3(CARTON_W / 2f, 0.005f, CARTON_D))
                    ),
                    physicsMaterial = PhysicsMaterialResource()
                )
            )
            leftLid.components.set(InteractableComponent())
            lp.addChild(leftLid)

            val rp = Entity()
            rp.components[TransformComponent::class.java]
                ?.setPosition(Vector3(CARTON_W / 2f, CARTON_H / 2f, 0f))
            body.addChild(rp)
            rightPivot = rp

            val rightLid = ModelEntity(lidMesh, sharedCartonMaterial(Color4(0.68f, 0.47f, 0.27f, 1f)))
            rightLid.components[TransformComponent::class.java]
                ?.setPosition(Vector3(-CARTON_W / 4f, 0.0025f, 0f))
            rightLid.components.set(
                CollisionComponent(
                    collisionShape = listOf(
                        ShapeResource.createBox(Vector3(CARTON_W / 2f, 0.005f, CARTON_D))
                    ),
                    physicsMaterial = PhysicsMaterialResource()
                )
            )
            rightLid.components.set(InteractableComponent())
            rp.addChild(rightLid)

            // 中间胶带：左右各半条
            val leftTape = ModelEntity(tapeMesh, sharedCartonMaterial(Color4(0.44f, 0.29f, 0.15f, 1f)))
            leftTape.components[TransformComponent::class.java]
                ?.setPosition(Vector3(CARTON_W * 0.1875f, 0.0033f, 0f))
            leftLid.addChild(leftTape)
            val rightTape = ModelEntity(tapeMesh, sharedCartonMaterial(Color4(0.44f, 0.29f, 0.15f, 1f)))
            rightTape.components[TransformComponent::class.java]
                ?.setPosition(Vector3(-CARTON_W * 0.1875f, 0.0033f, 0f))
            rightLid.addChild(rightTape)

            // 光源由 SpaceModeContent 统一提供，这里不再各自建灯
        }
    )

    // 开箱滑出动画：从窗口平面滑到操作台位置（OPENED_CARTON_FORWARD）
    val body = bodyEntity
    LaunchedEffect(body, open) {
        val transform = body?.components?.get(TransformComponent::class.java) ?: return@LaunchedEffect
        val from = CARTON_D / 2f + 0.002f
        val to = if (open) OPENED_CARTON_FORWARD else CLOSED_CARTON_FORWARD
        if (!open) {
            transform.setPosition(Vector3(0f, -0.004f, baseOffsetZ + to))
            return@LaunchedEffect
        }
        animate(from, to, animationSpec = tween(420, easing = FastOutSlowInEasing)) { value, _ ->
            transform.setPosition(Vector3(0f, -0.004f, baseOffsetZ + value))
        }
    }

    val lp = leftPivot
    LaunchedEffect(open, lp) {
        val transform = lp?.components?.get(TransformComponent::class.java) ?: return@LaunchedEffect
        val from = transform.eulerAngles.roll
        val to = if (open) 105f else 0f
        animate(from, to, animationSpec = tween(420, easing = FastOutSlowInEasing)) { value, _ ->
            transform.eulerAngles = EulerAngles(roll = value)
        }
    }
    val rp = rightPivot
    LaunchedEffect(open, rp) {
        val transform = rp?.components?.get(TransformComponent::class.java) ?: return@LaunchedEffect
        val from = transform.eulerAngles.roll
        val to = if (open) -105f else 0f
        animate(from, to, animationSpec = tween(420, easing = FastOutSlowInEasing)) { value, _ ->
            transform.eulerAngles = EulerAngles(roll = value)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            rootEntity?.destroy()
            rootEntity = null
            leftPivot = null
            rightPivot = null
        }
    }
}

@Composable
private fun CartonTagMenu(
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xE61A1F26))
            .border(1.dp, Color.White.copy(alpha = 0.25f), RoundedCornerShape(16.dp))
            .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CartonMenuAction(text = "编辑", color = Color.White, onClick = onEdit)
        Box(
            Modifier
                .width(1.dp)
                .height(18.dp)
                .background(Color.White.copy(alpha = 0.2f))
        )
        CartonMenuAction(text = "删除", color = Color(0xFFFF6B6B), onClick = onDelete)
    }
}

@Composable
private fun CartonMenuAction(text: String, color: Color, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Text(text = text, color = color, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun CartonLabel(name: String, open: Boolean) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(3.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (open) Color(0xFFFBF0DB) else Color(0xFFF4E7CE))
            .border(
                2.dp,
                if (open) Color(0xFFC08A3E) else Color(0xFFB08A5A),
                RoundedCornerShape(8.dp)
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = name,
            color = Color(0xFF3E2A18),
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun CartonTopLabel(name: String) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(2.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(Color(0xFFF4E7CE).copy(alpha = 0.96f))
            .border(2.dp, Color(0xFFB08A5A), RoundedCornerShape(6.dp)),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = name,
            color = Color(0xFF3E2A18),
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * 左下角小仪表盘：薄黑时钟屏 + 蓝色小纸箱（任务中心入口），同一个 3D 场景。
 */
@Composable
private fun SpaceDashboard(
    timeString: String,
    dateString: String,
    onTaskCenterClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var taskEntity by remember { mutableStateOf<Entity?>(null) }
    var rootEntity by remember { mutableStateOf<Entity?>(null) }

    var lastTapAt by remember { mutableStateOf(0L) }
    val handleTaskTap: () -> Unit = {
        val now = System.currentTimeMillis()
        if (now - lastTapAt > 350) {
            lastTapAt = now
            onTaskCenterClick()
        }
    }

    val hitEntity = taskEntity
    Box(modifier = modifier.size(260.dp, 84.dp)) {
        SpatialView(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(hitEntity) {
                    val target = hitEntity ?: return@pointerInput
                    detectTapGestures(
                        context = context,
                        // 仪表盘上的任意命中（箱子/盖子/文字/时钟）都视为任务中心开关
                        targetedToEntity = TargetEntity.any(),
                        onTap = { handleTaskTap() }
                    )
                },
            attachments = {
                AttachmentPanel(id = "clock_screen", size = IntSize(208, 88)) {
                    ClockFace(timeString = timeString, dateString = dateString)
                }
                AttachmentPanel(id = "task_button", size = IntSize(140, 96)) {
                    TaskButtonFace(onClick = handleTaskTap)
                }
            },
            initial = { content, attachments ->
                // 底座（薄）
                val baseMesh = withContext(Dispatchers.IO) {
                    MeshResource.createBox(Vector3(0.190f, 0.006f, 0.016f))
                }
                val base = ModelEntity(baseMesh, cartonMaterial(Color4(0.16f, 0.18f, 0.22f, 1f)))
                base.components[TransformComponent::class.java]
                    ?.setPosition(Vector3(0f, -0.029f, 0f))
                content.addEntity(base)
                rootEntity = base

                // 时钟屏幕：薄黑屏
                val clockMesh = withContext(Dispatchers.IO) {
                    MeshResource.createBox(Vector3(0.108f, 0.046f, 0.010f))
                }
                val clock = ModelEntity(clockMesh, cartonMaterial(Color4(0.04f, 0.05f, 0.07f, 1f)))
                clock.components[TransformComponent::class.java]
                    ?.setPosition(Vector3(-0.028f, 0.026f, 0f))
                base.addChild(clock)
                attachments.entity("clock_screen")?.apply {
                    components[TransformComponent::class.java]
                        ?.setPosition(Vector3(0f, 0f, 0.0055f))
                    clock.addChild(this)
                }

                // 蓝色小纸箱（任务中心入口）：缩小版敞口纸箱 + 小盖子
                val s = 0.36f
                val taskW = CARTON_W * s
                val taskH = CARTON_H * s
                val taskD = CARTON_D * s
                val taskBodyMesh = withContext(Dispatchers.IO) {
                    MeshResource.createWithMeshModel(
                        model = cartonBodyMesh(scale = s),
                        name = "task_carton_body"
                    )
                }
                val task = ModelEntity(taskBodyMesh, cartonMaterial(Color4(0.20f, 0.36f, 0.62f, 1f)))
                // 箱底贴在底座顶面（位置相对底座中心：底座半高 + 半个箱高）
                task.components[TransformComponent::class.java]
                    ?.setPosition(Vector3(0.055f, 0.003f + taskH / 2f, 0f))
                task.components.set(
                    CollisionComponent(
                        collisionShape = listOf(ShapeResource.createBox(Vector3(taskW, taskH, taskD))),
                        physicsMaterial = PhysicsMaterialResource()
                    )
                )
                task.components.set(InteractableComponent())
                base.addChild(task)
                taskEntity = task

                // 包裹箱体 + 文字的 3D 命中外壳（无模型，仅参与射线命中）
                val hitShell = Entity()
                hitShell.components.set(InteractableComponent())
                hitShell.components.set(
                    CollisionComponent(
                        collisionShape = listOf(
                            ShapeResource.createBox(
                                Vector3(taskW + 0.012f, taskH + 0.012f, taskD + 0.020f)
                            )
                        ),
                        physicsMaterial = PhysicsMaterialResource()
                    )
                )
                hitShell.components[TransformComponent::class.java]
                    ?.setPosition(Vector3(0.055f, 0.003f + taskH / 2f, 0f))
                base.addChild(hitShell)

                // 小盖子
                val lidMesh = withContext(Dispatchers.IO) {
                    MeshResource.createBox(Vector3(taskW + 0.002f, 0.003f, taskD + 0.002f))
                }
                val lid = ModelEntity(lidMesh, cartonMaterial(Color4(0.24f, 0.42f, 0.70f, 1f)))
                lid.components[TransformComponent::class.java]
                    ?.setPosition(Vector3(0f, taskH / 2f + 0.0015f, 0f))
                task.addChild(lid)

                // 正面标签
                attachments.entity("task_button")?.apply {
                    components[TransformComponent::class.java]
                        ?.setPosition(Vector3(0f, 0f, taskD / 2f + 0.0006f))
                    // 让“任务中心”文字本身也参与命中测试
                    components.set(InteractableComponent())
                    components.set(
                        CollisionComponent(
                            collisionShape = listOf(
                                ShapeResource.createBox(Vector3(taskW, taskH, 0.002f))
                            ),
                            physicsMaterial = PhysicsMaterialResource()
                        )
                    )
                    task.addChild(this)
                }
            }
        )

        // 整块仪表盘都可点击（兜底 + 无障碍），避免只点到模型才生效
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = handleTaskTap
                )
                .semantics { contentDescription = "任务中心" }
        )
    }

    DisposableEffect(Unit) {
        onDispose {
            rootEntity?.destroy()
            rootEntity = null
            taskEntity = null
        }
    }
}

@Composable
private fun ClockFace(timeString: String, dateString: String) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(2.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(Color(0xFF04070B))
            .border(1.dp, Color(0xFF26384A), RoundedCornerShape(6.dp)),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = timeString.ifEmpty { "--:--" },
                color = Color(0xFF8ED8FF),
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = dateString,
                color = Color(0xFF93A5B7),
                fontSize = 9.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun TaskButtonFace(onClick: () -> Unit = {}) {
    // 透明点击热区比标签大一圈，整块箱子正面附近都能点到
    Box(
        modifier = Modifier
            .fillMaxSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .width(40.dp)
                .height(22.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(Color(0xFFEAF3FF))
                .border(1.dp, Color(0xFF5B9BD5), RoundedCornerShape(4.dp)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "任务中心",
                color = Color(0xFF1E3A5F),
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
        }
    }
}

private fun DrawScope.drawGroundShadow() {
    drawOval(
        color = Color.Black.copy(alpha = 0.22f),
        topLeft = Offset(size.width * 0.08f, size.height * 0.18f),
        size = androidx.compose.ui.geometry.Size(size.width * 0.84f, size.height * 0.64f)
    )
}

private fun cartonMaterial(color: Color4): PhysicallyBasedMaterial =
    PhysicallyBasedMaterial.create(BlendingMode.OPAQUE).apply {
        setBaseColor(color)
        setMetallic(0f)
        setRoughness(0.85f)
    }

/**
 * 敞口纸箱（五个壁 + 内壁 + 上沿），单位：米，原点在几何中心。
 * @param scale 整体缩放（1f = 标准箱子；任务中心小蓝箱用 0.36f）
 */
private fun cartonBodyMesh(scale: Float = 1f): MeshModel {
    val w = CARTON_W * scale
    val h = CARTON_H * scale
    val d = CARTON_D * scale
    val t = CARTON_T * scale

    val positions = mutableListOf<Vector3>()
    val normals = mutableListOf<Vector3>()
    val indices = mutableListOf<Int>()

    fun quad(
        a: Vector3, b: Vector3, c: Vector3, dd: Vector3,
        n: Vector3
    ) {
        val base = positions.size
        positions += a
        positions += b
        positions += c
        positions += dd
        normals += n
        normals += n
        normals += n
        normals += n
        indices += base
        indices += base + 1
        indices += base + 2
        indices += base
        indices += base + 2
        indices += base + 3
    }

    val hw = w / 2f
    val hh = h / 2f
    val hd = d / 2f
    val ihw = hw - t
    val ihd = hd - t
    val floorY = -hh + t

    // 外壁
    quad(
        Vector3(-hw, -hh, hd), Vector3(hw, -hh, hd),
        Vector3(hw, hh, hd), Vector3(-hw, hh, hd),
        Vector3(0f, 0f, 1f)
    )
    quad(
        Vector3(hw, -hh, -hd), Vector3(-hw, -hh, -hd),
        Vector3(-hw, hh, -hd), Vector3(hw, hh, -hd),
        Vector3(0f, 0f, -1f)
    )
    quad(
        Vector3(-hw, -hh, -hd), Vector3(-hw, -hh, hd),
        Vector3(-hw, hh, hd), Vector3(-hw, hh, -hd),
        Vector3(-1f, 0f, 0f)
    )
    quad(
        Vector3(hw, -hh, hd), Vector3(hw, -hh, -hd),
        Vector3(hw, hh, -hd), Vector3(hw, hh, hd),
        Vector3(1f, 0f, 0f)
    )
    quad(
        Vector3(-hw, -hh, -hd), Vector3(hw, -hh, -hd),
        Vector3(hw, -hh, hd), Vector3(-hw, -hh, hd),
        Vector3(0f, -1f, 0f)
    )

    // 内壁
    quad(
        Vector3(ihw, floorY, ihd), Vector3(-ihw, floorY, ihd),
        Vector3(-ihw, hh, ihd), Vector3(ihw, hh, ihd),
        Vector3(0f, 0f, -1f)
    )
    quad(
        Vector3(-ihw, floorY, -ihd), Vector3(ihw, floorY, -ihd),
        Vector3(ihw, hh, -ihd), Vector3(-ihw, hh, -ihd),
        Vector3(0f, 0f, 1f)
    )
    quad(
        Vector3(-ihw, floorY, ihd), Vector3(-ihw, floorY, -ihd),
        Vector3(-ihw, hh, -ihd), Vector3(-ihw, hh, ihd),
        Vector3(1f, 0f, 0f)
    )
    quad(
        Vector3(ihw, floorY, -ihd), Vector3(ihw, floorY, ihd),
        Vector3(ihw, hh, ihd), Vector3(ihw, hh, -ihd),
        Vector3(-1f, 0f, 0f)
    )
    quad(
        Vector3(-ihw, floorY, ihd), Vector3(ihw, floorY, ihd),
        Vector3(ihw, floorY, -ihd), Vector3(-ihw, floorY, -ihd),
        Vector3(0f, 1f, 0f)
    )

    // 上沿
    quad(
        Vector3(-hw, hh, hd), Vector3(hw, hh, hd),
        Vector3(hw, hh, ihd), Vector3(-hw, hh, ihd),
        Vector3(0f, 1f, 0f)
    )
    quad(
        Vector3(hw, hh, -hd), Vector3(-hw, hh, -hd),
        Vector3(-hw, hh, -ihd), Vector3(hw, hh, -ihd),
        Vector3(0f, 1f, 0f)
    )
    quad(
        Vector3(-hw, hh, -hd), Vector3(-hw, hh, hd),
        Vector3(-ihw, hh, hd), Vector3(-ihw, hh, -hd),
        Vector3(0f, 1f, 0f)
    )
    quad(
        Vector3(hw, hh, hd), Vector3(hw, hh, -hd),
        Vector3(ihw, hh, -hd), Vector3(ihw, hh, hd),
        Vector3(0f, 1f, 0f)
    )

    return MeshModel(
        positions = positions,
        triangleIndices = indices,
        normals = normals
    )
}

// ===== 纸箱标签：预渲染纹理面片 =====
// 每个箱子原先用两个 AttachmentPanel（Compose 渲染表面）做标签，切换模式/翻页时要逐个创建，
// 标签就会一个接一个出现甚至漏渲染。这里改成一次性把文字画进 Bitmap、贴到 3D 面片上，
// 箱体和标签同时出现，且纹理按标签名缓存复用。
private const val LABEL_QUAD_W = 0.0466f
private const val LABEL_QUAD_H = 0.0124f

private val sharedLabelQuadLock = Any()
private var sharedLabelQuadMesh: MeshResource? = null
private val labelMaterialCache = HashMap<String, UnlitMaterial>()

private fun labelQuadModel(): MeshModel = MeshModel(
    positions = listOf(
        Vector3(-LABEL_QUAD_W / 2f, -LABEL_QUAD_H / 2f, 0f),
        Vector3(LABEL_QUAD_W / 2f, -LABEL_QUAD_H / 2f, 0f),
        Vector3(LABEL_QUAD_W / 2f, LABEL_QUAD_H / 2f, 0f),
        Vector3(-LABEL_QUAD_W / 2f, LABEL_QUAD_H / 2f, 0f)
    ),
    triangleIndices = listOf(0, 1, 2, 0, 2, 3),
    normals = List(4) { Vector3(0f, 0f, 1f) },
    uv0 = listOf(
        Vector2(0f, 1f), Vector2(1f, 1f), Vector2(1f, 0f), Vector2(0f, 0f)
    )
)

private suspend fun sharedLabelQuadMesh(): MeshResource {
    sharedLabelQuadMesh?.takeIf { it.valid }?.let { return it }
    return withContext(Dispatchers.IO) {
        synchronized(sharedLabelQuadLock) {
            sharedLabelQuadMesh?.takeIf { it.valid }
                ?: MeshResource.createWithMeshModel(
                    model = labelQuadModel(),
                    name = "carton_label_quad"
                ).also { it.toGlobal(); sharedLabelQuadMesh = it }
        }
    }
}

private suspend fun sharedLabelMaterial(name: String): UnlitMaterial {
    labelMaterialCache[name]?.takeIf { it.valid }?.let { return it }
    return withContext(Dispatchers.IO) {
        synchronized(labelMaterialCache) {
            labelMaterialCache[name]?.takeIf { it.valid } ?: run {
                val texture = TextureResource.create(labelBitmap(name)).also { it.toGlobal() }
                // 用 UnlitMaterial（不受场景光照影响）保证白底黑字/emoji 始终是最亮的清晰状态，
                // 之前用 PBR 材质会被环境光压暗，远看发灰不明显
                UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
                    setBaseColorTexture(texture)
                    setApplyToneMapping(false)
                    toGlobal()
                }.also { labelMaterialCache[name] = it }
            }
        }
    }
}

private fun labelBitmap(text: String): Bitmap {
    val w = 1024
    val h = 272
    val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    // 实测该面片的纹理是上下翻转的，先把内容垂直镜像绘制，贴上去后方向才正确
    canvas.scale(1f, -1f, w / 2f, h / 2f)
    // 白色圆角底板
    val plate = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE }
    val inset = 10f
    val radius = (h - inset * 2f) / 2f
    canvas.drawRoundRect(inset, inset, w - inset, h - inset, radius, radius, plate)
    // 文字：加深字号、纯黑，远看更明显；过长时自动缩小字号
    val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.BLACK
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
        textSize = 200f
    }
    val maxTextW = w - 90f
    val measured = textPaint.measureText(text)
    if (measured > maxTextW) {
        textPaint.textSize = (200f * maxTextW / measured).coerceAtLeast(70f)
    }
    val metrics = textPaint.fontMetrics
    val baseline = h / 2f - (metrics.ascent + metrics.descent) / 2f
    canvas.drawText(text, w / 2f, baseline, textPaint)
    return bitmap
}

/**
 * 从箱子里弹出的透明应用列表（与传统模式一致：分页网格 + 长按菜单）。
 */
@Composable
private fun CartonAppPanel(
    tabName: String,
    apps: List<AppEntity>,
    folders: List<FolderEntity>,
    viewModel: LauncherViewModel,
    width: Dp,
    height: Dp,
    rows: Int,
    iconMax: Dp,
    onAppClick: (AppEntity) -> Unit,
    onFolderClick: (FolderEntity) -> Unit,
    onClose: () -> Unit,
    appMenuContent: @Composable (AppEntity, Boolean) -> Unit,
    folderMenuContent: @Composable (FolderEntity, Boolean) -> Unit
) {
    val folderIds = remember(folders) { folders.map { it.id }.toSet() }
    val itemCount = remember(apps, folders, folderIds) {
        var count = 0
        folders.forEach { folder ->
            if (apps.any { it.folderId == folder.id }) count++
        }
        count + apps.count { it.folderId == null || it.folderId !in folderIds }
    }

    Column(
        modifier = Modifier
            .width(width)
            .height(height)
            .clip(RoundedCornerShape(26.dp))
            .background(Color(0x80101418))
            .border(1.dp, Color.White.copy(alpha = 0.3f), RoundedCornerShape(26.dp))
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = tabName,
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = "$itemCount 个应用",
                color = Color.White.copy(alpha = 0.55f),
                fontSize = 12.sp
            )
            Spacer(Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onClose
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "收起",
                    tint = Color.White.copy(alpha = 0.8f),
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        Spacer(Modifier.height(6.dp))

        if (itemCount == 0) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "这个纸箱里还没有应用",
                    color = Color.White.copy(alpha = 0.55f),
                    fontSize = 13.sp
                )
            }
        } else {
            IconGridWithPager(
                apps = apps,
                folders = folders,
                onAppClick = { app ->
                    if (app.folderId != null) {
                        folders.find { it.id == app.folderId }?.let(onFolderClick)
                    } else {
                        onAppClick(app)
                    }
                },
                onAppLongClick = { app -> viewModel.showContextMenu(app) },
                onFolderLongClick = { folder -> viewModel.showFolderContextMenu(folder) },
                viewModel = viewModel,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                rows = rows,
                maxIconSize = iconMax,
                appMenuContent = appMenuContent,
                folderMenuContent = folderMenuContent
            )
        }
    }
}
