package npc.bug.launcher

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.pico.spatial.ui.design.PicoTheme
import npc.bug.launcher.ui.screens.LauncherScreen

@Composable
fun LauncherScreenContent() {
    PicoTheme {
        // PicoTheme 可能会注入一个默认的 Material Surface 容器（有底色），
        // 因此显式在根加 Color.Transparent 覆盖，保证 2D 空间窗口背景透明（PICO 环境材质可见）。
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Transparent)
        ) {
            LauncherScreen()
        }
    }
}
