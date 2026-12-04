package npc.bug.launcher.ui.components

import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import com.pico.spatial.ui.foundation.layout.depth
import com.pico.spatial.ui.foundation.layout.zOffset

/**
 * 空间浮起便捷写法：静态 Dp 值。
 * 等价于官方文档的 `.zOffset { 10.dp.toPx() }`，免去写 lambda。
 */
fun Modifier.zOffsetDp(z: Dp): Modifier = zOffset { z.toPx() }

/**
 * 以像素为单位设置沿 z 轴的偏移量（静态 Float）。
 */
fun Modifier.zOffsetPx(z: Float): Modifier = zOffset { z }

/**
 * 以 Dp 为单位设置元素的 depth（厚度/盒子深度）。
 * 深度与 zOffset 的区别：depth 影响 3D 布局测量（盒子厚度），
 * zOffset 只改变已布局元素在 Z 方向上的视觉位置（浮起/下沉）。
 */
fun Modifier.depthDp(z: Dp): Modifier = depth(z)
