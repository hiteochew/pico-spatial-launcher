package npc.bug.launcher.manager

import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import dagger.hilt.android.qualifiers.ApplicationContext
import npc.bug.launcher.ui.screens.EmbeddedAppActivity
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 悬浮窗管理器（已改为启动独立 Spatial Activity）。
 *
 * 原先使用 WindowManager TYPE_APPLICATION_OVERLAY 创建悬浮窗，
 * 在 PICO VR 设备上不可用。现改为启动 EmbeddedAppActivity，
 * 每个嵌入的应用在一个独立的 PICO Spatial 窗口中运行。
 */
@Singleton
class FloatingWindowManager @Inject constructor(
    @ApplicationContext private val context: Context
) {
    companion object {
        private const val TAG = "FloatingWindowManager"
    }

    /**
     * 启动台内启动：启动 EmbeddedAppActivity，在独立的 PICO Spatial 窗口中运行目标应用。
     * 支持多窗口：每个包名启动一个独立窗口。
     */
    fun show(packageName: String, appName: String, embeddedManager: EmbeddedAppManager) {
        // 检查是否已经打开
        if (embeddedManager.isRunning(packageName)) {
            Log.d(TAG, "App $packageName is already running in embedded window")
            Toast.makeText(context, "$appName 已在启动台中运行", Toast.LENGTH_SHORT).show()
            return
        }

        try {
            val intent = EmbeddedAppActivity.createIntent(context, packageName, appName)
            context.startActivity(intent)
            Log.d(TAG, "Launched EmbeddedAppActivity for $packageName")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to launch EmbeddedAppActivity for $packageName", e)
            Toast.makeText(context, "启动台内启动失败：${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    /**
     * 跳转到悬浮窗权限设置页。
     */
    fun openOverlayPermissionSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).apply {
                data = android.net.Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }
}
