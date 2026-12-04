package npc.bug.launcher.ui.components

import android.app.ActivityManager
import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Process
import android.provider.Settings
import android.widget.ImageView
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Security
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import npc.bug.launcher.ui.viewmodel.EmbeddedWindowState

/**
 * 任务中心小面板（非全屏遮罩）。
 *
 * - 固定宽度 300dp，最大高度 520dp（超出滚动）
 * - 顶部标题 + 关闭按钮（右上角 ×）
 * - 第一区"启动台窗口"：启动台内多窗口（VirtualDisplay）任务，点击聚焦，× 关闭
 * - 第二区"运行中应用"：当前仍在运行的系统任务（UsageEvents 状态机识别），点击拉起，× 关闭
 * - 面板打开期间每 2.5s 自动刷新；Z 轴小幅抬高（24dp），保证浮在启动台内容之上
 *   的同时，不会因空间透视上飘而顶到窗口上边缘被裁切
 *
 * @param onDismiss 点击面板右上角 × 时的回调
 */
@Composable
fun TaskCenterPanel(
    onDismiss: () -> Unit,
    embeddedWindows: List<EmbeddedWindowState> = emptyList(),
    onEmbeddedWindowClick: (String) -> Unit = {},
    onEmbeddedWindowClose: (String) -> Unit = {},
    /** 本地结束系统任务（killBackgroundProcesses，由 ViewModel 注入；不走 Shizuku） */
    onSystemTaskClose: (String) -> Unit = {},
    /** 查询用户手动关闭时间戳（晚于它的 resume 事件会解除抑制） */
    dismissedAt: (String) -> Long? = { null },
    /** 应用重新启动后解除"已关闭"抑制 */
    onForgetDismissed: (String) -> Unit = {},
    panelWidth: Dp = 300.dp,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val pm = context.packageManager

    // 使用情况访问权限：直接启动的系统应用必须靠 UsageStatsManager 获取，
    // 而 PACKAGE_USAGE_STATS 是 appop 权限，需要用户在系统设置中手动授予。
    var refreshTick by remember { mutableStateOf(0) }
    var runningTasks by remember { mutableStateOf<List<RunningTask>>(emptyList()) }
    val usageGranted = remember(refreshTick) { hasUsageStatsPermission(context) }

    // 从「使用情况访问权限」设置页返回（ON_RESUME）时自动重新检测权限并刷新列表
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refreshTick++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // 面板打开期间定时刷新运行状态（应用启动/退出后无需手动重开面板）。
    // 面板关闭时此 Composable 离开组合，循环自动取消。
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(2500)
            refreshTick++
        }
    }

    // 每次 tick / 授权返回 / 内嵌窗口数变化时重新获取运行中的应用；
    // 已显示在「启动台窗口」区的应用不再在「运行中应用」区重复出现。
    // 纯本地判定（UsageEvents 短宽限），不依赖 Shizuku：
    //  - 宽限期 30s：刚按 HOME 切走（任务确实还在）能显示；按 BACK 关掉的
    //    最迟 30s 后消失，不再像旧版 15 分钟那样长期挂在列表里。
    //  - 用户点 × 手动关闭：记录关闭时间戳，宽限期内也隐藏；若该应用之后重新
    //    启动（出现晚于关闭时间的 resume 事件）则自动解除隐藏。
    LaunchedEffect(refreshTick, embeddedWindows.size) {
        val embeddedPkgs = embeddedWindows.mapTo(HashSet()) { it.packageName }
        val tasks = withContext(Dispatchers.IO) {
            runningTaskList(context)
                .filter { it.packageName !in embeddedPkgs }
                .distinctBy { it.packageName }
                .filter { task ->
                    val closedAt = dismissedAt(task.packageName)
                    when {
                        closedAt == null -> true
                        // 关闭后又有更新的前台事件：说明用户重新打开了它
                        task.lastResumeAt > closedAt -> {
                            onForgetDismissed(task.packageName)
                            true
                        }
                        else -> false
                    }
                }
                .take(8)
        }
        runningTasks = tasks
    }

    Column(
        modifier = modifier
            .width(panelWidth)
            .heightIn(min = 240.dp, max = 520.dp)
            // 仅抬高到面板层之上，避免空间透视把整块往上飘后，
            // 顶部标题/关闭按钮被窗口上边缘裁掉。
            .zOffset { 24.dp.toPx() }
            .clip(RoundedCornerShape(18.dp))
            .background(color = Color.White.copy(alpha = 0.2f))
            .border(1.dp, Color.White, RoundedCornerShape(18.dp))
            .padding(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "任务中心",
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold
            )
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = "Close",
                tint = Color.White.copy(alpha = 0.75f),
                modifier = Modifier
                    .size(22.dp)
                    .clickable(onClick = onDismiss)
            )
        }

        Spacer(Modifier.height(12.dp))

        // 未授予「使用情况访问权限」时，直接启动的系统应用无法被读取到，给出授权引导
        if (!usageGranted) {
            UsageAccessHint(
                onClick = { openUsageAccessSettings(context) }
            )
            Spacer(Modifier.height(10.dp))
        }

        if (embeddedWindows.isEmpty() && runningTasks.isEmpty()) {
            EmptyState(
                text = if (usageGranted) "暂无运行中的应用" else "授权后显示当前运行的应用"
            )
        } else {
            androidx.compose.foundation.lazy.LazyColumn(
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                // ===== 第一区：启动台内维护的窗口 =====
                if (embeddedWindows.isNotEmpty()) {
                    item(key = "section_embedded") {
                        SectionLabel("启动台窗口")
                    }
                    items(embeddedWindows.size, key = { "emb_${embeddedWindows[it].packageName}" }) { idx ->
                        val win = embeddedWindows[idx]
                        EmbeddedWindowRow(
                            window = win,
                            onClick = { onEmbeddedWindowClick(win.packageName) },
                            onClose = { onEmbeddedWindowClose(win.packageName) }
                        )
                    }
                }

                // ===== 第二区：当前运行中的系统应用 =====
                if (runningTasks.isNotEmpty()) {
                    item(key = "section_running") {
                        SectionLabel(
                            "运行中应用",
                            topPad = if (embeddedWindows.isNotEmpty()) 10.dp else 0.dp
                        )
                    }
                    items(runningTasks.size, key = { "task_${runningTasks[it].packageName}" }) { idx ->
                        val task = runningTasks[idx]
                        var removed by remember(task.packageName) { mutableStateOf(false) }
                        if (!removed) {
                            TaskRow(
                                task = task,
                                onOpen = {
                                    val launch = pm.getLaunchIntentForPackage(task.packageName)
                                    if (launch != null) {
                                        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        launch.putExtra("pico.vr.position", "near")
                                        context.startActivity(launch)
                                    }
                                    onDismiss()
                                },
                                onClose = {
                                    // 本地 killBackgroundProcesses（立即+3s 补杀），
                                    // 并记录关闭时间戳抑制宽限期内重新出现；行立即消失
                                    onSystemTaskClose(task.packageName)
                                    removed = true
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String, topPad: androidx.compose.ui.unit.Dp = 0.dp) {
    if (topPad > 0.dp) Spacer(Modifier.height(topPad))
    Text(
        text = text,
        color = Color.White.copy(alpha = 0.55f),
        fontSize = 11.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier.padding(start = 4.dp, bottom = 2.dp)
    )
}

/**
 * 启动台内窗口任务行：真实应用图标 + 名称 + "窗口"角标 + 关闭按钮
 */
@Composable
private fun EmbeddedWindowRow(
    window: EmbeddedWindowState,
    onClick: () -> Unit,
    onClose: () -> Unit
) {
    var hovered by remember { mutableStateOf(false) }
    val hoverZ by animateDpAsState(if (hovered) 6.dp else 0.dp, label = "embRowZ")
    val bgAlpha by animateFloatAsState(if (hovered) 0.2f else 0.08f, label = "embRowBg")

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .zOffset { hoverZ.toPx() }
            .clip(RoundedCornerShape(12.dp))
            .background(Color.Black.copy(alpha = bgAlpha))
            .clickable(onClick = onClick)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val evt = awaitPointerEvent()
                        when (evt.type) {
                            PointerEventType.Enter -> hovered = true
                            PointerEventType.Exit -> hovered = false
                            else -> {}
                        }
                    }
                }
            }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AppIcon(
            packageName = window.packageName,
            modifier = Modifier.size(34.dp)
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = window.appName,
            color = Color.White,
            fontSize = 13.sp,
            maxLines = 1,
            modifier = Modifier.weight(1f)
        )
        // "窗口"小角标：区分系统级任务
        Text(
            text = "窗口",
            color = Color.White.copy(alpha = 0.75f),
            fontSize = 10.sp,
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(Color(0xFF007AFF).copy(alpha = 0.75f))
                .padding(horizontal = 6.dp, vertical = 2.dp)
        )
        Spacer(Modifier.width(8.dp))
        // 关闭按钮
        Box(
            modifier = Modifier
                .size(22.dp)
                .zOffset { 4.dp.toPx() }
                .clip(RoundedCornerShape(8.dp))
                .clickable { onClose() }
                .background(Color(0xFFFF3B30).copy(alpha = 0.85f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = "Close window",
                tint = Color.White,
                modifier = Modifier.size(14.dp)
            )
        }
    }
}

/** 读取 PackageManager 真实应用图标（IO 线程），失败回退首字母占位 */
@Composable
private fun AppIcon(packageName: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val drawable by produceState<Drawable?>(null, packageName) {
        value = withContext(Dispatchers.IO) {
            try {
                context.packageManager.getApplicationIcon(packageName)
            } catch (_: Throwable) {
                null
            }
        }
    }
    val label = remember(packageName) {
        try {
            context.packageManager.getApplicationLabel(
                context.packageManager.getApplicationInfo(packageName, 0)
            ).toString()
        } catch (_: Throwable) {
            packageName.substringAfterLast('.')
        }
    }
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(9.dp))
            .background(Color.Black.copy(alpha = 0.08f)),
        contentAlignment = Alignment.Center
    ) {
        val d = drawable
        if (d != null) {
            AndroidView(
                factory = { ctx ->
                    ImageView(ctx).apply {
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        setPadding(4, 4, 4, 4)
                        setImageDrawable(d)
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Text(
                text = label.take(1).uppercase(),
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp
            )
        }
    }
}

@Composable
private fun TaskRow(
    task: RunningTask,
    onOpen: () -> Unit,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val appInfo = remember(task.packageName) {
        try {
            context.packageManager.getApplicationInfo(task.packageName, 0)
        } catch (_: Throwable) { null }
    }
    val label = remember(appInfo) {
        appInfo?.let { context.packageManager.getApplicationLabel(it).toString() }
            ?: task.packageName.substringAfterLast('.')
    }
    var hovered by remember { mutableStateOf(false) }
    val hoverZ by animateDpAsState(if (hovered) 6.dp else 0.dp, label = "taskRowZ")
    val bgAlpha by animateFloatAsState(if (hovered) 0.2f else 0.08f, label = "taskRowBg")

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .zOffset { hoverZ.toPx() }
            .clip(RoundedCornerShape(12.dp))
            .background(Color.Black.copy(alpha = bgAlpha))
            .clickable(onClick = onOpen)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val evt = awaitPointerEvent()
                        when (evt.type) {
                            PointerEventType.Enter -> hovered = true
                            PointerEventType.Exit -> hovered = false
                            else -> {}
                        }
                    }
                }
            }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // App icon（真实图标，失败回退首字母）
        AppIcon(
            packageName = task.packageName,
            modifier = Modifier.size(34.dp)
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = label,
            color = Color.White,
            fontSize = 13.sp,
            maxLines = 1,
            modifier = Modifier.weight(1f)
        )
        // 单独关闭按钮
        Box(
            modifier = Modifier
                .size(22.dp)
                .zOffset { 4.dp.toPx() }
                .clip(RoundedCornerShape(8.dp))
                .clickable { onClose() }
                .background(Color(0xFFFF3B30).copy(alpha = 0.85f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = "Close task",
                tint = Color.White,
                modifier = Modifier.size(14.dp)
            )
        }
    }
}

@Composable
private fun EmptyState(text: String) {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 28.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = Color.White.copy(alpha = 0.5f),
            fontSize = 13.sp
        )
    }
}

/**
 * 「使用情况访问权限」未授权时的琥珀色引导条：点击跳转系统授权页。
 */
@Composable
private fun UsageAccessHint(onClick: () -> Unit) {
    var hovered by remember { mutableStateOf(false) }
    val hoverZ by animateDpAsState(if (hovered) 4.dp else 0.dp, label = "usageHintZ")
    val accent = Color(0xFFFFB300)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .zOffset { hoverZ.toPx() }
            .clip(RoundedCornerShape(12.dp))
            .background(accent.copy(alpha = if (hovered) 0.2f else 0.12f))
            .border(1.dp, accent.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val evt = awaitPointerEvent()
                        when (evt.type) {
                            PointerEventType.Enter -> hovered = true
                            PointerEventType.Exit -> hovered = false
                            else -> {}
                        }
                    }
                }
            }
            .padding(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Default.Security,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(15.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = "开启「使用情况访问权限」",
                color = Color.White,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = "授予后才能识别直接启动的系统应用是否正在运行；启动台内的窗口任务不受影响。",
            color = Color.White.copy(alpha = 0.65f),
            fontSize = 10.sp,
            lineHeight = 14.sp
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "点击前往系统设置授权  ›",
            color = accent,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium
        )
    }
}

// ------------------------------------------------------------------
// Helpers：当前运行任务列表 & 关闭单个任务
// ------------------------------------------------------------------

private data class RunningTask(
    val taskId: Int,
    val packageName: String,
    val baseIntentPackage: String?,
    /** 最近一次进入前台（resume/fg 事件）时间，用于识别关闭后是否被用户重新打开 */
    val lastResumeAt: Long = 0L
)

/**
 * PACKAGE_USAGE_STATS 是 signature|appop 权限：仅在 Manifest 声明不会生效，
 * 必须由用户在「设置 → 应用 → 使用情况访问权限」中手动允许。
 * 未授权时 UsageStatsManager.queryEvents() 不抛异常但静默返回空。
 */
private fun hasUsageStatsPermission(context: Context): Boolean {
    return try {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName
            )
        } else {
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName
            )
        }
        mode == AppOpsManager.MODE_ALLOWED
    } catch (_: Throwable) {
        false
    }
}

/** 打开系统「使用情况访问权限」页面；部分 ROM 没有该页面时降级到应用详情页 */
private fun openUsageAccessSettings(context: Context) {
    try {
        context.startActivity(
            Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    } catch (_: Throwable) {
        try {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                    .setData(android.net.Uri.fromParts("package", context.packageName, null))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Throwable) {}
    }
}

/**
 * 仅保留可显示在任务中心的用户应用：
 * - 排除启动台自身、SystemUI
 * - 必须有 LAUNCHER 启动入口（点击任务行时要能拉起；纯 Home/无界面应用会被排除）
 */
private fun isLaunchableUserApp(context: Context, pkg: String?): Boolean {
    if (pkg.isNullOrEmpty()) return false
    if (pkg == context.packageName) return false
    if (pkg == "com.android.systemui") return false
    return try {
        context.packageManager.getLaunchIntentForPackage(pkg) != null
    } catch (_: Throwable) {
        false
    }
}

/**
 * UsageEvents 事件类型（用字面量，避免 MOVE_TO_* 常量在 API 29 被废弃的告警，
 * ACTIVITY_* 常量在部分 SDK stub 上不可见）：
 *   1  MOVE_TO_FOREGROUND（包级，应用进入前台）
 *   2  MOVE_TO_BACKGROUND（包级，应用离开前台；任务/进程通常仍存活）
 *   19 ACTIVITY_RESUMED（Activity 级）
 *   20 ACTIVITY_PAUSED
 *   23 ACTIVITY_STOPPED
 */
private const val EV_MOVE_FOREGROUND = 1
private const val EV_MOVE_BACKGROUND = 2
private const val EV_ACTIVITY_RESUMED = 19
private const val EV_ACTIVITY_PAUSED = 20
private const val EV_ACTIVITY_STOPPED = 23

/** 事件回放窗口：需要覆盖到"当前仍 resumed"应用的 resume/pause 配对，24h 足够 */
private const val EVENT_LOOKBACK_MS = 24L * 60L * 60_000L

/**
 * 应用退到后台后任务仍视为"运行中"的宽限期。
 * Android 10+ 普通应用无法直接查询其他 App 进程是否存活（runningAppProcesses
 * 只返回自身），也无法区分用户是按 HOME（任务保留）还是按 BACK（任务销毁）离开。
 * 取 30 秒：覆盖"切走后立刻打开任务中心"的正常使用；按 BACK 关闭或被点 × 结束的
 * 应用最迟 30s 后从列表消失，不再像旧版 15 分钟宽限那样长期残留。用户手动 ×
 * 关闭的任务另由 ViewModel 的 dismissedTasks 立即抑制，不等宽限。
 */
private const val RUNNING_GRACE_MS = 30_000L

/**
 * 通过回放 UsageEvents 构建"当前运行任务"列表（需要使用情况访问权限）。
 *
 * 判定规则：
 *  - 有 Activity 仍处于 RESUMED（当前前台/可见）→ 运行中
 *  - 或最近一次进入前台距现在 ≤ [RUNNING_GRACE_MS]（退到后台不久，任务仍存活）→ 运行中
 *  - 超过宽限期的历史使用记录不显示（这是与"最近应用"列表的核心区别）
 */
private fun runningTaskList(context: Context): List<RunningTask> {
    val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager

    // 1) UsageEvents 状态机回放（已授权时结果即权威结果，空列表就是没有运行任务）
    if (hasUsageStatsPermission(context)) try {
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val now = System.currentTimeMillis()
        val events = usm.queryEvents(now - EVENT_LOOKBACK_MS, now)

        val lastFgAt = HashMap<String, Long>()        // 每个包最近一次进入前台的时间
        val resumedActivities = HashSet<String>()     // 仍处于 RESUMED 的 activity key

        val ev = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(ev)
            val pkg = ev.packageName ?: continue
            when (ev.eventType) {
                EV_MOVE_FOREGROUND -> lastFgAt[pkg] = ev.timeStamp
                EV_ACTIVITY_RESUMED -> {
                    lastFgAt[pkg] = ev.timeStamp
                    resumedActivities.add(activityKey(pkg, ev.className))
                }
                EV_ACTIVITY_PAUSED, EV_ACTIVITY_STOPPED ->
                    resumedActivities.remove(activityKey(pkg, ev.className))
                EV_MOVE_BACKGROUND -> { /* 包级离开前台：交给宽限期判定，无需处理 */ }
            }
        }

        return lastFgAt.keys
            .filter { pkg ->
                if (!isLaunchableUserApp(context, pkg)) return@filter false
                val visibleNow = resumedActivities.any { it.startsWith("$pkg@") }
                visibleNow || now - (lastFgAt[pkg] ?: 0L) <= RUNNING_GRACE_MS
            }
            .sortedByDescending { lastFgAt[it] ?: 0L }
            .mapIndexed { index, pkg ->
                RunningTask(
                    taskId = index,
                    packageName = pkg,
                    baseIntentPackage = pkg,
                    lastResumeAt = lastFgAt[pkg] ?: 0L
                )
            }
    } catch (_: Throwable) { /* fallthrough */ }

    // 2) RunningAppProcesses（Android 10 起对普通应用仅返回自身，通常拿不到其他应用，
    //    仅作为部分放行该接口的 ROM 的兜底）
    try {
        @Suppress("DEPRECATION")
        val procs = am.runningAppProcesses
        if (!procs.isNullOrEmpty()) {
            val now = System.currentTimeMillis()
            return procs
                .filter { it.pkgList != null && it.pkgList.isNotEmpty() }
                .mapNotNull { p ->
                    p.pkgList.firstOrNull()
                        ?.let { RunningTask(p.pid, it, it, lastResumeAt = now) }
                }
                .filter { isLaunchableUserApp(context, it.packageName) }
                .distinctBy { it.packageName }
                .take(8)
        }
    } catch (_: Throwable) { /* fallthrough */ }

    // 3) appTasks（系统仅返回调用方自己的任务，经自身包名过滤后基本为空，保底保留）
    try {
        val now = System.currentTimeMillis()
        return am.appTasks.take(8).mapIndexedNotNull { i, t ->
            val info = t.taskInfo ?: return@mapIndexedNotNull null
            val pkg = info.baseActivity?.packageName
                ?: info.topActivity?.packageName
                ?: return@mapIndexedNotNull null
            if (!isLaunchableUserApp(context, pkg)) return@mapIndexedNotNull null
            RunningTask(i, pkg, pkg, lastResumeAt = now)
        }
    } catch (_: Throwable) {}

    return emptyList()
}

private fun activityKey(pkg: String, className: String?) = "$pkg@${className ?: ""}"
