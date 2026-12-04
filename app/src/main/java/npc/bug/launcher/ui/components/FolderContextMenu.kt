package npc.bug.launcher.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Tab
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.design.HorizontalDivider
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.menu.Menu
import com.pico.spatial.ui.design.menu.MenuItem
import com.pico.spatial.ui.design.menu.MenuItemDefaults
import com.pico.spatial.ui.design.menu.rememberMenuPositionProvider
import com.pico.spatial.ui.design.windows.popup.VerticalPlacement
import npc.bug.launcher.data.FolderEntity

/**
 * 文件夹图标长按菜单 — Spatial UI [Menu] 空间浮窗。
 *
 * 需放置在锚点 View（文件夹图标）所在的同一个 Box 内，Menu 会相对锚点弹出；
 * 点击菜单外部 / 返回键由 [Menu] 自动处理并回调 [onDismiss]。
 *
 * @param positionAbove true 时菜单向锚点上方弹出（用于底行图标，避免溢出）
 */
@Composable
fun FolderContextMenu(
    folder: FolderEntity,
    onDismiss: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onMoveToTab: () -> Unit = {},
    positionAbove: Boolean = false,
    modifier: Modifier = Modifier
) {
    val labelColor = PicoTheme.colorScheme.labelPrimary
    val destructiveColor = Color(0xFFFF3B30)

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
        // 菜单头：文件夹名
        Text(
            text = folder.name,
            color = labelColor,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp)
        )

        HorizontalDivider()

        MenuItem(
            title = { Text("重命名") },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Default.Edit,
                    contentDescription = null,
                    tint = labelColor,
                    modifier = Modifier.size(18.dp)
                )
            },
            onClick = onRename
        )
        MenuItem(
            title = { Text("移到标签页") },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Default.Tab,
                    contentDescription = null,
                    tint = labelColor,
                    modifier = Modifier.size(18.dp)
                )
            },
            onClick = onMoveToTab
        )
        MenuItem(
            title = { Text("删除") },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Default.Delete,
                    contentDescription = null,
                    tint = destructiveColor,
                    modifier = Modifier.size(18.dp)
                )
            },
            contentColors = MenuItemDefaults.menuItemColors(titleColor = destructiveColor),
            onClick = onDelete
        )
    }
}
