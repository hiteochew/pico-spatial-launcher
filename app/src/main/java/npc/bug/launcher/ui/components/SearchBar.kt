package npc.bug.launcher.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.pico.spatial.ui.design.SearchField
import com.pico.spatial.ui.design.SearchFieldDefaults
import com.pico.spatial.ui.foundation.layout.zOffset
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import npc.bug.launcher.manager.AppInfo

@Composable
fun SearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val focusManager = LocalFocusManager.current
    // 搜索框常驻显示 — Spatial UI SearchField（胶囊样式保持白色半透明玻璃质感），直接点击即可输入；
    // 右侧按钮清空已输入内容并收起键盘（不再有展开/收起步骤）。
    Row(
        modifier = modifier
            .fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        SearchField(
            value = query,
            onValueChange = onQueryChange,
            onSearch = { },
            placeholder = {
                Text(
                    text = "搜索应用",
                    color = Color.White.copy(alpha = 0.6f)
                )
            },
            leadingContent = {
                Icon(
                    imageVector = Icons.Default.Search,
                    contentDescription = "Search",
                    tint = Color.White.copy(alpha = 0.8f),
                    modifier = Modifier.size(18.dp)
                )
            },
            colors = SearchFieldDefaults.searchFieldColors(
                textColor = Color.White,
                backgroundColor = Color.White.copy(alpha = 0.22f),
                focusedColor = Color.White.copy(alpha = 0.30f),
                placeholderColor = Color.White.copy(alpha = 0.6f)
            )
        )

        Spacer(modifier = Modifier.width(10.dp))

        // Close button — 清空搜索内容并收起键盘（SearchField 内部自带清除文本的 X）
        var closeHovered by remember { mutableStateOf(false) }
        val closeHoverZ by animateDpAsState(
            targetValue = if (closeHovered) 4.dp else 0.dp,
            label = "closeBtnHoverZ"
        )
        val closeScale by animateFloatAsState(
            targetValue = if (closeHovered) 1.15f else 1f,
            label = "closeBtnScale"
        )
        Icon(
            imageVector = Icons.Default.Close,
            contentDescription = "Close",
            tint = Color.White.copy(alpha = 0.8f),
            modifier = Modifier
                .size(18.dp)
                .zOffset { closeHoverZ.toPx() }
                .graphicsLayer {
                    scaleX = closeScale
                    scaleY = closeScale
                }
                .clip(RoundedCornerShape(12.dp))
                .clickable {
                    focusManager.clearFocus()
                    onClose()
                }
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            when (event.type) {
                                PointerEventType.Enter -> closeHovered = true
                                PointerEventType.Exit -> closeHovered = false
                                else -> {}
                            }
                        }
                    }
                }
        )
    }
}

@Composable
private fun SearchResultItem(
    app: AppInfo,
    onClick: () -> Unit
) {
    var isHovered by remember { mutableStateOf(false) }
    val hoverZ by animateDpAsState(
        targetValue = if (isHovered) 4.dp else 0.dp,
        label = "searchResultHoverZ"
    )
    val bgAlpha by animateFloatAsState(
        targetValue = if (isHovered) 0.15f else 0f,
        label = "searchResultBg"
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .zOffset { hoverZ.toPx() }
            .clip(RoundedCornerShape(8.dp))
            .background(Color.Black.copy(alpha = bgAlpha))
            .clickable { onClick() }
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
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AppIconDrawable(
            appInfo = app,
            size = 40.dp
        )

        Spacer(modifier = Modifier.width(12.dp))

        Text(
            text = app.appName,
            color = Color.Black,
            fontSize = 14.sp
        )
    }
}

/**
 * 白色半透明玻璃面板修饰符。
 *
 * Spatial UI 的 [com.pico.spatial.ui.design.menu.Menu] / [com.pico.spatial.ui.design.windows.AlertDialog]
 * 窗口材质（Material.Thick，系统磨砂）不支持通过公开 API 自定义；这些组件的 modifier 作用在
 * 内容内边距之外，因此在内容根节点上覆盖一层与启动台一致的白色半透明填充 + 白色描边，
 * 即可保持统一的透明玻璃视觉（系统磨砂在背后提供模糊质感）。
 */
internal fun Modifier.glassPanel(
    cornerRadius: Dp = 24.dp,
    fillAlpha: Float = 0.18f,
    borderAlpha: Float = 0.30f
): Modifier = this
    .clip(RoundedCornerShape(cornerRadius))
    .background(Color.White.copy(alpha = fillAlpha))
    .border(1.dp, Color.White.copy(alpha = borderAlpha), RoundedCornerShape(cornerRadius))

@Composable
fun AppIconDrawable(
    appInfo: AppInfo?,
    size: Dp,
    modifier: Modifier = Modifier
) {
    if (appInfo?.icon != null) {
        Image(
            bitmap = (appInfo.icon as android.graphics.drawable.BitmapDrawable).bitmap
                .let { android.graphics.Bitmap.createScaledBitmap(it, size.value.toInt() * 2, size.value.toInt() * 2, false) }
                .asImageBitmap(),
            contentDescription = appInfo.appName,
            modifier = modifier.size(size)
        )
    } else {
        Box(
            modifier = modifier
                .size(size)
                .background(Color.Gray, RoundedCornerShape(size / 4))
        )
    }
}
