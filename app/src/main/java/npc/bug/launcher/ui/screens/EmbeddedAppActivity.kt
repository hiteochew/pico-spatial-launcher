package npc.bug.launcher.ui.screens

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import dagger.hilt.android.AndroidEntryPoint
import npc.bug.launcher.manager.EmbeddedAppManager
import javax.inject.Inject

/**
 * 嵌入式应用 Activity。
 * 每个嵌入的应用都在一个独立的 PICO Spatial 窗口中运行。
 * 窗口包含：SurfaceView（VirtualDisplay 渲染）+ 底部工具栏（返回 / 拖拽 / 关闭）。
 */
@AndroidEntryPoint
class EmbeddedAppActivity : ComponentActivity() {

    @Inject lateinit var embeddedAppManager: EmbeddedAppManager

    private val tag = "EmbeddedAppActivity"

    private var packageName: String = ""
    private var appName: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        packageName = intent.getStringExtra(EXTRA_PACKAGE_NAME) ?: ""
        appName = intent.getStringExtra(EXTRA_APP_NAME) ?: ""

        if (packageName.isEmpty()) {
            Toast.makeText(this, "无效的应用包名", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        createEmbeddedWindowUI()
    }

    private fun createEmbeddedWindowUI() {
        val rootLayout = FrameLayout(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(Color.parseColor("#1A1A1A"))
        }

        // ===== SurfaceView 容器 =====
        val surfaceContainer = FrameLayout(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        // 黑屏提示（VirtualDisplay 失败时显示）
        val hintView = TextView(this).apply {
            text = buildHintText()
            setTextColor(Color.WHITE)
            textSize = 13f
            setPadding(
                dpToPx(20),
                dpToPx(20),
                dpToPx(20),
                dpToPx(20)
            )
            setBackgroundColor(Color.parseColor("#1E1E1E"))
            gravity = Gravity.CENTER
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        surfaceContainer.addView(hintView)

        // ===== 底部工具栏 =====
        val toolbarHeight = dpToPx(56)

        // 返回按钮
        val backButton = createToolbarButton(android.R.drawable.ic_menu_revert) {
            embeddedAppManager.sendKeyCode(packageName, KeyEvent.KEYCODE_BACK)
        }

        // 中间按钮：显示当前应用图标（独立窗口由 PICO 系统管理位置/缩放，此按钮用于切换回启动台）
        val dragButton = createToolbarButton(null) {
            // 窗口拖拽/缩放由 PICO Spatial 系统标题栏手势处理，这里点击返回启动台
            val home = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_HOME)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try { startActivity(home) } catch (_: Exception) {}
        }.apply {
            // 用目标应用的图标作为中间按钮内容
            try {
                val icon = packageManager.getApplicationIcon(packageName)
                setImageDrawable(icon)
                val pad = dpToPx(6)
                setPadding(pad, pad, pad, pad)
                background = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL
                    setColor(Color.parseColor("#33FFFFFF"))
                }
            } catch (_: Exception) {}
            contentDescription = appName
        }

        // 关闭按钮
        val closeBtn = createToolbarButton(android.R.drawable.ic_menu_close_clear_cancel) {
            embeddedAppManager.removeDisplay(packageName)
            embeddedAppManager.killEmbeddedApp(packageName)
            finish()
        }

        // 工具栏背景
        val toolbarBackground = FrameLayout(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                toolbarHeight
            ).apply { gravity = Gravity.BOTTOM }
            setBackgroundColor(Color.parseColor("#99000000"))
        }

        // 工具栏按钮容器
        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                toolbarHeight
            ).apply { gravity = Gravity.BOTTOM }
        }
        toolbar.addView(backButton)
        toolbar.addView(dragButton)
        toolbar.addView(closeBtn)

        // 组装
        rootLayout.addView(surfaceContainer)
        rootLayout.addView(toolbarBackground)
        rootLayout.addView(toolbar)
        setContentView(rootLayout)

        Log.d(tag, "UI created for $packageName, now launching VirtualDisplay")
        launchVirtualDisplay(surfaceContainer, hintView)
    }

    private fun buildHintText(): String {
        return """⚠️ 虚拟屏幕无法启动

CREATE_VIRTUAL_DISPLAY 在 Android 14+ 是签名权限，
启动台会自动尝试通过 shell helper（app_process）创建虚拟屏。

如果反复失败，请在电脑执行：

adb shell appops set $packageName PROJECT_MEDIA allow

或在启动台「设置 → 内嵌应用权限」中点击
「测试 Shell Helper 启动」排查。""".trimIndent()
    }

    private fun createToolbarButton(
        iconRes: Int?,
        onClick: () -> Unit
    ): ImageView {
        val buttonSize = dpToPx(40)
        val marginSize = dpToPx(12)

        return ImageView(this).apply {
            if (iconRes != null) {
                setImageResource(iconRes)
                setColorFilter(Color.WHITE)
            }
            layoutParams = LinearLayout.LayoutParams(buttonSize, buttonSize).apply {
                setMargins(marginSize, 0, marginSize, 0)
            }
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setOnClickListener { onClick() }
        }
    }

    private fun dpToPx(dp: Int): Int {
        return (dp * resources.displayMetrics.density).toInt()
    }

    private fun launchVirtualDisplay(surfaceContainer: FrameLayout, hintView: TextView) {
        // 创建 SurfaceView
        val surfaceView = SurfaceView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        // 捕获 SurfaceView 引用，避免 this@apply 作用域问题
        surfaceView.holder.addCallback(object : android.view.SurfaceHolder.Callback {
            override fun surfaceCreated(holder: android.view.SurfaceHolder) {
                Log.d(tag, "Surface created for $packageName")
                embeddedAppManager.launchOnVirtualDisplay(packageName, holder.surface) { success ->
                    runOnUiThread {
                        if (!success) {
                            Log.e(tag, "VirtualDisplay creation failed for $packageName")
                            hintView.visibility = View.VISIBLE
                        }
                    }
                }
            }

            override fun surfaceChanged(
                holder: android.view.SurfaceHolder,
                format: Int,
                width: Int,
                height: Int
            ) {
                // SurfaceView 的 Surface 实例在生命周期内不变，无需重新绑定
            }

            override fun surfaceDestroyed(holder: android.view.SurfaceHolder) {
                try {
                    embeddedAppManager.removeDisplay(packageName)
                } catch (e: Exception) {
                    Log.e(tag, "surfaceDestroyed error", e)
                }
            }
        })

        surfaceContainer.addView(surfaceView)
    }

    override fun onDestroy() {
        super.onDestroy()
        embeddedAppManager.removeDisplay(packageName)
    }

    companion object {
        private const val EXTRA_PACKAGE_NAME = "extra_package_name"
        private const val EXTRA_APP_NAME = "extra_app_name"

        fun createIntent(context: android.content.Context, packageName: String, appName: String): android.content.Intent {
            return android.content.Intent(context, EmbeddedAppActivity::class.java).apply {
                putExtra(EXTRA_PACKAGE_NAME, packageName)
                putExtra(EXTRA_APP_NAME, appName)
                addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                addFlags(android.content.Intent.FLAG_ACTIVITY_NO_HISTORY)
                addFlags(android.content.Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
            }
        }
    }
}
