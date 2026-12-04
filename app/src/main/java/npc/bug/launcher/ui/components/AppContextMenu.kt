package npc.bug.launcher.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.design.HorizontalDivider
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.menu.Menu
import com.pico.spatial.ui.design.menu.MenuItem
import com.pico.spatial.ui.design.menu.MenuItemDefaults
import com.pico.spatial.ui.design.menu.rememberMenuPositionProvider
import com.pico.spatial.ui.design.windows.popup.VerticalPlacement
import npc.bug.launcher.data.AppEntity
import kotlin.math.roundToInt

// 「商店详情」入口开关：商店深链只能落到首页，暂时隐藏（代码保留，恢复时改回 true）
private const val SHOW_STORE_DETAILS_ENTRY = false

/**
 * 应用图标长按菜单 — Spatial UI [Menu] 空间浮窗（列表模式使用）。
 *
 * 需放置在锚点 View（图标）所在的同一个 Box 内，Menu 会相对锚点弹出；
 * 点击菜单外部 / 返回键由 [Menu] 自动处理并回调 [onDismiss]。
 *
 * @param positionAbove true 时菜单向锚点上方弹出（用于底行图标，避免溢出）
 */
@Composable
fun AppContextMenu(
    app: AppEntity,
    onDismiss: () -> Unit,
    onOpen: () -> Unit = {},
    onAppInfo: () -> Unit,
    onPermissions: () -> Unit,
    onStoreDetails: () -> Unit,
    onUninstall: () -> Unit,
    onMoveToTab: () -> Unit = {},
    positionAbove: Boolean = false,
    modifier: Modifier = Modifier
) {
    Menu(
        onDismissRequest = onDismiss,
        modifier = modifier.glassPanel(),
        cornerRadius = 24.dp,
        positionProvider = rememberMenuPositionProvider(
            verticalPlacement = if (positionAbove) {
                VerticalPlacement.above(offset = 10.dp)
            } else {
                VerticalPlacement.below(offset = 10.dp)
            }
        )
    ) {
        AppContextMenuContent(
            app = app,
            onOpen = onOpen,
            onAppInfo = onAppInfo,
            onPermissions = onPermissions,
            onStoreDetails = onStoreDetails,
            onUninstall = onUninstall,
            onMoveToTab = onMoveToTab
        )
    }
}

/**
 * 内联版应用长按菜单（空间模式使用）。
 *
 * Menu/Dialog 属于独立浮窗，给它们加 zOffset 会多出一层底影；
 * 这里改为在窗口内容里直接绘制，既能随 [modifier] 的 zOffset 前移，也不会产生重影。
 *
 * @param anchor 长按图标在窗口根坐标中的位置，菜单对齐到该图标上/下方
 */
@Composable
fun InlineAppContextMenu(
    app: AppEntity,
    anchor: Rect,
    onDismiss: () -> Unit,
    onOpen: () -> Unit = {},
    onAppInfo: () -> Unit,
    onPermissions: () -> Unit,
    onStoreDetails: () -> Unit,
    onUninstall: () -> Unit,
    onMoveToTab: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val density = LocalDensity.current
        var cardSize by remember { mutableStateOf(IntSize.Zero) }
        val gap = with(density) { 8.dp.toPx() }
        val margin = with(density) { 12.dp.toPx() }
        val maxW = with(density) { maxWidth.toPx() }
        val maxH = with(density) { maxHeight.toPx() }
        val cardW = if (cardSize.width > 0) cardSize.width.toFloat() else with(density) { 240.dp.toPx() }
        val cardH = if (cardSize.height > 0) cardSize.height.toFloat() else with(density) { 320.dp.toPx() }

        // 水平居中对齐图标；优先显示在图标下方，空间不足时翻到上方
        val anchorCenterX = (anchor.left + anchor.right) / 2f
        val x = (anchorCenterX - cardW / 2f)
            .coerceIn(margin, (maxW - cardW - margin).coerceAtLeast(margin))
        var y = anchor.bottom + gap
        if (y + cardH > maxH - margin) y = anchor.top - cardH - gap
        y = y.coerceIn(margin, (maxH - cardH - margin).coerceAtLeast(margin))

        // 空白遮罩：点击关闭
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
                .width(240.dp)
                .onSizeChanged { cardSize = it }
                // 与列表模式一致的浅色玻璃底；提高一点不透明度保证深色文字清晰
                .glassPanel(cornerRadius = 24.dp, fillAlpha = 0.32f, borderAlpha = 0.45f)
                .padding(vertical = 6.dp)
        ) {
            AppContextMenuContent(
                app = app,
                onOpen = onOpen,
                onAppInfo = onAppInfo,
                onPermissions = onPermissions,
                onStoreDetails = onStoreDetails,
                onUninstall = onUninstall,
                onMoveToTab = onMoveToTab
            )
        }
    }
}

/** 菜单内容：Popover 与内联版本共用 */
@Composable
fun AppContextMenuContent(
    app: AppEntity,
    onOpen: () -> Unit = {},
    onAppInfo: () -> Unit,
    onPermissions: () -> Unit,
    onStoreDetails: () -> Unit,
    onUninstall: () -> Unit,
    onMoveToTab: () -> Unit = {}
) {
    val labelColor = PicoTheme.colorScheme.labelPrimary
    val subColor = PicoTheme.colorScheme.labelTertiary
    val destructiveColor = Color(0xFFFF3B30)

    // 菜单头：应用名 + 包名
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Text(
            text = app.appName,
            color = labelColor,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = app.packageName,
            color = subColor,
            fontSize = 10.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 2.dp)
        )
    }

    HorizontalDivider()

    MenuItem(
        title = { Text("打开") },
        leadingIcon = { MenuIcon(Icons.Default.PlayArrow, labelColor) },
        onClick = onOpen
    )
    MenuItem(
        title = { Text("应用信息") },
        leadingIcon = { MenuIcon(Icons.Default.Info, labelColor) },
        onClick = onAppInfo
    )
    MenuItem(
        title = { Text("权限设置") },
        leadingIcon = { MenuIcon(Icons.Default.Lock, labelColor) },
        onClick = onPermissions
    )
    // 商店深链目前只能打开商店首页、无法定位到应用详情，暂时隐藏该入口（实现保留）
    if (SHOW_STORE_DETAILS_ENTRY) {
        MenuItem(
            title = { Text("商店详情") },
            leadingIcon = { MenuIcon(Icons.Default.Store, labelColor) },
            onClick = onStoreDetails
        )
    }
    MenuItem(
        title = { Text("卸载") },
        leadingIcon = { MenuIcon(Icons.Default.Delete, destructiveColor) },
        contentColors = MenuItemDefaults.menuItemColors(titleColor = destructiveColor),
        onClick = onUninstall
    )
    MenuItem(
        title = { Text("移到标签页") },
        leadingIcon = { MenuIcon(Icons.Default.Tab, labelColor) },
        onClick = onMoveToTab
    )
}

@Composable
private fun MenuIcon(icon: ImageVector, tint: Color) {
    Icon(
        imageVector = icon,
        contentDescription = null,
        tint = tint,
        modifier = Modifier.size(18.dp)
    )
}
