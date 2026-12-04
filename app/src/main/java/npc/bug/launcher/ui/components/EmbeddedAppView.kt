package npc.bug.launcher.ui.components

import android.content.Context
import android.graphics.SurfaceTexture
import android.graphics.drawable.Drawable
import android.view.KeyEvent
import android.view.Surface
import android.view.TextureView
import android.widget.ImageView
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.pico.spatial.ui.foundation.layout.zOffset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import npc.bug.launcher.manager.EmbeddedAppManager
import npc.bug.launcher.ui.viewmodel.EmbeddedWindowState

/**
 * 启动台内嵌窗口（Compose 版）。
 *
 * 每个窗口通过独立的 VirtualDisplay 渲染一个 2D 应用的画面，
 * 窗口的位置、尺寸、Z 轴深度都由启动台自身管理，
 * 类似 VoyageOS 的架构 —— 不走系统级窗口，启动台内统一维护。
 *
 * 渲染载体使用 TextureView（不是 SurfaceView）：
 * SurfaceView 是独立合成层，会在窗口上"打洞"，不跟随 Compose 的
 * graphicsLayer / PICO zOffset（空间浮起）变换，Z 轴推拉时黑色画面
 * 会残留在主窗口平面；TextureView 作为普通硬件层参与 View 层级合成，
 * 能与四角手柄、工具栏一起正确跟随 XY/Z 空间变换。
 *
 * 工具栏交互：
 *  - 返回按钮：向虚拟屏注入 BACK 键（需要 INJECT_EVENTS 或 VoyageOS 核心）
 *  - 中间按钮（应用图标）：直接拖拽 → XY 平面移动；点击 → 切换 Z 轴推拉模式
 *  - 关闭按钮：释放 VirtualDisplay + 结束应用进程 + 从 ViewModel 移除
 */
@Composable
fun EmbeddedAppWindow(
    window: EmbeddedWindowState,
    manager: EmbeddedAppManager,
    onClose: () -> Unit,
    onOffsetDrag: (dx: Float, dy: Float) -> Unit,
    onZDrag: (deltaY: Float) -> Unit,
    onZDragEnd: (finalZ: Float) -> Unit,
    onResize: (dx: Float, dy: Float, corner: ResizeCorner) -> Unit,
    onFitToContent: (packageName: String, contentW: Int, contentH: Int) -> Unit = { _, _, _ -> },
    modifier: Modifier = Modifier
) {
    var launchState by remember { mutableStateOf(LaunchState.Preparing) }

    // 拖拽模式：XY 平面移动 / Z 轴推拉
    var dragMode by remember { mutableStateOf(DragMode.XY) }

    // 拖拽中的本地 Z 偏移（跟手，不经过 ViewModel，避免 recompose 延迟）
    // 拖拽结束后由 onZDragEnd 同步到 ViewModel
    var localZ by remember { mutableStateOf(window.z) }
    var isZDragging by remember { mutableStateOf(false) }
    // window.z 变化时（如从 ViewModel 同步），若不在拖拽中则更新本地值
    LaunchedEffect(window.z) {
        if (!isZDragging) localZ = window.z
    }

    val scaleAnim by animateFloatAsState(
        targetValue = if (launchState == LaunchState.Preparing) 0.9f else 1f,
        label = "embeddedScale",
        animationSpec = androidx.compose.animation.core.tween(150)
    )

    // Z 轴拖拽时直接用本地值（跟手），非拖拽时用 ViewModel 值
    val displayZ = if (isZDragging) localZ else window.z

    // 捕获内容真实尺寸：容器几何就绪后由服务端回报（窗口像素 bounds）。
    // 缓冲与显示矩阵、触摸反算都以它为准，避免 1080x1920 硬编码导致
    // 画面裁切/变形、触摸坐标错位。
    var contentW by remember { mutableIntStateOf(EmbeddedAppManager.CAPTURE_WIDTH) }
    var contentH by remember { mutableIntStateOf(EmbeddedAppManager.CAPTURE_HEIGHT) }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .offset(x = window.x.dp, y = window.y.dp)
                .zOffset { displayZ.dp.toPx() }
                .graphicsLayer {
                    scaleX = scaleAnim
                    scaleY = scaleAnim
                }
        ) {
            // 整体 Column：窗口主体 + 下方按钮栏（按钮不再叠在画面上）
            Column(
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // ===== 窗口主体（TextureView + 边框 + 阴影 + 四角手柄）=====
                Box {
                    Column(
                        modifier = Modifier
                            .width(window.width.dp)
                            .height(window.height.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .shadow(
                                elevation = 16.dp,
                                shape = RoundedCornerShape(20.dp),
                                spotColor = Color.Black.copy(alpha = 0.4f),
                                ambientColor = Color.Black.copy(alpha = 0.3f)
                            )
                            .background(Color.Black.copy(alpha = 0.9f))
                            .border(1.dp, Color.White.copy(alpha = 0.3f), RoundedCornerShape(20.dp))
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.Black),
                            contentAlignment = Alignment.Center
                        ) {
                            AndroidView(
                                factory = { ctx ->
                                    var surfaceRef: Surface? = null
                                        var frameCount = 0L
                                        TextureView(ctx).apply {
                                        isOpaque = true
                                        // 强制硬件层，减少真机上 TextureView 频繁 invalidate 的合成开销
                                        setLayerType(android.view.View.LAYER_TYPE_HARDWARE, null)

                                        // 捕获内容（真实窗口尺寸）在面板里按等比完整显示
                                        // （fit）：保证应用画面完整可见，比例不一致时上下
                                        // 或左右留黑边。触摸反算用同一矩阵。
                                        fun applyFitMatrix() {
                                            val vw = width.toFloat()
                                            val vh = height.toFloat()
                                            if (vw <= 0f || vh <= 0f) return
                                            val cw = contentW.toFloat()
                                            val ch = contentH.toFloat()
                                            val s = minOf(vw / cw, vh / ch)
                                            val tx = (vw - cw * s) / 2f
                                            val ty = (vh - ch * s) / 2f
                                            setTransform(android.graphics.Matrix().apply {
                                                setScale(s, s)
                                                postTranslate(tx, ty)
                                            })
                                        }

                                        // 面板上的触摸换算回窗口内容坐标后注入给空间容器
                                        setOnTouchListener { v, ev ->
                                            val vw = v.width.toFloat()
                                            val vh = v.height.toFloat()
                                            if (vw <= 0f || vh <= 0f) return@setOnTouchListener false
                                            val cw = contentW.toFloat()
                                            val ch = contentH.toFloat()
                                            val s = minOf(vw / cw, vh / ch)
                                            val tx = (vw - cw * s) / 2f
                                            val ty = (vh - ch * s) / 2f
                                            val wx = (ev.x - tx) / s
                                            val wy = (ev.y - ty) / s
                                            // DOWN 落在 fit 黑边（内容区域外，留 4px 容差）
                                            // 时吞掉整个手势起点，避免 coerce 到内容边缘误触应用
                                            if (ev.actionMasked == android.view.MotionEvent.ACTION_DOWN &&
                                                (wx < -4f || wy < -4f || wx > cw + 4f || wy > ch + 4f)
                                            ) return@setOnTouchListener true
                                            manager.forwardTouch(
                                                window.packageName, ev.actionMasked,
                                                wx.coerceIn(0f, cw), wy.coerceIn(0f, ch)
                                            )
                                            true
                                        }

                                        surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                            override fun onSurfaceTextureAvailable(
                                                surfaceTexture: SurfaceTexture,
                                                width: Int,
                                                height: Int
                                            ) {
                                                // 初始缓冲用默认值占位；容器几何就绪后由
                                                // onGeometry 回调重设为窗口真实像素尺寸。
                                                surfaceTexture.setDefaultBufferSize(contentW, contentH)
                                                applyFitMatrix()
                                                val surface = Surface(surfaceTexture)
                                                surfaceRef = surface
                                                launchState = LaunchState.Preparing
                                                manager.launchOnVirtualDisplay(
                                                    window.packageName, surface,
                                                    onGeometry = { w, h, _ ->
                                                        // SRS 按缓冲尺寸 1:1 渲染捕获画面：
                                                        // 缓冲=窗口真实像素尺寸时画面完整、
                                                        // 触摸像素一一对应。setDefaultBufferSize
                                                        // 只影响后续入队缓冲，无需重建 Surface。
                                                        contentW = w
                                                        contentH = h
                                                        surfaceTexture.setDefaultBufferSize(w, h)
                                                        applyFitMatrix()
                                                        // 窗口比例贴合内容宽高比（保持面积），
                                                        // 避免 fit 显示时画面过小、四周大片黑边
                                                        onFitToContent(window.packageName, w, h)
                                                    }
                                                ) { ok ->
                                                    launchState = if (ok) LaunchState.Running else LaunchState.Failed
                                                }
                                            }

                                            override fun onSurfaceTextureSizeChanged(
                                                surfaceTexture: SurfaceTexture,
                                                width: Int,
                                                height: Int
                                            ) {
                                                applyFitMatrix()
                                            }

                                            override fun onSurfaceTextureUpdated(surfaceTexture: SurfaceTexture) {
                                                frameCount++
                                                // 探针：每 90 帧打印一次 3x3 采样色块，用于确认 surface 内容
                                                if (frameCount % 90L == 0L) {
                                                    runCatching {
                                                        val bmp = this@apply.getBitmap(96, 64) ?: return@runCatching
                                                        val sb = StringBuilder("probe pkg=${window.packageName} f=$frameCount")
                                                        for (gy in 0 until 3) {
                                                            for (gx in 0 until 3) {
                                                                val c = bmp.getPixel(
                                                                    ((gx + 0.5f) * bmp.width / 3 - 1).toInt().coerceIn(0, bmp.width - 1),
                                                                    ((gy + 0.5f) * bmp.height / 3 - 1).toInt().coerceIn(0, bmp.height - 1)
                                                                )
                                                                sb.append(
                                                                    String.format(
                                                                        " [%d,%d]#%02x%02x%02x",
                                                                        gx, gy,
                                                                        android.graphics.Color.red(c),
                                                                        android.graphics.Color.green(c),
                                                                        android.graphics.Color.blue(c)
                                                                    )
                                                                )
                                                            }
                                                        }
                                                        bmp.recycle()
                                                        android.util.Log.i("VDProbe", sb.toString())
                                                    }
                                                }
                                            }

                                            override fun onSurfaceTextureDestroyed(
                                                surfaceTexture: SurfaceTexture
                                            ): Boolean {
                                                manager.removeDisplay(window.packageName)
                                                surfaceRef?.release()
                                                surfaceRef = null
                                                launchState = LaunchState.Closed
                                                return true
                                            }
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxSize()
                            )

                            if (launchState == LaunchState.Preparing) {
                                Text("正在启动...", color = Color.White.copy(alpha = 0.7f), fontSize = 14.sp)
                            } else if (launchState == LaunchState.Failed) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text("虚拟屏启动失败", color = Color.White.copy(alpha = 0.7f), fontSize = 14.sp)
                                    Spacer(Modifier.height(8.dp))
                                    Text(
                                        "请在设置中测试 Shell Helper 是否正常",
                                        color = Color.White.copy(alpha = 0.4f),
                                        fontSize = 11.sp
                                    )
                                }
                            }
                        }
                    }

                    // 四角缩放手柄（对齐窗口主体）
                    CornerResizeHandle(Alignment.TopStart) { dx, dy -> onResize(dx, dy, ResizeCorner.TopLeft) }
                    CornerResizeHandle(Alignment.TopEnd)   { dx, dy -> onResize(dx, dy, ResizeCorner.TopRight) }
                    CornerResizeHandle(Alignment.BottomStart) { dx, dy -> onResize(dx, dy, ResizeCorner.BottomLeft) }
                    CornerResizeHandle(Alignment.BottomEnd)   { dx, dy -> onResize(dx, dy, ResizeCorner.BottomRight) }

                    // Z 轴模式提示
                    if (dragMode == DragMode.Z) {
                        Text(
                            text = "上下拖拽调整深度",
                            color = Color.White,
                            fontSize = 11.sp,
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(top = 8.dp)
                                .zOffset { 12.dp.toPx() }
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color.Black.copy(alpha = 0.7f))
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }

                // ===== 底部按钮栏（窗口下方，不再叠在画面上）=====
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier
                        .zOffset { 8.dp.toPx() }
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color.Black.copy(alpha = 0.6f))
                        .border(1.dp, Color.White.copy(alpha = 0.15f), RoundedCornerShape(20.dp))
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // 按钮 1：返回
                    CircleIconButton(
                        icon = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "返回",
                        onClick = { manager.sendKeyCode(window.packageName, KeyEvent.KEYCODE_BACK) }
                    )

                    // 按钮 2：应用真实图标 —— 拖拽移动；点击切换 XY ↔ Z
                    AppIconDragButton(
                        packageName = window.packageName,
                        dragMode = dragMode,
                        onDragStart = { /* 拖拽开始标记由 pointerInput 内部处理 */ },
                        onDrag = { dx, dy ->
                            when (dragMode) {
                                DragMode.XY -> onOffsetDrag(dx, dy)
                                DragMode.Z -> {
                                    // Z 轴拖拽走本地 state，跟手不卡，结束时同步到 ViewModel
                                    if (!isZDragging) isZDragging = true
                                    localZ = (localZ - dy * 1.6f).coerceIn(
                                        EmbeddedWindowState.Z_MIN,
                                        EmbeddedWindowState.Z_MAX
                                    )
                                }
                            }
                        },
                        onDragEnd = {
                            if (isZDragging) {
                                isZDragging = false
                                // 同步最终 Z 值到 ViewModel
                                onZDragEnd(localZ)
                            }
                        },
                        onClick = {
                            dragMode = if (dragMode == DragMode.XY) DragMode.Z else DragMode.XY
                        }
                    )

                    // 按钮 3：关闭（红色）
                    CircleIconButton(
                        icon = Icons.Default.Close,
                        contentDescription = "关闭窗口",
                        onClick = onClose,
                        tint = Color(0xFFFF3B30)
                    )
                }
            }
        }
    }
}

enum class DragMode { XY, Z }

enum class ResizeCorner { TopLeft, TopRight, BottomLeft, BottomRight }

enum class LaunchState { Preparing, Running, Failed, Closed }

/**
 * 四角缩放手柄：14dp 白色圆形，与窗口角点留 8dp 间距
 */
@Composable
private fun BoxScope.CornerResizeHandle(
    alignment: Alignment,
    onDrag: (Float, Float) -> Unit
) {
    val pad = when (alignment) {
        Alignment.TopStart -> PaddingValues(top = 8.dp, start = 8.dp)
        Alignment.TopEnd   -> PaddingValues(top = 8.dp, end = 8.dp)
        Alignment.BottomStart -> PaddingValues(bottom = 8.dp, start = 8.dp)
        else -> PaddingValues(bottom = 8.dp, end = 8.dp)
    }
    Box(
        modifier = Modifier
            .align(alignment)
            .padding(pad)
            .size(14.dp)
            .zOffset { 6.dp.toPx() }
            .clip(CircleShape)
            .background(Color.White)
            .border(1.dp, Color.White.copy(alpha = 0.5f), CircleShape)
            .pointerInput(Unit) {
                detectDragGestures { change, dragAmount ->
                    change.consume()
                    onDrag(dragAmount.x, dragAmount.y)
                }
            }
    )
}

/**
 * 底部圆形图标按钮：hover 时上浮 + 背景高亮（紧凑版 26dp）
 */
@Composable
private fun CircleIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    onClick: () -> Unit = {},
    tint: Color = Color.White,
    highlight: Boolean = false,
    modifier: Modifier = Modifier
) {
    var hovered by remember { mutableStateOf(false) }
    val hoverZ by animateDpAsState(targetValue = if (hovered) 6.dp else 0.dp, label = "btnHoverZ")
    val bgAlpha by animateFloatAsState(targetValue = if (hovered) 0.3f else 0f, label = "btnBg")
    val highlightColor = if (highlight) Color(0xFF007AFF) else Color.White.copy(alpha = 0.1f)

    Box(
        modifier = modifier
            .size(26.dp)
            .zOffset { hoverZ.toPx() }
            .clip(CircleShape)
            .background(highlightColor.copy(alpha = if (highlight) 0.8f else bgAlpha))
            .border(
                1.dp,
                if (highlight) Color.White else Color.White.copy(alpha = 0.3f),
                CircleShape
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        when (awaitPointerEvent().type) {
                            PointerEventType.Enter -> hovered = true
                            PointerEventType.Exit -> hovered = false
                            else -> {}
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(14.dp)
        )
    }
}

/**
 * 应用真实图标拖拽按钮：拖拽移动/推拉Z，点击切换模式，显示应用真实图标
 */
@Composable
private fun AppIconDragButton(
    packageName: String,
    dragMode: DragMode,
    onDragStart: () -> Unit,
    onDrag: (dx: Float, dy: Float) -> Unit,
    onDragEnd: () -> Unit,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    var hovered by remember { mutableStateOf(false) }
    val highlight = dragMode == DragMode.Z
    val hoverZ by animateDpAsState(targetValue = if (hovered) 6.dp else 0.dp, label = "appBtnZ")

    val drawable by produceState<Drawable?>(null, packageName) {
        value = withContext(Dispatchers.IO) {
            try {
                context.packageManager.getApplicationIcon(packageName)
            } catch (_: Throwable) { null }
        }
    }

    Box(
        modifier = Modifier
            .size(30.dp)
            .zOffset { hoverZ.toPx() }
            .clip(CircleShape)
            .background(
                if (highlight) Color(0xFF007AFF).copy(alpha = 0.8f)
                else Color.White.copy(alpha = if (hovered) 0.3f else 0.08f)
            )
            .border(
                1.dp,
                if (highlight) Color.White else Color.White.copy(alpha = 0.3f),
                CircleShape
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .pointerInput(dragMode) {
                detectDragGestures(
                    onDragStart = { onDragStart() },
                    onDragEnd = { onDragEnd() }
                ) { change, dragAmount ->
                    change.consume()
                    onDrag(dragAmount.x, dragAmount.y)
                }
            }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        when (awaitPointerEvent().type) {
                            PointerEventType.Enter -> hovered = true
                            PointerEventType.Exit -> hovered = false
                            else -> {}
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        val d = drawable
        if (d != null) {
            AndroidView(
                factory = { ctx ->
                    ImageView(ctx).apply {
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        setPadding(5, 5, 5, 5)
                        setImageDrawable(d)
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
        } else {
            // 图标加载中或失败时显示默认占位
            Text(
                text = packageName.take(2).uppercase(),
                color = Color.White,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}
