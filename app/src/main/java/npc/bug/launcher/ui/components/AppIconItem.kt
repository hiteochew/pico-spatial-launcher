package npc.bug.launcher.ui.components

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.foundation.layout.zOffset
import npc.bug.launcher.data.AppEntity

/**
 * 单个应用图标 / 文件夹代表图标。
 *
 * 拖拽手势已提升至网格页面级别（见 IconGridPage），
 * 此处仅负责视觉渲染与 3D 空间效果。
 *
 * @param isDragging true 时图标半透明
 * @param isDragTarget true 时高亮为拖拽目标
 * @param isPressed true 时显示按下状态
 */
@Composable
fun AppIconItem(
    app: AppEntity,
    icon: android.graphics.drawable.Drawable?,
    onClick: () -> Unit,
    isDragging: Boolean = false,
    isDragTarget: Boolean = false,
    isPressed: Boolean = false,
    dragOffset: Offset = Offset.Zero,
    iconSize: Dp = 60.dp,
    showFolderBadge: Boolean = false,
    folderCount: Int = 0,
    folderIcons: List<android.graphics.drawable.Drawable?> = emptyList(),
    modifier: Modifier = Modifier
) {
    // 空间浮起动画：pressed 时 Z 轴下沉，drag target 半浮起
    val hoverZ by animateDpAsState(
        targetValue = when {
            isDragging -> 20.dp
            isPressed -> 3.dp
            isDragTarget -> 8.dp
            else -> 0.dp
        },
        label = "hoverZ"
    )

    val scaleAnim by animateFloatAsState(
        targetValue = when {
            isDragging -> 1.15f
            isPressed -> 1.03f
            else -> 1f
        },
        label = "scale"
    )

    val alphaAnim by animateFloatAsState(
        targetValue = if (isDragging) 0.6f else 1f,
        label = "alpha"
    )

    // 3D 空间阴影深度
    val shadowDepth by animateDpAsState(
        targetValue = when {
            isDragging -> 12.dp
            isPressed -> 4.dp
            isDragTarget -> 5.dp
            else -> 2.dp
        },
        label = "shadowDepth"
    )

    // 普通 app 圆形，文件夹圆角矩形
    val iconShape = if (showFolderBadge) RoundedCornerShape(16.dp) else CircleShape

    Column(
        modifier = modifier
            .fillMaxWidth()
            .zOffset { hoverZ.toPx() },
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // 3D 空间图标容器：多层厚度模拟空间深度
        // shadow + graphicsLayer 只作用于图标容器，不裁剪文字
        Box(
            modifier = Modifier.size(iconSize)
                .clip(iconShape)
                /*.shadow(
                    elevation = shadowDepth,
                    shape = iconShape,
                    spotColor = Color.Black.copy(alpha = 0.3f),
                    ambientColor = Color.Black.copy(alpha = 0.2f)
                )*/
                .graphicsLayer {
                    scaleX = scaleAnim
                    scaleY = scaleAnim
                    alpha = alphaAnim
                },
            contentAlignment = Alignment.Center
        ) {
            // 底部厚度层（模拟3D深度）
            Box(
                modifier = Modifier
                    .size(iconSize)
                    .zOffset { 3.dp.toPx() }
                    .offset(x = 0.dp, y = 2.dp)
                    .clip(iconShape)
                    /*.background(
                        color = when {
                            isDragTarget -> Color.White.copy(alpha = 0.1f)
                            else -> Color.White.copy(alpha = 0.04f)
                        },
                        shape = iconShape
                    )*/
            )
            // 中间厚度层
            Box(
                modifier = Modifier
                    .size(iconSize)
                    .zOffset { 2.dp.toPx() }
                    .offset(x = 0.dp, y = 1.dp)
                    .clip(iconShape)
                    /*.background(
                        color = when {
                            isDragTarget -> Color.White.copy(alpha = 0.15f)
                            else -> Color.White.copy(alpha = 0.06f)
                        },
                        shape = iconShape
                    )
                    .border(
                        width = 0.5.dp,
                        color = Color.White.copy(alpha = 0.15f),
                        shape = iconShape
                    )*/
            )
            // 顶部主层（空间浮起）
            Box(
                modifier = Modifier
                    .size(iconSize)
                    .zOffset { 1.dp.toPx() }
                    .clip(iconShape)
                    /*.background(
                        color = when {
                            isDragTarget -> Color.White.copy(alpha = 0.4f)
                            else -> Color.White.copy(alpha = 0.1f)
                        },
                        shape = iconShape
                    )
                    .border(
                        width = 1.5.dp,
                        color = Color.White.copy(alpha = 0.5f),
                        shape = iconShape
                    )*/,
                contentAlignment = Alignment.Center
            ) {
            if (showFolderBadge && folderIcons.isNotEmpty()) {
                // 文件夹四宫格图标（最多显示4个）— 加 padding、间距加大
                val icons4 = folderIcons.take(4)
                val gridSize = iconSize * 0.38f
                Column(
                    modifier = Modifier
                        .size(iconSize * 0.88f)
                        .clip(iconShape)
                        .padding(4.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    icons4.chunked(2).forEach { rowIcons ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            rowIcons.forEach { d ->
                                FolderIconCell(d, gridSize)
                            }
                            repeat(2 - rowIcons.size) {
                                Box(Modifier.size(gridSize).clip(RoundedCornerShape(6.dp)).background(Color.White.copy(alpha = 0.05f)))
                            }
                        }
                    }
                    val rowsPresent = (icons4.size + 1) / 2
                    repeat(2 - rowsPresent) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            repeat(2) { Box(Modifier.size(gridSize).clip(RoundedCornerShape(6.dp)).background(Color.White.copy(alpha = 0.05f))) }
                        }
                    }
                }
            } else if (icon != null) {
                val bmp = remember(icon) {
                    try {
                        val drawable = icon
                        val bitmap = when (drawable) {
                            is android.graphics.drawable.BitmapDrawable -> drawable.bitmap
                            else -> {
                                val w = drawable.intrinsicWidth.coerceAtLeast(1)
                                val h = drawable.intrinsicHeight.coerceAtLeast(1)
                                android.graphics.Bitmap.createBitmap(
                                    w, h, android.graphics.Bitmap.Config.ARGB_8888
                                ).also {
                                    val canvas = android.graphics.Canvas(it)
                                    drawable.setBounds(0, 0, canvas.width, canvas.height)
                                    drawable.draw(canvas)
                                }
                            }
                        }
                        android.graphics.Bitmap.createScaledBitmap(bitmap, 144, 144, false)
                    } catch (_: Throwable) { null }
                }
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = app.appName,
                        modifier = Modifier
                            .size(iconSize * 0.88f)
                            .clip(iconShape)
                    )
                } else {
                    Box(
                        Modifier
                            .size(iconSize * 0.8f)
                            .clip(iconShape)
                            .background(Color.Gray, RoundedCornerShape(12.dp))
                    )
                }
            } else {
                Box(
                    Modifier
                        .size(iconSize * 0.8f)
                        .clip(iconShape)
                        .background(Color.Gray, RoundedCornerShape(12.dp))
                )
            }

            // 文件夹徽标（左下角小徽标 + 数字角标）
            if (showFolderBadge) {
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(4.dp)
                        .size((iconSize.value * 0.28f).coerceAtLeast(12f).dp)
                        .background(
                            Color.Black.copy(alpha = 0.75f),
                            RoundedCornerShape(8.dp)
                        )
                        .zOffset { 4.dp.toPx() },
                    contentAlignment = Alignment.Center
                ) {
                    val txt = if (folderCount > 0) folderCount.toString() else "•"
                    androidx.compose.material3.Text(
                        text = txt,
                        color = Color.White,
                        fontSize = (iconSize.value * 0.18f).coerceAtLeast(9f).sp,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Bold
                    )
            }
            }
            } // 关闭顶部主层 Box
        } // 关闭外层容器 Box

        Spacer(Modifier.height(5.dp))

        // App name
        androidx.compose.material3.Text(
            text = app.appName,
            color = Color.White,
            fontSize = (iconSize.value * 0.18f).coerceAtLeast(10f).sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

// ---- 图像转换扩展（Bitmap/Drawable → ImageBitmap） ----

fun android.graphics.drawable.Drawable.asImageBitmap(): androidx.compose.ui.graphics.ImageBitmap {
    if (this is android.graphics.drawable.BitmapDrawable) {
        return this.bitmap.asImageBitmap()
    }
    val bitmap = android.graphics.Bitmap.createBitmap(
        intrinsicWidth.coerceAtLeast(48),
        intrinsicHeight.coerceAtLeast(48),
        android.graphics.Bitmap.Config.ARGB_8888
    )
    val canvas = android.graphics.Canvas(bitmap)
    setBounds(0, 0, canvas.width, canvas.height)
    draw(canvas)
    return bitmap.asImageBitmap()
}

fun android.graphics.Bitmap.asImageBitmap(): androidx.compose.ui.graphics.ImageBitmap {
    val bmp = if (config == android.graphics.Bitmap.Config.ARGB_8888) this
    else copy(android.graphics.Bitmap.Config.ARGB_8888, false)
    return try {
        val clazz = Class.forName("androidx.compose.ui.graphics.AndroidImageBitmap_androidKt")
        val method = clazz.getMethod("asImageBitmap", android.graphics.Bitmap::class.java)
        method.invoke(null, bmp) as androidx.compose.ui.graphics.ImageBitmap
    } catch (_: Throwable) {
        androidx.compose.ui.graphics.ImageBitmap(
            width = bmp.width.coerceAtLeast(1),
            height = bmp.height.coerceAtLeast(1),
            config = androidx.compose.ui.graphics.ImageBitmapConfig.Argb8888
        )
    }
}

@Composable
private fun FolderIconCell(
    drawable: android.graphics.drawable.Drawable?,
    size: Dp
) {
    if (drawable != null) {
        val bmp = remember(drawable) {
            try {
                val bitmap = when (drawable) {
                    is android.graphics.drawable.BitmapDrawable -> drawable.bitmap
                    else -> {
                        val w = drawable.intrinsicWidth.coerceAtLeast(1)
                        val h = drawable.intrinsicHeight.coerceAtLeast(1)
                        android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888).also {
                            val canvas = android.graphics.Canvas(it)
                            drawable.setBounds(0, 0, canvas.width, canvas.height)
                            drawable.draw(canvas)
                        }
                    }
                }
                android.graphics.Bitmap.createScaledBitmap(bitmap, 72, 72, false)
            } catch (_: Throwable) { null }
        }
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = null,
                modifier = Modifier.size(size).clip(RoundedCornerShape(6.dp))
            )
        } else {
            Box(Modifier.size(size).clip(RoundedCornerShape(6.dp)).background(Color.White.copy(alpha = 0.05f)))
        }
    } else {
        Box(Modifier.size(size).clip(RoundedCornerShape(6.dp)).background(Color.White.copy(alpha = 0.05f)))
    }
}
